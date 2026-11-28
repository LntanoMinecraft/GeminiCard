package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val GoogleSansFlexRounded: FontFamily by lazy {
  SystemFontResolver.resolveRoundedSansFontFamily()
}

val JetBrainsMonoFamily = FontFamily(
  Font(resId = R.font.jetbrains_mono, weight = FontWeight.Normal),
  Font(resId = R.font.jetbrains_mono, weight = FontWeight.Medium),
)

val GeminiCardTypography = Typography(
  headlineMedium = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Bold,
    fontSize = 26.sp,
    lineHeight = 32.sp,
    letterSpacing = (-0.5).sp,
    fontFeatureSettings = "tnum",
  ),
  titleLarge = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Bold,
    fontSize = 21.sp,
    lineHeight = 28.sp,
    letterSpacing = (-0.4).sp,
    fontFeatureSettings = "tnum",
  ),
  titleMedium = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 22.sp,
    letterSpacing = (-0.1).sp,
    fontFeatureSettings = "tnum",
  ),
  titleSmall = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    fontFeatureSettings = "tnum",
  ),
  bodyLarge = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Normal,
    fontSize = 15.sp,
    lineHeight = 22.sp,
    fontFeatureSettings = "tnum",
  ),
  bodyMedium = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    fontFeatureSettings = "tnum",
  ),
  bodySmall = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 18.sp,
    fontFeatureSettings = "tnum",
  ),
  labelLarge = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.SemiBold,
    fontSize = 13.sp,
    lineHeight = 18.sp,
    letterSpacing = 0.1.sp,
    fontFeatureSettings = "tnum",
  ),
  labelMedium = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontFeatureSettings = "tnum",
  ),
  labelSmall = TextStyle(
    fontFamily = GoogleSansFlexRounded,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    fontFeatureSettings = "tnum",
  ),
)
