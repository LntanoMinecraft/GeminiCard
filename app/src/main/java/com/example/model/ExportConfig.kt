package com.example.model

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode {
  SYSTEM,
  LIGHT,
  DARK,
}

@Serializable
enum class AppLanguage(val tag: String) {
  SYSTEM(""),
  ZH_CN("zh-CN"),
  EN("en"),
}

@Serializable
data class ExportConfig(
  val layout: CardLayout = CardLayout.CHAT,
  val theme: ThemePreset = ThemePreset.M3_LIGHT,
  val useDynamicColor: Boolean = true,
  val customSeedHex: String? = null,
  val hideUserTurns: Boolean = false,
  val showOmissionDivider: Boolean = true,
  val showWatermark: Boolean = false,
  val watermarkText: String = "Gemini",
  val exportWidthPx: Int = 1080,
  val autoPaginateThresholdPx: Int = 10000,
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val language: AppLanguage = AppLanguage.SYSTEM,
  val enableHaptics: Boolean = true,
)

@Serializable
data class BlockBound(
  val id: String,
  val topPx: Int,
  val bottomPx: Int,
)

@Serializable
data class RenderMetrics(
  val requestId: Long = 0L,
  val contentWidthPx: Int = 0,
  val contentHeightPx: Int = 0,
  val blocks: List<BlockBound> = emptyList(),
)
