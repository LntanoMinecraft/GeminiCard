package com.example.ui

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.AppLanguage
import com.example.model.CardLayout
import com.example.model.ExportConfig
import com.example.model.ThemeMode
import com.example.model.ThemePreset
import com.example.renderer.ThemeTokenMapper
import com.example.ui.theme.ExpressivePalettes
import com.example.viewmodel.WorkbenchViewModel

@Composable
fun StyleScreen(
  viewModel: WorkbenchViewModel,
  hasBottomPillBar: Boolean,
  onLanguageApplied: () -> Unit,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val config = uiState.config
  val context = LocalContext.current
  val systemDark = isSystemInDarkTheme()
  val appIsDark = when (config.themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> systemDark
  }
  val dynamicPreviewScheme = remember(context, config.useDynamicColor, config.customSeedHex, appIsDark) {
    ThemeTokenMapper.resolveM3ColorScheme(
      context = context,
      useDynamicColor = config.useDynamicColor,
      customSeedHex = config.customSeedHex,
      isDark = appIsDark,
    )
  }

  val bottomPadding = if (hasBottomPillBar) 124.dp else 28.dp

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.surface),
    contentAlignment = Alignment.TopCenter,
  ) {
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 680.dp)
        .statusBarsPadding()
        .navigationBarsPadding(),
      contentPadding = PaddingValues(top = 16.dp, bottom = bottomPadding),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      item {
        Text(
          text = stringResource(R.string.style_screen_title),
          style = MaterialTheme.typography.headlineMedium,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
      }

      // ---- Section 1: Card Layout & Canvas Theme ----
      item {
        SectionHeader(title = stringResource(R.string.section_card_style))
      }

      item {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        ) {
          Column(modifier = Modifier.padding(vertical = 18.dp)) {
            Text(
              text = stringResource(R.string.section_card_theme),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(horizontal = 18.dp),
            )
            Spacer(modifier = Modifier.height(12.dp))
            LazyRow(
              contentPadding = PaddingValues(horizontal = 18.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              items(ThemePreset.entries, key = { it.name }) { preset ->
                ThemePresetSwatchCard(
                  preset = preset,
                  config = config,
                  dynamicPreviewScheme = dynamicPreviewScheme,
                  selected = config.theme == preset,
                  onClick = { viewModel.setThemePreset(preset) },
                )
              }
            }

            AnimatedVisibility(visible = config.theme == ThemePreset.CUSTOM) {
              CustomCanvasColorEditor(
                canvasHex = config.customCanvasHex,
                cardHex = config.customCardHex,
                accentHex = config.customAccentHex,
                onCanvasHexChange = viewModel::setCustomCanvasHex,
                onCardHexChange = viewModel::setCustomCardHex,
                onAccentHexChange = viewModel::setCustomAccentHex,
                onResetDefaults = viewModel::resetCustomThemeColors,
              )
            }

            Spacer(modifier = Modifier.height(18.dp))
            HorizontalDivider(
              color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f),
              modifier = Modifier.padding(horizontal = 18.dp),
            )
            Spacer(modifier = Modifier.height(14.dp))

            // Borderless Card Layout Mode Capsule Switcher
            Column(modifier = Modifier.padding(horizontal = 18.dp)) {
              Text(
                text = stringResource(R.string.setting_layout_mode),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Spacer(modifier = Modifier.height(10.dp))
              BorderlessSegmentedPill(
                options = listOf(
                  SegmentedOption(
                    value = CardLayout.CHAT,
                    label = stringResource(R.string.layout_chat),
                    testTag = "style_layout_chat",
                  ),
                  SegmentedOption(
                    value = CardLayout.QUOTE,
                    label = stringResource(R.string.layout_quote),
                    testTag = "style_layout_quote",
                  ),
                ),
                selectedValue = config.layout,
                onSelect = viewModel::setCardLayout,
              )
            }

            Spacer(modifier = Modifier.height(12.dp))

            SettingsToggleRow(
              title = stringResource(R.string.setting_hide_user_turns),
              subtitle = stringResource(R.string.setting_hide_user_turns_desc),
              checked = config.hideUserTurns,
              onCheckedChange = viewModel::setHideUserTurns,
              testTag = "switch_hide_user_turns",
            )
            SettingsToggleRow(
              title = stringResource(R.string.setting_omission_divider),
              subtitle = stringResource(R.string.setting_omission_divider_desc),
              checked = config.showOmissionDivider,
              onCheckedChange = viewModel::setShowOmissionDivider,
              testTag = "switch_omission_divider",
            )
            SettingsToggleRow(
              title = stringResource(R.string.setting_watermark),
              subtitle = stringResource(R.string.setting_watermark_desc),
              checked = config.showWatermark,
              onCheckedChange = viewModel::setShowWatermark,
              testTag = "switch_watermark",
            )

            AnimatedVisibility(visible = config.showWatermark) {
              TextField(
                value = config.watermarkText,
                onValueChange = viewModel::setWatermarkText,
                label = { Text(stringResource(R.string.setting_watermark_text)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                  focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                  unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                  focusedIndicatorColor = Color.Transparent,
                  unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 18.dp, vertical = 6.dp)
                  .testTag("input_watermark_text"),
              )
            }
          }
        }
      }

      // ---- Section 2: Export Specs (Borderless Solid Tonal Capsule Chips) ----
      item {
        SectionHeader(title = stringResource(R.string.section_export_params))
      }

      item {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        ) {
          Column(modifier = Modifier.padding(vertical = 18.dp)) {
            Text(
              text = stringResource(R.string.setting_export_width),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(horizontal = 18.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            LazyRow(
              contentPadding = PaddingValues(horizontal = 18.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              val widths = listOf(1080, 1440)
              items(widths) { width ->
                BorderlessTonalPillChip(
                  label = "$width px",
                  selected = config.exportWidthPx == width,
                  testTag = "export_width_$width",
                  onClick = { viewModel.setExportWidthPx(width) },
                )
              }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
              text = stringResource(R.string.setting_paginate_threshold),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(horizontal = 18.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            LazyRow(
              contentPadding = PaddingValues(horizontal = 18.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              val options = listOf(
                8000 to R.string.threshold_8000,
                10000 to R.string.threshold_10000,
                14000 to R.string.threshold_14000,
                0 to R.string.threshold_off,
              )
              items(options) { (px, labelRes) ->
                BorderlessTonalPillChip(
                  label = stringResource(labelRes),
                  selected = config.autoPaginateThresholdPx == px,
                  testTag = "paginate_threshold_$px",
                  onClick = { viewModel.setAutoPaginateThresholdPx(px) },
                )
              }
            }
          }
        }
      }

      // ---- Section 3: App Appearance (Borderless M3 Expressive) ----
      item {
        SectionHeader(title = stringResource(R.string.section_appearance))
      }

      item {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        ) {
          Column(modifier = Modifier.padding(vertical = 18.dp)) {
            Column(modifier = Modifier.padding(horizontal = 18.dp)) {
              Text(
                text = stringResource(R.string.setting_theme_mode),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Spacer(modifier = Modifier.height(10.dp))
              BorderlessSegmentedPill(
                options = listOf(
                  SegmentedOption(
                    value = ThemeMode.SYSTEM,
                    label = stringResource(R.string.theme_mode_system),
                    testTag = "theme_mode_system",
                  ),
                  SegmentedOption(
                    value = ThemeMode.LIGHT,
                    label = stringResource(R.string.theme_mode_light),
                    testTag = "theme_mode_light",
                  ),
                  SegmentedOption(
                    value = ThemeMode.DARK,
                    label = stringResource(R.string.theme_mode_dark),
                    testTag = "theme_mode_dark",
                  ),
                ),
                selectedValue = config.themeMode,
                onSelect = viewModel::setThemeMode,
              )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Column(modifier = Modifier.padding(horizontal = 18.dp)) {
              Text(
                text = stringResource(R.string.setting_language),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Spacer(modifier = Modifier.height(10.dp))
              BorderlessSegmentedPill(
                options = listOf(
                  SegmentedOption(
                    value = AppLanguage.SYSTEM,
                    label = stringResource(R.string.lang_system),
                    testTag = "lang_system",
                  ),
                  SegmentedOption(
                    value = AppLanguage.ZH_CN,
                    label = stringResource(R.string.lang_zh),
                    testTag = "lang_zh_cn",
                  ),
                  SegmentedOption(
                    value = AppLanguage.EN,
                    label = stringResource(R.string.lang_en),
                    testTag = "lang_en",
                  ),
                ),
                selectedValue = config.language,
                onSelect = { lang ->
                  viewModel.setAppLanguage(lang)
                  applySystemLanguage(context, lang)
                  onLanguageApplied()
                },
              )
            }

            Spacer(modifier = Modifier.height(12.dp))

            SettingsToggleRow(
              title = stringResource(R.string.setting_dynamic_color),
              subtitle = stringResource(R.string.setting_dynamic_color_desc),
              checked = config.useDynamicColor,
              onCheckedChange = viewModel::setUseDynamicColor,
              testTag = "switch_dynamic_color",
            )

            val haptics = LocalAppHaptics.current
            SettingsToggleRow(
              title = stringResource(R.string.setting_haptic_feedback),
              subtitle = stringResource(R.string.setting_haptic_feedback_desc),
              checked = config.enableHaptics,
              onCheckedChange = { enabled ->
                if (enabled) {
                  haptics.toggle(checked = true, force = true)
                } else {
                  haptics.toggle(checked = false)
                }
                viewModel.setEnableHaptics(enabled)
              },
              testTag = "switch_haptic_feedback",
              triggerDefaultHaptic = false,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
              text = stringResource(R.string.setting_seed_palette),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(horizontal = 18.dp),
            )
            Spacer(modifier = Modifier.height(12.dp))
            LazyRow(
              contentPadding = PaddingValues(horizontal = 18.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              items(ExpressivePalettes, key = { it.seedHex }) { palette ->
                val isSelected = !config.useDynamicColor &&
                  (config.customSeedHex == palette.seedHex ||
                    (config.customSeedHex == null && palette == ExpressivePalettes.first()))
                PaletteCircleSwatch(
                  color = palette.swatchColor,
                  label = stringResource(palette.nameRes),
                  selected = isSelected,
                  onClick = { viewModel.setCustomSeedHex(palette.seedHex) },
                )
              }
            }
          }
        }
      }
    }
  }
}

private data class SegmentedOption<T>(
  val value: T,
  val label: String,
  val testTag: String,
)

/**
 * Borderless M3 Expressive segmented pill switcher:
 * surfaceContainerHigh outer capsule + secondaryContainer selected pill. Zero white/light borders.
 */
@Composable
private fun <T> BorderlessSegmentedPill(
  options: List<SegmentedOption<T>>,
  selectedValue: T,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = CircleShape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(4.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      options.forEach { option ->
        val haptics = LocalAppHaptics.current
        val selected = option.value == selectedValue
        val bgColor by animateColorAsState(
          targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            Color.Transparent
          },
          label = "segPillBg",
        )
        val textColor by animateColorAsState(
          targetValue = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
          label = "segPillFg",
        )

        Box(
          modifier = Modifier
            .weight(1f)
            .clip(CircleShape)
            .background(bgColor)
            .clickable(role = Role.RadioButton, onClick = {
              if (!selected) haptics.tick()
              onSelect(option.value)
            })
            .padding(vertical = 10.dp, horizontal = 8.dp)
            .testTag(option.testTag),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = option.label,
            style = MaterialTheme.typography.labelLarge.copy(
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/**
 * Borderless solid tonal capsule chip used for export width and pagination threshold.
 */
@Composable
private fun BorderlessTonalPillChip(
  label: String,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val bgColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.secondaryContainer
    } else {
      MaterialTheme.colorScheme.surfaceContainerHigh
    },
    label = "tonalChipBg",
  )
  val textColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.onSecondaryContainer
    } else {
      MaterialTheme.colorScheme.onSurfaceVariant
    },
    label = "tonalChipFg",
  )

  val haptics = LocalAppHaptics.current
  Surface(
    shape = CircleShape,
    color = bgColor,
    modifier = Modifier
      .clip(CircleShape)
      .clickable(role = Role.RadioButton, onClick = {
        if (!selected) haptics.tick()
        onClick()
      })
      .testTag(testTag),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium.copy(
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      ),
      color = textColor,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
  }
}

@Composable
private fun SectionHeader(title: String) {
  Text(
    text = title,
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
  )
}

@Composable
private fun SettingsToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  testTag: String,
  triggerDefaultHaptic: Boolean = true,
) {
  val haptics = LocalAppHaptics.current
  val handleToggle: (Boolean) -> Unit = { next ->
    if (triggerDefaultHaptic) haptics.toggle(next)
    onCheckedChange(next)
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { handleToggle(!checked) }
      .padding(horizontal = 18.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
    Spacer(modifier = Modifier.width(12.dp))
    Switch(
      checked = checked,
      onCheckedChange = handleToggle,
      modifier = Modifier.testTag(testTag),
    )
  }
}

/**
 * Borderless canvas theme selector card:
 * Selected state uses soft primaryContainer highlight + compact bottom-right check badge.
 */
@Composable
private fun ThemePresetSwatchCard(
  preset: ThemePreset,
  config: ExportConfig,
  dynamicPreviewScheme: ColorScheme,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val (labelRes, canvasBg, sheetBg, accentColor) = when (preset) {
    ThemePreset.DYNAMIC_AUTO -> Quad(
      R.string.theme_dynamic_auto,
      dynamicPreviewScheme.surfaceContainer,
      dynamicPreviewScheme.surfaceContainerLowest,
      dynamicPreviewScheme.primary,
    )
    ThemePreset.M3_LIGHT -> Quad(R.string.theme_m3_light, Color(0xFFF3F5F8), Color(0xFFFFFFFF), Color(0xFF3A67C2))
    ThemePreset.M3_DARK -> Quad(R.string.theme_m3_dark, Color(0xFF131518), Color(0xFF1B1E23), Color(0xFF8AB4F8))
    ThemePreset.PAPER -> Quad(R.string.theme_paper, Color(0xFFF3F2EE), Color(0xFFFFFFFF), Color(0xFF2C2C2A))
    ThemePreset.MONO_DARK -> Quad(R.string.theme_mono_dark, Color(0xFF0F1012), Color(0xFF17181B), Color(0xFFC7CDD6))
    ThemePreset.MIST_EDITORIAL -> Quad(R.string.theme_mist_editorial, Color(0xFFE9EEF2), Color(0xFFF9FBFD), Color(0xFF335C67))
    ThemePreset.WARM_PARCHMENT -> Quad(R.string.theme_warm_parchment, Color(0xFFEFE9DF), Color(0xFFFBF8F3), Color(0xFF8C5A3C))
    ThemePreset.FOREST_INK -> Quad(R.string.theme_forest_ink, Color(0xFF101714), Color(0xFF16201C), Color(0xFF7FC8A9))
    ThemePreset.MIDNIGHT_SLATE -> Quad(R.string.theme_midnight_slate, Color(0xFF0F1420), Color(0xFF161D2C), Color(0xFF8AB4F8))
    ThemePreset.CUSTOM -> Quad(
      R.string.theme_custom,
      ThemeTokenMapper.parseColorOrDefault(config.customCanvasHex, 0xFFEEF1F6.toInt()),
      ThemeTokenMapper.parseColorOrDefault(config.customCardHex, 0xFFFFFFFF.toInt()),
      ThemeTokenMapper.parseColorOrDefault(config.customAccentHex, 0xFF1A73E8.toInt()),
    )
  }

  val cardBg by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.primaryContainer
    } else {
      MaterialTheme.colorScheme.surfaceContainer
    },
    label = "themeCardBg",
  )
  val badgeScale by animateFloatAsState(
    targetValue = if (selected) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.6f, stiffness = 420f),
    label = "themeCheckScale",
  )

  val haptics = LocalAppHaptics.current
  Surface(
    shape = RoundedCornerShape(18.dp),
    color = cardBg,
    modifier = Modifier
      .width(106.dp)
      .clip(RoundedCornerShape(18.dp))
      .clickable {
        if (!selected) haptics.tick()
        onClick()
      }
      .testTag("card_theme_${preset.name.lowercase()}"),
  ) {
    Column(
      modifier = Modifier.padding(10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(54.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(canvasBg)
          .padding(7.dp),
      ) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(8.dp))
            .background(sheetBg)
            .padding(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Box(
            modifier = Modifier
              .width(24.dp)
              .height(4.dp)
              .clip(CircleShape)
              .background(accentColor)
          )
          Box(
            modifier = Modifier
              .fillMaxWidth(0.85f)
              .height(4.dp)
              .clip(CircleShape)
              .background(accentColor.copy(alpha = 0.25f))
          )
          Box(
            modifier = Modifier
              .fillMaxWidth(0.55f)
              .height(4.dp)
              .clip(CircleShape)
              .background(accentColor.copy(alpha = 0.18f))
          )
        }

        if (badgeScale > 0.05f) {
          Box(
            modifier = Modifier
              .align(Alignment.BottomEnd)
              .size(20.dp)
              .scale(badgeScale)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Filled.Check,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(13.dp),
            )
          }
        }
      }
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = stringResource(labelRes),
        style = MaterialTheme.typography.labelMedium.copy(
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        ),
        color = if (selected) {
          MaterialTheme.colorScheme.onPrimaryContainer
        } else {
          MaterialTheme.colorScheme.onSurface
        },
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun PaletteCircleSwatch(
  color: Color,
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val checkScale by animateFloatAsState(
    targetValue = if (selected) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f),
    label = "swatchCheckScale",
  )
  val haloColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.primaryContainer
    } else {
      Color.Transparent
    },
    label = "swatchHalo",
  )

  val haptics = LocalAppHaptics.current
  Box(
    modifier = Modifier
      .size(48.dp)
      .semantics { contentDescription = label }
      .clip(CircleShape)
      .background(haloColor)
      .clickable(role = Role.RadioButton, onClick = {
        if (!selected) haptics.tick()
        onClick()
      })
      .padding(5.dp),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .clip(CircleShape)
        .background(color),
      contentAlignment = Alignment.Center,
    ) {
      if (checkScale > 0.05f) {
        Icon(
          imageVector = Icons.Filled.Check,
          contentDescription = null,
          tint = Color.White,
          modifier = Modifier
            .size(18.dp)
            .scale(checkScale),
        )
      }
    }
  }
}

private val CURATED_CANVAS_HEXES = listOf(
  "#EEF1F6", "#F3F2EE", "#E9EEF2", "#EFE9DF",
  "#ECF1EC", "#F2ECEF", "#131518", "#0F1420",
)

private val CURATED_CARD_HEXES = listOf(
  "#FFFFFF", "#F9FBFD", "#FBF8F3", "#F6F8F5",
  "#F8F6FA", "#1B1E23", "#16201C", "#161D2C",
)

private val CURATED_ACCENT_HEXES = listOf(
  "#1A73E8", "#335C67", "#8C5A3C", "#4E6E58",
  "#6B5B95", "#B5654D", "#7FC8A9", "#8AB4F8",
)

@Composable
private fun CustomCanvasColorEditor(
  canvasHex: String,
  cardHex: String,
  accentHex: String,
  onCanvasHexChange: (String) -> Unit,
  onCardHexChange: (String) -> Unit,
  onAccentHexChange: (String) -> Unit,
  onResetDefaults: () -> Unit,
) {
  val haptics = LocalAppHaptics.current
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier
      .fillMaxWidth()
      .padding(start = 18.dp, end = 18.dp, top = 14.dp)
      .testTag("custom_theme_editor"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.custom_theme_title),
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onSurface,
        )
        TextButton(
          onClick = {
            haptics.tick()
            onResetDefaults()
          },
          modifier = Modifier.testTag("custom_theme_reset_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Restore,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(stringResource(R.string.custom_theme_reset))
        }
      }

      CustomColorPickerSection(
        label = stringResource(R.string.custom_theme_canvas),
        currentHex = canvasHex,
        presets = CURATED_CANVAS_HEXES,
        testTagPrefix = "custom_canvas",
        onHexSelected = onCanvasHexChange,
      )

      CustomColorPickerSection(
        label = stringResource(R.string.custom_theme_card),
        currentHex = cardHex,
        presets = CURATED_CARD_HEXES,
        testTagPrefix = "custom_card",
        onHexSelected = onCardHexChange,
      )

      CustomColorPickerSection(
        label = stringResource(R.string.custom_theme_accent),
        currentHex = accentHex,
        presets = CURATED_ACCENT_HEXES,
        testTagPrefix = "custom_accent",
        onHexSelected = onAccentHexChange,
      )
    }
  }
}

