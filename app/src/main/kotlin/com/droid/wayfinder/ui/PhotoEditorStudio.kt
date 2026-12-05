// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.data.PhotoAdjustments
import com.droid.wayfinder.data.PhotoEditorEngine
import com.droid.wayfinder.data.PhotoExportFormat
import com.droid.wayfinder.data.RgbHistogram
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlin.math.roundToInt

private enum class EditorCategory(val label: String) {
    Presets("Presets"),
    Light("Light"),
    Color("Color"),
    Transform("FX & Flip"),
}

private enum class LightTool(val label: String) {
    Exposure("Exposure"),
    Contrast("Contrast"),
    Highlights("Highlights"),
    Shadows("Shadows"),
    Whites("Whites"),
    Blacks("Blacks"),
}

private enum class ColorTool(val label: String) {
    Temperature("Temp"),
    Tint("Tint"),
    Vibrance("Vibrance"),
    Saturation("Saturation"),
}

private fun performSliderTick(view: View, strongDetent: Boolean = false) {
    if (strongDetent) {
        // Distinct, firm magnetic zero-detent thump via Vibrator (EFFECT_HEAVY_CLICK), with View haptic fallback.
        val vibrated = runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (view.context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                view.context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib != null && vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
                true
            } else false
        }.getOrDefault(false)
        if (!vibrated) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        return
    }
    val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
    } else {
        HapticFeedbackConstants.CLOCK_TICK
    }
    view.performHapticFeedback(flag)
}

/**
 * Compact, tactile One UI 9 RAW / Photo Studio dock (Lightroom / Expert RAW style).
 * Keeps a single precision slider at the bottom so the photo gets maximum unobstructed room above,
 * with crisp per-step and zero-detent haptic feedback on every adjustment.
 */
