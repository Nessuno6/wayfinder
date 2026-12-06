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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.droid.wayfinder.data.CropAspect
import com.droid.wayfinder.data.HSL_CHANNEL_LABELS
import com.droid.wayfinder.data.NeuralPhotoEngine
import com.droid.wayfinder.data.NeuralSceneAnalysis
import com.droid.wayfinder.data.NeuralStylePreset
import com.droid.wayfinder.data.PhotoAdjustments
import com.droid.wayfinder.data.PhotoEditorEngine
import com.droid.wayfinder.data.PhotoExportFormat
import com.droid.wayfinder.data.RgbHistogram
import com.droid.wayfinder.data.SkyPreset
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlin.math.abs
import kotlin.math.roundToInt

enum class StudioMode {
    /** Standard RAW / Photo editing: Presets, Light, Color, FX & Flip. */
    Edit,
    /** Galaxy AI / Computational Studio: Relight, Sky Replacement, Neural Filters, Optics. */
    Ai,
}

private enum class EditorCategory(val label: String, val mode: StudioMode) {
    Presets("Presets", StudioMode.Edit),
    Light("Light", StudioMode.Edit),
    Color("Color", StudioMode.Edit),
    HslCurve("HSL/Curve", StudioMode.Edit),
    Transform("Crop/FX", StudioMode.Edit),
    Relight("Relight", StudioMode.Ai),
    Sky("Sky", StudioMode.Ai),
    Neural("Neural", StudioMode.Ai),
    Optics("Optics", StudioMode.Ai),
    Eraser("Eraser", StudioMode.Ai),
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

private enum class RelightTool(val label: String) {
    Strength("Strength"),
    PosX("Light X"),
    PosY("Light Y"),
    Radius("Radius"),
    Warmth("Warmth"),
}

private enum class NeuralTool(val label: String) {
    SkinSmooth("Skin"),
    PortraitGlow("Glow"),
    Colorize("Colorize"),
    Makeup("Makeup"),
    Style("Style"),
}

private enum class OpticsTool(val label: String) {
    LensBlur("Lens Blur"),
    FocusY("Focus"),
    Sharpen("Sharpen"),
    Denoise("Denoise"),
}

private fun performSliderTick(view: View, strongDetent: Boolean = false) {
    if (strongDetent) {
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
 * Adaptive One UI 9 RAW & Computational Photo Studio:
 * - On **Tablets (`sidePanelMode = true`)**: docks cleanly on the RIGHT side with full scrollable sliders.
 * - On **Phones (`sidePanelMode = false`)**: docks cleanly at the BOTTOM with a single active slider so
 *   the photo keeps maximum unobstructed room above.
 * Supports Relight, Sky Replacement, Neural Filters, Lens Blur / Sharpen / Denoise, HDR & magnetic 0 haptics.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhotoEditorStudioPanel(
    studioMode: StudioMode,
    onStudioModeChange: (StudioMode) -> Unit,
    adjustments: PhotoAdjustments,
    histogram: RgbHistogram?,
    sceneAnalysis: NeuralSceneAnalysis? = null,
    analyzingScene: Boolean = false,
    isHdr: Boolean,
    sidePanelMode: Boolean,
    compareOriginal: Boolean,
    exporting: Boolean,
    canSave: Boolean,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    eraserActive: Boolean = false,
    eraserStrokeCount: Int = 0,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onToggleEraser: (Boolean) -> Unit = {},
    onToggleRelight: (Boolean) -> Unit = {},
    onApplyEraser: () -> Unit = {},
    onClearEraser: () -> Unit = {},
    onAdjustmentsChange: (PhotoAdjustments) -> Unit,
    onAutoEnhance: () -> Unit,
    onRotate90: () -> Unit,
    onToggleCompare: () -> Unit,
    onReset: () -> Unit,
    onSaveCopy: (PhotoExportFormat) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val visibleCategories = remember(studioMode) { EditorCategory.entries.filter { it.mode == studioMode } }
    var activeCategory by remember(studioMode) {
        mutableStateOf(if (studioMode == StudioMode.Ai) EditorCategory.Relight else EditorCategory.Light)
    }
    var activeLightTool by remember { mutableStateOf(LightTool.Exposure) }
    var activeColorTool by remember { mutableStateOf(ColorTool.Temperature) }
    var activeHslChannel by remember { mutableIntStateOf(0) }
    var activeRelightTool by remember { mutableStateOf(RelightTool.Strength) }
    var activeNeuralTool by remember { mutableStateOf(NeuralTool.SkinSmooth) }
    var activeOpticsTool by remember { mutableStateOf(OpticsTool.LensBlur) }
    var saveMenuOpen by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(activeCategory, studioMode) {
        onToggleEraser(studioMode == StudioMode.Ai && activeCategory == EditorCategory.Eraser)
        onToggleRelight(studioMode == StudioMode.Ai && activeCategory == EditorCategory.Relight)
    }

    val panelShape = if (sidePanelMode) {
        RoundedCornerShape(26.dp)
    } else {
        RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 22.dp, bottomEnd = 22.dp)
    }

    Surface(
        modifier = modifier
            .then(if (sidePanelMode) Modifier.fillMaxHeight() else Modifier.widthIn(max = 600.dp).fillMaxWidth()),
        shape = panelShape,
        color = Color(0xF0151519),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (sidePanelMode) Modifier.fillMaxHeight() else Modifier)
                .border(1.dp, Color(0x26FFFFFF), panelShape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header Row: Clean unified bar (Tablet side panel keeps full mode switcher + histogram; Phone combines compact Edit/AI + contextual actions)
            if (sidePanelMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0x16FFFFFF))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ModeSegmentPill(
                        iconRes = OneUiIcons.ColorBrush,
                        label = "Edit",
                        selected = studioMode == StudioMode.Edit,
                        accent = Color(0xFF3E91FF),
                        onClick = { performSliderTick(view, true); onStudioModeChange(StudioMode.Edit) },
                        modifier = Modifier.weight(1f),
                    )
                    ModeSegmentPill(
                        iconRes = OneUiIcons.GalaxyAi,
                        label = "AI Studio",
                        selected = studioMode == StudioMode.Ai,
                        accent = Color(0xFF8C7BFF),
                        onClick = { performSliderTick(view, true); onStudioModeChange(StudioMode.Ai) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (studioMode == StudioMode.Ai && analyzingScene) {
                    Text(
                        text = "Analyzing scene…",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFB5A6FF),
                        maxLines = 1,
                    )
                }
                if (histogram != null) {
                    HistogramView(
                        histogram = histogram,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0C0C0F))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (canUndo) {
                        StudioChip(label = "↶", active = false, onClick = { performSliderTick(view, false); onUndo() })
                    }
                    if (canRedo) {
                        StudioChip(label = "↷", active = false, onClick = { performSliderTick(view, false); onRedo() })
                    }
                    if (!adjustments.isIdentity) {
                        StudioChip(
                            label = if (compareOriginal) "Original" else "Compare",
                            active = compareOriginal,
                            onClick = { performSliderTick(view, true); onToggleCompare() },
                            modifier = Modifier.weight(1f),
                        )
                        StudioChip(
                            label = "Reset",
                            active = false,
                            onClick = { performSliderTick(view, true); onReset() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (canSave) {
                        Box(Modifier.weight(1f)) {
                            StudioChip(
                                label = if (exporting) "Saving…" else "Save",
                                active = true,
                                enabled = !exporting,
                                onClick = { performSliderTick(view, true); saveMenuOpen = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SaveCopyDropdown(saveMenuOpen, isHdr, onDismiss = { saveMenuOpen = false }) { fmt ->
                                saveMenuOpen = false
                                performSliderTick(view, true)
                                onSaveCopy(fmt)
                            }
                        }
                    }
                }
            } else {
                // Phone: Single clean header row — compact Edit | AI pill on left, contextual actions + Save on right
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(OneUiShapes.Capsule)
                            .background(Color(0x16FFFFFF))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ModeSegmentPill(
                            iconRes = OneUiIcons.ColorBrush,
                            label = "Edit",
                            selected = studioMode == StudioMode.Edit,
                            accent = Color(0xFF3E91FF),
                            onClick = { performSliderTick(view, true); onStudioModeChange(StudioMode.Edit) },
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                        ModeSegmentPill(
                            iconRes = OneUiIcons.GalaxyAi,
                            label = "AI",
                            selected = studioMode == StudioMode.Ai,
                            accent = Color(0xFF8C7BFF),
                            onClick = { performSliderTick(view, true); onStudioModeChange(StudioMode.Ai) },
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        if (studioMode == StudioMode.Ai && analyzingScene) {
                            Text(
                                text = "Analyzing…",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFFB5A6FF),
                                maxLines = 1,
                            )
                        }
                    }
                    if (canUndo) {
                        StudioChip(
                            label = "↶",
                            active = false,
                            onClick = { performSliderTick(view, false); onUndo() },
                        )
                    }
                    if (canRedo) {
                        StudioChip(
                            label = "↷",
                            active = false,
                            onClick = { performSliderTick(view, false); onRedo() },
                        )
                    }
                    if (!adjustments.isIdentity) {
                        StudioChip(
                            label = if (compareOriginal) "Orig" else "Cmp",
                            active = compareOriginal,
                            onClick = { performSliderTick(view, true); onToggleCompare() },
                        )
                        StudioChip(
                            label = "Reset",
                            active = false,
                            onClick = { performSliderTick(view, true); onReset() },
                        )
                    }
                    if (canSave) {
                        Box {
                            StudioChip(
                                label = if (exporting) "…" else "Save",
                                active = true,
                                enabled = !exporting,
                                onClick = { performSliderTick(view, true); saveMenuOpen = true },
                            )
                            SaveCopyDropdown(saveMenuOpen, isHdr, onDismiss = { saveMenuOpen = false }) { fmt ->
                                saveMenuOpen = false
                                performSliderTick(view, true)
                                onSaveCopy(fmt)
                            }
                        }
                    }
                }
            }

            // Category Switcher (top on Tablet right dock, bottom on Phone dock)
            if (sidePanelMode) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    visibleCategories.forEach { tab ->
                        CategoryPill(
                            label = tab.label,
                            selected = tab == activeCategory,
                            accent = if (studioMode == StudioMode.Ai) Color(0xFF8C7BFF) else Color(0xFF3E91FF),
                        ) {
                            performSliderTick(view, false)
                            activeCategory = tab
                        }
                    }
                }
            }

            // Active Controls Body
            val controlsMod = if (sidePanelMode) {
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxWidth()
            }

            Column(modifier = controlsMod, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (activeCategory) {
                    EditorCategory.Presets -> {
                        if (sidePanelMode) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PresetPill("Auto", active = false, accent = Color(0xFFFFC25C)) {
                                    performSliderTick(view, true); onAutoEnhance()
                                }
                                PhotoEditorEngine.PRESETS.forEach { preset ->
                                    PresetPill(preset.label, active = adjustments == preset.adjustments) {
                                        performSliderTick(view, true); onAdjustmentsChange(preset.adjustments)
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PresetPill("Auto", active = false, accent = Color(0xFFFFC25C)) {
                                    performSliderTick(view, true); onAutoEnhance()
                                }
                                PhotoEditorEngine.PRESETS.forEach { preset ->
                                    PresetPill(preset.label, active = adjustments == preset.adjustments) {
                                        performSliderTick(view, true); onAdjustmentsChange(preset.adjustments)
                                    }
                                }
                            }
                        }
                    }

                    EditorCategory.Light -> {
                        if (sidePanelMode) {
                            HapticStudioSlider("Exposure", adjustments.exposureEv, -3f..3f, 0.05f, "${if (adjustments.exposureEv >= 0) "+" else ""}${"%.2f".format(adjustments.exposureEv)} EV", { onAdjustmentsChange(adjustments.copy(exposureEv = it)) }, { onAdjustmentsChange(adjustments.copy(exposureEv = 0f)) })
                            HapticStudioSlider("Contrast", adjustments.contrast, -100f..100f, 1f, "${adjustments.contrast.roundToInt()}", { onAdjustmentsChange(adjustments.copy(contrast = it)) }, { onAdjustmentsChange(adjustments.copy(contrast = 0f)) })
                            HapticStudioSlider("Highlights", adjustments.highlights, -100f..100f, 1f, "${adjustments.highlights.roundToInt()}", { onAdjustmentsChange(adjustments.copy(highlights = it)) }, { onAdjustmentsChange(adjustments.copy(highlights = 0f)) })
                            HapticStudioSlider("Shadows", adjustments.shadows, -100f..100f, 1f, "${adjustments.shadows.roundToInt()}", { onAdjustmentsChange(adjustments.copy(shadows = it)) }, { onAdjustmentsChange(adjustments.copy(shadows = 0f)) })
                            HapticStudioSlider("Whites", adjustments.whites, -100f..100f, 1f, "${adjustments.whites.roundToInt()}", { onAdjustmentsChange(adjustments.copy(whites = it)) }, { onAdjustmentsChange(adjustments.copy(whites = 0f)) })
                            HapticStudioSlider("Blacks", adjustments.blacks, -100f..100f, 1f, "${adjustments.blacks.roundToInt()}", { onAdjustmentsChange(adjustments.copy(blacks = it)) }, { onAdjustmentsChange(adjustments.copy(blacks = 0f)) })
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                    ToolPill(tool.label, badge, tool == activeLightTool) {
                                        performSliderTick(view, false); activeLightTool = tool
                                    }
                                }
                            }
                            when (activeLightTool) {
                                LightTool.Exposure -> HapticStudioSlider("Exposure", adjustments.exposureEv, -3f..3f, 0.05f, "${if (adjustments.exposureEv >= 0) "+" else ""}${"%.2f".format(adjustments.exposureEv)} EV", { onAdjustmentsChange(adjustments.copy(exposureEv = it)) }, { onAdjustmentsChange(adjustments.copy(exposureEv = 0f)) })
                                LightTool.Contrast -> HapticStudioSlider("Contrast", adjustments.contrast, -100f..100f, 1f, "${adjustments.contrast.roundToInt()}", { onAdjustmentsChange(adjustments.copy(contrast = it)) }, { onAdjustmentsChange(adjustments.copy(contrast = 0f)) })
                                LightTool.Highlights -> HapticStudioSlider("Highlights", adjustments.highlights, -100f..100f, 1f, "${adjustments.highlights.roundToInt()}", { onAdjustmentsChange(adjustments.copy(highlights = it)) }, { onAdjustmentsChange(adjustments.copy(highlights = 0f)) })
                                LightTool.Shadows -> HapticStudioSlider("Shadows", adjustments.shadows, -100f..100f, 1f, "${adjustments.shadows.roundToInt()}", { onAdjustmentsChange(adjustments.copy(shadows = it)) }, { onAdjustmentsChange(adjustments.copy(shadows = 0f)) })
                                LightTool.Whites -> HapticStudioSlider("Whites", adjustments.whites, -100f..100f, 1f, "${adjustments.whites.roundToInt()}", { onAdjustmentsChange(adjustments.copy(whites = it)) }, { onAdjustmentsChange(adjustments.copy(whites = 0f)) })
                                LightTool.Blacks -> HapticStudioSlider("Blacks", adjustments.blacks, -100f..100f, 1f, "${adjustments.blacks.roundToInt()}", { onAdjustmentsChange(adjustments.copy(blacks = it)) }, { onAdjustmentsChange(adjustments.copy(blacks = 0f)) })
                            }
                        }
                    }

                    EditorCategory.Color -> {
                        if (sidePanelMode) {
                            HapticStudioSlider("Temperature", adjustments.temperature, -100f..100f, 1f, "${adjustments.temperature.roundToInt()}", { onAdjustmentsChange(adjustments.copy(temperature = it)) }, { onAdjustmentsChange(adjustments.copy(temperature = 0f)) })
                            HapticStudioSlider("Tint", adjustments.tint, -100f..100f, 1f, "${adjustments.tint.roundToInt()}", { onAdjustmentsChange(adjustments.copy(tint = it)) }, { onAdjustmentsChange(adjustments.copy(tint = 0f)) })
                            HapticStudioSlider("Vibrance", adjustments.vibrance, -100f..100f, 1f, "${adjustments.vibrance.roundToInt()}", { onAdjustmentsChange(adjustments.copy(vibrance = it)) }, { onAdjustmentsChange(adjustments.copy(vibrance = 0f)) })
                            HapticStudioSlider("Saturation", adjustments.saturation, -100f..100f, 1f, "${adjustments.saturation.roundToInt()}", { onAdjustmentsChange(adjustments.copy(saturation = it)) }, { onAdjustmentsChange(adjustments.copy(saturation = 0f)) })
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ColorTool.entries.forEach { tool ->
                                    val v = when (tool) {
                                        ColorTool.Temperature -> adjustments.temperature
                                        ColorTool.Tint -> adjustments.tint
                                        ColorTool.Vibrance -> adjustments.vibrance
                                        ColorTool.Saturation -> adjustments.saturation
                                    }.roundToInt()
                                    ToolPill(tool.label, if (v != 0) "$v" else null, tool == activeColorTool) {
                                        performSliderTick(view, false); activeColorTool = tool
                                    }
                                }
                            }
                            when (activeColorTool) {
                                ColorTool.Temperature -> HapticStudioSlider("Temperature", adjustments.temperature, -100f..100f, 1f, "${adjustments.temperature.roundToInt()}", { onAdjustmentsChange(adjustments.copy(temperature = it)) }, { onAdjustmentsChange(adjustments.copy(temperature = 0f)) })
                                ColorTool.Tint -> HapticStudioSlider("Tint", adjustments.tint, -100f..100f, 1f, "${adjustments.tint.roundToInt()}", { onAdjustmentsChange(adjustments.copy(tint = it)) }, { onAdjustmentsChange(adjustments.copy(tint = 0f)) })
                                ColorTool.Vibrance -> HapticStudioSlider("Vibrance", adjustments.vibrance, -100f..100f, 1f, "${adjustments.vibrance.roundToInt()}", { onAdjustmentsChange(adjustments.copy(vibrance = it)) }, { onAdjustmentsChange(adjustments.copy(vibrance = 0f)) })
                                ColorTool.Saturation -> HapticStudioSlider("Saturation", adjustments.saturation, -100f..100f, 1f, "${adjustments.saturation.roundToInt()}", { onAdjustmentsChange(adjustments.copy(saturation = it)) }, { onAdjustmentsChange(adjustments.copy(saturation = 0f)) })
                            }
                        }
                    }

                    EditorCategory.Relight -> {
                        fun withAutoRelight(block: PhotoAdjustments.() -> PhotoAdjustments) {
                            val base = if (adjustments.relightStrength <= 0f) adjustments.copy(relightStrength = 60f) else adjustments
                            onAdjustmentsChange(base.block())
                        }
                        if (sidePanelMode) {
                            HapticStudioSlider("Relight Strength", adjustments.relightStrength, 0f..100f, 1f, "${adjustments.relightStrength.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(relightStrength = it)) }, { onAdjustmentsChange(adjustments.copy(relightStrength = 0f)) })
                            HapticStudioSlider("Light Position X", adjustments.relightX, -100f..100f, 1f, "${adjustments.relightX.roundToInt()}", { v -> withAutoRelight { copy(relightX = v) } }, { onAdjustmentsChange(adjustments.copy(relightX = 0f)) })
                            HapticStudioSlider("Light Position Y", adjustments.relightY, -100f..100f, 1f, "${adjustments.relightY.roundToInt()}", { v -> withAutoRelight { copy(relightY = v) } }, { onAdjustmentsChange(adjustments.copy(relightY = -35f)) })
                            HapticStudioSlider("Light Spread", adjustments.relightRadius, 20f..100f, 1f, "${adjustments.relightRadius.roundToInt()}%", { v -> withAutoRelight { copy(relightRadius = v) } }, { onAdjustmentsChange(adjustments.copy(relightRadius = 55f)) })
                            HapticStudioSlider("Light Warmth", adjustments.relightWarmth, -100f..100f, 1f, "${adjustments.relightWarmth.roundToInt()}", { v -> withAutoRelight { copy(relightWarmth = v) } }, { onAdjustmentsChange(adjustments.copy(relightWarmth = 0f)) })
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                RelightTool.entries.forEach { tool ->
                                    val badge = if (tool == RelightTool.Strength && adjustments.relightStrength > 0f) "${adjustments.relightStrength.roundToInt()}%" else null
                                    ToolPill(tool.label, badge, tool == activeRelightTool) {
                                        performSliderTick(view, false); activeRelightTool = tool
                                    }
                                }
                            }
                            when (activeRelightTool) {
                                RelightTool.Strength -> HapticStudioSlider("Relight Strength", adjustments.relightStrength, 0f..100f, 1f, "${adjustments.relightStrength.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(relightStrength = it)) }, { onAdjustmentsChange(adjustments.copy(relightStrength = 0f)) })
                                RelightTool.PosX -> HapticStudioSlider("Light Position X", adjustments.relightX, -100f..100f, 1f, "${adjustments.relightX.roundToInt()}", { v -> withAutoRelight { copy(relightX = v) } }, { onAdjustmentsChange(adjustments.copy(relightX = 0f)) })
                                RelightTool.PosY -> HapticStudioSlider("Light Position Y", adjustments.relightY, -100f..100f, 1f, "${adjustments.relightY.roundToInt()}", { v -> withAutoRelight { copy(relightY = v) } }, { onAdjustmentsChange(adjustments.copy(relightY = -35f)) })
                                RelightTool.Radius -> HapticStudioSlider("Light Spread", adjustments.relightRadius, 20f..100f, 1f, "${adjustments.relightRadius.roundToInt()}%", { v -> withAutoRelight { copy(relightRadius = v) } }, { onAdjustmentsChange(adjustments.copy(relightRadius = 55f)) })
                                RelightTool.Warmth -> HapticStudioSlider("Light Warmth", adjustments.relightWarmth, -100f..100f, 1f, "${adjustments.relightWarmth.roundToInt()}", { v -> withAutoRelight { copy(relightWarmth = v) } }, { onAdjustmentsChange(adjustments.copy(relightWarmth = 0f)) })
                            }
                        }
                    }

                    EditorCategory.Sky -> {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SkyPreset.entries.forEach { sky ->
                                PresetPill(sky.label, active = adjustments.skyPreset == sky, accent = Color(0xFF5CE0FF)) {
                                    performSliderTick(view, true)
                                    onAdjustmentsChange(adjustments.copy(skyPreset = sky))
                                }
                            }
                        }
                        if (adjustments.skyPreset != SkyPreset.None) {
                            HapticStudioSlider("Sky Blend", adjustments.skyStrength, 0f..100f, 1f, "${adjustments.skyStrength.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(skyStrength = it)) }, { onAdjustmentsChange(adjustments.copy(skyStrength = 75f)) })
                            HapticStudioSlider("Scene Color Match", adjustments.skySceneMatch, 0f..100f, 1f, "${adjustments.skySceneMatch.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(skySceneMatch = it)) }, { onAdjustmentsChange(adjustments.copy(skySceneMatch = 50f)) })
                        } else {
                            Text("Choose a sky to replace and auto-match scene lighting.", fontSize = 11.sp, color = Color(0xFF9E9EA6))
                        }
                    }

                    EditorCategory.Neural -> {
                        if (sidePanelMode) {
                            HapticStudioSlider("Smart Skin Smooth", adjustments.skinSmooth, 0f..100f, 1f, "${adjustments.skinSmooth.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(skinSmooth = it)) }, { onAdjustmentsChange(adjustments.copy(skinSmooth = 0f)) })
                            HapticStudioSlider("Portrait Glow", adjustments.portraitGlow, 0f..100f, 1f, "${adjustments.portraitGlow.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(portraitGlow = it)) }, { onAdjustmentsChange(adjustments.copy(portraitGlow = 0f)) })
                            HapticStudioSlider("Colorize B&W", adjustments.colorizeBw, 0f..100f, 1f, "${adjustments.colorizeBw.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(colorizeBw = it)) }, { onAdjustmentsChange(adjustments.copy(colorizeBw = 0f)) })
                            HapticStudioSlider("Makeup / Warm Blush", adjustments.makeupBlush, 0f..100f, 1f, "${adjustments.makeupBlush.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(makeupBlush = it)) }, { onAdjustmentsChange(adjustments.copy(makeupBlush = 0f)) })
                            Text("Style Transfer", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB8B8BE))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                NeuralStylePreset.entries.forEach { st ->
                                    PresetPill(st.label, active = adjustments.stylePreset == st, accent = Color(0xFFB87BFF)) {
                                        performSliderTick(view, true)
                                        onAdjustmentsChange(adjustments.copy(stylePreset = st))
                                    }
                                }
                            }
                            if (adjustments.stylePreset != NeuralStylePreset.None) {
                                HapticStudioSlider("Style Intensity", adjustments.styleStrength, 0f..100f, 1f, "${adjustments.styleStrength.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(styleStrength = it)) }, { onAdjustmentsChange(adjustments.copy(styleStrength = 70f)) })
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                NeuralTool.entries.forEach { tool ->
                                    val badge = when (tool) {
                                        NeuralTool.SkinSmooth -> adjustments.skinSmooth.roundToInt().takeIf { it > 0 }?.let { "$it%" }
                                        NeuralTool.PortraitGlow -> adjustments.portraitGlow.roundToInt().takeIf { it > 0 }?.let { "$it%" }
                                        NeuralTool.Colorize -> adjustments.colorizeBw.roundToInt().takeIf { it > 0 }?.let { "$it%" }
                                        NeuralTool.Makeup -> adjustments.makeupBlush.roundToInt().takeIf { it > 0 }?.let { "$it%" }
                                        NeuralTool.Style -> adjustments.stylePreset.takeIf { it != NeuralStylePreset.None }?.label
                                    }
                                    ToolPill(tool.label, badge, tool == activeNeuralTool) {
                                        performSliderTick(view, false); activeNeuralTool = tool
                                    }
                                }
                            }
                            when (activeNeuralTool) {
                                NeuralTool.SkinSmooth -> HapticStudioSlider("Smart Skin Smooth", adjustments.skinSmooth, 0f..100f, 1f, "${adjustments.skinSmooth.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(skinSmooth = it)) }, { onAdjustmentsChange(adjustments.copy(skinSmooth = 0f)) })
                                NeuralTool.PortraitGlow -> HapticStudioSlider("Portrait Glow", adjustments.portraitGlow, 0f..100f, 1f, "${adjustments.portraitGlow.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(portraitGlow = it)) }, { onAdjustmentsChange(adjustments.copy(portraitGlow = 0f)) })
                                NeuralTool.Colorize -> HapticStudioSlider("Colorize B&W", adjustments.colorizeBw, 0f..100f, 1f, "${adjustments.colorizeBw.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(colorizeBw = it)) }, { onAdjustmentsChange(adjustments.copy(colorizeBw = 0f)) })
                                NeuralTool.Makeup -> HapticStudioSlider("Makeup / Warm Blush", adjustments.makeupBlush, 0f..100f, 1f, "${adjustments.makeupBlush.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(makeupBlush = it)) }, { onAdjustmentsChange(adjustments.copy(makeupBlush = 0f)) })
                                NeuralTool.Style -> {
                                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        NeuralStylePreset.entries.forEach { st ->
                                            PresetPill(st.label, active = adjustments.stylePreset == st, accent = Color(0xFFB87BFF)) {
                                                performSliderTick(view, true)
                                                onAdjustmentsChange(adjustments.copy(stylePreset = st))
                                            }
                                        }
                                    }
                                    if (adjustments.stylePreset != NeuralStylePreset.None) {
                                        HapticStudioSlider("Style Intensity", adjustments.styleStrength, 0f..100f, 1f, "${adjustments.styleStrength.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(styleStrength = it)) }, { onAdjustmentsChange(adjustments.copy(styleStrength = 70f)) })
                                    }
                                }
                            }
                        }
                    }

                    EditorCategory.Optics -> {
                        fun onFocusYChange(v: Float) {
                            val base = if (adjustments.lensBlur <= 0f) adjustments.copy(lensBlur = 50f) else adjustments
                            onAdjustmentsChange(base.copy(focusY = v))
                        }
                        if (sidePanelMode) {
                            HapticStudioSlider("Lens Blur (Depth)", adjustments.lensBlur, 0f..100f, 1f, "${adjustments.lensBlur.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(lensBlur = it)) }, { onAdjustmentsChange(adjustments.copy(lensBlur = 0f)) })
                            HapticStudioSlider("Focus Plane Y", adjustments.focusY, -100f..100f, 1f, "${adjustments.focusY.roundToInt()}", ::onFocusYChange, { onAdjustmentsChange(adjustments.copy(focusY = 0f)) })
                            HapticStudioSlider("Sharpen", adjustments.sharpen, 0f..100f, 1f, "${adjustments.sharpen.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(sharpen = it)) }, { onAdjustmentsChange(adjustments.copy(sharpen = 0f)) })
                            HapticStudioSlider("Denoise", adjustments.denoise, 0f..100f, 1f, "${adjustments.denoise.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(denoise = it)) }, { onAdjustmentsChange(adjustments.copy(denoise = 0f)) })
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OpticsTool.entries.forEach { tool ->
                                    val badge = when (tool) {
                                        OpticsTool.LensBlur -> adjustments.lensBlur.roundToInt().takeIf { it > 0 }?.let { "$it%" }
                                        OpticsTool.FocusY -> adjustments.focusY.roundToInt().takeIf { it != 0 }?.toString()
                                        OpticsTool.Sharpen -> adjustments.sharpen.roundToInt().takeIf { it > 0 }?.let { "$it%" }
                                        OpticsTool.Denoise -> adjustments.denoise.roundToInt().takeIf { it > 0 }?.let { "$it%" }
                                    }
                                    ToolPill(tool.label, badge, tool == activeOpticsTool) {
                                        performSliderTick(view, false); activeOpticsTool = tool
                                    }
                                }
                            }
                            when (activeOpticsTool) {
                                OpticsTool.LensBlur -> HapticStudioSlider("Lens Blur (Depth)", adjustments.lensBlur, 0f..100f, 1f, "${adjustments.lensBlur.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(lensBlur = it)) }, { onAdjustmentsChange(adjustments.copy(lensBlur = 0f)) })
                                OpticsTool.FocusY -> HapticStudioSlider("Focus Plane Y", adjustments.focusY, -100f..100f, 1f, "${adjustments.focusY.roundToInt()}", ::onFocusYChange, { onAdjustmentsChange(adjustments.copy(focusY = 0f)) })
                                OpticsTool.Sharpen -> HapticStudioSlider("Sharpen", adjustments.sharpen, 0f..100f, 1f, "${adjustments.sharpen.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(sharpen = it)) }, { onAdjustmentsChange(adjustments.copy(sharpen = 0f)) })
                                OpticsTool.Denoise -> HapticStudioSlider("Denoise", adjustments.denoise, 0f..100f, 1f, "${adjustments.denoise.roundToInt()}%", { onAdjustmentsChange(adjustments.copy(denoise = it)) }, { onAdjustmentsChange(adjustments.copy(denoise = 0f)) })
                            }
                        }
                    }

                    EditorCategory.HslCurve -> {
                        val hslColors = listOf(
                            Color(0xFFFF4D4D), Color(0xFFFF9436), Color(0xFFFFDC40), Color(0xFF4CD964),
                            Color(0xFF38D4E6), Color(0xFF4C8DFF), Color(0xFFA06BFF), Color(0xFFFF59B4),
                        )
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HSL_CHANNEL_LABELS.forEachIndexed { idx, lbl ->
                                PresetPill(lbl, active = idx == activeHslChannel, accent = hslColors[idx]) {
                                    performSliderTick(view, false); activeHslChannel = idx
                                }
                            }
                        }
                        val satVal = adjustments.hslSat.getOrElse(activeHslChannel) { 0f }
                        val lumVal = adjustments.hslLum.getOrElse(activeHslChannel) { 0f }
                        HapticStudioSlider(
                            label = "${HSL_CHANNEL_LABELS[activeHslChannel]} Saturation",
                            value = satVal,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${satVal.roundToInt()}",
                            onChange = { v ->
                                val next = adjustments.hslSat.toMutableList().apply { this[activeHslChannel] = v }
                                onAdjustmentsChange(adjustments.copy(hslSat = next))
                            },
                            onReset = {
                                val next = adjustments.hslSat.toMutableList().apply { this[activeHslChannel] = 0f }
                                onAdjustmentsChange(adjustments.copy(hslSat = next))
                            },
                        )
                        HapticStudioSlider(
                            label = "${HSL_CHANNEL_LABELS[activeHslChannel]} Luminance",
                            value = lumVal,
                            range = -100f..100f,
                            stepSize = 1f,
                            displayValue = "${lumVal.roundToInt()}",
                            onChange = { v ->
                                val next = adjustments.hslLum.toMutableList().apply { this[activeHslChannel] = v }
                                onAdjustmentsChange(adjustments.copy(hslLum = next))
                            },
                            onReset = {
                                val next = adjustments.hslLum.toMutableList().apply { this[activeHslChannel] = 0f }
                                onAdjustmentsChange(adjustments.copy(hslLum = next))
                            },
                        )
                        if (sidePanelMode) {
                            Text("Tone Curve", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB8B8BE))
                            HapticStudioSlider("Curve Shadows", adjustments.curveShadows, -50f..50f, 1f, "${adjustments.curveShadows.roundToInt()}", { onAdjustmentsChange(adjustments.copy(curveShadows = it)) }, { onAdjustmentsChange(adjustments.copy(curveShadows = 0f)) })
                            HapticStudioSlider("Curve Midtones", adjustments.curveMidtones, -50f..50f, 1f, "${adjustments.curveMidtones.roundToInt()}", { onAdjustmentsChange(adjustments.copy(curveMidtones = it)) }, { onAdjustmentsChange(adjustments.copy(curveMidtones = 0f)) })
                            HapticStudioSlider("Curve Highlights", adjustments.curveHighlights, -50f..50f, 1f, "${adjustments.curveHighlights.roundToInt()}", { onAdjustmentsChange(adjustments.copy(curveHighlights = it)) }, { onAdjustmentsChange(adjustments.copy(curveHighlights = 0f)) })
                        }
                    }

                    EditorCategory.Eraser -> {
                        Text(
                            text = if (eraserStrokeCount == 0) "Paint over any unwanted object on the photo, then tap Erase." else "$eraserStrokeCount stroke(s) ready to erase.",
                            fontSize = 12.sp,
                            color = Color(0xFFD0D0D8),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StudioChip(
                                label = "Erase Object",
                                active = true,
                                enabled = eraserStrokeCount > 0,
                                onClick = { performSliderTick(view, true); onApplyEraser() },
                                modifier = Modifier.weight(1f),
                            )
                            StudioChip(
                                label = "Clear Brush",
                                active = false,
                                enabled = eraserStrokeCount > 0,
                                onClick = { performSliderTick(view, false); onClearEraser() },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    EditorCategory.Transform -> {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CropAspect.entries.forEach { aspect ->
                                PresetPill(aspect.label, active = adjustments.cropAspect == aspect) {
                                    performSliderTick(view, true)
                                    onAdjustmentsChange(adjustments.copy(cropAspect = aspect))
                                }
                            }
                        }
                        HapticStudioSlider("Straighten", adjustments.straightenDeg, -45f..45f, 0.5f, "${"%.1f".format(adjustments.straightenDeg)}°", { onAdjustmentsChange(adjustments.copy(straightenDeg = it)) }, { onAdjustmentsChange(adjustments.copy(straightenDeg = 0f)) })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StudioChip("Rotate 90°", false, onClick = { performSliderTick(view, true); onRotate90() }, modifier = Modifier.weight(1f))
                            StudioChip("Flip H", adjustments.flipH, onClick = { performSliderTick(view, true); onAdjustmentsChange(adjustments.copy(flipH = !adjustments.flipH)) }, modifier = Modifier.weight(1f))
                            StudioChip("Flip V", adjustments.flipV, onClick = { performSliderTick(view, true); onAdjustmentsChange(adjustments.copy(flipV = !adjustments.flipV)) }, modifier = Modifier.weight(1f))
                        }
                        HapticStudioSlider("Vignette", adjustments.vignette, -100f..100f, 1f, "${adjustments.vignette.roundToInt()}", { onAdjustmentsChange(adjustments.copy(vignette = it)) }, { onAdjustmentsChange(adjustments.copy(vignette = 0f)) })
                    }
                }
            }

            // Bottom scrollable Category Strip on Phone
            if (!sidePanelMode) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    visibleCategories.forEach { tab ->
                        CategoryPill(
                            label = tab.label,
                            selected = tab == activeCategory,
                            accent = if (studioMode == StudioMode.Ai) Color(0xFF8C7BFF) else Color(0xFF3E91FF),
                        ) {
                            performSliderTick(view, false)
                            activeCategory = tab
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SaveCopyDropdown(
    expanded: Boolean,
    isHdr: Boolean,
    onDismiss: () -> Unit,
    onSelect: (PhotoExportFormat) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        PhotoExportFormat.entries.forEach { fmt ->
            val lbl = if (isHdr && fmt == PhotoExportFormat.JPEG) {
                "Save Ultra HDR copy (JPEG)"
            } else {
                "Save edited copy as ${fmt.label}"
            }
            DropdownMenuItem(text = { Text(lbl) }, onClick = { onSelect(fmt) })
        }
    }
}

@Composable
private fun ModeSegmentPill(
    iconRes: Int,
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(OneUiShapes.Capsule)
            .background(if (selected) accent.copy(alpha = 0.32f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        OneUiIcon(
            resId = iconRes,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = if (selected) Color.White else Color(0xFFA8A8B0),
        )
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else Color(0xFFA8A8B0),
            maxLines = 1,
        )
    }
}

@Composable
private fun CategoryPill(
    label: String,
    selected: Boolean,
    accent: Color = Color(0xFF3E91FF),
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(OneUiShapes.Capsule)
            .background(if (selected) accent.copy(alpha = 0.28f) else Color(0x16FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else Color(0xFFC8C8CE),
            maxLines = 1,
        )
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
    val zeroStickyHalfWidth = remember(range) { (range.endInclusive - range.start) * 0.035f }
    val hasZeroCenter = range.start < 0f && range.endInclusive > 0f

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFC8C8CE),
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
                    if (hasZeroCenter && abs(raw) <= zeroStickyHalfWidth) {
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
            .background(if (selected) Color(0xFF3E91FF).copy(alpha = 0.26f) else Color(0x12FFFFFF))
            .then(if (selected) Modifier.border(1.dp, Color(0xFF5CA8FF), OneUiShapes.Capsule) else Modifier)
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
