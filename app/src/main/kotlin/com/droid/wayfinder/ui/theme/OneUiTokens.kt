// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0
// One UI 9 design tokens (Samsung gray scale, shapes, dimensions, typography).

package com.droid.wayfinder.ui.theme

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Samsung One UI 9 neutral gray scale [DECODED basic_token_gray_*]. */
object OneUiGray {
    val G01 = Color(0xFFFCFCFF)
    val G05 = Color(0xFFF3F3F5)
    val G10 = Color(0xFFE9E9EC)
    val G15 = Color(0xFFE4E4E7)
    val G20 = Color(0xFFCCCCCE)
    val G30 = Color(0xFFB7B7BB)
    val G40 = Color(0xFFA3A3A7)
    val G50 = Color(0xFF848487)
    val G60 = Color(0xFF636368)
    val G70 = Color(0xFF4D4D52)
    val G80 = Color(0xFF3A3A3D)
    val G90 = Color(0xFF252528)
    val G95 = Color(0xFF17171A)
    val G100 = Color(0xFF010102)
}

@Immutable
data class OneUiColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val onSurfaceTertiary: Color,
    val divider: Color,
    val glass: Color,
    val glassTint: Color,
    val glassRim: Color,
    val pressed: Color,
    val selectedCapsule: Color,
    val scrim: Color,
    val searchPill: Color,
    val toast: Color,
    val onToast: Color,
    val accent: Color,
    val positive: Color,
    val negative: Color,
    val warning: Color,
)

val OneUiLightColors = OneUiColors(
    isDark = false,
    background = OneUiGray.G05,
    surface = OneUiGray.G01,
    surfaceContainer = OneUiGray.G15,
    surfaceContainerHigh = OneUiGray.G20,
    onSurface = OneUiGray.G100,
    onSurfaceVariant = OneUiGray.G60,
    onSurfaceTertiary = OneUiGray.G50,
    divider = Color(0x14000000),
    glass = Color(0xCCFCFCFF),
    glassTint = Color.Transparent,
    glassRim = Color(0x0D000000),
    pressed = Color(0x1A000000),
    selectedCapsule = Color(0x21000000),
    scrim = Color(0x0D000000),
    searchPill = OneUiGray.G01,
    toast = Color(0xF23A3A3D),
    onToast = OneUiGray.G01,
    accent = Color(0xFF3E91FF),
    positive = Color(0xFF25B871),
    negative = Color(0xFFE8453C),
    warning = Color(0xFFF59E1B),
)

val OneUiDarkColors = OneUiColors(
    isDark = true,
    background = OneUiGray.G100,
    surface = OneUiGray.G95,
    surfaceContainer = OneUiGray.G90,
    surfaceContainerHigh = OneUiGray.G80,
    onSurface = OneUiGray.G01,
    onSurfaceVariant = OneUiGray.G40,
    onSurfaceTertiary = OneUiGray.G50,
    divider = Color(0x1AFFFFFF),
    glass = Color(0xCC3A3A3D),
    glassTint = Color(0x1AFFFFFF),
    glassRim = Color(0x1FFFFFFF),
    pressed = Color(0x33FFFFFF),
    selectedCapsule = Color(0x3DFFFFFF),
    scrim = Color(0x0D000000),
    searchPill = Color(0xFF313131),
    toast = Color(0xF24D4D52),
    onToast = OneUiGray.G01,
    accent = Color(0xFF5FA4FF),
    positive = Color(0xFF197E70),
    negative = Color(0xFFFF6B61),
    warning = Color(0xFFFFB547),
)

/** One UI 9 shapes [DECODED]: capsule = CircleShape (999dp), card = 26dp, panel = 28dp. */
object OneUiShapes {
    val Capsule = CircleShape
    val Card = RoundedCornerShape(26.dp)
    val Panel = RoundedCornerShape(28.dp)
    val TileSmall = RoundedCornerShape(16.dp)
    val Thumb = RoundedCornerShape(12.dp)
    val Mini = RoundedCornerShape(8.dp)
}

/**
 * Resolves the hardware display corner radius via Android 12+ `WindowInsets.getRoundedCorner()`
 * so popup, modal, and freeform windows always match the physical corner radius of the device.
 */
@Composable
fun rememberDeviceCornerRadius(fallback: Dp = 28.dp): Dp {
    val view = LocalView.current
    val density = LocalDensity.current
    return remember(view, density, fallback) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val insets = view.rootWindowInsets
            val px = insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius
                ?: insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius
                ?: insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius
                ?: 0
            if (px > 0) with(density) { px.toDp() }.coerceIn(14.dp, 48.dp) else fallback
        } else {
            fallback
        }
    }
}

@Composable
fun rememberDevicePopupShape(fallback: Dp = 28.dp): RoundedCornerShape =
    RoundedCornerShape(rememberDeviceCornerRadius(fallback))

object OneUiDimens {
    val PageMargin = 10.dp
    val ToolbarHeight = 64.dp
    val BottomNavHeight = 56.dp
    val BottomNavOffset = 8.dp
    val TopPillHeight = 48.dp
    val TopPillTopOffset = 10.dp
    val TopPillEndMargin = 12.dp
    val ActionSlot = 40.dp
    val InputPillHeight = 46.dp
    val GoToTop = 40.dp
    val EdgeVeilBottom = 117.dp
    val EdgeVeilTopExtra = 35.dp
    val ElevationSm = 2.dp
    val ElevationMd = 4.dp
    val ElevationLg = 8.dp
    val ElevationXl = 16.dp
    val IconSize = 24.dp
}

@Immutable
data class OneUiType(
    val hero: TextStyle,
    val heroSubtitle: TextStyle,
    val toolbarTitle: TextStyle,
    val subpageTitle: TextStyle,
    val sectionHeader: TextStyle,
    val sectionLabel: TextStyle,
    val listPrimary: TextStyle,
    val listSecondary: TextStyle,
    val body: TextStyle,
    val button: TextStyle,
    val chip: TextStyle,
    val navLabel: TextStyle,
    val caption: TextStyle,
)

private fun oneUiTs(size: Int, weight: FontWeight, line: Int) =
    TextStyle(fontFamily = FontFamily.Default, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp)

val OneUiTypography = OneUiType(
    hero = oneUiTs(32, FontWeight.Bold, 38),
    heroSubtitle = oneUiTs(14, FontWeight.Normal, 20),
    toolbarTitle = oneUiTs(20, FontWeight.Bold, 26),
    subpageTitle = oneUiTs(19, FontWeight.SemiBold, 24),
    sectionHeader = oneUiTs(18, FontWeight.Bold, 24),
    sectionLabel = oneUiTs(13, FontWeight.Medium, 18),
    listPrimary = oneUiTs(17, FontWeight.Normal, 22),
    listSecondary = oneUiTs(13, FontWeight.Normal, 18),
    body = oneUiTs(15, FontWeight.Normal, 22),
    button = oneUiTs(15, FontWeight.SemiBold, 20),
    chip = oneUiTs(14, FontWeight.Medium, 18),
    navLabel = oneUiTs(10, FontWeight.Normal, 13),
    caption = oneUiTs(12, FontWeight.Normal, 16),
)

val LocalOneUiColors = staticCompositionLocalOf { OneUiLightColors }
val LocalOneUiType = staticCompositionLocalOf { OneUiTypography }

object OneUi {
    val colors: OneUiColors @Composable @ReadOnlyComposable get() = LocalOneUiColors.current
    val type: OneUiType @Composable @ReadOnlyComposable get() = LocalOneUiType.current
}
