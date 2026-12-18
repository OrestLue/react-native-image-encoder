package com.imageencoder

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

// Walks a whole JPEG and accepts it only when every segment is on an allowlist: JFIF, ICC profile,
// one EXIF block, ImageIO's empty IPTC block, and the tables and scans of the image itself.
// Anything else (XMP, MPF, other APPn, comments, data after the end marker) could carry a location
// or a second image, so the caller re-encodes instead of keeping the file.
internal object JpegSegments {
  class Summary(val hasExif: Boolean)

  private const val SOI = 0xD8
  private const val EOI = 0xD9
  private const val SOS = 0xDA
  private const val APP0 = 0xE0
  private const val APP1 = 0xE1
  private const val APP2 = 0xE2
  private const val APP13 = 0xED
  private val JFIF_HEADER = "JFIF".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
  private val EXIF_HEADER = "Exif".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0)
  private val ICC_HEADER = "ICC_PROFILE".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
  private val PHOTOSHOP_HEADER = "Photoshop 3.0".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
  private val RESOURCE_SIGNATURE = "8BIM".toByteArray(Charsets.US_ASCII)

  /** Returns null when the file holds anything outside the allowlist or cannot be walked. */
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
    var exifBlocks = 0
    var marker = readMarker(input) ?: return null
    while (true) {
      if (marker == EOI) {
        return if (input.read() < 0) Summary(exifBlocks == 1) else null
      }
      if (!isAllowedMarker(marker)) {
        return null
      }
      val length = (readByte(input) shl 8) or readByte(input)
      if (length < 2) {
        return null
      }
      val payload = readFully(input, length - 2)
      val allowed =
        when (marker) {
          APP0 -> startsWith(payload, JFIF_HEADER)
          APP1 -> startsWith(payload, EXIF_HEADER) && exifBlocks++ == 0
          APP2 -> startsWith(payload, ICC_HEADER)
          APP13 -> isEmptyPhotoshopSegment(payload)
          else -> true
        }
      if (!allowed) {
        return null
      }
      marker = if (marker == SOS) skipEntropyData(input) else readMarker(input) ?: return null
    }
  }

  private fun isAllowedMarker(marker: Int): Boolean =
    (marker in 0xC0..0xCF && marker != 0xC8) ||
      marker in 0xDA..0xDD ||
      marker == APP0 ||
      marker == APP1 ||
      marker == APP2 ||
      marker == APP13

  private fun readMarker(input: InputStream): Int? {
    if (readByte(input) != 0xFF) {
      return null
    }
    var marker = readByte(input)
    while (marker == 0xFF) {
      marker = readByte(input)
    }
    return marker
  }

  // Returns the marker that ends the scan; stuffed zero bytes and restart markers are part of it.
  private fun skipEntropyData(input: InputStream): Int {
    while (true) {
      if (readByte(input) != 0xFF) {
        continue
      }
      var next = readByte(input)
      while (next == 0xFF) {
        next = readByte(input)
      }
      if (next != 0 && next !in 0xD0..0xD7) {
        return next
      }
    }
  }

  private fun startsWith(payload: ByteArray, header: ByteArray): Boolean =
    payload.size >= header.size && payload.copyOf(header.size).contentEquals(header)

  // ImageIO writes an APP13 block with an empty IPTC record and its digest into every JPEG it
  // saves. That block holds no data; any other Photoshop resource counts as metadata.
  private fun isEmptyPhotoshopSegment(payload: ByteArray): Boolean {
    if (!startsWith(payload, PHOTOSHOP_HEADER)) {
      return false
    }
    var p = PHOTOSHOP_HEADER.size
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
