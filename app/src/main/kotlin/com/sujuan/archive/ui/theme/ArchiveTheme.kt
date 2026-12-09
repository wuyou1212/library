package com.sujuan.archive.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sujuan.archive.data.model.ArchiveThemePreset

val LocalArchivePalette = staticCompositionLocalOf { LightArchivePalette }

/**
 * 字体层级（严格收敛字重至 400 / 500 / 600，小字不设负字距，数字使用 tabular-nums）
 */
object ArchiveType {
  val brandTitle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.SemiBold,
    fontSize = 22.sp,
    lineHeight = 26.sp,
    letterSpacing = 0.sp,
  )
  val pageTitle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.SemiBold,
    fontSize = 24.sp,
    lineHeight = 28.sp,
    letterSpacing = 0.sp,
  )
  val sectionTitle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 20.sp,
    lineHeight = 26.sp,
    letterSpacing = 0.sp,
  )
  val featuredBookTitle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.SemiBold,
    fontSize = 18.sp,
    lineHeight = 25.sp,
    letterSpacing = 0.sp,
  )
  val cardTitle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  )
  val body = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 21.sp,
  )
  val control = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  )
  val caption = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 16.sp,
  )
  val navLabel = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 14.sp,
  )
  val indexMeta = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 11.sp,
    lineHeight = 15.sp,
    letterSpacing = 0.25.sp,
    fontFeatureSettings = "tnum",
  )
  val tabularCount = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 18.sp,
    fontFeatureSettings = "tnum",
  )
  val statFigure = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 26.sp,
    lineHeight = 30.sp,
    fontFeatureSettings = "tnum",
  )
}

private val archiveTypography = Typography(
  headlineMedium = ArchiveType.pageTitle,
  titleLarge = ArchiveType.sectionTitle,
  titleMedium = ArchiveType.featuredBookTitle,
  bodyLarge = ArchiveType.body,
  bodyMedium = ArchiveType.body,
  labelMedium = ArchiveType.caption,
)

@Composable
fun SujuanArchiveTheme(
  darkTheme: Boolean = false,
  themePreset: ArchiveThemePreset? = null,
  content: @Composable () -> Unit,
) {
  val resolvedPreset = themePreset ?: if (darkTheme) ArchiveThemePreset.CHARCOAL_INK else ArchiveThemePreset.PAPER_MONO
  val palette = paletteForPreset(resolvedPreset)
  val materialScheme = if (palette.isDark) {
    darkColorScheme(
      primary = palette.primaryButtonBg,
      onPrimary = palette.primaryButtonFg,
      background = palette.background,
      onBackground = palette.inkPrimary,
      surface = palette.surface,
      onSurface = palette.inkPrimary,
      surfaceVariant = palette.surfaceRaised,
      onSurfaceVariant = palette.inkSecondary,
      outline = palette.borderStrong,
      outlineVariant = palette.hairline,
    )
  } else {
    lightColorScheme(
      primary = palette.primaryButtonBg,
      onPrimary = palette.primaryButtonFg,
      background = palette.background,
      onBackground = palette.inkPrimary,
      surface = palette.surface,
      onSurface = palette.inkPrimary,
      surfaceVariant = palette.surfaceRaised,
      onSurfaceVariant = palette.inkSecondary,
      outline = palette.borderStrong,
      outlineVariant = palette.hairline,
    )
  }

  CompositionLocalProvider(LocalArchivePalette provides palette) {
    MaterialTheme(
      colorScheme = materialScheme,
      typography = archiveTypography,
      content = content,
    )
  }
}

object ArchiveTheme {
  val colors: ArchivePalette
    @Composable get() = LocalArchivePalette.current
}
