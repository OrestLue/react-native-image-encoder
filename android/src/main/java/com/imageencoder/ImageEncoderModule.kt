package com.imageencoder

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.max
import kotlin.math.roundToInt

class ImageEncoderModule(reactContext: ReactApplicationContext) :
  NativeImageEncoderSpec(reactContext) {

  private class EncoderException(val code: String, message: String) : Exception(message)

  private class SourceInfo(
    val width: Int,
    val height: Int,
    val mime: String?,
    val orientation: Int,
    val gpsAttributes: Map<String, String>,
    checkMetadata: () -> Boolean,
  ) {
    // Only needed on the keep-original path, and it reads the whole file.
    val metadataReadable: Boolean by lazy(checkMetadata)

    val isJpeg: Boolean
      get() = mime == JPEG_MIME

    val hasGps: Boolean
      get() = gpsAttributes.isNotEmpty()
  }

  private val executor: ExecutorService = Executors.newSingleThreadExecutor()

  init {
    executor.execute { removeLeftovers() }
  }

  override fun getName() = NAME

  override fun prepareJpeg(options: ReadableMap, promise: Promise) {
    val uri = parseUri(options.getString("uri").orEmpty())
    val quality = options.getDouble("quality").roundToInt().coerceIn(0, 100)
    val maxSide = options.getDouble("maxSide").roundToInt()
    val keepJpeg = options.getBoolean("keepJpeg")
    val stripLocation = !options.hasKey("stripLocation") || options.getBoolean("stripLocation")
    val outputDirectory =
      options.getString("outputDirectory")?.takeIf { it.isNotEmpty() }?.let { File(it) }
        ?: reactApplicationContext.cacheDir
    val task = Runnable {
      try {
        if (!outputDirectory.isDirectory && !outputDirectory.mkdirs()) {
          throw EncoderException(ENCODE_FAILED, "Output directory could not be created")
        }
        promise.resolve(prepare(uri, quality, maxSide, keepJpeg, stripLocation, outputDirectory))
      } catch (error: EncoderException) {
        promise.reject(error.code, error.message, error)
      } catch (error: FileNotFoundException) {
        promise.reject(SOURCE_UNAVAILABLE, error.message, error)
      } catch (error: SecurityException) {
        promise.reject(SOURCE_UNAVAILABLE, error.message, error)
      } catch (error: Throwable) {
        promise.reject(ENCODE_FAILED, error.message, error)
      }
    }
    try {
      executor.execute(task)
    } catch (error: RejectedExecutionException) {
      promise.reject(ENCODE_FAILED, "Image encoder is shut down", error)
    }
  }

  override fun invalidate() {
    executor.shutdown()
    super.invalidate()
  }

  private val resolver: ContentResolver
    get() = reactApplicationContext.contentResolver

  private fun prepare(
    uri: Uri,
    quality: Int,
    maxSide: Int,
    keepJpeg: Boolean,
    stripLocation: Boolean,
    outputDirectory: File,
  ): WritableMap {
    val source = readSourceInfo(uri)
    val swapsSides = source.orientation in SIDE_SWAPPING_ORIENTATIONS
    val width = if (swapsSides) source.height else source.width
    val height = if (swapsSides) source.width else source.height
    val longSide = max(width, height)
    val needsResize = maxSide in 1 until longSide

    if (source.isJpeg && keepJpeg && !needsResize) {
      originalResult(uri, source, width, height, stripLocation, outputDirectory)?.let { return it }
    }

    val scale = if (needsResize) maxSide.toDouble() / longSide else 1.0
    val bitmap = flattenAlpha(dropGainmap(addMissingHeifMirror(uri, source, decode(uri, source, scale))))
    val outputWidth = bitmap.width
    val outputHeight = bitmap.height
    val output = outputFile(outputDirectory)
    try {
      FileOutputStream(output).use { stream ->
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)) {
          throw EncoderException(ENCODE_FAILED, "JPEG could not be written")
        }
      }
    } catch (error: Throwable) {
      output.delete()
      throw error
    } finally {
      bitmap.recycle()
    }
    if (!stripLocation && source.hasGps) {
      copyGps(source, output)
    }

    if (source.isJpeg && !needsResize) {
      val sourceSize = sourceSize(uri)
      if (sourceSize > 0 && output.length() >= sourceSize) {
        originalResult(uri, source, width, height, stripLocation, outputDirectory)?.let {
          output.delete()
          return it
        }
      }
    }
    return result(output, outputWidth, outputHeight, encoded = true, temporary = true)
  }

  private fun readSourceInfo(uri: Uri): SourceInfo {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
      // Only HEIF/AVIF can be valid yet undecodable here (below API 28), so JS still uploads the
      // original; any other header means the file itself is broken.
      throw if (hasIsoMediaSignature(uri)) {
        EncoderException(ENCODE_FAILED, "Image format is not supported on this device")
      } else {
        EncoderException(UNREADABLE, "Image has no readable dimensions")
      }
    }
    val exif =
      try {
        openStream(uri).use { ExifInterface(it) }
      } catch (_: Exception) {
        null
      }
    return SourceInfo(
      bounds.outWidth,
      bounds.outHeight,
      bounds.outMimeType,
      exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ?: ExifInterface.ORIENTATION_NORMAL,
      exif?.let { GPS_TAGS.mapNotNull { tag -> it.getAttribute(tag)?.let { value -> tag to value } }.toMap() }
        ?: emptyMap(),
    ) { exif != null && bounds.outMimeType == JPEG_MIME && isKeepable(uri, exif) }
  }

  // Only EXIF GPS is stripped, so anything outside the segment allowlist re-encodes, and so does
  // an EXIF block that ExifInterface could not parse.
  private fun isKeepable(uri: Uri, exif: ExifInterface): Boolean {
    val summary = openStream(uri).use { JpegSegments.scan(it.buffered()) } ?: return false
    return !summary.hasExif || EXIF_CORE_TAGS.any { exif.getAttribute(it) != null }
  }

  // Best effort: when the tags cannot be written the output simply has no location.
  private fun copyGps(source: SourceInfo, output: File) {
    try {
      ExifInterface(output).apply {
        source.gpsAttributes.forEach { (tag, value) -> setAttribute(tag, value) }
        saveAttributes()
      }
    } catch (_: Exception) {
    }
  }

  private fun hasIsoMediaSignature(uri: Uri): Boolean {
    val head = ByteArray(8)
    var read = 0
    openStream(uri).use { stream ->
      while (read < head.size) {
        val count = stream.read(head, read, head.size - read)
        if (count <= 0) break
        read += count
      }
    }
    return read == head.size && String(head, Charsets.US_ASCII).startsWith("ftyp", 4)
  }

  private fun decode(uri: Uri, source: SourceInfo, scale: Double): Bitmap {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val decoderSource =
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
          ImageDecoder.createSource(File(requireNotNull(uri.path)))
        } else {
          ImageDecoder.createSource(resolver, uri)
        }
      return ImageDecoder.decodeBitmap(decoderSource) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(SRGB)
        if (scale < 1.0) {
          decoder.setTargetSize(
            max(1, (info.size.width * scale).roundToInt()),
            max(1, (info.size.height * scale).roundToInt()),
          )
        }
      }
    }
    return decodeLegacy(uri, source, scale)
  }

  // Below API 28 BitmapFactory ignores EXIF orientation, so it is applied by hand.
  private fun decodeLegacy(uri: Uri, source: SourceInfo, scale: Double): Bitmap {
    var sampleSize = 1
    while (source.width / (sampleSize * 2) >= source.width * scale &&
      source.height / (sampleSize * 2) >= source.height * scale
    ) {
      sampleSize *= 2
    }
    val options =
      BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          inPreferredColorSpace = SRGB
        }
      }
    val sampled =
      openStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw EncoderException(ENCODE_FAILED, "Image could not be decoded")
    val matrix = orientationMatrix(source.orientation)
    val targetWidth = max(1, (source.width * scale).roundToInt())
    matrix.preScale(
      targetWidth.toFloat() / sampled.width,
      targetWidth.toFloat() / sampled.width,
    )
    if (matrix.isIdentity) {
      return sampled
    }
    val transformed =
      Bitmap.createBitmap(sampled, 0, 0, sampled.width, sampled.height, matrix, true)
    if (transformed !== sampled) {
      sampled.recycle()
    }
    return transformed
  }

  // frameworks/av ItemTable applies a HEIF's irot but ignores its imir, so mirrored HEIC photos
  // (orientations 2, 4, 5, 7) decode unmirrored; the missing mirror is added here.
  private fun addMissingHeifMirror(uri: Uri, source: SourceInfo, bitmap: Bitmap): Bitmap {
    if (source.mime != HEIF_MIME || decoderAppliesHeifMirror) {
      return bitmap
    }
    val axis = HeifTransforms.missingMirror(readHead(uri)) ?: return bitmap
    val matrix =
      Matrix().apply {
        if (axis == HeifTransforms.MIRROR_TOP_BOTTOM) setScale(1f, -1f) else setScale(-1f, 1f)
      }
    val mirrored = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
    if (mirrored !== bitmap) {
      bitmap.recycle()
    }
    return mirrored
  }

  private val decoderAppliesHeifMirror: Boolean by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
      return@lazy true
    }
    try {
      val probe = Base64.decode(MIRROR_PROBE_HEIC, Base64.DEFAULT)
      val bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(probe))) { decoder, _, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
      val left = bitmap.getPixel(4, bitmap.height / 2)
      bitmap.recycle()
      Color.blue(left) > Color.red(left)
    } catch (_: Exception) {
      true
    }
  }

  private fun readHead(uri: Uri): ByteArray =
    openStream(uri).use { input ->
      val buffer = ByteArray(HEIF_HEADER_LIMIT)
      var total = 0
      while (total < buffer.size) {
        val read = input.read(buffer, total, buffer.size - total)
        if (read < 0) {
          break
        }
        total += read
      }
      buffer.copyOf(total)
    }

  private fun dropGainmap(bitmap: Bitmap): Bitmap {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && bitmap.hasGainmap()) {
      bitmap.gainmap = null
    }
    return bitmap
  }

  private fun removeLeftovers() {
    val cutoff = System.currentTimeMillis() - LEFTOVER_MAX_AGE_MS
    reactApplicationContext.cacheDir
      .listFiles { file -> file.name.startsWith(ENCODED_PREFIX) && file.lastModified() < cutoff }
      ?.forEach { it.delete() }
  }

  private fun orientationMatrix(orientation: Int) =
    Matrix().apply {
      when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
          setRotate(90f)
          postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
          setRotate(-90f)
          postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
      }
    }

  private fun flattenAlpha(bitmap: Bitmap): Bitmap {
    if (!bitmap.hasAlpha()) {
      return bitmap
    }
    val opaque = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
    Canvas(opaque).apply {
      drawColor(Color.WHITE)
      drawBitmap(bitmap, 0f, 0f, null)
    }
    bitmap.recycle()
    return opaque
  }

  // Returns null when the metadata cannot be trusted or the GPS could not be stripped, so the
  // caller re-encodes instead.
  private fun originalResult(
    uri: Uri,
    source: SourceInfo,
    width: Int,
    height: Int,
    stripLocation: Boolean,
    outputDirectory: File,
  ): WritableMap? {
    if (!stripLocation) {
      return sourceResult(uri, width, height, outputDirectory)
    }
    if (!source.metadataReadable) {
      return null
    }
    if (!source.hasGps) {
      return sourceResult(uri, width, height, outputDirectory)
    }
    val output = outputFile(outputDirectory)
    return try {
      openStream(uri).use { input -> FileOutputStream(output).use { input.copyTo(it) } }
      ExifInterface(output).apply {
        GPS_TAGS.forEach { setAttribute(it, null) }
        saveAttributes()
      }
      val rewritten = output.inputStream().buffered().use { JpegSegments.scan(it) }
      val stillHasGps = ExifInterface(output).let { exif -> GPS_TAGS.any { exif.getAttribute(it) != null } }
      if (rewritten == null || stillHasGps) {
        throw EncoderException(ENCODE_FAILED, "GPS could not be removed")
      }
      result(output, width, height, encoded = false, temporary = true)
    } catch (_: Exception) {
      output.delete()
      null
    }
  }

  private fun sourceResult(uri: Uri, width: Int, height: Int, outputDirectory: File): WritableMap {
    if (uri.scheme == ContentResolver.SCHEME_FILE) {
      return result(File(requireNotNull(uri.path)), width, height, encoded = false, temporary = false)
    }
    val output = outputFile(outputDirectory)
    try {
      openStream(uri).use { input -> FileOutputStream(output).use { input.copyTo(it) } }
    } catch (error: Throwable) {
      output.delete()
      throw error
    }
    return result(output, width, height, encoded = false, temporary = true)
  }

  private fun outputFile(directory: File) = File(directory, "$ENCODED_PREFIX${UUID.randomUUID()}.jpg")

  private fun sourceSize(uri: Uri): Long =
    if (uri.scheme == ContentResolver.SCHEME_FILE) {
      File(requireNotNull(uri.path)).length()
    } else {
      resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }

  private fun openStream(uri: Uri) =
    resolver.openInputStream(uri)
      ?: throw EncoderException(SOURCE_UNAVAILABLE, "Image source could not be opened")

  private fun result(
    file: File,
    width: Int,
    height: Int,
    encoded: Boolean,
    temporary: Boolean,
  ): WritableMap =
    Arguments.createMap().apply {
      putString("uri", Uri.fromFile(file).toString())
      putString("path", file.absolutePath)
      putDouble("size", file.length().toDouble())
      putDouble("width", width.toDouble())
      putDouble("height", height.toDouble())
      putBoolean("encoded", encoded)
      putBoolean("temporary", temporary)
    }

  private fun parseUri(value: String): Uri =
    if (value.startsWith("/")) Uri.fromFile(File(value)) else Uri.parse(value)

  companion object {
    const val NAME = "ImageEncoder"
    private const val SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE"
    private const val UNREADABLE = "UNREADABLE"
    private const val ENCODE_FAILED = "ENCODE_FAILED"
    private const val JPEG_MIME = "image/jpeg"
    private const val HEIF_MIME = "image/heif"
    private const val HEIF_HEADER_LIMIT = 256 * 1024
    // 64×64 HEIC, left half red / right half blue, stored with imir (orientation 2).
    private const val MIRROR_PROBE_HEIC =
      "AAAAJGZ0eXBoZWljAAAAAG1pZjFNaVBybWlhZk1pSEJoZWljAAABj21ldGEAAAAAAAAAIWhkbHIAAAAAAAAAAHBpY3QAAAAAAAAAAAAAAAAAAAAAJGRpbmYAAAAcZHJlZgAAAAAAAAABAAAADHVybCAAAAABAAAADnBpdG0AAAAAAAEAAAAjaWluZgAAAAAAAQAAABVpbmZlAgAAAAABAABodmMxAAAAAO9pcHJwAAAAzWlwY28AAAATY29scm5jbHgAAgACAAaAAAAADGNsbGkAywBAAAAAFGlzcGUAAAAAAAAAQAAAAEAAAAAJaXJvdAAAAAAJaW1pcgEAAAAQcGl4aQAAAAADCAgIAAAAcGh2Y0MBA3AAAACwAAAAAAAe8AD8/fj4AAALA6AAAQAXQAEMAf//A3AAAAMAsAAAAwAAAwAecCShAAEAIkIBAQNwAAADALAAAAMAAAMAHqAUIEHBj4h7kWVTcCAgYAiiAAEACUQBwGcshAUyQAAAABppcG1hAAAAAAAAAAEAAQeBAgMGh4SFAAAAHmlsb2MAAAAARAAAAQABAAAAAQAAAcMAAAA2AAAAAW1kYXQAAAAAAAAARgAAADIoAa+jSfcKH//Kt//yWUL1hApv/y+7L7k9n+rTNPi/UU//p4mefDKZR9BfypL7+05ScA=="
    private const val ENCODED_PREFIX = "imageencoder_encoded_"
    private const val LEFTOVER_MAX_AGE_MS = 24L * 60 * 60 * 1000
    private val SRGB: ColorSpace by lazy { ColorSpace.get(ColorSpace.Named.SRGB) }
    private val GPS_TAGS =
      listOf(
        ExifInterface.TAG_GPS_VERSION_ID,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_SATELLITES,
        ExifInterface.TAG_GPS_STATUS,
        ExifInterface.TAG_GPS_MEASURE_MODE,
        ExifInterface.TAG_GPS_DOP,
        ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_SPEED,
        ExifInterface.TAG_GPS_TRACK_REF,
        ExifInterface.TAG_GPS_TRACK,
        ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_MAP_DATUM,
        ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
        ExifInterface.TAG_GPS_DEST_LATITUDE,
        ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
        ExifInterface.TAG_GPS_DEST_LONGITUDE,
        ExifInterface.TAG_GPS_DEST_BEARING_REF,
        ExifInterface.TAG_GPS_DEST_BEARING,
        ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
        ExifInterface.TAG_GPS_DEST_DISTANCE,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_DIFFERENTIAL,
        ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
      )
    private val EXIF_CORE_TAGS =
      listOf(
        ExifInterface.TAG_EXIF_VERSION,
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.TAG_IMAGE_WIDTH,
        ExifInterface.TAG_IMAGE_LENGTH,
        ExifInterface.TAG_PIXEL_X_DIMENSION,
        ExifInterface.TAG_PIXEL_Y_DIMENSION,
        ExifInterface.TAG_X_RESOLUTION,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_SOFTWARE,
      )
    private val SIDE_SWAPPING_ORIENTATIONS =
      setOf(
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_TRANSVERSE,
        ExifInterface.ORIENTATION_ROTATE_270,
      )
  }
}
