package com.imageencoder

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class JpegSegmentsTest {
  private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

  private fun segment(marker: Int, payload: ByteArray): ByteArray {
    val length = payload.size + 2
    return bytes(0xFF, marker, length shr 8, length and 0xFF) + payload
  }

  private fun ascii(text: String, vararg tail: Int) = text.toByteArray(Charsets.US_ASCII) + bytes(*tail)

  private fun resource(id: Int, data: ByteArray): ByteArray {
    val padded = if (data.size % 2 == 1) data + bytes(0) else data
    return ascii("8BIM") + bytes(id shr 8, id and 0xFF, 0, 0, 0, 0, data.size shr 8, data.size and 0xFF) + padded
  }

  private val jfif = segment(0xE0, ascii("JFIF", 0) + ByteArray(9))
  private val exif = segment(0xE1, ascii("Exif", 0, 0) + ByteArray(20))
  private val icc = segment(0xE2, ascii("ICC_PROFILE", 0) + bytes(1, 1) + ByteArray(32))
  private val mpf = segment(0xE2, ascii("MPF", 0) + ByteArray(16))
  private val xmp = segment(0xE1, ascii("http://ns.adobe.com/xap/1.0/", 0) + ascii("<x/>"))
  private val comment = segment(0xFE, ascii("Paris"))
  private val app4 = segment(0xE4, ByteArray(8))
  private val photoshop = ascii("Photoshop 3.0", 0)
  private val emptyIptc = segment(0xED, photoshop + resource(0x0404, ByteArray(0)) + resource(0x0425, ByteArray(16)))
  private val iptc = segment(0xED, photoshop + resource(0x0404, bytes(0x1C, 0x02, 0x5A) + ascii("Paris")))
  private val dqt = segment(0xDB, ByteArray(65))
  private val sof = segment(0xC0, bytes(8, 0, 16, 0, 16, 1, 1, 0x11, 0))
  private val dht = segment(0xC4, ByteArray(20))
  private val sos = segment(0xDA, bytes(1, 1, 0, 0, 63, 0))
  // Entropy data with a stuffed 0xFF and a restart marker, which belong to the scan.
  private val scanData = bytes(0x12, 0xFF, 0x00, 0x34, 0xFF, 0xD0, 0x56)
  private val eoi = bytes(0xFF, 0xD9)

  private fun jpeg(vararg segments: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(bytes(0xFF, 0xD8))
    segments.forEach { out.write(it) }
    out.write(dqt + sof + dht + sos + scanData + eoi)
    return out.toByteArray()
  }

  private fun scan(data: ByteArray) = JpegSegments.scan(data.inputStream())

  @Test
  fun jfifExifIccIsKept() {
    val summary = scan(jpeg(jfif, exif, icc))
    assertNotNull(summary)
    assertEquals(true, summary!!.hasExif)
  }

  @Test
  fun withoutExifIsKept() {
    assertEquals(false, scan(jpeg(jfif))!!.hasExif)
  }

  @Test
  fun emptyImageIoIptcBlockIsKept() {
    assertNotNull(scan(jpeg(jfif, exif, emptyIptc)))
  }

  @Test
  fun mpfIsRejected() {
    assertNull(scan(jpeg(jfif, exif, mpf)))
  }

  @Test
  fun commentIsRejected() {
    assertNull(scan(jpeg(jfif, exif, comment)))
  }

  @Test
  fun xmpIsRejected() {
    assertNull(scan(jpeg(jfif, exif, xmp)))
  }

  @Test
  fun iptcWithDataIsRejected() {
    assertNull(scan(jpeg(jfif, iptc)))
  }

  @Test
  fun otherAppSegmentIsRejected() {
    assertNull(scan(jpeg(jfif, app4)))
  }

  @Test
  fun secondExifIsRejected() {
    assertNull(scan(jpeg(exif, exif)))
  }

  @Test
  fun trailingDataAfterEoiIsRejected() {
    assertNull(scan(jpeg(jfif, exif) + bytes(0xFF, 0xD8, 0xFF, 0xD9)))
  }

  @Test
  fun truncatedSegmentIsRejected() {
    val data = jpeg(jfif, exif, icc)
    assertNull(scan(data.copyOf(2 + jfif.size + 10)))
  }

  @Test
  fun missingEoiIsRejected() {
    val data = jpeg(jfif, exif)
    assertNull(scan(data.copyOf(data.size - 2)))
  }

  @Test
  fun nonJpegIsRejected() {
    assertNull(scan(ascii("not a jpeg")))
  }
}
