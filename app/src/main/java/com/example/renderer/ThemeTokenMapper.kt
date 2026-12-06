package com.example.renderer

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.model.ExportConfig
import com.example.model.ThemePreset
import com.example.ui.theme.paletteForSeed
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.pow
import kotlin.math.roundToInt

data class ResolvedCardTheme(
  val cssVariablesJson: String,
  val canvasBgArgb: Int,
  val footerTextArgb: Int,
  val isDarkCanvas: Boolean,
)

object ThemeTokenMapper {

  private val json = Json { encodeDefaults = true }
  private val HEX_COLOR_REGEX = Regex("""^#?([0-9a-fA-F]{6})$""")

  /**
   * Resolves the card canvas's light/dark polarity completely independently of the App UI theme
   * unless [ThemePreset.DYNAMIC_AUTO] is selected.
   */
  fun resolveIsDarkCanvas(config: ExportConfig, appIsDark: Boolean): Boolean = when (config.theme) {
    ThemePreset.DYNAMIC_AUTO -> appIsDark
    ThemePreset.CUSTOM -> {
      val cardRgb = parseHexRgb(config.customCardHex, fallback = 0xFFFFFF)
      relativeLuminance(cardRgb) < 0.42
    }
    else -> config.theme.isDarkCanvas ?: false
  }

