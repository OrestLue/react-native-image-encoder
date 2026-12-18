package com.imageencoder

internal object HeifTransforms {
  const val MIRROR_TOP_BOTTOM = 0
  const val MIRROR_LEFT_RIGHT = 1

  private class Box(val type: String, val body: Int, val end: Int)

  fun missingMirror(data: ByteArray): Int? =
    try {
      parseMissingMirror(data)
    } catch (_: IndexOutOfBoundsException) {
      null
    }

  private fun parseMissingMirror(data: ByteArray): Int? {
    val meta = children(data, 0, data.size).firstOrNull { it.type == "meta" } ?: return null
    val metaChildren = children(data, meta.body + 4, meta.end)
    val pitm = metaChildren.firstOrNull { it.type == "pitm" } ?: return null
    val primary = if (data[pitm.body].toInt() == 0) u16(data, pitm.body + 4) else u32(data, pitm.body + 4)
    val iprp = metaChildren.firstOrNull { it.type == "iprp" } ?: return null
    val iprpChildren = children(data, iprp.body, iprp.end)
    val ipco = iprpChildren.firstOrNull { it.type == "ipco" } ?: return null
    val properties = children(data, ipco.body, ipco.end)
    val ipma = iprpChildren.firstOrNull { it.type == "ipma" } ?: return null

    var mirror: Int? = null
    var rotationAfterMirror = 0
    for (index in propertyIndices(data, ipma, primary)) {
      val property = properties.getOrNull(index - 1) ?: continue
      when (property.type) {
        "imir" -> {
          mirror = data[property.body].toInt() and 1
          rotationAfterMirror = 0
        }
        "irot" -> if (mirror != null) rotationAfterMirror += (data[property.body].toInt() and 3) * 90
      }
    }
    val axis = mirror ?: return null
    return if (rotationAfterMirror % 180 == 0) axis else 1 - axis
  }

  private fun propertyIndices(data: ByteArray, ipma: Box, item: Long): List<Int> {
    val version = data[ipma.body].toInt()
    val wideIndices = (data[ipma.body + 3].toInt() and 1) == 1
    var p = ipma.body + 4
    var entries = u32(data, p)
    p += 4
    while (entries-- > 0) {
      val id = if (version < 1) u16(data, p) else u32(data, p)
      p += if (version < 1) 2 else 4
      val count = data[p].toInt() and 0xFF
      p += 1
      val indices = ArrayList<Int>(count)
      repeat(count) {
        indices +=
          if (wideIndices) {
            (u16(data, p) and 0x7FFF).toInt().also { p += 2 }
          } else {
            (data[p].toInt() and 0x7F).also { p += 1 }
          }
      }
      if (id == item) {
        return indices
      }
    }
    return emptyList()
  }

  private fun children(data: ByteArray, start: Int, end: Int): List<Box> {
    val boxes = ArrayList<Box>()
    var offset = start
    while (offset + 8 <= end) {
      var size = u32(data, offset)
      val type = String(data, offset + 4, 4, Charsets.US_ASCII)
      var header = 8
      if (size == 1L) {
        size = (u32(data, offset + 8) shl 32) or u32(data, offset + 12)
        header = 16
      } else if (size == 0L) {
        size = (end - offset).toLong()
      }
      if (size < header || offset + size > end) {
        break
      }
      boxes += Box(type, offset + header, (offset + size).toInt())
      offset += size.toInt()
    }
    return boxes
  }

  private fun u16(data: ByteArray, offset: Int): Long =
    ((data[offset].toLong() and 0xFF) shl 8) or (data[offset + 1].toLong() and 0xFF)

  private fun u32(data: ByteArray, offset: Int): Long = (u16(data, offset) shl 16) or u16(data, offset + 2)
}
