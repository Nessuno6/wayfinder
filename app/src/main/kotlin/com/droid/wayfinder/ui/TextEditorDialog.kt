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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.painterResource
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlinx.coroutines.launch

/**
 * Built-in desktop text & code editor modal (`Ctrl+E` or Context Menu → Edit).
 * Supports line numbers, find-in-file (`Ctrl+F`), word-wrap toggle, dirty indicator, and `Ctrl+S` save
 * across any writable [com.droid.wayfinder.data.FileSystem] (local, SFTP, SMB, WebDAV, FTP, Shizuku/Root).
 */
@Composable
fun TextEditorDialog(
    path: String,
    readOnly: Boolean,
    loadText: suspend (String) -> Result<String>,
    saveText: suspend (String, String) -> Result<Unit>,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var loading by remember(path) { mutableStateOf(true) }
    var saving by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var original by remember(path) { mutableStateOf("") }
    var content by remember(path) { mutableStateOf("") }
    var wordWrap by remember { mutableStateOf(true) }
    var findOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val dirty = !loading && content != original
    val lineCount = remember(content) { content.count { it == '\n' } + 1 }
    val matchCount = remember(content, findQuery, findOpen) {
        if (!findOpen || findQuery.isEmpty()) 0
        else Regex(Regex.escape(findQuery), RegexOption.IGNORE_CASE).findAll(content).count()
    }

    LaunchedEffect(path) {
        loading = true
        error = null
        loadText(path).fold(
            onSuccess = { text ->
                original = text
                content = text
                loading = false
            },
            onFailure = { e ->
                error = e.message ?: "Couldn't read file"
                loading = false
            },
        )
    }

    fun doSave() {
        if (readOnly || saving || loading) return
        scope.launch {
            saving = true
            statusMsg = null
            saveText(path, content).fold(
                onSuccess = {
                    original = content
                    statusMsg = "Saved"
                },
                onFailure = { e ->
                    statusMsg = "Save failed: ${e.message ?: "error"}"
                },
            )
            saving = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 36.dp, vertical = 28.dp)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        ev.isCtrlPressed && ev.key == Key.S -> { doSave(); true }
                        ev.isCtrlPressed && ev.key == Key.F -> { findOpen = !findOpen; true }
                        ev.key == Key.Escape && findOpen -> { findOpen = false; true }
                        ev.key == Key.Escape -> { onDismiss(); true }
                        else -> false
                    }
                },
            shape = OneUiShapes.Panel,
            color = OneUi.colors.surface,
            shadowElevation = if (OneUi.colors.isDark) 0.dp else 12.dp,
        ) {
            Column(Modifier.fillMaxSize()) {
                // Header toolbar (One UI 9 flat header + capsule Save button)
                Row(
                    Modifier.fillMaxWidth().background(OneUi.colors.surfaceContainer.copy(alpha = 0.45f)).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_oneui_edit), null, Modifier.size(22.dp), tint = OneUi.colors.accent)
                    Column(Modifier.weight(1f)) {
                        Text(
                            (if (dirty) "• " else "") + FsPath.name(path) + (if (readOnly) " (Read-only)" else ""),
                            style = OneUi.type.subpageTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            path,
                            style = OneUi.type.caption,
                            color = OneUi.colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { findOpen = !findOpen }) {
                        Icon(Icons.Outlined.Search, "Find (Ctrl+F)", tint = if (findOpen) OneUi.colors.accent else OneUi.colors.onSurfaceVariant)
                    }
                    IconButton(onClick = { wordWrap = !wordWrap }) {
                        Icon(Icons.AutoMirrored.Outlined.WrapText, "Word wrap", tint = if (wordWrap) OneUi.colors.accent else OneUi.colors.onSurfaceVariant)
                    }
                    if (!readOnly) {
                        FilledTonalButton(
                            onClick = { doSave() },
                            enabled = dirty && !saving,
                            shape = OneUiShapes.Capsule,
                        ) {
                            Icon(Icons.Outlined.Save, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (saving) "Saving…" else "Save")
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_oneui_close), "Close", Modifier.size(20.dp), tint = OneUi.colors.onSurfaceVariant)
                    }
                }

                // Optional Find bar
                if (findOpen) {
                    Row(
                        Modifier.fillMaxWidth().background(cs.surfaceContainer).padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            singleLine = true,
                            placeholder = { Text("Find in file…") },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (findQuery.isEmpty()) "" else "$matchCount matches",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                HorizontalDivider(color = cs.outlineVariant)

                // Editor body
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        error != null -> Text(
                            error ?: "Error",
                            Modifier.align(Alignment.Center).padding(24.dp),
                            color = cs.error,
                        )
                        else -> {
                            val vScroll = rememberScrollState()
                            val hScroll = rememberScrollState()
                            Row(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(vScroll)
                                    .padding(vertical = 10.dp),
                            ) {
                                // Line number gutter
                                val gutterText = remember(lineCount) {
                                    (1..lineCount).joinToString("\n")
                                }
                                Text(
                                    text = gutterText,
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        color = cs.onSurfaceVariant.copy(alpha = 0.55f),
                                    ),
                                    modifier = Modifier
                                        .background(cs.surfaceContainerLow)
                                        .padding(horizontal = 12.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                BasicTextField(
                                    value = content,
                                    onValueChange = { if (!readOnly) { content = it; statusMsg = null } },
                                    readOnly = readOnly,
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        color = cs.onSurface,
                                    ),
                                    cursorBrush = SolidColor(cs.primary),
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (wordWrap) Modifier else Modifier.horizontalScroll(hScroll))
                                        .padding(end = 16.dp),
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = cs.outlineVariant)

                // Status bar
                Row(
                    Modifier.fillMaxWidth().background(cs.surfaceContainerLow).padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        statusMsg ?: if (dirty) "Modified • Ctrl+S to save" else "UTF-8 • Ctrl+F to find",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (statusMsg?.startsWith("Save failed") == true) cs.error else cs.onSurfaceVariant,
                    )
                    Text(
                        "$lineCount lines • ${content.length} chars",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
