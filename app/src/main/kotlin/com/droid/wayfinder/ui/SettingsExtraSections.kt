// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.KeyCombo
import com.droid.wayfinder.data.PrivilegedBackend
import com.droid.wayfinder.data.ShortcutAction
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.RecoilKind
import com.droid.wayfinder.ui.theme.recoilClickable

/**
 * Samsung One UI 9-style Keyboard Shortcuts settings page:
 * flat 26dp grouped cards, action title + blue accent key combo subtitle (or "Not set"),
 * live filter capsule, tap-to-rebind key capture dialog, and Reset all.
 */
@Composable
fun ShortcutsSettingsSection(vm: BrowserViewModel, s: AppState) {
    val oneUi = OneUi.colors
    var query by remember { mutableStateOf("") }
    var editingAction by remember { mutableStateOf<ShortcutAction?>(null) }

    val filtered = remember(query, s.shortcutBindings) {
        val q = query.trim().lowercase()
        ShortcutAction.entries.filter { action ->
            if (q.isEmpty()) true
            else action.label.lowercase().contains(q) ||
                action.category.lowercase().contains(q) ||
                (s.shortcutBindings.comboOf(action)?.format()?.lowercase()?.contains(q) == true)
        }
    }
    val grouped = remember(filtered) { filtered.groupBy { it.category } }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Search capsule + Reset all
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                modifier = Modifier.weight(1f).height(44.dp),
                shape = OneUiShapes.Capsule,
                color = oneUi.surfaceContainer,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = oneUi.onSurfaceVariant)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text("Search shortcuts…", style = OneUi.type.body, color = oneUi.onSurfaceVariant)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = OneUi.type.body.copy(color = oneUi.onSurface),
                            cursorBrush = SolidColor(oneUi.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.Close, "Clear", Modifier.size(16.dp), tint = oneUi.onSurfaceVariant)
                        }
                    }
                }
            }
            if (s.shortcutBindings.hasCustomOverrides()) {
                OutlinedButton(
                    onClick = { vm.resetAllShortcuts() },
                    shape = OneUiShapes.Capsule,
                ) {
                    Icon(Icons.Outlined.RestartAlt, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Reset all")
                }
            }
        }

        Text(
            "Tap any shortcut to assign a new key combination on your physical keyboard.",
            style = OneUi.type.caption,
            color = oneUi.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        grouped.forEach { (category, actions) ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    category,
                    style = OneUi.type.sectionLabel,
                    color = oneUi.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
                // Flat 26dp One UI 9 grouped card (Rule 5)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = OneUiShapes.Card,
                    color = oneUi.surface,
                    tonalElevation = 0.dp,
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        actions.forEachIndexed { idx, action ->
                            val combo = s.shortcutBindings.comboOf(action)
                            val isCustom = action in s.shortcutBindings.overrides
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .recoilClickable(RecoilKind.List, OneUiShapes.TileSmall) {
                                        editingAction = action
                                    }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = combo?.format() ?: "Not set",
                                        style = OneUi.type.listPrimary.copy(fontWeight = FontWeight.Medium),
                                        color = if (combo != null) oneUi.onSurface else oneUi.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = action.label + if (isCustom) " • Custom" else "",
                                        style = OneUi.type.listSecondary,
                                        color = oneUi.accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (idx < actions.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 18.dp),
                                    color = oneUi.divider,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingAction?.let { action ->
        ShortcutCaptureDialog(
            action = action,
            current = s.shortcutBindings.comboOf(action),
            onSave = { newCombo ->
                vm.setShortcutBinding(action, newCombo)
                editingAction = null
            },
            onReset = {
                vm.setShortcutBinding(action, action.defaultCombo)
                editingAction = null
            },
            onDismiss = { editingAction = null },
        )
    }
}

@Composable
private fun ShortcutCaptureDialog(
    action: ShortcutAction,
    current: KeyCombo?,
    onSave: (KeyCombo?) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val oneUi = OneUi.colors
    var captured by remember(action) { mutableStateOf(current) }
    val focusReq = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusReq.requestFocus() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = OneUiShapes.Panel,
        containerColor = oneUi.surface,
        icon = { Icon(Icons.Outlined.Keyboard, null, tint = oneUi.accent) },
        title = { Text(action.label, style = OneUi.type.subpageTitle) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusReq)
                    .focusable()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val native = ev.nativeKeyEvent
                        if (native.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE) {
                            onDismiss()
                            return@onPreviewKeyEvent true
                        }
                        if (KeyCombo.isModifierOnly(native.keyCode)) return@onPreviewKeyEvent true
                        captured = KeyCombo(
                            keyCode = native.keyCode,
                            ctrl = native.isCtrlPressed,
                            shift = native.isShiftPressed,
                            alt = native.isAltPressed,
                            meta = native.isMetaPressed,
                        )
                        true
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Press any key combination on your keyboard…",
                    style = OneUi.type.body,
                    color = oneUi.onSurfaceVariant,
                )
                Surface(
                    shape = OneUiShapes.Capsule,
                    color = oneUi.surfaceContainer,
                    modifier = Modifier.widthIn(min = 160.dp),
                ) {
                    Text(
                        text = captured?.format() ?: "Not set",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (captured != null) oneUi.accent else oneUi.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { captured = null }) { Text("Clear (Not set)") }
                    TextButton(onClick = onReset) { Text("Default (${action.defaultCombo?.format() ?: "None"})") }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = { onSave(captured) }, shape = OneUiShapes.Capsule) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * One UI 9 Power Tools & Desktop settings page:
 * controls for Floating Glass Pill, Freeform Quick Look, Shizuku/Root, Embedded Terminal, and Storage/Cache.
 */
@Composable
fun PowerToolsSettingsSection(vm: BrowserViewModel, s: AppState) {
    val oneUi = OneUi.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Card 1: Desktop & One UI 9 Chrome
        Text("Desktop & One UI 9", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
        Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface, tonalElevation = 0.dp) {
            Column(Modifier.fillMaxWidth()) {
                OneUiSwitchRow(
                    title = "Floating glass action pill",
                    subtitle = "Show quick-access One UI 9 frosted pill for Terminal, Storage, SFTP, and Shizuku",
                    checked = s.showFloatingPill,
                    onCheckedChange = vm::setShowFloatingPill,
                )
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                OneUiSwitchRow(
                    title = "Open Quick Look in freeform window",
                    subtitle = "Pop PDF, image, code, and archive previews directly into an independent resizable window",
                    checked = s.freeformQuickLookByDefault,
                    onCheckedChange = vm::setFreeformQuickLookByDefault,
                )
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                OneUiSwitchRow(
                    title = "Open images in Quick Look overview",
                    subtitle = "Tapping an image opens the built-in preview popup with previous/next navigation",
                    checked = s.imageTapOpensQuickLook,
                    onCheckedChange = vm::setImageTapOpensQuickLook,
                )
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                OneUiSwitchRow(
                    title = "Miller Columns: Grid view in right pane",
                    subtitle = "Show thumbnails in the right-most column (also accessible by right-clicking or holding the Columns icon)",
                    checked = s.millerLeafGrid,
                    onCheckedChange = vm::setMillerLeafGrid,
                )
            }
        }

        // Optional Plugins: Wayfinder Notepad (TXT / Markdown / Code)
        Text("Optional Plugins", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
        Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface, tonalElevation = 0.dp) {
            Column(Modifier.fillMaxWidth()) {
                OneUiSwitchRow(
                    title = "Wayfinder Notepad plugin (TXT / MD / Code)",
                    subtitle = "Multi-tab Windows 11 Notepad–style editor with Markdown live split preview, Find & Replace, and Android text file handler",
                    checked = s.notepadPluginEnabled,
                    onCheckedChange = vm::setNotepadPluginEnabled,
                )
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = { vm.closeSettings(); vm.launchNotepad(null) },
                        enabled = s.notepadPluginEnabled,
                        shape = OneUiShapes.Capsule,
                    ) {
                        OneUiIcon(OneUiIcons.Document, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Launch Wayfinder Notepad")
                    }
                }
            }
        }

        // Card 2: Privileged Access (Shizuku / Root)
        Text("Privileged Access (Shizuku & Root)", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
        Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface, tonalElevation = 0.dp) {
            Column(Modifier.fillMaxWidth()) {
                OneUiSwitchRow(
                    title = "Enable Shizuku / Root escalation",
                    subtitle = "Used for /Android/data, /Android/obb, system folders, and Cross-Device Phone access",
                    checked = s.privilegedEnabled,
                    onCheckedChange = vm::setPrivilegedEnabled,
                )
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Outlined.Shield, null, Modifier.size(22.dp), tint = oneUi.accent)
                    Column(Modifier.weight(1f)) {
                        Text("Active backend", style = OneUi.type.listPrimary)
                        Text(
                            when (s.privilegedBackend) {
                                PrivilegedBackend.Shizuku -> "Shizuku (connected)"
                                PrivilegedBackend.Root -> "Root (su)"
                                PrivilegedBackend.None -> "Not active"
                            },
                            style = OneUi.type.listSecondary,
                            color = if (s.privilegedBackend != PrivilegedBackend.None) oneUi.positive else oneUi.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(onClick = { vm.requestShizukuOrRoot() }, shape = OneUiShapes.Capsule) {
                        Text("Check / Grant")
                    }
                }
            }
        }

        // Card 3: Embedded Terminal & Tools
        Text("Terminal & Storage Tools", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
        Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface, tonalElevation = 0.dp) {
            Column(Modifier.fillMaxWidth()) {
                OneUiSwitchRow(
                    title = "Start Terminal in privileged mode (#)",
                    subtitle = "Run local commands through Shizuku or Root automatically when available",
                    checked = s.terminalDefaultPrivileged,
                    onCheckedChange = vm::setTerminalDefaultPrivileged,
                )
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = { vm.closeSettings(); vm.toggleTerminal() },
                        shape = OneUiShapes.Capsule,
                    ) {
                        Icon(Icons.Outlined.Terminal, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open Terminal")
                    }
                    FilledTonalButton(
                        onClick = { vm.closeSettings(); vm.openStorageAnalyzer() },
                        shape = OneUiShapes.Capsule,
                    ) {
                        Icon(Icons.Outlined.PieChart, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Storage Analyzer")
                    }
                    OutlinedButton(
                        onClick = { vm.clearAllCachesNow() },
                        shape = OneUiShapes.Capsule,
                    ) {
                        Icon(Icons.Outlined.DeleteSweep, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Cache")
                    }
                    FilledTonalButton(
                        onClick = { vm.checkForGitHubUpdates(silent = false) },
                        shape = OneUiShapes.Capsule,
                    ) {
                        Text("Check Updates")
                    }
                }
            }
        }
    }
}

@Composable
private fun OneUiSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val oneUi = OneUi.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .recoilClickable(RecoilKind.List, OneUiShapes.TileSmall) { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = OneUi.type.listPrimary, color = oneUi.onSurface)
            Text(subtitle, style = OneUi.type.listSecondary, color = oneUi.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
