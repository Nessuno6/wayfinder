// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Indicates whether the active [WayfinderTheme] is rendering in dark mode (including manual in-app overrides). */
val LocalIsDarkTheme = compositionLocalOf { false }

// One UI 9 exact neutral gray scale (Rule 5: #F3F3F5 bg / #FCFCFF card in light; #010102 true black / #17171A card in dark).
private val LightScheme = lightColorScheme(
    primary = OneUiLightColors.accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF002D6B),
    secondary = OneUiGray.G70,
    onSecondary = Color.White,
    secondaryContainer = OneUiGray.G10,
    onSecondaryContainer = OneUiGray.G100,
    tertiary = OneUiLightColors.positive,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD7F4E5),
    onTertiaryContainer = Color(0xFF063B21),
    background = OneUiGray.G05,
    onBackground = OneUiGray.G100,
    surface = OneUiGray.G01,
    onSurface = OneUiGray.G100,
    surfaceVariant = OneUiGray.G15,
    onSurfaceVariant = OneUiGray.G60,
    surfaceContainerLowest = OneUiGray.G01,
    surfaceContainerLow = OneUiGray.G05,
    surfaceContainer = OneUiGray.G10,
    surfaceContainerHigh = OneUiGray.G15,
    surfaceContainerHighest = OneUiGray.G20,
    outline = OneUiGray.G30,
    outlineVariant = OneUiLightColors.divider,
    error = OneUiLightColors.negative,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    inverseSurface = OneUiGray.G80,
    inverseOnSurface = OneUiGray.G01,
    inversePrimary = OneUiDarkColors.accent,
)

private val DarkScheme = darkColorScheme(
    primary = OneUiDarkColors.accent,
    onPrimary = Color(0xFF002D6B),
    primaryContainer = Color(0xFF1A3A66),
    onPrimaryContainer = Color(0xFFDCEBFF),
    secondary = OneUiGray.G30,
    onSecondary = OneUiGray.G100,
    secondaryContainer = OneUiGray.G90,
    onSecondaryContainer = OneUiGray.G01,
    tertiary = OneUiDarkColors.positive,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF123B35),
    onTertiaryContainer = Color(0xFFA7F0E3),
    background = OneUiGray.G100,
    onBackground = OneUiGray.G01,
    surface = OneUiGray.G95,
    onSurface = OneUiGray.G01,
    surfaceVariant = OneUiGray.G90,
    onSurfaceVariant = OneUiGray.G40,
    surfaceContainerLowest = OneUiGray.G95,
    surfaceContainerLow = OneUiGray.G100,
    surfaceContainer = OneUiGray.G90,
    surfaceContainerHigh = OneUiGray.G80,
    surfaceContainerHighest = OneUiGray.G70,
    outline = OneUiGray.G60,
    outlineVariant = OneUiDarkColors.divider,
    error = OneUiDarkColors.negative,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5C1512),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = OneUiGray.G01,
    inverseOnSurface = OneUiGray.G100,
    inversePrimary = OneUiLightColors.accent,
)

/** Returns the One UI 9 [ColorScheme] for light or dark mode. */
fun wayfinderColorScheme(dark: Boolean): ColorScheme = if (dark) DarkScheme else LightScheme

private val AppTypography = Typography(
    headlineSmall = OneUiTypography.sectionHeader,
    titleLarge = OneUiTypography.toolbarTitle,
    titleMedium = OneUiTypography.subpageTitle,
    titleSmall = OneUiTypography.button,
    bodyLarge = OneUiTypography.listPrimary,
    bodyMedium = OneUiTypography.body,
    bodySmall = OneUiTypography.listSecondary,
    labelLarge = OneUiTypography.button,
    labelMedium = OneUiTypography.chip,
    labelSmall = OneUiTypography.caption,
)

// One UI 9 shapes: capsules for small/medium pills, 26dp cards, 28dp panels.
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = CircleShape,
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun WayfinderTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val oneUiColors = if (dark) OneUiDarkColors else OneUiLightColors
    val scheme = if (dark) DarkScheme else LightScheme
    CompositionLocalProvider(
        LocalOneUiColors provides oneUiColors,
        LocalOneUiType provides OneUiTypography,
    ) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes) {
            CompositionLocalProvider(
                LocalContentColor provides oneUiColors.onSurface,
                LocalIsDarkTheme provides dark,
                content = content,
            )
        }
    }
}
