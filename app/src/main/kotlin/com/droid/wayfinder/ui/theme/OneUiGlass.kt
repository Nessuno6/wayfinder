// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0
// One UI 9 in-app glass materials, motion curves, and press recoil feedback.

package com.droid.wayfinder.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.launch

val LocalOneUiHazeState = staticCompositionLocalOf<HazeState?> { null }

val OneUiGlassBlur: Dp = 24.dp

object OneUiEasing {
    val Default: Easing = CubicBezierEasing(0.22f, 0.25f, 0f, 1f)
    val Push: Easing = CubicBezierEasing(0.22f, 0.5f, 0f, 1f)
    val Exit: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
}

object OneUiDuration {
    const val PushEnter = 450
    const val PopupEnter = 350
    const val PopupExit = 200
    const val Dialog = 300
    const val RecoilPress = 100
    const val RecoilRelease = 350
    const val Default = 220
}

enum class RecoilKind(val scale: Float) {
    Button(0.96f),
    Card(0.98f),
    List(0.99f),
}

@Composable
fun oneUiGlassStyle(): HazeStyle {
    val c = OneUi.colors
    return HazeStyle(
        backgroundColor = c.background,
        tints = listOfNotNull(HazeTint(c.glass), if (c.isDark) HazeTint(c.glassTint) else null),
        blurRadius = OneUiGlassBlur,
        noiseFactor = 0f,
        fallbackTint = HazeTint(c.surface.copy(alpha = 0.92f)),
    )
}

/**
 * One UI 9 frosted glass for floating pills & overlays: 24dp backdrop blur, 80% fill,
 * 1px inner rim, soft 4dp light-mode shadow, and 0.92 alpha no-blur fallback.
 */
@Composable
fun Modifier.oneUiGlass(
    hazeState: HazeState? = LocalOneUiHazeState.current,
    shape: Shape = OneUiShapes.Capsule,
    elevation: Dp = OneUiDimens.ElevationMd,
): Modifier {
    val c = OneUi.colors
    val rimBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(c.glassRim, Color.Transparent))
    } else {
        Brush.linearGradient(listOf(c.glassRim, c.glassRim))
    }
    val base = this
        .shadow(
            elevation = if (c.isDark) 0.dp else elevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.06f),
            spotColor = Color.Black.copy(alpha = 0.10f),
        )
        .clip(shape)
    val blurred = if (hazeState != null) {
        base.hazeEffect(state = hazeState, style = oneUiGlassStyle())
    } else {
        base.background(c.surface.copy(alpha = 0.92f))
    }
    return blurred.border(width = 1.dp, shape = shape, brush = rimBrush)
}

/**
 * One UI 9 press recoil feedback: 100ms linear press down (0.96/0.98/0.99),
 * 350ms decelerate release (0.22, 0.25, 0, 1), and pressed overlay (#1A000000 / #33FFFFFF).
 */
fun Modifier.recoilClickable(
    kind: RecoilKind = RecoilKind.Button,
    shape: Shape = OneUiShapes.Capsule,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val scale = remember { Animatable(1f) }
    val overlay = remember { Animatable(0f) }
    val pressedColor = OneUi.colors.pressed
    LaunchedEffect(interaction) {
        interaction.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> {
                    launch { scale.animateTo(kind.scale, tween(OneUiDuration.RecoilPress, easing = LinearEasing)) }
                    launch { overlay.animateTo(1f, tween(OneUiDuration.RecoilPress, easing = LinearEasing)) }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    launch { scale.animateTo(1f, tween(OneUiDuration.RecoilRelease, easing = OneUiEasing.Default)) }
                    launch { overlay.animateTo(0f, tween(OneUiDuration.RecoilRelease, easing = OneUiEasing.Default)) }
                }
            }
        }
    }
    this
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .drawWithContent {
            drawContent()
            if (overlay.value > 0f) {
                val outline = shape.createOutline(size, layoutDirection, this)
                drawOutline(outline, pressedColor.copy(alpha = pressedColor.alpha * overlay.value))
            }
        }
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = role, onClick = onClick)
}
