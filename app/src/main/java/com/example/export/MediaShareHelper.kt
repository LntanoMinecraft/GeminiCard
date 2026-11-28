package com.example.export

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

object MediaShareHelper {

  private const val ALBUM_RELATIVE_PATH = "Pictures/GeminiCard"

  /**
   * Saves lossless PNG files into Pictures/GeminiCard via MediaStore without requiring
   * storage runtime permissions on Android 10+.
   */
  suspend fun saveToGallery(
    context: Context,
    files: List<ExportedImageFile>,
  ): List<Uri> = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val savedUris = mutableListOf<Uri>()

    for (item in files) {
      val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, item.file.name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          put(MediaStore.Images.Media.RELATIVE_PATH, ALBUM_RELATIVE_PATH)
          put(MediaStore.Images.Media.IS_PENDING, 1)
        }
      }

      val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Unable to create MediaStore entry")

      try {
        resolver.openOutputStream(uri)?.use { out ->
          item.file.inputStream().use { input ->
            input.copyTo(out)
          }
        } ?: throw IOException("Unable to open MediaStore output stream")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          val done = ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, 0)
          }
          resolver.update(uri, done, null, null)
        }
        savedUris.add(uri)
      } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
      }
    }

    savedUris
  }

  /**
   * Shares one or multiple exported PNG files via FileProvider using ACTION_SEND
   * (single image) or ACTION_SEND_MULTIPLE (paginated images).
   */
  fun launchShareSheet(
    context: Context,
    files: List<ExportedImageFile>,
    chooserTitle: String,
  ) {
    if (files.isEmpty()) return
    val authority = "${context.packageName}.fileprovider"
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, authority, it.file) })

    val shareIntent = if (uris.size == 1) {
      Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uris.first())
        clipData = ClipData.newRawUri("GeminiCard", uris.first())
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    } else {
      Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "image/png"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        val clip = ClipData.newRawUri("GeminiCard", uris.first())
        for (i in 1 until uris.size) {
          clip.addItem(ClipData.Item(uris[i]))
        }
        clipData = clip
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    }

    val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
  }
}
