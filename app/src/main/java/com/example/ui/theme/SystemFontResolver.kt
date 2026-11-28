package com.example.ui.theme

import android.os.Build
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import java.io.File

/**
 * Safely resolves Android 16+ (API 36+) system Google Sans Flex variable font with ROND=100,
 * silently falling back to DeviceFontFamilyName and FontFamily.SansSerif on older or non-Pixel devices.
 */
object SystemFontResolver {

  private val SYSTEM_FONT_DIRS = listOf("/product/fonts", "/system/fonts")

  private val cachedSystemFontFile: File? by lazy {
    if (Build.VERSION.SDK_INT < 36) return@lazy null
    runCatching {
      for (dirPath in SYSTEM_FONT_DIRS) {
        val dir = File(dirPath)
        if (!dir.exists() || !dir.isDirectory) continue
        val matches = dir.listFiles { file ->
          file.isFile &&
            file.canRead() &&
            file.name.contains("GoogleSansFlex", ignoreCase = true) &&
            (file.name.endsWith(".ttf", ignoreCase = true) ||
              file.name.endsWith(".otf", ignoreCase = true))
        }
        val preferred = matches
          ?.sortedWith(
            compareBy<File>(
              { !it.name.contains("Regular", ignoreCase = true) && !it.name.equals("GoogleSansFlex.ttf", ignoreCase = true) },
              { it.name.length },
            )
          )
          ?.firstOrNull()
        if (preferred != null) return@runCatching preferred
      }
      null
    }.getOrNull()
  }

  fun findSystemGoogleSansFlexFile(): File? = cachedSystemFontFile

  fun hasSystemGoogleSansFlexFile(): Boolean = cachedSystemFontFile != null

  @OptIn(ExperimentalTextApi::class)
  fun resolveRoundedSansFontFamily(): FontFamily {
    if (Build.VERSION.SDK_INT < 36) {
      return FontFamily.SansSerif
    }

    // 1. Prefer direct system variable font file with ROND=100 variation axis
    val fontFile = findSystemGoogleSansFlexFile()
    if (fontFile != null) {
      val fileFamily = runCatching {
        val weights = listOf(
          FontWeight.Normal,
          FontWeight.Medium,
          FontWeight.SemiBold,
          FontWeight.Bold,
        )
        FontFamily(
          weights.map { w ->
            Font(
              file = fontFile,
              weight = w,
              variationSettings = FontVariation.Settings(
                FontVariation.Setting("ROND", 100f),
                FontVariation.weight(w.weight),
              ),
            )
          }
        )
      }.getOrNull()
      if (fileFamily != null) return fileFamily
    }

    // 2. Fallback to Android device font family lookup on API 36+
    return runCatching {
      val flexName = DeviceFontFamilyName("google-sans-flex")
      val textName = DeviceFontFamilyName("google-sans-text")
      FontFamily(
        Font(flexName, FontWeight.Normal),
        Font(flexName, FontWeight.Medium),
        Font(flexName, FontWeight.SemiBold),
        Font(flexName, FontWeight.Bold),
        Font(textName, FontWeight.Normal),
        Font(textName, FontWeight.Medium),
        Font(textName, FontWeight.SemiBold),
        Font(textName, FontWeight.Bold),
      )
    }.getOrElse {
      FontFamily.SansSerif
    }
  }
}
