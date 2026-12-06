package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppLanguage
import com.example.model.CardLayout
import com.example.model.ExportConfig
import com.example.model.ThemeMode
import com.example.model.ThemePreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.geminiCardDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "geminicard_preferences"
)

class PreferencesRepository(private val context: Context) {

  private object Keys {
    val LAYOUT = stringPreferencesKey("layout")
    val THEME_PRESET = stringPreferencesKey("theme_preset")
    val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
    val CUSTOM_SEED_HEX = stringPreferencesKey("custom_seed_hex")
    val HIDE_USER_TURNS = booleanPreferencesKey("hide_user_turns")
    val SHOW_OMISSION_DIVIDER = booleanPreferencesKey("show_omission_divider")
    val SHOW_WATERMARK = booleanPreferencesKey("show_watermark")
    val WATERMARK_TEXT = stringPreferencesKey("watermark_text")
    val EXPORT_WIDTH_PX = intPreferencesKey("export_width_px")
    val AUTO_PAGINATE_THRESHOLD_PX = intPreferencesKey("auto_paginate_threshold_px")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val APP_LANGUAGE = stringPreferencesKey("app_language")
    val ENABLE_HAPTICS = booleanPreferencesKey("enable_haptics")
    val CUSTOM_CANVAS_HEX = stringPreferencesKey("custom_canvas_hex")
    val CUSTOM_CARD_HEX = stringPreferencesKey("custom_card_hex")
    val CUSTOM_ACCENT_HEX = stringPreferencesKey("custom_accent_hex")
  }

  val configFlow: Flow<ExportConfig> = context.geminiCardDataStore.data
    .catch { error ->
      if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
      else throw error
    }
    .map { prefs ->
      ExportConfig(
        layout = prefs[Keys.LAYOUT]?.let { runCatching { CardLayout.valueOf(it) }.getOrNull() }
          ?: CardLayout.CHAT,
        theme = prefs[Keys.THEME_PRESET]?.let { runCatching { ThemePreset.valueOf(it) }.getOrNull() }
          ?: ThemePreset.M3_LIGHT,
        useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: true,
        customSeedHex = prefs[Keys.CUSTOM_SEED_HEX]?.takeIf { it.isNotBlank() },
        hideUserTurns = prefs[Keys.HIDE_USER_TURNS] ?: false,
        showOmissionDivider = prefs[Keys.SHOW_OMISSION_DIVIDER] ?: true,
        showWatermark = prefs[Keys.SHOW_WATERMARK] ?: false,
        watermarkText = prefs[Keys.WATERMARK_TEXT] ?: "Gemini",
        exportWidthPx = prefs[Keys.EXPORT_WIDTH_PX] ?: 1080,
        autoPaginateThresholdPx = prefs[Keys.AUTO_PAGINATE_THRESHOLD_PX] ?: 10000,
        themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
          ?: ThemeMode.SYSTEM,
        language = prefs[Keys.APP_LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() }
          ?: AppLanguage.SYSTEM,
        enableHaptics = prefs[Keys.ENABLE_HAPTICS] ?: true,
        customCanvasHex = prefs[Keys.CUSTOM_CANVAS_HEX]?.takeIf { it.isNotBlank() }
          ?: ExportConfig.DEFAULT_CUSTOM_CANVAS_HEX,
        customCardHex = prefs[Keys.CUSTOM_CARD_HEX]?.takeIf { it.isNotBlank() }
          ?: ExportConfig.DEFAULT_CUSTOM_CARD_HEX,
        customAccentHex = prefs[Keys.CUSTOM_ACCENT_HEX]?.takeIf { it.isNotBlank() }
          ?: ExportConfig.DEFAULT_CUSTOM_ACCENT_HEX,
      )
    }

  suspend fun saveConfig(config: ExportConfig) {
    context.geminiCardDataStore.edit { prefs ->
      prefs[Keys.LAYOUT] = config.layout.name
      prefs[Keys.THEME_PRESET] = config.theme.name
      prefs[Keys.USE_DYNAMIC_COLOR] = config.useDynamicColor
      if (config.customSeedHex.isNullOrBlank()) {
        prefs.remove(Keys.CUSTOM_SEED_HEX)
      } else {
        prefs[Keys.CUSTOM_SEED_HEX] = config.customSeedHex
      }
      prefs[Keys.HIDE_USER_TURNS] = config.hideUserTurns
      prefs[Keys.SHOW_OMISSION_DIVIDER] = config.showOmissionDivider
      prefs[Keys.SHOW_WATERMARK] = config.showWatermark
      prefs[Keys.WATERMARK_TEXT] = config.watermarkText
      prefs[Keys.EXPORT_WIDTH_PX] = config.exportWidthPx
      prefs[Keys.AUTO_PAGINATE_THRESHOLD_PX] = config.autoPaginateThresholdPx
      prefs[Keys.THEME_MODE] = config.themeMode.name
      prefs[Keys.APP_LANGUAGE] = config.language.name
      prefs[Keys.ENABLE_HAPTICS] = config.enableHaptics
      prefs[Keys.CUSTOM_CANVAS_HEX] = config.customCanvasHex
      prefs[Keys.CUSTOM_CARD_HEX] = config.customCardHex
      prefs[Keys.CUSTOM_ACCENT_HEX] = config.customAccentHex
    }
  }
}
