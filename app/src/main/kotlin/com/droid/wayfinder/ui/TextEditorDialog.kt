// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.LineEnding
import com.droid.wayfinder.data.NotepadEngine
import com.droid.wayfinder.data.NotepadTab
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlinx.coroutines.launch

/**
 * Built-in Notepad modal (`Ctrl+E` or Context Menu → Edit) powered by [NotepadScreen]
 * for any writable [com.droid.wayfinder.data.FileSystem] (local, SFTP, SMB, WebDAV, FTP, Shizuku/Root).
 */
@Composable
fun TextEditorDialog(
    path: String,
    readOnly: Boolean,
    loadText: suspend (String) -> Result<String>,
    saveText: suspend (String, String) -> Result<Unit>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val name = remember(path) { FsPath.name(path) }
    var tab by remember(path) {
        mutableStateOf(
            NotepadTab(
                id = 1L,
                title = name,
                path = path,
                readOnly = readOnly,
                isMarkdown = NotepadEngine.isMarkdownFile(name),
                loading = true,
            ),
        )
    }
    var statusMsg by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(path) {
        tab = tab.copy(loading = true, error = null)
        loadText(path).fold(
            onSuccess = { raw ->
                val ending = NotepadEngine.detectLineEnding(raw)
                val norm = NotepadEngine.normalizeForEditor(raw)
                tab = tab.copy(
                    text = norm,
                    savedText = norm,
                    lineEnding = ending,
                    loading = false,
                    error = null,
                )
            },
            onFailure = { e ->
                tab = tab.copy(loading = false, error = e.message ?: "Couldn't read file")
            },
        )
    }

    fun doSave() {
        if (tab.readOnly || tab.loading) return
        scope.launch {
            statusMsg = "Saving…"
            val payload = NotepadEngine.applyLineEnding(tab.text, tab.lineEnding)
            saveText(path, payload).fold(
                onSuccess = {
                    tab = tab.copy(savedText = tab.text)
                    statusMsg = "Saved"
                },
                onFailure = { e ->
                    statusMsg = "Save failed: ${e.message ?: "error"}"
                },
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp, vertical = 24.dp),
            shape = com.droid.wayfinder.ui.theme.rememberDevicePopupShape(),
            color = OneUi.colors.surface,
            shadowElevation = if (OneUi.colors.isDark) 0.dp else 12.dp,
        ) {
            NotepadScreen(
                tabs = listOf(tab),
                activeTabId = tab.id,
                statusMessage = statusMsg,
                onSelectTab = {},
                onNewTab = {},
                onCloseTab = { onDismiss() },
                onOpenFile = {},
                onSaveTab = { doSave() },
                onSaveAsTab = { doSave() },
                onUpdateTabText = { _, newText, pushUndo ->
                    statusMsg = null
                    tab = tab.copy(
                        text = newText,
                        undoStack = if (pushUndo) NotepadEngine.pushUndo(tab.undoStack, tab.text) else tab.undoStack,
                        redoStack = emptyList(),
                    )
                },
                onUndo = {
                    val prev = tab.undoStack.lastOrNull() ?: return@NotepadScreen
                    tab = tab.copy(
                        text = prev,
                        undoStack = tab.undoStack.dropLast(1),
                        redoStack = NotepadEngine.pushUndo(tab.redoStack, tab.text),
                    )
                },
                onRedo = {
                    val next = tab.redoStack.lastOrNull() ?: return@NotepadScreen
                    tab = tab.copy(
                        text = next,
                        redoStack = tab.redoStack.dropLast(1),
                        undoStack = NotepadEngine.pushUndo(tab.undoStack, tab.text),
                    )
                },
                onToggleLineEnding = {
                    val next = if (tab.lineEnding == LineEnding.LF) LineEnding.CRLF else LineEnding.LF
                    tab = tab.copy(lineEnding = next)
                },
                onToggleMarkdown = {
                    tab = tab.copy(isMarkdown = !tab.isMarkdown)
                },
                onCloseWindow = onDismiss,
            )
        }
    }
}