@Composable
fun PhotoEditorStudioPanel(
    adjustments: PhotoAdjustments,
    histogram: RgbHistogram?,
    isHdr: Boolean,
    compareOriginal: Boolean,
    exporting: Boolean,
    canSave: Boolean,
    onAdjustmentsChange: (PhotoAdjustments) -> Unit,
    onAutoEnhance: () -> Unit,
    onRotate90: () -> Unit,
    onToggleCompare: () -> Unit,
    onReset: () -> Unit,
    onSaveCopy: (PhotoExportFormat) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    var activeCategory by remember { mutableStateOf(EditorCategory.Light) }
    var activeLightTool by remember { mutableStateOf(LightTool.Exposure) }
    var activeColorTool by remember { mutableStateOf(ColorTool.Temperature) }
    var saveMenuOpen by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.widthIn(max = 600.dp).fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 22.dp, bottomEnd = 22.dp),
        color = Color(0xF0151519),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 22.dp, bottomEnd = 22.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Row 1: Compact RGB Histogram + HDR indicator + Compare / Reset / Save Copy
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (histogram != null) {
                    HistogramView(
                        histogram = histogram,
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0xFF0C0C0F))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                } else {
                    Text(
                        text = if (isHdr) "HDR RAW Studio" else "RAW Studio",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                    )
                }

                StudioChip(
                    label = if (compareOriginal) "Original" else "Compare",
                    active = compareOriginal,
                    onClick = {
                        performSliderTick(view, strongDetent = true)
                        onToggleCompare()
                    },
                )
                StudioChip(
                    label = "Reset",
                    active = false,
                    enabled = !adjustments.isIdentity,
                    onClick = {
                        performSliderTick(view, strongDetent = true)
                        onReset()
                    },
                )
                if (canSave) {
                    Box {
                        StudioChip(
                            label = if (exporting) "Saving…" else "Save",
                            active = true,
                            enabled = !exporting,
                            onClick = {
                                performSliderTick(view, strongDetent = true)
                                saveMenuOpen = true
                            },
                        )
                        DropdownMenu(expanded = saveMenuOpen, onDismissRequest = { saveMenuOpen = false }) {
                            PhotoExportFormat.entries.forEach { fmt ->
                                val lbl = if (isHdr && fmt == PhotoExportFormat.JPEG) {
                                    "Save Ultra HDR copy (JPEG)"
                                } else {
                                    "Save edited copy as ${fmt.label}"
                                }
                                DropdownMenuItem(
                                    text = { Text(lbl) },
                                    onClick = {
                                        saveMenuOpen = false
                                        performSliderTick(view, strongDetent = true)
                                        onSaveCopy(fmt)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Row 2: Active Control Area (Single precision slider or Presets/FX strip)
            when (activeCategory) {
                EditorCategory.Presets -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PresetPill("Auto", active = false, accent = Color(0xFFFFC25C)) {
                            performSliderTick(view, strongDetent = true)
                            onAutoEnhance()
                        }
                        PhotoEditorEngine.PRESETS.forEach { preset ->
                            val isActive = adjustments == preset.adjustments
                            PresetPill(
                                label = preset.label,
                                active = isActive,
                                onClick = {
                                    performSliderTick(view, strongDetent = true)
                                    onAdjustmentsChange(preset.adjustments)
                                },
                            )
                        }
                    }
                }

                EditorCategory.Light -> {
                    // Horizontal tool pills + 1 tactile haptic slider underneath
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LightTool.entries.forEach { tool ->
                            val v = when (tool) {
                                LightTool.Exposure -> adjustments.exposureEv
                                LightTool.Contrast -> adjustments.contrast
                                LightTool.Highlights -> adjustments.highlights
                                LightTool.Shadows -> adjustments.shadows
                                LightTool.Whites -> adjustments.whites
                                LightTool.Blacks -> adjustments.blacks
                            }
                            val badge = if (tool == LightTool.Exposure) {
                                if (v != 0f) "${if (v > 0) "+" else ""}${"%.1f".format(v)}" else null
                            } else {
                                if (v.roundToInt() != 0) "${v.roundToInt()}" else null
                            }
                            ToolPill(
                                label = tool.label,
                                valueBadge = badge,
                                selected = tool == activeLightTool,
                                onClick = {
                                    performSliderTick(view, strongDetent = false)
                                    activeLightTool = tool
                                },
                            )
                        }
                    }

                    when (activeLightTool) {
                        LightTool.Exposure -> HapticStudioSlider(
                            label = "Exposure",
                            value = adjustments.exposureEv,
                            range = -3f..3f,
                            stepSize = 0.05f,
                            displayValue = "${if (adjustments.exposureEv >= 0) "+" else ""}${"%.2f".format(adjustments.exposureEv)} EV",
                            onChange = { onAdjustmentsChange(adjustments.copy(exposureEv = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(exposureEv = 0f)) },
                        )
                        LightTool.Contrast -> HapticStudioSlider(
                            label = "Contrast",
                            value = adjustments.contrast,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.contrast.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(contrast = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(contrast = 0f)) },
                        )
                        LightTool.Highlights -> HapticStudioSlider(
                            label = "Highlights",
                            value = adjustments.highlights,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.highlights.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(highlights = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(highlights = 0f)) },
                        )
                        LightTool.Shadows -> HapticStudioSlider(
                            label = "Shadows",
                            value = adjustments.shadows,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.shadows.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(shadows = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(shadows = 0f)) },
                        )
                        LightTool.Whites -> HapticStudioSlider(
                            label = "Whites",
                            value = adjustments.whites,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.whites.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(whites = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(whites = 0f)) },
                        )
                        LightTool.Blacks -> HapticStudioSlider(
                            label = "Blacks",
                            value = adjustments.blacks,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.blacks.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(blacks = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(blacks = 0f)) },
                        )
                    }
                }

                EditorCategory.Color -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColorTool.entries.forEach { tool ->
                            val v = when (tool) {
                                ColorTool.Temperature -> adjustments.temperature
                                ColorTool.Tint -> adjustments.tint
                                ColorTool.Vibrance -> adjustments.vibrance
                                ColorTool.Saturation -> adjustments.saturation
                            }.roundToInt()
                            ToolPill(
                                label = tool.label,
                                valueBadge = if (v != 0) "$v" else null,
                                selected = tool == activeColorTool,
                                onClick = {
                                    performSliderTick(view, strongDetent = false)
                                    activeColorTool = tool
                                },
                            )
                        }
                    }

                    when (activeColorTool) {
                        ColorTool.Temperature -> HapticStudioSlider(
                            label = "Temperature",
                            value = adjustments.temperature,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.temperature.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(temperature = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(temperature = 0f)) },
                        )
                        ColorTool.Tint -> HapticStudioSlider(
                            label = "Tint",
                            value = adjustments.tint,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.tint.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(tint = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(tint = 0f)) },
                        )
                        ColorTool.Vibrance -> HapticStudioSlider(
                            label = "Vibrance",
                            value = adjustments.vibrance,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.vibrance.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(vibrance = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(vibrance = 0f)) },
                        )
                        ColorTool.Saturation -> HapticStudioSlider(
                            label = "Saturation",
                            value = adjustments.saturation,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${adjustments.saturation.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(saturation = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(saturation = 0f)) },
                        )
                    }
                }

                EditorCategory.Transform -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StudioChip(
                            label = "Rotate 90°",
                            active = false,
                            onClick = {
                                performSliderTick(view, strongDetent = true)
                                onRotate90()
                            },
                            modifier = Modifier.weight(1f),
                        )
                        StudioChip(
                            label = "Flip H",
                            active = adjustments.flipH,
                            onClick = {
                                performSliderTick(view, strongDetent = true)
                                onAdjustmentsChange(adjustments.copy(flipH = !adjustments.flipH))
                            },
                            modifier = Modifier.weight(1f),
                        )
                        StudioChip(
                            label = "Flip V",
                            active = adjustments.flipV,
                            onClick = {
                                performSliderTick(view, strongDetent = true)
                                onAdjustmentsChange(adjustments.copy(flipV = !adjustments.flipV))
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    HapticStudioSlider(
                        label = "Vignette",
                        value = adjustments.vignette,
                        range = -100f..100f,
                        stepSize = 1f,
                        displayValue = "${adjustments.vignette.roundToInt()}",
                        onChange = { onAdjustmentsChange(adjustments.copy(vignette = it)) },
                        onReset = { onAdjustmentsChange(adjustments.copy(vignette = 0f)) },
                    )
                }
            }

            // Row 3: Bottom Category Switcher Pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditorCategory.entries.forEach { tab ->
                    val selected = tab == activeCategory
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(OneUiShapes.Capsule)
                            .background(if (selected) Color(0xFF3E91FF).copy(alpha = 0.28f) else Color(0x16FFFFFF))
                            .clickable {
                                performSliderTick(view, strongDetent = false)
                                activeCategory = tab
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) Color(0xFF8CC0FF) else Color(0xFFC8C8CE),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HapticStudioSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    stepSize: Float,
    displayValue: String,
    onChange: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val view = LocalView.current
    var lastTickBucket by remember(label) { mutableIntStateOf((value / stepSize).roundToInt()) }
    // Sticky magnetic deadzone around 0 (~3.5% of total span) so returning to 0 feels crisp and effortless.
    val zeroStickyHalfWidth = remember(range) { (range.endInclusive - range.start) * 0.035f }
    val hasZeroCenter = range.start < 0f && range.endInclusive > 0f

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$label  (tap to reset)",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFB8B8BE),
                modifier = Modifier
                    .weight(1f)
                    .clickable {
                        performSliderTick(view, strongDetent = true)
                        lastTickBucket = 0
                        onReset()
                    },
            )
            Text(
                text = displayValue,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (value != 0f) Color(0xFF82B8FF) else Color(0xFF8E8E93),
            )
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(34.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (hasZeroCenter) {
                // Visual magnetic-zero center notch
                Box(
                    modifier = Modifier
                        .height(14.dp)
                        .widthIn(min = 2.dp, max = 2.dp)
                        .background(if (value == 0f) Color(0xFF82B8FF) else Color(0x55FFFFFF)),
                )
            }
            Slider(
                value = value,
                onValueChange = { raw ->
                    val snapped: Float
                    val snappedBucket: Int
                    if (hasZeroCenter && kotlin.math.abs(raw) <= zeroStickyHalfWidth) {
                        // Magnetically stick to 0 inside the sticky zone
                        snapped = 0f
                        snappedBucket = 0
                    } else {
                        snappedBucket = (raw / stepSize).roundToInt()
                        snapped = (snappedBucket * stepSize).coerceIn(range.start, range.endInclusive)
                    }
                    if (snappedBucket != lastTickBucket) {
                        val hitZero = snappedBucket == 0
                        performSliderTick(view, strongDetent = hitZero)
                        lastTickBucket = snappedBucket
                    }
                    onChange(snapped)
                },
                valueRange = range,
                colors = SliderDefaults.colors(
                    thumbColor = if (value == 0f && hasZeroCenter) Color(0xFF82B8FF) else Color.White,
                    activeTrackColor = Color(0xFF3E91FF),
                    inactiveTrackColor = Color(0x33FFFFFF),
                ),
                modifier = Modifier.fillMaxWidth().height(34.dp),
            )
        }
    }
}