  /**
   * Resolves a Material 3 [ColorScheme] strictly matching [isDark] (the card canvas polarity),
   * never leaking the App UI's dark ColorScheme into a light card canvas.
   */
  fun resolveM3ColorScheme(
    context: Context,
    useDynamicColor: Boolean,
    customSeedHex: String?,
    isDark: Boolean,
  ): ColorScheme {
    return if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
      val palette = paletteForSeed(customSeedHex)
      if (isDark) palette.darkScheme else palette.lightScheme
    }
  }

  /**
   * Builds the full CSS variable token payload + native canvas/footer ARGB colors for preview & export.
   */
  fun resolveCardTheme(
    context: Context,
    config: ExportConfig,
    appIsDark: Boolean,
  ): ResolvedCardTheme {
    val isDarkCanvas = resolveIsDarkCanvas(config, appIsDark)

    if (config.theme == ThemePreset.CUSTOM) {
      return buildCustomCardTheme(
        canvasHex = config.customCanvasHex,
        cardHex = config.customCardHex,
        accentHex = config.customAccentHex,
      )
    }

    val canvasScheme = resolveM3ColorScheme(
      context = context,
      useDynamicColor = config.useDynamicColor,
      customSeedHex = config.customSeedHex,
      isDark = isDarkCanvas,
    )

    val baseVars = baseM3CssMap(canvasScheme).toMutableMap()

    when (config.theme) {
      ThemePreset.DYNAMIC_AUTO -> {
        baseVars["--card-canvas-bg"] = canvasScheme.surfaceContainer.toHexRgb()
        baseVars["--card-sheet-bg"] = canvasScheme.surfaceContainerLowest.toHexRgb()
        baseVars["--card-user-bg"] = canvasScheme.primaryContainer.toHexRgb()
        baseVars["--card-user-text"] = canvasScheme.onPrimaryContainer.toHexRgb()
        baseVars["--card-user-muted"] = canvasScheme.onPrimaryContainer.toHexRgb()
        baseVars["--card-text"] = canvasScheme.onSurface.toHexRgb()
        baseVars["--card-muted"] = canvasScheme.onSurfaceVariant.toHexRgb()
        baseVars["--card-accent"] = canvasScheme.primary.toHexRgb()
        baseVars["--code-bg"] = canvasScheme.surfaceContainerLow.toHexRgb()
        baseVars["--code-header-text"] = canvasScheme.onSurfaceVariant.toHexRgb()
        applyHighlightAndLines(baseVars, isDark = isDarkCanvas)

        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = canvasScheme.surfaceContainer.toArgb(),
          footerTextArgb = canvasScheme.onSurfaceVariant.toArgb(),
          isDarkCanvas = isDarkCanvas,
        )
      }

      ThemePreset.M3_LIGHT -> {
        // Always light polarity even when the App is in Dark Mode
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = canvasScheme.surfaceContainerLow.toArgb(),
          footerTextArgb = canvasScheme.onSurfaceVariant.toArgb(),
          isDarkCanvas = false,
        )
      }

      ThemePreset.M3_DARK -> {
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = 0xFF131518.toInt(),
          footerTextArgb = 0xFF9BA3B0.toInt(),
          isDarkCanvas = true,
        )
      }

      ThemePreset.PAPER -> {
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = 0xFFF3F2EE.toInt(),
          footerTextArgb = 0xFF666664.toInt(),
          isDarkCanvas = false,
        )
      }

      ThemePreset.MONO_DARK -> {
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = 0xFF0F1012.toInt(),
          footerTextArgb = 0xFF9498A1.toInt(),
          isDarkCanvas = true,
        )
      }

      ThemePreset.MIST_EDITORIAL -> {
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = 0xFFE9EEF2.toInt(),
          footerTextArgb = 0xFF53646D.toInt(),
          isDarkCanvas = false,
        )
      }

      ThemePreset.WARM_PARCHMENT -> {
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = 0xFFEFE9DF.toInt(),
          footerTextArgb = 0xFF6E5E52.toInt(),
          isDarkCanvas = false,
        )
      }

      ThemePreset.FOREST_INK -> {
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = 0xFF101714.toInt(),
          footerTextArgb = 0xFF94ABA0.toInt(),
          isDarkCanvas = true,
        )
      }

      ThemePreset.MIDNIGHT_SLATE -> {
        return ResolvedCardTheme(
          cssVariablesJson = json.encodeToString(baseVars),
          canvasBgArgb = 0xFF0F1420.toInt(),
          footerTextArgb = 0xFF93A1B8.toInt(),
          isDarkCanvas = true,
        )
      }

      ThemePreset.CUSTOM -> {
        // Handled above
        return buildCustomCardTheme(
          canvasHex = config.customCanvasHex,
          cardHex = config.customCardHex,
          accentHex = config.customAccentHex,
        )
      }
    }
  }

  /**
   * Pure-Kotlin builder for the [ThemePreset.CUSTOM] theme.
   * Uses W3C relative luminance of [cardHex] to guarantee crisp readable contrast on any user color.
   */
  fun buildCustomCardTheme(
    canvasHex: String,
    cardHex: String,
    accentHex: String,
  ): ResolvedCardTheme {
    val canvasRgb = parseHexRgb(canvasHex, fallback = 0xEEF1F6)
    val cardRgb = parseHexRgb(cardHex, fallback = 0xFFFFFF)
    val rawAccentRgb = parseHexRgb(accentHex, fallback = 0x1A73E8)

    val isDarkCard = relativeLuminance(cardRgb) < 0.42
    val textRgb = if (isDarkCard) 0xEDEFF4 else 0x1A1C20
    val mutedRgb = if (isDarkCard) {
      blendRgb(cardRgb, 0xD6DCE6, ratio = 0.68f)
    } else {
      blendRgb(cardRgb, 0x2E333D, ratio = 0.62f)
    }

    // Secondary surface (code / math / table): subtle tonal shift away from card surface with zero borders
    val secondaryBgRgb = if (isDarkCard) {
      blendRgb(cardRgb, 0xFFFFFF, ratio = 0.08f)
    } else {
      blendRgb(cardRgb, blendRgb(canvasRgb, 0x1F2430, 0.14f), ratio = 0.45f)
    }

    // Prompt bubble: gentle accent tint blended into card surface, with luminance-verified text ink
    val userBubbleBgRgb = if (isDarkCard) {
      blendRgb(cardRgb, rawAccentRgb, ratio = 0.20f)
    } else {
      blendRgb(cardRgb, rawAccentRgb, ratio = 0.12f)
    }
    val userBubbleIsDark = relativeLuminance(userBubbleBgRgb) < 0.42
    val userTextRgb = if (userBubbleIsDark) 0xF1F3F8 else 0x161920
    val userMutedRgb = if (userBubbleIsDark) {
      blendRgb(userBubbleBgRgb, 0xDCE3F0, ratio = 0.72f)
    } else {
      blendRgb(userBubbleBgRgb, 0x2B303A, ratio = 0.65f)
    }

    // Ensure accent itself remains legible against the card background (links, quote mark, role dot)
    val safeAccentRgb = ensureAccentContrast(rawAccentRgb, cardRgb, isDarkCard)

    val canvasIsDark = relativeLuminance(canvasRgb) < 0.42
    val footerRgb = if (canvasIsDark) {
      blendRgb(canvasRgb, 0xE2E7F0, ratio = 0.65f)
    } else {
      blendRgb(canvasRgb, 0x242830, ratio = 0.62f)
    }

    val vars = mutableMapOf(
      "--md-sys-color-surface" to formatHexRgb(canvasRgb),
      "--md-sys-color-surface-container-lowest" to formatHexRgb(cardRgb),
      "--md-sys-color-surface-container-low" to formatHexRgb(secondaryBgRgb),
      "--md-sys-color-surface-container" to formatHexRgb(userBubbleBgRgb),
      "--md-sys-color-surface-container-high" to formatHexRgb(secondaryBgRgb),
      "--md-sys-color-on-surface" to formatHexRgb(textRgb),
      "--md-sys-color-on-surface-variant" to formatHexRgb(mutedRgb),
      "--md-sys-color-primary" to formatHexRgb(safeAccentRgb),
      "--md-sys-color-on-primary" to if (relativeLuminance(safeAccentRgb) < 0.45) "#FFFFFF" else "#121417",
      "--md-sys-color-primary-container" to formatHexRgb(userBubbleBgRgb),
      "--md-sys-color-on-primary-container" to formatHexRgb(userTextRgb),
      "--md-sys-color-secondary-container" to formatHexRgb(secondaryBgRgb),
      "--md-sys-color-on-secondary-container" to formatHexRgb(textRgb),
      "--md-sys-color-outline-variant" to formatHexRgb(mutedRgb),
      "--card-canvas-bg" to formatHexRgb(canvasRgb),
      "--card-sheet-bg" to formatHexRgb(cardRgb),
      "--card-user-bg" to formatHexRgb(userBubbleBgRgb),
      "--card-user-text" to formatHexRgb(userTextRgb),
      "--card-user-muted" to formatHexRgb(userMutedRgb),
      "--card-text" to formatHexRgb(textRgb),
      "--card-muted" to formatHexRgb(mutedRgb),
      "--card-accent" to formatHexRgb(safeAccentRgb),
      "--code-bg" to formatHexRgb(secondaryBgRgb),
      "--code-header-text" to formatHexRgb(mutedRgb),
    )
    applyHighlightAndLines(vars, isDark = isDarkCard)

    return ResolvedCardTheme(
      cssVariablesJson = json.encodeToString(vars),
      canvasBgArgb = (0xFF shl 24) or canvasRgb,
      footerTextArgb = (0xFF shl 24) or footerRgb,
      isDarkCanvas = isDarkCard,
    )
  }

  fun toCssVariablesJson(scheme: ColorScheme): String =
    json.encodeToString(baseM3CssMap(scheme))

  fun normalizeHexOrNull(input: String?): String? {
    val match = HEX_COLOR_REGEX.matchEntire(input?.trim().orEmpty()) ?: return null
    return "#${match.groupValues[1].uppercase()}"
  }

  fun parseHexRgb(hex: String?, fallback: Int): Int {
    val normalized = normalizeHexOrNull(hex) ?: return fallback and 0xFFFFFF
    return normalized.substring(1).toInt(16) and 0xFFFFFF
  }

  fun parseColorOrDefault(hex: String?, fallbackArgb: Int): Color {
    val rgb = parseHexRgb(hex, fallbackArgb and 0xFFFFFF)
    return Color((0xFF shl 24) or rgb)
  }

  fun relativeLuminance(rgb: Int): Double {
    fun linearize(channel: Int): Double {
      val s = (channel and 0xFF) / 255.0
      return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }
    val r = linearize((rgb shr 16) and 0xFF)
    val g = linearize((rgb shr 8) and 0xFF)
    val b = linearize(rgb and 0xFF)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
  }

  fun contrastRatio(rgb1: Int, rgb2: Int): Double {
    val l1 = relativeLuminance(rgb1)
    val l2 = relativeLuminance(rgb2)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
  }

  private fun ensureAccentContrast(accentRgb: Int, cardRgb: Int, isDarkCard: Boolean): Int {
    if (contrastRatio(accentRgb, cardRgb) >= 3.2) return accentRgb
    val target = if (isDarkCard) 0xF0F4FF else 0x162238
    var cur = accentRgb
    for (step in 1..6) {
      cur = blendRgb(accentRgb, target, ratio = step * 0.14f)
      if (contrastRatio(cur, cardRgb) >= 3.5) return cur
    }
    return cur
  }

  private fun blendRgb(fromRgb: Int, toRgb: Int, ratio: Float): Int {
    val t = ratio.coerceIn(0f, 1f)
    val r1 = (fromRgb shr 16) and 0xFF
    val g1 = (fromRgb shr 8) and 0xFF
    val b1 = fromRgb and 0xFF
    val r2 = (toRgb shr 16) and 0xFF
    val g2 = (toRgb shr 8) and 0xFF
    val b2 = toRgb and 0xFF
    val r = (r1 + (r2 - r1) * t).roundToInt().coerceIn(0, 255)
    val g = (g1 + (g2 - g1) * t).roundToInt().coerceIn(0, 255)
    val b = (b1 + (b2 - b1) * t).roundToInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
  }

  private fun baseM3CssMap(scheme: ColorScheme): Map<String, String> = mapOf(
    "--md-sys-color-surface" to scheme.surface.toHexRgb(),
    "--md-sys-color-surface-container-lowest" to scheme.surfaceContainerLowest.toHexRgb(),
    "--md-sys-color-surface-container-low" to scheme.surfaceContainerLow.toHexRgb(),
    "--md-sys-color-surface-container" to scheme.surfaceContainer.toHexRgb(),
    "--md-sys-color-surface-container-high" to scheme.surfaceContainerHigh.toHexRgb(),
    "--md-sys-color-on-surface" to scheme.onSurface.toHexRgb(),
    "--md-sys-color-on-surface-variant" to scheme.onSurfaceVariant.toHexRgb(),
    "--md-sys-color-primary" to scheme.primary.toHexRgb(),
    "--md-sys-color-on-primary" to scheme.onPrimary.toHexRgb(),
    "--md-sys-color-primary-container" to scheme.primaryContainer.toHexRgb(),
    "--md-sys-color-on-primary-container" to scheme.onPrimaryContainer.toHexRgb(),
    "--md-sys-color-secondary-container" to scheme.secondaryContainer.toHexRgb(),
    "--md-sys-color-on-secondary-container" to scheme.onSecondaryContainer.toHexRgb(),
    "--md-sys-color-outline-variant" to scheme.outlineVariant.toHexRgb(),
  )

  private fun applyHighlightAndLines(vars: MutableMap<String, String>, isDark: Boolean) {
    if (isDark) {
      vars["--table-row-line"] = "rgba(186, 198, 218, 0.11)"
      vars["--inline-code-bg"] = "rgba(176, 190, 214, 0.16)"
      vars["--hljs-keyword"] = "#8AB4F8"
      vars["--hljs-string"] = "#81C995"
      vars["--hljs-number"] = "#F2B880"
      vars["--hljs-comment"] = "#8891A0"
      vars["--hljs-title"] = "#C5A6F9"
      vars["--hljs-type"] = "#78D2DB"
      vars["--hljs-attr"] = "#E8C187"
      vars["--hljs-literal"] = "#F28B82"
    } else {
      vars["--table-row-line"] = "rgba(72, 82, 98, 0.11)"
      vars["--inline-code-bg"] = "rgba(84, 96, 114, 0.12)"
      vars["--hljs-keyword"] = "#3B5CCC"
      vars["--hljs-string"] = "#2D7A4D"
      vars["--hljs-number"] = "#A65B17"
      vars["--hljs-comment"] = "#767E8A"
      vars["--hljs-title"] = "#6A49B8"
      vars["--hljs-type"] = "#0F6E82"
      vars["--hljs-attr"] = "#8D5524"
      vars["--hljs-literal"] = "#B54343"
    }
  }

  private fun formatHexRgb(rgb: Int): String = String.format("#%06X", rgb and 0xFFFFFF)

  private fun Color.toHexRgb(): String = formatHexRgb(toArgb())
}