@Composable
private fun CustomColorPickerSection(
  label: String,
  currentHex: String,
  presets: List<String>,
  testTagPrefix: String,
  onHexSelected: (String) -> Unit,
) {
  val haptics = LocalAppHaptics.current
  var hexInput by remember { mutableStateOf(currentHex) }

  LaunchedEffect(currentHex) {
    if (!hexInput.equals(currentHex, ignoreCase = true)) {
      hexInput = currentHex
    }
  }

  val previewColor = ThemeTokenMapper.parseColorOrDefault(currentHex, 0xFFEEF1F6.toInt())

  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(previewColor),
        )
        Text(
          text = label,
          style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      TextField(
        value = hexInput,
        onValueChange = { raw ->
          val sanitized = raw.uppercase().filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }.take(7)
          hexInput = sanitized
          val valid = ThemeTokenMapper.normalizeHexOrNull(sanitized)
          if (valid != null && !valid.equals(currentHex, ignoreCase = true)) {
            haptics.tick()
            onHexSelected(valid)
          }
        },
        placeholder = { Text(stringResource(R.string.custom_theme_hex_hint)) },
        singleLine = true,
        textStyle = MaterialTheme.typography.labelLarge,
        shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.colors(
          focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          focusedIndicatorColor = Color.Transparent,
          unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier
          .width(124.dp)
          .testTag("${testTagPrefix}_hex_input"),
      )
    }

    LazyRow(
      contentPadding = PaddingValues(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items(presets, key = { it }) { hex ->
        val isSelected = currentHex.equals(hex, ignoreCase = true)
        val rgb = ThemeTokenMapper.parseHexRgb(hex, 0xFFFFFF)
        val checkTint = if (ThemeTokenMapper.relativeLuminance(rgb) < 0.45) Color.White else Color(0xFF1A1C20)
        CustomColorCircleSwatch(
          color = Color((0xFF shl 24) or rgb),
          checkTint = checkTint,
          label = "$label $hex",
          selected = isSelected,
          testTag = "${testTagPrefix}_swatch_${hex.removePrefix("#")}",
          onClick = {
            if (!isSelected) haptics.tick()
            onHexSelected(hex)
          },
        )
      }
    }
  }
}

