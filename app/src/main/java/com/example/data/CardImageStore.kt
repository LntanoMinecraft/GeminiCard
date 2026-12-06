package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Manages cached local card images inside `cacheDir/card_images/` so both live WebView previews
 * and offline PNG export render user-inserted and extracted Gemini images reliably without
 * CORS restrictions or external storage permissions.
 */
object CardImageStore {

  const val CARD_IMAGES_DIR_NAME = "card_images"
  const val LOCAL_WEB_PREFIX = "https://local.geminicard/card_images/"
  private const val MAX_IMAGE_WIDTH_PX = 2048
  private const val MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024
  private const val MAX_REDIRECT_HOPS = 5
  private const val GEMINI_REFERER = "https://gemini.google.com/"
  private const val CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

  @Volatile
  var activeWebViewUserAgent: String? = null

  fun resolveWebViewUserAgent(context: Context): String {
    activeWebViewUserAgent?.takeIf { it.isNotBlank() }?.let { return it }
    val systemUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull().orEmpty()
    return if (systemUa.isNotBlank()) {
      systemUa.replace("; wv", "").also { activeWebViewUserAgent = it }
    } else {
      CHROME_MOBILE_UA
    }
  }

  sealed interface ImageSaveOutcome {
    data class Saved(val localFilePath: String) : ImageSaveOutcome
    data object TooSmallIcon : ImageSaveOutcome
    data object Failed : ImageSaveOutcome
  }

  fun imagesDir(context: Context): File =
    File(context.cacheDir, CARD_IMAGES_DIR_NAME).apply {
      if (!exists()) mkdirs()
    }

  /**
   * Resolves a stored [imageUri] into a URL loadable by the offline WebView at `https://local.geminicard/`.
   */
  fun toWebViewSrc(context: Context, imageUri: String?): String? {
    val raw = imageUri?.trim().orEmpty()
    if (raw.isEmpty()) return null
    if (raw.startsWith("data:image/", ignoreCase = true) ||
      raw.startsWith("https://", ignoreCase = true) ||
      raw.startsWith("http://", ignoreCase = true)
    ) {
      return raw
    }
    val file = when {
      raw.startsWith("file://") -> runCatching { File(Uri.parse(raw).path.orEmpty()) }.getOrNull()
      else -> File(raw)
    } ?: return null

    val dir = imagesDir(context).canonicalFile
    val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
    if (canonical.exists() && canonical.parentFile == dir) {
      return LOCAL_WEB_PREFIX + canonical.name
    }
    return null
  }

  /**
   * Imports an image picked via the zero-permission Android Photo Picker (`PickVisualMedia`),
   * proportionally downscaling if width exceeds 2048px, and stores it under `cacheDir/card_images/`.
   */
  suspend fun importFromContentUri(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
      }
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

