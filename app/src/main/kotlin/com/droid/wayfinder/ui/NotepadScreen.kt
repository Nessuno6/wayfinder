// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.data.LineEnding
import com.droid.wayfinder.data.NotepadEngine
import com.droid.wayfinder.data.NotepadTab
import com.droid.wayfinder.data.NotepadViewMode
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes

/**
 * Windows 11 Notepad–inspired multi-tab TXT & Markdown editor styled in Samsung One UI 9.
 * Supports multi-tab editing, File/Edit/View menus, Find & Replace, Undo/Redo, Go to Line,
 * Markdown quick-format toolbar & live Split/Preview rendering, zoom, line endings, and status bar.
 */
@Composable
fun NotepadScreen(
    tabs: List<NotepadTab>,
    activeTabId: Long,
    statusMessage: String?,
    onSelectTab: (Long) -> Unit,
    onNewTab: (markdown: Boolean) -> Unit,
    onCloseTab: (Long) -> Unit,
    onOpenFile: () -> Unit,
    onSaveTab: (Long) -> Unit,
    onSaveAsTab: (Long) -> Unit,
    onExportPdf: ((Long) -> Unit)? = null,
    onExportHtml: ((Long) -> Unit)? = null,
    onExportDocx: ((Long) -> Unit)? = null,
    onUpdateTabText: (Long, String, pushUndo: Boolean) -> Unit,
    onUndo: (Long) -> Unit,
    onRedo: (Long) -> Unit,
    onToggleLineEnding: (Long) -> Unit,
    onToggleMarkdown: (Long) -> Unit,
    onCloseWindow: () -> Unit,
    recentFiles: List<java.io.File> = emptyList(),
    onOpenRecentFile: ((java.io.File) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()

    var wordWrap by remember { mutableStateOf(true) }
    var showLineNumbers by remember { mutableStateOf(true) }
    var zoomScale by remember { mutableFloatStateOf(1.0f) }
    var languageOverrides by remember { mutableStateOf<Map<Long, SyntaxLanguage>>(emptyMap()) }
    var viewPillMenuOpen by remember { mutableStateOf(false) }
    var sidebarOpen by remember { mutableStateOf(true) }
    var dismissedRecentPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var viewMode by remember(activeTab?.id, activeTab?.isMarkdown) {
        mutableStateOf(if (activeTab?.isMarkdown == true) NotepadViewMode.Split else NotepadViewMode.Edit)
    }

    var findOpen by remember { mutableStateOf(false) }
    var replaceOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var matchCase by remember { mutableStateOf(false) }
    var currentMatchIdx by remember { mutableIntStateOf(0) }

    var goToLineOpen by remember { mutableStateOf(false) }
    var goToLineInput by remember { mutableStateOf("") }
    var pendingCloseTabId by remember { mutableStateOf<Long?>(null) }

    // Keep TextFieldValue synced with activeTab.text while preserving cursor/selection.
    var tfv by remember(activeTab?.id) {
        mutableStateOf(TextFieldValue(activeTab?.text.orEmpty()))
    }
    LaunchedEffect(activeTab?.id, activeTab?.text) {
        val modelText = activeTab?.text.orEmpty()
        if (tfv.text != modelText) {
            val safePos = tfv.selection.start.coerceIn(0, modelText.length)
            tfv = TextFieldValue(modelText, TextRange(safePos))
        }
    }

    val matches = remember(tfv.text, findQuery, matchCase, findOpen) {
        if (!findOpen || findQuery.isEmpty()) emptyList()
        else NotepadEngine.findMatches(tfv.text, findQuery, matchCase)
    }
    LaunchedEffect(matches.size) {
        if (matches.isEmpty()) currentMatchIdx = 0
        else if (currentMatchIdx >= matches.size) currentMatchIdx = 0
    }

    val stats = remember(tfv.text, tfv.selection.start) {
        NotepadEngine.computeStats(tfv.text, tfv.selection.start)
    }

    fun jumpToMatch(index: Int) {
        if (matches.isEmpty()) return
        val wrapped = ((index % matches.size) + matches.size) % matches.size
        currentMatchIdx = wrapped
        val range = matches[wrapped]
        tfv = tfv.copy(selection = TextRange(range.first, range.last + 1))
    }

    fun applyTextMutation(newText: String, newSelection: TextRange? = null) {
        val tab = activeTab ?: return
        if (tab.readOnly) return
        val sel = newSelection ?: TextRange(tfv.selection.start.coerceIn(0, newText.length))
        tfv = TextFieldValue(newText, sel)
        onUpdateTabText(tab.id, newText, true)
    }

    fun wrapSelection(prefix: String, suffix: String = prefix, placeholder: String = "text") {
        val tab = activeTab ?: return
        if (tab.readOnly) return
        val start = minOf(tfv.selection.start, tfv.selection.end).coerceIn(0, tfv.text.length)
        val end = maxOf(tfv.selection.start, tfv.selection.end).coerceIn(0, tfv.text.length)
        val selected = tfv.text.substring(start, end).ifEmpty { placeholder }
        val inserted = "$prefix$selected$suffix"
        val updated = buildString {
            append(tfv.text, 0, start)
            append(inserted)
            append(tfv.text, end, tfv.text.length)
        }
        val selStart = start + prefix.length
        applyTextMutation(updated, TextRange(selStart, selStart + selected.length))
    }

    fun insertLinePrefix(prefix: String) {
        val tab = activeTab ?: return
        if (tab.readOnly) return
        val cursor = tfv.selection.start.coerceIn(0, tfv.text.length)
        val lineStart = tfv.text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val updated = buildString {
            append(tfv.text, 0, lineStart)
            append(prefix)
            append(tfv.text, lineStart, tfv.text.length)
        }
        applyTextMutation(updated, TextRange(cursor + prefix.length))
    }

    fun requestCloseTab(tabId: Long) {
        val t = tabs.firstOrNull { it.id == tabId } ?: return
        if (t.dirty) pendingCloseTabId = tabId
        else onCloseTab(tabId)
    }

    val activeLang = activeTab?.let { t ->
        languageOverrides[t.id] ?: SyntaxLanguage.detectForFile(t.title)
    } ?: SyntaxLanguage.Plaintext

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(oneUi.background)
            .imePadding(),
    ) {
        val isTablet = maxWidth >= 600.dp
        val showSidebar = isTablet && sidebarOpen

        Row(Modifier.fillMaxSize()) {
            if (showSidebar) {
                // Tablet Left Sidebar (Open file, Save, Save as, Recent files — ChromeOS Text inspired)
                Column(
                    modifier = Modifier
                        .width(224.dp)
                        .fillMaxHeight()
                        .background(oneUi.background)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Notepad",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = oneUi.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier.size(32.dp).clip(CircleShape).clickable { sidebarOpen = false },
                            contentAlignment = Alignment.Center,
                        ) {
                            OneUiIcon(OneUiIcons.DetailsPane, "Collapse sidebar", Modifier.size(18.dp), tint = oneUi.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    SidebarActionRow(OneUiIcons.Folder, "Open file") { onOpenFile() }
                    SidebarActionRow(OneUiIcons.Download, "Save", enabled = activeTab != null && !activeTab.readOnly) {
                        activeTab?.let { onSaveTab(it.id) }
                    }
                    SidebarActionRow(OneUiIcons.Document, "Save as", enabled = activeTab != null) {
                        activeTab?.let { onSaveAsTab(it.id) }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = oneUi.divider)
                    Text(
                        text = "Recent files",
                        style = OneUi.type.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = oneUi.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    val visibleRecents = remember(recentFiles, dismissedRecentPaths) {
                        recentFiles.filter { it.absolutePath !in dismissedRecentPaths }.take(15)
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(visibleRecents, key = { it.absolutePath }) { f ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenRecentFile?.invoke(f) }
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OneUiIcon(OneUiIcons.Document, null, Modifier.size(16.dp), tint = oneUi.onSurfaceVariant)
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = f.name,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = oneUi.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = formatDate(f.lastModified()),
                                        fontSize = 10.sp,
                                        color = oneUi.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .clickable { dismissedRecentPaths = dismissedRecentPaths + f.absolutePath },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OneUiIcon(OneUiIcons.Close, "Dismiss", Modifier.size(12.dp), tint = oneUi.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(oneUi.divider))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(oneUi.background)
                    .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val tab = activeTab ?: return@onPreviewKeyEvent false
                when {
                    ev.isCtrlPressed && ev.isShiftPressed && ev.key == Key.S -> { onSaveAsTab(tab.id); true }
                    ev.isCtrlPressed && ev.key == Key.S -> { onSaveTab(tab.id); true }
                    ev.isCtrlPressed && ev.key == Key.N -> { onNewTab(false); true }
                    ev.isCtrlPressed && ev.key == Key.O -> { onOpenFile(); true }
                    ev.isCtrlPressed && ev.key == Key.W -> { requestCloseTab(tab.id); true }
                    ev.isCtrlPressed && ev.key == Key.F -> { findOpen = true; replaceOpen = false; true }
                    ev.isCtrlPressed && ev.key == Key.H -> { findOpen = true; replaceOpen = true; true }
                    ev.isCtrlPressed && ev.key == Key.G -> { goToLineInput = stats.line.toString(); goToLineOpen = true; true }
                    ev.isCtrlPressed && ev.key == Key.Z -> { onUndo(tab.id); true }
                    ev.isCtrlPressed && ev.key == Key.Y -> { onRedo(tab.id); true }
                    ev.isCtrlPressed && (ev.key == Key.Equals || ev.key == Key.NumPadAdd) -> {
                        zoomScale = (zoomScale + 0.1f).coerceAtMost(2.2f); true
                    }
                    ev.isCtrlPressed && (ev.key == Key.Minus || ev.key == Key.NumPadSubtract) -> {
                        zoomScale = (zoomScale - 0.1f).coerceAtLeast(0.6f); true
                    }
                    ev.isCtrlPressed && ev.key == Key.Zero -> { zoomScale = 1.0f; true }
                    ev.key == Key.F5 -> {
                        val stamp = NotepadEngine.currentDateTimeStamp()
                        val pos = tfv.selection.start.coerceIn(0, tfv.text.length)
                        val updated = tfv.text.substring(0, pos) + stamp + tfv.text.substring(pos)
                        applyTextMutation(updated, TextRange(pos + stamp.length))
                        true
                    }
                    ev.key == Key.Escape && findOpen -> { findOpen = false; replaceOpen = false; true }
                    else -> false
                }
            },
    ) {
        // 1. Multi-tab Title Bar (Windows 11 Notepad + One UI 9)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(oneUi.background)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isTablet && !sidebarOpen) {
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).clickable { sidebarOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.DetailsPane, "Show sidebar", Modifier.size(18.dp), tint = oneUi.onSurfaceVariant)
                }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tabs.forEach { tab ->
                    val selected = tab.id == activeTab?.id
                    val bg = if (selected) oneUi.surface else Color.Transparent
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .widthIn(min = 120.dp, max = 230.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(bg)
                            .border(
                                width = if (selected) 1.dp else 0.dp,
                                color = if (selected) oneUi.divider else Color.Transparent,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelectTab(tab.id) }
                            .padding(start = 12.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OneUiIcon(
                            resId = OneUiIcons.Document,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (selected) cs.primary else oneUi.onSurfaceVariant,
                        )
                        Text(
                            text = (if (tab.dirty) "• " else "") + tab.title,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) oneUi.onSurface else oneUi.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { requestCloseTab(tab.id) },
                            contentAlignment = Alignment.Center,
                        ) {
                            OneUiIcon(
                                resId = OneUiIcons.Close,
                                contentDescription = "Close tab",
                                modifier = Modifier.size(13.dp),
                                tint = oneUi.onSurfaceVariant,
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { onNewTab(false) },
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.Add, "New tab (Ctrl+N)", Modifier.size(17.dp), tint = oneUi.onSurfaceVariant)
                }
            }

            if (activeTab != null && !activeTab.readOnly) {
                FilledTonalButton(
                    onClick = { onSaveTab(activeTab.id) },
                    enabled = activeTab.dirty || activeTab.path == null,
                    shape = OneUiShapes.Capsule,
                    modifier = Modifier.height(34.dp),
                ) {
                    Text(
                        text = if (activeTab.path == null) "Save As…" else "Save",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onCloseWindow),
                contentAlignment = Alignment.Center,
            ) {
                OneUiIcon(OneUiIcons.Close, "Close Notepad", Modifier.size(18.dp), tint = oneUi.onSurfaceVariant)
            }
        }

        // 2. Classic Notepad Menu Bar (File · Edit · View) + Markdown Mode Switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(oneUi.surface)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // File menu
            NotepadMenuButton("File") { close ->
                DropdownMenuItem(
                    text = { Text("New tab (Ctrl+N)") },
                    onClick = { close(); onNewTab(false) },
                )
                DropdownMenuItem(
                    text = { Text("New Markdown note (.md)") },
                    onClick = { close(); onNewTab(true) },
                )
                DropdownMenuItem(
                    text = { Text("Open… (Ctrl+O)") },
                    onClick = { close(); onOpenFile() },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Save (Ctrl+S)") },
                    enabled = activeTab != null && !activeTab.readOnly,
                    onClick = { close(); activeTab?.let { onSaveTab(it.id) } },
                )
                DropdownMenuItem(
                    text = { Text("Save As… (Ctrl+Shift+S)") },
                    enabled = activeTab != null,
                    onClick = { close(); activeTab?.let { onSaveAsTab(it.id) } },
                )
                if (onExportPdf != null) {
                    DropdownMenuItem(
                        text = { Text("Export as PDF…") },
                        enabled = activeTab != null,
                        onClick = { close(); activeTab?.let { onExportPdf(it.id) } },
                    )
                }
                if (onExportHtml != null) {
                    DropdownMenuItem(
                        text = { Text("Export as HTML…") },
                        enabled = activeTab != null,
                        onClick = { close(); activeTab?.let { onExportHtml(it.id) } },
                    )
                }
                if (onExportDocx != null) {
                    DropdownMenuItem(
                        text = { Text("Export as Word (.docx)…") },
                        enabled = activeTab != null,
                        onClick = { close(); activeTab?.let { onExportDocx(it.id) } },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Close tab (Ctrl+W)") },
                    enabled = activeTab != null,
                    onClick = { close(); activeTab?.let { requestCloseTab(it.id) } },
                )
            }

            // Edit menu
            NotepadMenuButton("Edit") { close ->
                DropdownMenuItem(
                    text = { Text("Undo (Ctrl+Z)") },
                    enabled = activeTab != null && activeTab.undoStack.isNotEmpty(),
                    onClick = { close(); activeTab?.let { onUndo(it.id) } },
                )
                DropdownMenuItem(
                    text = { Text("Redo (Ctrl+Y)") },
                    enabled = activeTab != null && activeTab.redoStack.isNotEmpty(),
                    onClick = { close(); activeTab?.let { onRedo(it.id) } },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Find (Ctrl+F)") },
                    onClick = { close(); findOpen = true; replaceOpen = false },
                )
                DropdownMenuItem(
                    text = { Text("Replace (Ctrl+H)") },
                    onClick = { close(); findOpen = true; replaceOpen = true },
                )
                DropdownMenuItem(
                    text = { Text("Go to line… (Ctrl+G)") },
                    onClick = { close(); goToLineInput = stats.line.toString(); goToLineOpen = true },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Time/Date (F5)") },
                    enabled = activeTab != null && !activeTab.readOnly,
                    onClick = {
                        close()
                        val stamp = NotepadEngine.currentDateTimeStamp()
                        val pos = tfv.selection.start.coerceIn(0, tfv.text.length)
                        applyTextMutation(tfv.text.substring(0, pos) + stamp + tfv.text.substring(pos), TextRange(pos + stamp.length))
                    },
                )
            }

            // View menu
            NotepadMenuButton("View") { close ->
                DropdownMenuItem(
                    text = { Text("Zoom in (Ctrl++)") },
                    onClick = { close(); zoomScale = (zoomScale + 0.1f).coerceAtMost(2.2f) },
                )
                DropdownMenuItem(
                    text = { Text("Zoom out (Ctrl+-)") },
                    onClick = { close(); zoomScale = (zoomScale - 0.1f).coerceAtLeast(0.6f) },
                )
                DropdownMenuItem(
                    text = { Text("Restore default zoom (Ctrl+0)") },
                    onClick = { close(); zoomScale = 1.0f },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text((if (wordWrap) "✓ " else "") + "Word wrap") },
                    onClick = { close(); wordWrap = !wordWrap },
                )
                DropdownMenuItem(
                    text = { Text((if (showLineNumbers) "✓ " else "") + "Line numbers") },
                    onClick = { close(); showLineNumbers = !showLineNumbers },
                )
                DropdownMenuItem(
                    text = { Text((if (activeTab?.isMarkdown == true) "✓ " else "") + "Markdown mode") },
                    enabled = activeTab != null,
                    onClick = { close(); activeTab?.let { onToggleMarkdown(it.id) } },
                )
            }

            Spacer(Modifier.weight(1f))

            // Quick Find icon
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (findOpen) cs.secondaryContainer else Color.Transparent)
                    .clickable { findOpen = !findOpen },
                contentAlignment = Alignment.Center,
            ) {
                OneUiIcon(
                    resId = OneUiIcons.Search,
                    contentDescription = "Find (Ctrl+F)",
                    modifier = Modifier.size(17.dp),
                    tint = if (findOpen) cs.onSecondaryContainer else oneUi.onSurfaceVariant,
                )
            }

            // Markdown View Mode Pills (Edit / Split / Preview)
            if (activeTab?.isMarkdown == true) {
                Row(
                    modifier = Modifier
                        .clip(OneUiShapes.Capsule)
                        .background(oneUi.surfaceContainer)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    NotepadViewMode.entries.forEach { mode ->
                        val active = viewMode == mode
                        Box(
                            modifier = Modifier
                                .clip(OneUiShapes.Capsule)
                                .background(if (active) cs.primary else Color.Transparent)
                                .clickable { viewMode = mode }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (active) cs.onPrimary else oneUi.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // 3. Markdown Formatting Toolbar (when Markdown mode active and editing)
        if (activeTab?.isMarkdown == true && !activeTab.readOnly && viewMode != NotepadViewMode.Preview) {
            HorizontalDivider(color = oneUi.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(oneUi.surface)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdFormatChip("H1") { insertLinePrefix("# ") }
                MdFormatChip("H2") { insertLinePrefix("## ") }
                MdFormatChip("B", bold = true) { wrapSelection("**", "**", "bold") }
                MdFormatChip("I") { wrapSelection("*", "*", "italic") }
                MdFormatChip("Code") { wrapSelection("`", "`", "code") }
                MdFormatChip("• List") { insertLinePrefix("- ") }
                MdFormatChip("☑ Task") { insertLinePrefix("- [ ] ") }
                MdFormatChip("Quote") { insertLinePrefix("> ") }
                MdFormatChip("Link") { wrapSelection("[", "](https://)", "link") }
            }
        }

        // 4. Find & Replace Bar
        if (findOpen) {
            HorizontalDivider(color = oneUi.divider)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(oneUi.surfaceContainer.copy(alpha = 0.5f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it; currentMatchIdx = 0 },
                        singleLine = true,
                        placeholder = { Text("Find…") },
                        modifier = Modifier.weight(1f),
                    )
                    MdFormatChip("Aa", active = matchCase) { matchCase = !matchCase }
                    Text(
                        text = if (findQuery.isEmpty()) "" else if (matches.isEmpty()) "0 / 0" else "${currentMatchIdx + 1} / ${matches.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = oneUi.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { jumpToMatch(currentMatchIdx - 1) }, enabled = matches.isNotEmpty(), shape = OneUiShapes.Capsule) {
                        Text("↑")
                    }
                    OutlinedButton(onClick = { jumpToMatch(currentMatchIdx + 1) }, enabled = matches.isNotEmpty(), shape = OneUiShapes.Capsule) {
                        Text("↓")
                    }
                    MdFormatChip("Replace", active = replaceOpen) { replaceOpen = !replaceOpen }
                    Box(
                        modifier = Modifier.size(30.dp).clip(CircleShape).clickable { findOpen = false; replaceOpen = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        OneUiIcon(OneUiIcons.Close, "Close find", Modifier.size(16.dp), tint = oneUi.onSurfaceVariant)
                    }
                }
                if (replaceOpen && activeTab != null && !activeTab.readOnly) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            singleLine = true,
                            placeholder = { Text("Replace with…") },
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                val target = matches.getOrNull(currentMatchIdx) ?: return@FilledTonalButton
                                val updated = NotepadEngine.replaceRange(tfv.text, target, replaceQuery)
                                applyTextMutation(updated, TextRange(target.first + replaceQuery.length))
                            },
                            enabled = matches.isNotEmpty(),
                            shape = OneUiShapes.Capsule,
                        ) { Text("Replace") }
                        OutlinedButton(
                            onClick = {
                                val (updated, count) = NotepadEngine.replaceAll(tfv.text, findQuery, replaceQuery, matchCase)
                                if (count > 0) applyTextMutation(updated)
                            },
                            enabled = matches.isNotEmpty(),
                            shape = OneUiShapes.Capsule,
                        ) { Text("All") }
                    }
                }
            }
        }

        HorizontalDivider(color = oneUi.divider)

        // 5. Main Editor / Split / Preview Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(oneUi.surface),
        ) {
            when {
                activeTab == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        FilledTonalButton(onClick = { onNewTab(false) }, shape = OneUiShapes.Capsule) {
                            Text("New Note")
                        }
                    }
                }
                activeTab.loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                activeTab.error != null -> {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(activeTab.error, color = oneUi.negative, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                else -> {
                    val effectiveMode = if (activeTab.isMarkdown) viewMode else NotepadViewMode.Edit
                    Row(Modifier.fillMaxSize()) {
                        if (effectiveMode == NotepadViewMode.Edit || effectiveMode == NotepadViewMode.Split) {
                            val vScroll = rememberScrollState()
                            val hScroll = rememberScrollState()
                            val editorFocusRequester = remember { FocusRequester() }
                            val keyboardController = LocalSoftwareKeyboardController.current
                            val tapInteraction = remember { MutableInteractionSource() }
                            val fontSizeSp = (14f * zoomScale).sp
                            val lineHeightSp = (21f * zoomScale).sp
                            val editorFont = if (activeTab.isMarkdown) FontFamily.Default else FontFamily.Monospace

                            LaunchedEffect(activeTab.id) {
                                if (!activeTab.readOnly && activeTab.text.isEmpty()) {
                                    runCatching {
                                        editorFocusRequester.requestFocus()
                                        keyboardController?.show()
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clickable(
                                        interactionSource = tapInteraction,
                                        indication = null,
                                    ) {
                                        runCatching {
                                            editorFocusRequester.requestFocus()
                                            keyboardController?.show()
                                        }
                                    }
                                    .verticalScroll(vScroll)
                                    .padding(top = 12.dp, bottom = 72.dp),
                            ) {
                                if (showLineNumbers) {
                                    val gutterText = remember(stats.lineCount) {
                                        (1..stats.lineCount).joinToString("\n")
                                    }
                                    Text(
                                        text = gutterText,
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = (13f * zoomScale).sp,
                                            lineHeight = lineHeightSp,
                                            color = oneUi.onSurfaceVariant.copy(alpha = 0.55f),
                                        ),
                                        modifier = Modifier
                                            .widthIn(min = 46.dp)
                                            .padding(start = 12.dp, end = 10.dp),
                                    )
                                }
                                val isDarkEditor = oneUi.background.red < 0.5f
                                val activeMatchRange = matches.getOrNull(currentMatchIdx)
                                val syntaxVisual = remember(activeTab.title, isDarkEditor, activeLang, matches, activeMatchRange) {
                                    NotepadSyntaxTransformation(
                                        fileName = activeTab.title,
                                        isDark = isDarkEditor,
                                        language = activeLang,
                                        findMatches = matches,
                                        activeMatchRange = activeMatchRange,
                                    )
                                }
                                BasicTextField(
                                    value = tfv,
                                    onValueChange = { next ->
                                        val textChanged = next.text != tfv.text
                                        tfv = next
                                        if (textChanged && !activeTab.readOnly) {
                                            onUpdateTabText(activeTab.id, next.text, true)
                                        }
                                    },
                                    enabled = !activeTab.readOnly,
                                    readOnly = activeTab.readOnly,
                                    visualTransformation = syntaxVisual,
                                    textStyle = TextStyle(
                                        fontFamily = editorFont,
                                        fontSize = fontSizeSp,
                                        lineHeight = lineHeightSp,
                                        color = oneUi.onSurface,
                                    ),
                                    cursorBrush = SolidColor(cs.primary),
                                    decorationBox = { innerTextField ->
                                        Box(Modifier.fillMaxWidth()) {
                                            if (tfv.text.isEmpty()) {
                                                Text(
                                                    text = if (activeTab.readOnly) "Read-only file" else "Start typing…",
                                                    style = TextStyle(
                                                        fontFamily = editorFont,
                                                        fontSize = fontSizeSp,
                                                        lineHeight = lineHeightSp,
                                                        color = oneUi.onSurfaceVariant.copy(alpha = 0.55f),
                                                    ),
                                                )
                                            }
                                            innerTextField()
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 480.dp)
                                        .focusRequester(editorFocusRequester)
                                        .then(if (!wordWrap) Modifier.horizontalScroll(hScroll) else Modifier)
                                        .padding(horizontal = if (showLineNumbers) 8.dp else 18.dp),
                                )
                            }
                        }

                        if (effectiveMode == NotepadViewMode.Split) {
                            Box(Modifier.width(1.dp).fillMaxHeight().background(oneUi.divider))
                        }

                        if (effectiveMode == NotepadViewMode.Preview || effectiveMode == NotepadViewMode.Split) {
                            MarkdownPreviewPane(
                                markdown = tfv.text,
                                zoomScale = zoomScale,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }

                    // Floating Bottom-Right Control Pill: Saved · Ln/Col | 🔍 Find | View ▾ (Line Numbers Switch + Language Picker)
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = 14.dp),
                        shape = OneUiShapes.Capsule,
                        color = oneUi.surfaceContainer,
                        shadowElevation = 4.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .border(1.dp, oneUi.divider, OneUiShapes.Capsule)
                                .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = (if (activeTab.dirty) "Unsaved" else "Saved") + "  ·  Ln ${stats.line}, Col ${stats.column}",
                                fontSize = 11.sp,
                                color = oneUi.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(if (findOpen) cs.primary.copy(alpha = 0.20f) else Color.Transparent)
                                    .clickable {
                                        findOpen = !findOpen
                                        if (!findOpen) replaceOpen = false
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                OneUiIcon(
                                    resId = OneUiIcons.Search,
                                    contentDescription = "Find and replace",
                                    modifier = Modifier.size(16.dp),
                                    tint = if (findOpen) cs.primary else oneUi.onSurface,
                                )
                            }
                            Box {
                                Row(
                                    modifier = Modifier
                                        .height(30.dp)
                                        .clip(OneUiShapes.Capsule)
                                        .background(cs.primary)
                                        .clickable { viewPillMenuOpen = true }
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "View",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onPrimary,
                                    )
                                    OneUiIcon(
                                        resId = OneUiIcons.ChevronDown,
                                        contentDescription = "View options",
                                        modifier = Modifier.size(14.dp),
                                        tint = cs.onPrimary,
                                    )
                                }
                                DropdownMenu(
                                    expanded = viewPillMenuOpen,
                                    onDismissRequest = { viewPillMenuOpen = false },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { showLineNumbers = !showLineNumbers }
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    ) {
                                        Text(
                                            text = "Line numbers",
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Switch(
                                            checked = showLineNumbers,
                                            onCheckedChange = { showLineNumbers = it },
                                        )
                                    }
                                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                    SyntaxLanguage.entries.filter { it != SyntaxLanguage.Auto }.forEach { lang ->
                                        val sel = lang == activeLang
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = if (sel) "✓  ${lang.label}" else lang.label,
                                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (sel) cs.primary else oneUi.onSurface,
                                                )
                                            },
                                            onClick = {
                                                languageOverrides = languageOverrides + (activeTab.id to lang)
                                                viewPillMenuOpen = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Classic Windows 11 Notepad Status Bar
        HorizontalDivider(color = oneUi.divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(oneUi.background)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = "Ln ${stats.line}, Col ${stats.column}",
                style = OneUi.type.caption,
                color = oneUi.onSurfaceVariant,
            )
            Text(
                text = "${stats.charCount} characters · ${stats.wordCount} words",
                style = OneUi.type.caption,
                color = oneUi.onSurfaceVariant,
            )
            if (statusMessage != null) {
                Text(
                    text = statusMessage,
                    style = OneUi.type.caption.copy(fontWeight = FontWeight.Medium),
                    color = cs.primary,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "${(zoomScale * 100).toInt()}%",
                style = OneUi.type.caption,
                color = oneUi.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { zoomScale = 1.0f }
                    .padding(horizontal = 4.dp),
            )
            if (activeTab != null) {
                Text(
                    text = activeTab.lineEnding.label,
                    style = OneUi.type.caption,
                    color = oneUi.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onToggleLineEnding(activeTab.id) }
                        .padding(horizontal = 4.dp),
                )
            }
            Text(
                text = "UTF-8",
                style = OneUi.type.caption,
                color = oneUi.onSurfaceVariant,
            )
            if (activeTab != null) {
                Text(
                    text = activeLang.label,
                    style = OneUi.type.caption.copy(fontWeight = FontWeight.Medium),
                    color = if (activeLang != SyntaxLanguage.Plaintext) cs.primary else oneUi.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { viewPillMenuOpen = true }
                        .padding(horizontal = 4.dp),
                )
            }
        }
        }
        }
    }

    // Go to Line dialog (Ctrl+G)
    if (goToLineOpen) {
        AlertDialog(
            onDismissRequest = { goToLineOpen = false },
            title = { Text("Go to line") },
            text = {
                OutlinedTextField(
                    value = goToLineInput,
                    onValueChange = { goToLineInput = it.filter { ch -> ch.isDigit() } },
                    singleLine = true,
                    label = { Text("Line number (1–${stats.lineCount})") },
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        val lineNum = goToLineInput.toIntOrNull()?.coerceIn(1, stats.lineCount) ?: 1
                        val offset = NotepadEngine.offsetForLine(tfv.text, lineNum)
                        tfv = tfv.copy(selection = TextRange(offset))
                        goToLineOpen = false
                    },
                    shape = OneUiShapes.Capsule,
                ) { Text("Go") }
            },
            dismissButton = {
                TextButton(onClick = { goToLineOpen = false }) { Text("Cancel") }
            },
        )
    }

    // Unsaved changes confirmation dialog
    pendingCloseTabId?.let { closingId ->
        val closingTab = tabs.firstOrNull { it.id == closingId }
        AlertDialog(
            onDismissRequest = { pendingCloseTabId = null },
            title = { Text("Save changes?") },
            text = { Text("Do you want to save changes to “${closingTab?.title ?: "Untitled"}” before closing?") },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        pendingCloseTabId = null
                        onSaveTab(closingId)
                        onCloseTab(closingId)
                    },
                    shape = OneUiShapes.Capsule,
                ) { Text("Save") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { pendingCloseTabId = null }) { Text("Cancel") }
                    TextButton(onClick = {
                        pendingCloseTabId = null
                        onCloseTab(closingId)
                    }) { Text("Don't save") }
                }
            },
        )
    }
}

@Composable
private fun NotepadMenuButton(
    label: String,
    menuContent: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (open) OneUi.colors.pressed else Color.Transparent)
                .clickable { open = true }
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                color = OneUi.colors.onSurface,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            menuContent { open = false }
        }
    }
}

@Composable
private fun MdFormatChip(
    label: String,
    bold: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(OneUiShapes.Capsule)
            .background(if (active) cs.primary else OneUi.colors.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (bold || active) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (active) cs.onPrimary else OneUi.colors.onSurface,
        )
    }
}

@Composable
private fun SidebarActionRow(
    iconRes: Int,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val oneUi = OneUi.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OneUiIcon(
            resId = iconRes,
            contentDescription = label,
            modifier = Modifier.size(17.dp),
            tint = if (enabled) oneUi.onSurface else oneUi.onSurfaceVariant.copy(alpha = 0.4f),
        )
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) oneUi.onSurface else oneUi.onSurfaceVariant.copy(alpha = 0.4f),
        )
    }
}