@Composable
private fun CustomColorCircleSwatch(
  color: Color,
  checkTint: Color,
  label: String,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val checkScale by animateFloatAsState(
    targetValue = if (selected) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f),
    label = "customSwatchCheckScale",
  )
  val haloColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.primaryContainer
    } else {
      Color.Transparent
    },
    label = "customSwatchHalo",
  )

  Box(
    modifier = Modifier
      .size(44.dp)
      .semantics { contentDescription = label }
      .clip(CircleShape)
      .background(haloColor)
      .clickable(role = Role.RadioButton, onClick = onClick)
      .padding(4.dp)
      .testTag(testTag),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .clip(CircleShape)
        .background(color),
      contentAlignment = Alignment.Center,
    ) {
      if (checkScale > 0.05f) {
        Icon(
          imageVector = Icons.Filled.Check,
          contentDescription = null,
          tint = checkTint,
          modifier = Modifier
            .size(16.dp)
            .scale(checkScale),
        )
      }
    }
  }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private fun applySystemLanguage(context: Context, language: AppLanguage) {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    val localeManager = context.getSystemService(LocaleManager::class.java)
    localeManager?.applicationLocales = when (language) {
      AppLanguage.SYSTEM -> LocaleList.getEmptyLocaleList()
      AppLanguage.ZH_CN -> LocaleList.forLanguageTags("zh-CN")
      AppLanguage.EN -> LocaleList.forLanguageTags("en")
    }
  }
}
