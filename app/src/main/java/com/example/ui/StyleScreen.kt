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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.BuildConfig
import com.example.R
import com.example.model.AppLanguage
import com.example.model.CardLayout
import com.example.model.ThemeMode
import com.example.model.ThemePreset
import com.example.ui.theme.ExpressivePalettes
import com.example.viewmodel.WorkbenchViewModel

@Composable
fun StyleScreen(
  viewModel: WorkbenchViewModel,
  hasBottomPillBar: Boolean,
  onOpenAboutSubpage: () -> Unit,
  onLanguageApplied: () -> Unit,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val config = uiState.config
  val context = LocalContext.current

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
              items(ThemePreset.entries) { preset ->
                ThemePresetSwatchCard(
                  preset = preset,
                  selected = config.theme == preset,
                  onClick = { viewModel.setThemePreset(preset) },
                )
              }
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

      // ---- Section 4: About Entry Card ----
      item {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onOpenAboutSubpage)
            .testTag("settings_about_entry"),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Outlined.Info,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
              text = stringResource(R.string.entry_about_app),
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = "v${BuildConfig.VERSION_NAME}",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
              imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
            .clickable(role = Role.RadioButton, onClick = { onSelect(option.value) })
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

  Surface(
    shape = CircleShape,
    color = bgColor,
    modifier = Modifier
      .clip(CircleShape)
      .clickable(role = Role.RadioButton, onClick = onClick)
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
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onCheckedChange(!checked) }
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
      onCheckedChange = onCheckedChange,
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
  selected: Boolean,
  onClick: () -> Unit,
) {
  val (labelRes, canvasBg, sheetBg, accentColor) = when (preset) {
    ThemePreset.M3_LIGHT -> Quad(R.string.theme_m3_light, Color(0xFFF3F5F8), Color(0xFFFFFFFF), Color(0xFF3A67C2))
    ThemePreset.M3_DARK -> Quad(R.string.theme_m3_dark, Color(0xFF131518), Color(0xFF1B1E23), Color(0xFF8AB4F8))
    ThemePreset.PAPER -> Quad(R.string.theme_paper, Color(0xFFF3F2EE), Color(0xFFFFFFFF), Color(0xFF2C2C2A))
    ThemePreset.MONO_DARK -> Quad(R.string.theme_mono_dark, Color(0xFF0F1012), Color(0xFF17181B), Color(0xFFC7CDD6))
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

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = cardBg,
    modifier = Modifier
      .width(106.dp)
      .clip(RoundedCornerShape(18.dp))
      .clickable(onClick = onClick)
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

  Box(
    modifier = Modifier
      .size(48.dp)
      .semantics { contentDescription = label }
      .clip(CircleShape)
      .background(haloColor)
      .clickable(role = Role.RadioButton, onClick = onClick)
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
