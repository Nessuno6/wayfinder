// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.data.PhotoAdjustments
import com.droid.wayfinder.data.PhotoEditorEngine
import com.droid.wayfinder.data.PhotoExportFormat
import com.droid.wayfinder.data.RgbHistogram
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlin.math.roundToInt

private enum class EditorTab(val label: String) {
    Presets("Presets"),
    Light("Light"),
    Color("Color"),
    Transform("FX & Flip"),
}

/**
 * Collapsible One UI 9 dark frosted-glass RAW / Photo Editor Studio panel.
 * Supports live RGB histogram, 1-tap RAW & film presets, Auto-Enhance, Light/Tone & Color sliders,
 * Before/After compare toggle, Rotate/Flip, and non-destructive export.
 */
@Composable
fun PhotoEditorStudioPanel(
    adjustments: PhotoAdjustments,
    histogram: RgbHistogram?,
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
    var activeTab by remember { mutableStateOf(EditorTab.Light) }
    var saveMenuOpen by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = Color(0xE817171B),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(26.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top Studio Header: Histogram + Compare / Reset / Save Copy
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (histogram != null) {
                    HistogramView(
                        histogram = histogram,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0E0E11))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                } else {
                    Text(
                        text = "RAW Studio",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                    )
                }

                StudioChip(
                    label = if (compareOriginal) "Original" else "Compare",
                    active = compareOriginal,
                    onClick = onToggleCompare,
                )
                StudioChip(
                    label = "Reset",
                    active = false,
                    enabled = !adjustments.isIdentity,
                    onClick = onReset,
                )
                if (canSave) {
                    Box {
                        StudioChip(
                            label = if (exporting) "Saving…" else "Save copy",
                            active = true,
                            enabled = !exporting,
                            onClick = { saveMenuOpen = true },
                        )
                        DropdownMenu(expanded = saveMenuOpen, onDismissRequest = { saveMenuOpen = false }) {
                            PhotoExportFormat.entries.forEach { fmt ->
                                DropdownMenuItem(
                                    text = { Text("Save edited copy as ${fmt.label}") },
                                    onClick = {
                                        saveMenuOpen = false
                                        onSaveCopy(fmt)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Category Pill Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditorTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(OneUiShapes.Capsule)
                            .background(if (selected) Color(0xFF3E91FF).copy(alpha = 0.28f) else Color(0x18FFFFFF))
                            .clickable { activeTab = tab },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) Color(0xFF8CC0FF) else Color(0xFFD0D0D4),
                            maxLines = 1,
                        )
                    }
                }
            }

            // Active Tab Controls
            when (activeTab) {
                EditorTab.Presets -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PresetPill("Auto", active = false, accent = Color(0xFFFFC25C), onClick = onAutoEnhance)
                        PhotoEditorEngine.PRESETS.forEach { preset ->
                            val isActive = adjustments == preset.adjustments
                            PresetPill(
                                label = preset.label,
                                active = isActive,
                                onClick = { onAdjustmentsChange(preset.adjustments) },
                            )
                        }
                    }
                }

                EditorTab.Light -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 185.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        StudioSlider(
                            label = "Exposure",
                            value = adjustments.exposureEv,
                            range = -3f..3f,
                            displayValue = "${if (adjustments.exposureEv >= 0) "+" else ""}${"%.2f".format(adjustments.exposureEv)} EV",
                            onChange = { onAdjustmentsChange(adjustments.copy(exposureEv = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(exposureEv = 0f)) },
                        )
                        StudioSlider(
                            label = "Contrast",
                            value = adjustments.contrast,
                            range = -100f..100f,
                            displayValue = "${adjustments.contrast.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(contrast = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(contrast = 0f)) },
                        )
                        StudioSlider(
                            label = "Highlights",
                            value = adjustments.highlights,
                            range = -100f..100f,
                            displayValue = "${adjustments.highlights.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(highlights = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(highlights = 0f)) },
                        )
                        StudioSlider(
                            label = "Shadows",
                            value = adjustments.shadows,
                            range = -100f..100f,
                            displayValue = "${adjustments.shadows.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(shadows = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(shadows = 0f)) },
                        )
                        StudioSlider(
                            label = "Whites",
                            value = adjustments.whites,
                            range = -100f..100f,
                            displayValue = "${adjustments.whites.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(whites = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(whites = 0f)) },
                        )
                        StudioSlider(
                            label = "Blacks",
                            value = adjustments.blacks,
                            range = -100f..100f,
                            displayValue = "${adjustments.blacks.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(blacks = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(blacks = 0f)) },
                        )
                    }
                }

                EditorTab.Color -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 185.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        StudioSlider(
                            label = "Temperature",
                            value = adjustments.temperature,
                            range = -100f..100f,
                            displayValue = "${adjustments.temperature.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(temperature = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(temperature = 0f)) },
                        )
                        StudioSlider(
                            label = "Tint",
                            value = adjustments.tint,
                            range = -100f..100f,
                            displayValue = "${adjustments.tint.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(tint = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(tint = 0f)) },
                        )
                        StudioSlider(
                            label = "Vibrance",
                            value = adjustments.vibrance,
                            range = -100f..100f,
                            displayValue = "${adjustments.vibrance.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(vibrance = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(vibrance = 0f)) },
                        )
                        StudioSlider(
                            label = "Saturation",
                            value = adjustments.saturation,
                            range = -100f..100f,
                            displayValue = "${adjustments.saturation.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(saturation = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(saturation = 0f)) },
                        )
                    }
                }

                EditorTab.Transform -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioSlider(
                            label = "Vignette",
                            value = adjustments.vignette,
                            range = -100f..100f,
                            displayValue = "${adjustments.vignette.roundToInt()}",
                            onChange = { onAdjustmentsChange(adjustments.copy(vignette = it)) },
                            onReset = { onAdjustmentsChange(adjustments.copy(vignette = 0f)) },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudioChip("Rotate 90°", active = false, onClick = onRotate90, modifier = Modifier.weight(1f))
                            StudioChip(
                                "Flip H",
                                active = adjustments.flipH,
                                onClick = { onAdjustmentsChange(adjustments.copy(flipH = !adjustments.flipH)) },
                                modifier = Modifier.weight(1f),
                            )
                            StudioChip(
                                "Flip V",
                                active = adjustments.flipV,
                                onClick = { onAdjustmentsChange(adjustments.copy(flipV = !adjustments.flipV)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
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
            drawPath(path, color = color, style = Stroke(width = 1.6f, cap = StrokeCap.Round))
        }

        // Faint mid-gray guide
        drawLine(Color(0x22FFFFFF), Offset(w / 2f, 0f), Offset(w / 2f, h), strokeWidth = 1f)
        drawChannel(histogram.red, Color(0xBBFF5C5C))
        drawChannel(histogram.green, Color(0xBB5CE67A))
        drawChannel(histogram.blue, Color(0xBB5CA8FF))
        drawChannel(histogram.luma, Color(0x99FFFFFF))
    }
}

@Composable
private fun StudioSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    displayValue: String,
    onChange: (Float) -> Unit,
    onReset: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFE4E4E7),
                modifier = Modifier.weight(1f).clickable(onClick = onReset),
            )
            Text(
                text = displayValue,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (value != 0f) Color(0xFF82B8FF) else Color(0xFF8E8E93),
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color(0xFF3E91FF),
                inactiveTrackColor = Color(0x33FFFFFF),
            ),
            modifier = Modifier.fillMaxWidth().height(28.dp),
        )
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
            .height(32.dp)
            .clip(OneUiShapes.Capsule)
            .background(
                when {
                    !enabled -> Color(0x10FFFFFF)
                    active -> Color(0xFF3E91FF)
                    else -> Color(0x24FFFFFF)
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp),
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
            .height(36.dp)
            .clip(OneUiShapes.Capsule)
            .background(if (active) accent.copy(alpha = 0.30f) else Color(0x1EFFFFFF))
            .border(1.dp, if (active) accent else Color(0x22FFFFFF), OneUiShapes.Capsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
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
