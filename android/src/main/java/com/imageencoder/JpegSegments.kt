package com.imageencoder

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

// Walks the JPEG header segments up to the image data. A JPEG is only returned as-is when this
// finds nothing that could hold a location besides EXIF, whose GPS tags are stripped separately.
internal object JpegSegments {
  class Summary(val hasExif: Boolean, val hasOtherMetadata: Boolean)

  private const val SOI = 0xD8
  private const val SOS = 0xDA
  private const val EOI = 0xD9
  private const val APP1 = 0xE1
  private const val APP13 = 0xED
  private val EXIF_HEADER = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0, 0)
  private val PHOTOSHOP_HEADER = "Photoshop 3.0".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
  private val RESOURCE_SIGNATURE = "8BIM".toByteArray(Charsets.US_ASCII)

  /** Returns null when the headers cannot be walked, so the caller must not trust the metadata. */
  fun scan(input: InputStream): Summary? =
    try {
      walk(input)
    } catch (_: IOException) {
      null
    }

  private fun walk(input: InputStream): Summary? {
    if (readByte(input) != 0xFF || readByte(input) != SOI) {
      return null
    }
    var hasExif = false
    var hasOtherMetadata = false
    while (true) {
      if (readByte(input) != 0xFF) {
        return null
      }
      var marker = readByte(input)
      while (marker == 0xFF) {
        marker = readByte(input)
      }
      if (marker == SOS || marker == EOI) {
        return Summary(hasExif, hasOtherMetadata)
      }
      if (marker == 0x01 || marker in 0xD0..0xD7) {
        continue
      }
      val length = (readByte(input) shl 8) or readByte(input)
      if (length < 2) {
        return null
      }
      val payload = readFully(input, length - 2)
      when (marker) {
        APP1 ->
          if (payload.size >= EXIF_HEADER.size && payload.copyOf(EXIF_HEADER.size).contentEquals(EXIF_HEADER)) {
            if (hasExif) hasOtherMetadata = true else hasExif = true
          } else {
            hasOtherMetadata = true
          }
        APP13 -> if (!isEmptyPhotoshopSegment(payload)) hasOtherMetadata = true
      }
    }
  }

  // ImageIO writes an APP13 block with an empty IPTC record and its digest into every JPEG it
  // saves. That block holds no data; any other Photoshop resource counts as metadata.
  private fun isEmptyPhotoshopSegment(payload: ByteArray): Boolean {
    val header = PHOTOSHOP_HEADER
    if (payload.size < header.size || !payload.copyOf(header.size).contentEquals(header)) {
      return false
    }
    var p = header.size
    while (p < payload.size) {
      if (p + 7 > payload.size || !payload.copyOfRange(p, p + 4).contentEquals(RESOURCE_SIGNATURE)) {
        return false
      }
      val resource = ((payload[p + 4].toInt() and 0xFF) shl 8) or (payload[p + 5].toInt() and 0xFF)
      val nameLength = payload[p + 6].toInt() and 0xFF
      p += 6 + ((nameLength + 2) and 1.inv())
      if (p + 4 > payload.size) {
        return false
      }
      val size =
        ((payload[p].toLong() and 0xFF) shl 24) or ((payload[p + 1].toLong() and 0xFF) shl 16) or
          ((payload[p + 2].toLong() and 0xFF) shl 8) or (payload[p + 3].toLong() and 0xFF)
      p += 4
      if (size > payload.size - p) {
        return false
      }
      val emptyIptc = resource == 0x0404 && size == 0L
      val digest = resource == 0x0425
      if (!emptyIptc && !digest) {
        return false
      }
      p += ((size + 1) and 1L.inv()).toInt()
    }
    return true
  }

  private fun readByte(input: InputStream): Int {
    val value = input.read()
    if (value < 0) {
      throw EOFException()
    }
    return value
  }

  private fun readFully(input: InputStream, count: Int): ByteArray {
    val buffer = ByteArray(count)
    var read = 0
    while (read < count) {
      val n = input.read(buffer, read, count - read)
      if (n < 0) {
        throw EOFException()
      }
      read += n
    }
    return buffer
  }
}
