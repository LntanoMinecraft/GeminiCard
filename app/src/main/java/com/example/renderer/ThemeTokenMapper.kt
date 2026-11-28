package com.example.renderer

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object ThemeTokenMapper {

  private val json = Json { encodeDefaults = true }

  fun toCssVariablesJson(scheme: ColorScheme): String {
    val map = mapOf(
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
    return json.encodeToString(map)
  }

  private fun Color.toHexRgb(): String {
    val rgb = toArgb() and 0xFFFFFF
    return String.format("#%06X", rgb)
  }
}