      var sampleSize = 1
      while (bounds.outWidth / (sampleSize * 2) >= MAX_IMAGE_WIDTH_PX) {
        sampleSize *= 2
      }
      val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }
      val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, decodeOpts)
      } ?: return@withContext null

      try {
        saveBitmapToCache(context, decoded)
      } finally {
        decoded.recycle()
      }
    }.getOrNull()
  }

  /**
   * Decodes a Base64 `data:image/...` URI and stores it as a local file in `cacheDir/card_images/`.
   */
  suspend fun saveDataUriToCache(
    context: Context,
    dataUri: String,
    minDimensionPx: Int = 64,
  ): ImageSaveOutcome = withContext(Dispatchers.IO) {
    runCatching {
      val commaIdx = dataUri.indexOf(',')
      if (commaIdx <= 0) return@withContext ImageSaveOutcome.Failed
      val header = dataUri.substring(0, commaIdx).lowercase()
      if (!header.contains(";base64") || header.contains("svg")) {
        return@withContext ImageSaveOutcome.Failed
      }
      val rawBytes = Base64.decode(dataUri.substring(commaIdx + 1), Base64.DEFAULT)
      decodeAndSaveBytes(context, rawBytes, minDimensionPx = minDimensionPx)
    }.getOrDefault(ImageSaveOutcome.Failed)
  }

  /**
   * Downloads a remote image URL (such as cross-origin or auth-gated `googleusercontent.com` Gemini
   * creations) on Dispatchers.IO using the active WebView User-Agent, `Referer: https://gemini.google.com/`,
   * and merged WebView session cookies across redirects, validates as a Bitmap, and caches it into
   * `cacheDir/card_images/`.
   */
  suspend fun downloadRemoteImageToCache(
    context: Context,
    imgUrl: String,
    refererUrl: String = GEMINI_REFERER,
    minDimensionPx: Int = 64,
  ): ImageSaveOutcome = withContext(Dispatchers.IO) {
    val userAgent = resolveWebViewUserAgent(context)
    val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull()
    val effectiveReferer = GEMINI_REFERER
    var currentUrl = imgUrl.trim()

    for (hop in 0..MAX_REDIRECT_HOPS) {
      var conn: HttpURLConnection? = null
      try {
        val currentCookies = runCatching { cookieManager?.getCookie(currentUrl) }.getOrNull().orEmpty()
        val origCookies = if (currentUrl != imgUrl) {
          runCatching { cookieManager?.getCookie(imgUrl) }.getOrNull().orEmpty()
        } else {
          ""
        }
        val geminiCookies = runCatching { cookieManager?.getCookie("https://gemini.google.com") }.getOrNull().orEmpty()
        val combinedCookies = mergeCookies(currentCookies, origCookies, geminiCookies)

        val parsedUrl = URL(currentUrl)
        conn = (parsedUrl.openConnection() as HttpURLConnection).apply {
          instanceFollowRedirects = true
          connectTimeout = 8_000
          readTimeout = 12_000
          setRequestProperty("User-Agent", userAgent)
          setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
          setRequestProperty("Referer", effectiveReferer)
          if (combinedCookies.isNotBlank()) {
            setRequestProperty("Cookie", combinedCookies)
          }
        }

        val status = conn.responseCode
        if (status in listOf(
            HttpURLConnection.HTTP_MOVED_PERM,
            HttpURLConnection.HTTP_MOVED_TEMP,
            HttpURLConnection.HTTP_SEE_OTHER,
            307,
            308,
          )
        ) {
          val location = conn.getHeaderField("Location")?.trim().orEmpty()
          if (location.isBlank()) return@withContext ImageSaveOutcome.Failed
          currentUrl = URL(parsedUrl, location).toString()
          continue
        }

        if (status !in 200..299) {
          return@withContext ImageSaveOutcome.Failed
        }

        val contentType = conn.contentType.orEmpty().lowercase()
        if (contentType.contains("svg") || contentType.contains("text/html")) {
          return@withContext ImageSaveOutcome.Failed
        }

        val bytes = conn.inputStream.use { input ->
          val out = ByteArrayOutputStream()
          val buf = ByteArray(16 * 1024)
          var total = 0
          while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > MAX_DOWNLOAD_BYTES) return@withContext ImageSaveOutcome.Failed
            out.write(buf, 0, read)
          }
          out.toByteArray()
        }

        return@withContext decodeAndSaveBytes(context, bytes, minDimensionPx = minDimensionPx)
      } catch (_: Throwable) {
        return@withContext ImageSaveOutcome.Failed
      } finally {
        conn?.disconnect()
      }
    }
    ImageSaveOutcome.Failed
  }

  private fun mergeCookies(vararg cookieStrings: String): String {
    val ordered = LinkedHashMap<String, String>()
    for (raw in cookieStrings) {
      if (raw.isBlank()) continue
      raw.split(';').forEach { part ->
        val trimmed = part.trim()
        if (trimmed.isEmpty()) return@forEach
        val eqIdx = trimmed.indexOf('=')
        if (eqIdx > 0) {
          val key = trimmed.substring(0, eqIdx).trim()
          if (key.isNotEmpty() && key !in ordered) {
            ordered[key] = trimmed
          }
        } else if (trimmed !in ordered) {
          ordered[trimmed] = trimmed
        }
      }
    }
    return ordered.values.joinToString("; ")
  }

  private fun decodeAndSaveBytes(
    context: Context,
    bytes: ByteArray,
    minDimensionPx: Int,
  ): ImageSaveOutcome {
    if (bytes.isEmpty()) return ImageSaveOutcome.Failed
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
      ?: return ImageSaveOutcome.Failed
    return try {
      if (decoded.width < minDimensionPx || decoded.height < minDimensionPx) {
        ImageSaveOutcome.TooSmallIcon
      } else {
        val savedPath = saveBitmapToCache(context, decoded)
        if (savedPath != null) ImageSaveOutcome.Saved(savedPath) else ImageSaveOutcome.Failed
      }
    } finally {
      decoded.recycle()
    }
  }

  private fun saveBitmapToCache(context: Context, source: Bitmap): String? {
    val srcW = source.width
    val srcH = source.height
    if (srcW <= 0 || srcH <= 0) return null

    val scale = if (srcW > MAX_IMAGE_WIDTH_PX) {
      MAX_IMAGE_WIDTH_PX.toFloat() / srcW.toFloat()
    } else {
      1f
    }
    val dstW = max(1, (srcW * scale).roundToInt())
    val dstH = max(1, (srcH * scale).roundToInt())

    val flattened = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
    return try {
      val canvas = Canvas(flattened)
      canvas.drawColor(Color.WHITE)
      if (dstW != srcW || dstH != srcH) {
        val scaled = Bitmap.createScaledBitmap(source, dstW, dstH, true)
        canvas.drawBitmap(scaled, 0f, 0f, null)
        scaled.recycle()
      } else {
        canvas.drawBitmap(source, 0f, 0f, null)
      }

      val outFile = File(
        imagesDir(context),
        "img_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.jpg",
      )
      FileOutputStream(outFile).use { fos ->
        flattened.compress(Bitmap.CompressFormat.JPEG, 92, fos)
      }
      outFile.absolutePath
    } catch (_: Throwable) {
      null
    } finally {
      flattened.recycle()
    }
  }
}