@Composable
private fun ToolPill(
    label: String,
    valueBadge: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(OneUiShapes.Capsule)
            .background(if (selected) Color(0xFF3E91FF).copy(alpha = 0.28f) else Color(0x18FFFFFF))
            .border(1.dp, if (selected) Color(0xFF5CA8FF) else Color(0x1EFFFFFF), OneUiShapes.Capsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else Color(0xFFD0D0D6),
            maxLines = 1,
        )
        if (valueBadge != null) {
            Text(
                text = valueBadge,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF82B8FF),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun HistogramView(
    histogram: RgbHistogram,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val bins = histogram.luma.size
        if (bins < 2) return@Canvas
        val w = size.width
        val h = size.height
        val step = w / (bins - 1).toFloat()

        fun drawChannel(data: FloatArray, color: Color) {
            val path = Path()
            for (i in 0 until bins) {
                val x = i * step
                val y = h - (data[i].coerceIn(0f, 1f) * (h - 2f))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = color, style = Stroke(width = 1.5f, cap = StrokeCap.Round))
        }

        drawLine(Color(0x22FFFFFF), Offset(w / 2f, 0f), Offset(w / 2f, h), strokeWidth = 1f)
        drawChannel(histogram.red, Color(0xBBFF5C5C))
        drawChannel(histogram.green, Color(0xBB5CE67A))
        drawChannel(histogram.blue, Color(0xBB5CA8FF))
        drawChannel(histogram.luma, Color(0x99FFFFFF))
    }
}

@Composable
private fun StudioChip(
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(30.dp)
            .clip(OneUiShapes.Capsule)
            .background(
                when {
                    !enabled -> Color(0x10FFFFFF)
                    active -> Color(0xFF3E91FF)
                    else -> Color(0x24FFFFFF)
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) Color.White else Color(0x66FFFFFF),
            maxLines = 1,
        )
    }
}

@Composable
private fun PresetPill(
    label: String,
    active: Boolean,
    accent: Color = Color(0xFF3E91FF),
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(OneUiShapes.Capsule)
            .background(if (active) accent.copy(alpha = 0.30f) else Color(0x1EFFFFFF))
            .border(1.dp, if (active) accent else Color(0x22FFFFFF), OneUiShapes.Capsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) Color.White else Color(0xFFE0E0E4),
            maxLines = 1,
        )
    }
}
