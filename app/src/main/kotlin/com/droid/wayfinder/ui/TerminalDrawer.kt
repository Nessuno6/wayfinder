// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import com.droid.wayfinder.R
import com.droid.wayfinder.data.TerminalLineKind
import com.droid.wayfinder.data.TerminalState
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.RecoilKind
import com.droid.wayfinder.ui.theme.recoilClickable

/**
 * Desktop-grade bottom terminal drawer (`Ctrl+` / Command Palette).
 * Tracks the active folder, runs local `/system/bin/sh` commands, runs remote SSH commands
 * when browsing an `sftp://` mount, or uses Shizuku / Root when privileged mode is toggled on.
 */
@Composable
fun TerminalDrawer(
    state: TerminalState,
    privilegedAvailable: Boolean,
    privilegedLabel: String,
    onRun: (String) -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePrivileged: () -> Unit,
    onClose: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var input by remember { mutableStateOf("") }
    var historyIdx by remember { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()
    val focusReq = remember { FocusRequester() }

    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) {
            listState.animateScrollToItem(state.lines.lastIndex)
        }
    }
    LaunchedEffect(state.open) {
        if (state.open) runCatching { focusReq.requestFocus() }
    }

    val isSsh = state.cwd.startsWith("sftp://")
    val modeBadge = when {
        isSsh -> "SSH"
        state.usePrivileged && privilegedAvailable -> privilegedLabel.uppercase()
        else -> "LOCAL"
    }

    fun submit() {
        val cmd = input.trim()
        if (cmd.isEmpty()) return
        input = ""
        historyIdx = -1
        if (cmd == "clear") {
            onClear()
        } else {
            onRun(cmd)
        }
    }

    val heightDp = if (state.expanded) 360.dp else 210.dp

    val oneUi = OneUi.colors
    Surface(
        modifier = modifier.fillMaxWidth().height(heightDp),
        shape = OneUiShapes.Card,
        color = oneUi.surface,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Header bar (One UI 9 flat card header + capsule badges)
            Row(
                Modifier.fillMaxWidth().background(oneUi.surfaceContainer.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_oneui_utilities), null, Modifier.size(18.dp), tint = oneUi.accent)
                Text(
                    "Terminal",
                    style = OneUi.type.button,
                    color = oneUi.onSurface,
                )
                Surface(
                    shape = OneUiShapes.Capsule,
                    color = if (isSsh) oneUi.positive.copy(alpha = 0.16f) else if (state.usePrivileged) oneUi.negative.copy(alpha = 0.16f) else oneUi.surfaceContainer,
                ) {
                    Text(
                        modeBadge,
                        Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (isSsh) oneUi.positive else if (state.usePrivileged) oneUi.negative else oneUi.onSurfaceVariant,
                    )
                }
                Text(
                    state.cwd,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = oneUi.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (privilegedAvailable && !isSsh) {
                    Surface(
                        shape = OneUiShapes.Capsule,
                        color = if (state.usePrivileged) oneUi.accent.copy(alpha = 0.18f) else oneUi.surfaceContainer,
                        modifier = Modifier.recoilClickable(RecoilKind.Button, OneUiShapes.Capsule, onClick = onTogglePrivileged),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_oneui_shield), null, Modifier.size(14.dp), tint = if (state.usePrivileged) oneUi.accent else oneUi.onSurfaceVariant)
                            Text(privilegedLabel, style = OneUi.type.caption, color = if (state.usePrivileged) oneUi.accent else oneUi.onSurface)
                        }
                    }
                }
                if (state.running) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Stop, "Stop command", Modifier.size(16.dp), tint = oneUi.negative)
                    }
                }
                IconButton(onClick = onClear, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.DeleteSweep, "Clear", Modifier.size(16.dp), tint = oneUi.onSurfaceVariant)
                }
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(28.dp)) {
                    Icon(
                        if (state.expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                        if (state.expanded) "Compact" else "Expand",
                        Modifier.size(16.dp),
                        tint = oneUi.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                    Icon(painterResource(R.drawable.ic_oneui_close), "Close terminal", Modifier.size(16.dp), tint = oneUi.onSurfaceVariant)
                }
            }

            // Output buffer
            SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (state.lines.isEmpty()) {
                        item {
                            Text(
                                "Type a shell command below and press Enter (Up/Down for history, Ctrl+` to toggle).",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    }
                    items(state.lines, key = { it.id }) { line ->
                        val color = when (line.kind) {
                            TerminalLineKind.Command -> cs.primary
                            TerminalLineKind.Error -> cs.error
                            TerminalLineKind.Info -> cs.tertiary
                            TerminalLineKind.Output -> cs.onSurface
                        }
                        Text(
                            text = line.text,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = if (line.kind == TerminalLineKind.Command) FontWeight.SemiBold else FontWeight.Normal,
                                color = color,
                            ),
                        )
                    }
                }
            }

            // Quick commands bar (One UI 9 capsule chips with recoil)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("ls -la", "pwd", "df -h", "du -sh *", "uname -a").forEach { quick ->
                    Surface(
                        shape = OneUiShapes.Capsule,
                        color = oneUi.surfaceContainer,
                        modifier = Modifier.recoilClickable(RecoilKind.Button, OneUiShapes.Capsule) { onRun(quick) },
                    ) {
                        Text(
                            quick,
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = oneUi.onSurface,
                        )
                    }
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // Input prompt
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (state.usePrivileged && !isSsh) "#" else "$",
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cs.primary),
                )
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (input.isEmpty()) {
                        Text(
                            if (state.running) "Running…" else "Enter command…",
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = cs.onSurfaceVariant.copy(alpha = 0.6f)),
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        enabled = !state.running,
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusReq)
                            .onFocusChanged { onFocusChange(it.isFocused) }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (ev.key) {
                                    Key.Enter, Key.NumPadEnter -> {
                                        submit()
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        if (state.history.isNotEmpty()) {
                                            historyIdx = (historyIdx + 1).coerceAtMost(state.history.lastIndex)
                                            input = state.history[state.history.lastIndex - historyIdx]
                                        }
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        if (historyIdx > 0) {
                                            historyIdx--
                                            input = state.history[state.history.lastIndex - historyIdx]
                                        } else if (historyIdx == 0) {
                                            historyIdx = -1
                                            input = ""
                                        }
                                        true
                                    }
                                    Key.Escape -> {
                                        onClose()
                                        true
                                    }
                                    else -> false
                                }
                            },
                    )
                }
                IconButton(onClick = { submit() }, enabled = !state.running && input.isNotBlank(), modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.PlayArrow, "Run", Modifier.size(18.dp), tint = cs.primary)
                }
            }
        }
    }
}
