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

// One UI 9 exact neutral gray scale + signature subtle blue selection/accent surfaces.
private val LightScheme = lightColorScheme(
    primary = OneUiLightColors.accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDEBFF),
    onPrimaryContainer = Color(0xFF0B4DA8),
    secondary = Color(0xFF2B6FD6),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE7F0FF),
    onSecondaryContainer = Color(0xFF145EC9),
    tertiary = OneUiLightColors.positive,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD7F4E5),
    onTertiaryContainer = Color(0xFF063B21),
    background = OneUiGray.G05,
    onBackground = OneUiGray.G100,
    surface = OneUiGray.G01,
    onSurface = OneUiGray.G100,
    surfaceVariant = Color(0xFFECEFF6),
    onSurfaceVariant = OneUiGray.G60,
    surfaceContainerLowest = OneUiGray.G01,
    surfaceContainerLow = OneUiGray.G05,
    surfaceContainer = Color(0xFFEDF1F8),
    surfaceContainerHigh = Color(0xFFE3EAF6),
    surfaceContainerHighest = Color(0xFFD6E2F5),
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
    primaryContainer = Color(0xFF17365E),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFF7CB4FF),
    onSecondary = Color(0xFF04224A),
    secondaryContainer = Color(0xFF182A44),
    onSecondaryContainer = Color(0xFF82B8FF),
    tertiary = OneUiDarkColors.positive,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF123B35),
    onTertiaryContainer = Color(0xFFA7F0E3),
    background = OneUiGray.G100,
    onBackground = OneUiGray.G01,
    surface = OneUiGray.G95,
    onSurface = OneUiGray.G01,
    surfaceVariant = Color(0xFF1E232D),
    onSurfaceVariant = OneUiGray.G40,
    surfaceContainerLowest = OneUiGray.G95,
    surfaceContainerLow = OneUiGray.G100,
    surfaceContainer = Color(0xFF1A1E26),
    surfaceContainerHigh = Color(0xFF232934),
    surfaceContainerHighest = Color(0xFF2D3545),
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
    val devicePopupShape = rememberDevicePopupShape()
    val dynamicShapes = AppShapes.copy(extraLarge = devicePopupShape)
    CompositionLocalProvider(
        LocalOneUiColors provides oneUiColors,
        LocalOneUiType provides OneUiTypography,
    ) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = dynamicShapes) {
            CompositionLocalProvider(
                LocalContentColor provides oneUiColors.onSurface,
                LocalIsDarkTheme provides dark,
                content = content,
            )
        }
    }
}
