package com.imageencoder

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class JpegSegmentsTest {
  private fun segment(marker: Int, payload: ByteArray): ByteArray {
    val length = payload.size + 2
    return byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + payload
  }

  private fun jpeg(vararg segments: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
    segments.forEach { out.write(it) }
    out.write(segment(0xDA, ByteArray(10)))
    out.write(byteArrayOf(1, 2, 3, 0xFF.toByte(), 0xD9.toByte()))
    return out.toByteArray()
  }

  private val exif = segment(0xE1, "Exif".toByteArray() + byteArrayOf(0, 0) + ByteArray(20))
  private val xmp = segment(0xE1, "http://ns.adobe.com/xap/1.0/".toByteArray() + byteArrayOf(0) + "<x/>".toByteArray())
  private fun resource(id: Int, data: ByteArray): ByteArray {
    val padded = if (data.size % 2 == 1) data + byteArrayOf(0) else data
    return "8BIM".toByteArray() + byteArrayOf((id shr 8).toByte(), id.toByte(), 0, 0) +
      byteArrayOf(0, 0, (data.size shr 8).toByte(), data.size.toByte()) + padded
  }

  private val photoshopHeader = "Photoshop 3.0".toByteArray() + byteArrayOf(0)
  private val emptyIptc = segment(0xED, photoshopHeader + resource(0x0404, ByteArray(0)) + resource(0x0425, ByteArray(16)))
  private val iptc = segment(0xED, photoshopHeader + resource(0x0404, "\u001c\u0002\u005aParis".toByteArray()))
  private val jfif = segment(0xE0, "JFIF".toByteArray() + byteArrayOf(0) + ByteArray(9))

  private fun scan(bytes: ByteArray) = JpegSegments.scan(bytes.inputStream())

  @Test
  fun exifOnlyIsClean() {
    val summary = scan(jpeg(jfif, exif))
    assertNotNull(summary)
    summary!!
    assertEquals(true, summary.hasExif)
    assertEquals(false, summary.hasOtherMetadata)
  }

  @Test
  fun xmpIsReported() {
    assertEquals(true, scan(jpeg(exif, xmp))!!.hasOtherMetadata)
  }

  @Test
  fun iptcIsReported() {
    assertEquals(true, scan(jpeg(iptc))!!.hasOtherMetadata)
  }

  @Test
  fun emptyImageIoIptcBlockIsClean() {
    assertEquals(false, scan(jpeg(exif, emptyIptc))!!.hasOtherMetadata)
  }

  @Test
  fun secondExifIsReported() {
    assertEquals(true, scan(jpeg(exif, exif))!!.hasOtherMetadata)
  }

  @Test
  fun truncatedHeaderIsUnreadable() {
    val bytes = jpeg(exif)
    assertNull(scan(bytes.copyOf(10)))
  }

  @Test
  fun nonJpegIsUnreadable() {
    assertNull(scan("not a jpeg".toByteArray()))
  }
}
