// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.ViewMode

/** Holds per-tab scroll state so switching tabs keeps your place. */
class ScrollStates {
    val lists = HashMap<Long, LazyListState>()
    val grids = HashMap<Long, LazyGridState>()
    val lastPath = HashMap<Long, String>()
}

@Composable
fun ContentCard(vm: BrowserViewModel, s: AppState, modifier: Modifier) {
    Surface(modifier, shape = com.droid.wayfinder.ui.theme.OneUiShapes.Card, color = com.droid.wayfinder.ui.theme.OneUi.colors.surface) {
        Column(Modifier.fillMaxSize()) {
            val sec = s.secondary
            if (s.dualPane && sec != null) {
                Row(Modifier.weight(1f).fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pane(vm, s, s.mainTab, right = false, Modifier.weight(1f).fillMaxSize())
                    Pane(vm, s, sec, right = true, Modifier.weight(1f).fillMaxSize())
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) { FolderView(vm, s, s.active, active = true) }
            }
            if (s.statusBarVisible || s.ops.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Box(Modifier.trackContentAuxFocus("status_bar")) {
                    StatusBar(vm, s)
                }
            }
        }
    }
}

/** One side of the dual-pane commander: a path header plus an independent folder view. */
@Composable
private fun Pane(vm: BrowserViewModel, s: AppState, tab: TabState, right: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val active = s.rightActive == right
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.clip(shape)
            .border(if (active) 2.dp else 1.dp, if (active) cs.primary else cs.outlineVariant, shape)
            // Any press inside a pane focuses it first, so the click acts on that pane.
            .pointerInput(right) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    vm.activatePane(right)
                }
            },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 32.dp).background(if (active) cs.secondaryContainer else cs.surfaceContainerLow)
                .dropTarget(tab.path.takeIf { !FsPath.isVirtual(it) }).padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val paneIcon = if (com.droid.wayfinder.data.SystemDocumentsBridge.isPhonePath(tab.path)) {
                Icons.Outlined.Smartphone
            } else {
                Icons.Outlined.FolderOpen
            }
            Icon(paneIcon, null, Modifier.size(16.dp), tint = if (active) cs.onSecondaryContainer else cs.onSurfaceVariant)
            Text(
                s.displayPath(tab.path, " / "), Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                color = if (active) cs.onSecondaryContainer else cs.onSurfaceVariant,
            )
            if (tab.loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { FolderView(vm, s, tab, active) }
    }
}

@Composable
private fun FolderView(vm: BrowserViewModel, s: AppState, tab: TabState, active: Boolean) {
    val visible = remember(tab.entries, tab.searchResults, tab.recentsFilter, tab.recentsNowMs, tab.sortKey, tab.sortAsc, s.showHidden, s.marks) { tab.visible(s.showHidden) }
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
    val focusCoord = LocalFocusCoordinator.current
    val emptyPaneFocusable = active && visible.isEmpty()
    val emptyPaneRequester = remember { FocusRequester() }

    DisposableEffect(emptyPaneFocusable, emptyPaneRequester) {
        if (emptyPaneFocusable) focusCoord.activeFileListRequester = emptyPaneRequester
        onDispose {
            if (focusCoord.activeFileListRequester === emptyPaneRequester) {
                focusCoord.activeFileListRequester = null
            }
        }
    }
    LaunchedEffect(active, tab.id, tab.path, emptyPaneFocusable) {
        if (emptyPaneFocusable && !focusCoord.nonListZoneFocused && s.dialog == null && !s.addressEditing && !s.paletteOpen && !s.textFocus) {
            withFrameNanos { }
            runCatching { emptyPaneRequester.requestFocus() }
        }
    }

    Column(Modifier.fillMaxSize().externalDrop(vm, tab.path)) {
        if (tab.path == FsPath.PHONE_ROOT && (s.phoneConnected || s.quickAccessAvailable)) {
            Box(Modifier.trackContentAuxFocus("phone_banner")) {
                PhoneQuickAccessBanner(vm, s.pairedPhone, s.quickAccessAvailable)
            }
        }
        if (tab.path == FsPath.TRASH_ROOT) {
            TrashActionBanner(count = visible.size, onEmptyTrash = { vm.emptyTrash() })
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().then(
                if (emptyPaneFocusable) {
                    Modifier.focusRequester(emptyPaneRequester).focusProperties { canFocus = true }.focusRing(RoundedCornerShape(12.dp)).focusable()
                } else {
                    Modifier
                },
            ),
        ) {
            val paneWidthDp = maxWidth.value
            LaunchedEffect(active, tab.viewMode, paneWidthDp, fontScale) {
                if (active) {
                    vm.setActiveDetailsViewport(if (tab.viewMode == ViewMode.Details) paneWidthDp else null, fontScale)
                }
            }
            when {
                tab.path == FsPath.HOME_ROOT && tab.searchResults == null -> HomeView(vm, s, tab, visible, active)
                tab.viewMode == ViewMode.Columns && tab.searchResults == null && tab.error == null -> MillerColumns(vm, s, tab, visible, active)
                tab.error != null && visible.isEmpty() -> ErrorView(vm, tab)
                tab.loading && (tab.entries.isEmpty() || (tab.path == FsPath.RECENTS_ROOT && visible.isEmpty())) && tab.searchResults == null ->
                    Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                visible.isEmpty() -> EmptyView(vm, s, tab)
                else -> EntryList(vm, s, tab, visible, active)
            }
        }
    }
}

/**
 * Accepts files dragged in from other apps (system drag and drop) and copies them into [dest].
 * In-app drags use [DragController] instead, so they never reach this target.
 */
@Composable
private fun Modifier.externalDrop(vm: BrowserViewModel, dest: String): Modifier {
    val activity = LocalContext.current.findActivity()
    val windowDragId = LocalWindowDragId.current
    val cs = MaterialTheme.colorScheme
    val hovering = remember { mutableStateOf(false) }
    val target = remember(dest, activity, windowDragId) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                hovering.value = false
                val de = event.toAndroidDragEvent()
                val sameWinState = de.localState as? WayfinderDragLocalState
                if (sameWinState != null && sameWinState.windowId == windowDragId) {
                    return false
                }
                @Suppress("UNCHECKED_CAST")
                val localPaths = sameWinState?.paths ?: (de.localState as? List<String>)
                if (!localPaths.isNullOrEmpty()) {
                    val copy = sameWinState?.initialCopyMode ?: false
                    if (dest !in localPaths && (copy || localPaths.any { FsPath.parent(it) != dest })) {
                        vm.dropOn(dest, localPaths, copy = copy)
                    }
                    return true
                }
                val clip = de.clipData ?: return false
                val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                if (uris.isEmpty()) return false
                val perms = activity?.requestDragAndDropPermissions(de)
                vm.importUris(uris, dest) { perms?.release() }
                return true
            }
            override fun onEntered(event: DragAndDropEvent) { hovering.value = true }
            override fun onExited(event: DragAndDropEvent) { hovering.value = false }
            override fun onEnded(event: DragAndDropEvent) { hovering.value = false }
        }
    }
    return this
        .dragAndDropTarget(
            shouldStartDragAndDrop = { e ->
                val mimes = e.mimeTypes()
                if (com.droid.wayfinder.data.MIME_WAYFINDER_TAB in mimes) {
                    false
                } else {
                    val local = runCatching { e.toAndroidDragEvent().localState as? WayfinderDragLocalState }.getOrNull()
                    if (local != null && local.windowId == windowDragId) {
                        false
                    } else {
                        (!FsPath.isReadOnly(dest) || dest == FsPath.PHONE_ROOT) && mimes.isNotEmpty()
                    }
                }
            },
            target = target,
        )
        .then(if (hovering.value) Modifier.border(2.dp, cs.primary, RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.06f)) else Modifier)
}

@Composable
private fun EntryList(vm: BrowserViewModel, s: AppState, tab: TabState, entries: List<FileEntry>, active: Boolean) {
    val menu = LocalMenu.current
    val density = LocalDensity.current
    val focusCoord = LocalFocusCoordinator.current
    val rb = remember(tab.id, tab.viewMode) { RubberBandState() }
    val scrolls = remember { ScrollStates() }
    val listState = scrolls.lists.getOrPut(tab.id) { LazyListState() }
    val gridState = scrolls.grids.getOrPut(tab.id) { LazyGridState() }
    val visiblePaths = remember(entries) { entries.mapTo(HashSet(entries.size)) { it.path } }

    val rovingPath = remember(entries, tab.focused) {
        tab.focused?.takeIf { f -> entries.any { it.path == f } } ?: entries.firstOrNull()?.path
    }
    LaunchedEffect(active, tab.id, tab.path, rovingPath) {
        if (active && rovingPath != null && !focusCoord.nonListZoneFocused && s.dialog == null && !s.addressEditing && !s.paletteOpen && !s.textFocus) {
            withFrameNanos { }
            focusCoord.focusFileList()
        }
    }

    // Reset scroll when navigating within a tab (but not when switching tabs).
    LaunchedEffect(tab.id, tab.path) {
        rb.clear()
        if (scrolls.lastPath[tab.id] != tab.path) {
            scrolls.lastPath[tab.id] = tab.path
            listState.scrollToItem(0); gridState.scrollToItem(0)
        }
    }
    // Keep the keyboard-focused item visible.
    LaunchedEffect(tab.focused, tab.viewMode) {
        val idx = entries.indexOfFirst { it.path == tab.focused }
        if (idx < 0) return@LaunchedEffect
        if (tab.viewMode == ViewMode.Grid) {
            val info = gridState.layoutInfo.visibleItemsInfo
            val first = info.firstOrNull()?.index ?: 0
            val last = info.lastOrNull()?.index ?: 0
            if (idx < first) gridState.animateScrollToItem(idx)
            else if (idx > last - 1) gridState.animateScrollToItem((idx - (last - first) + s.gridColumns).coerceAtLeast(0))
        } else {
            val info = listState.layoutInfo.visibleItemsInfo
            val first = info.firstOrNull()?.index ?: 0
            val last = info.lastOrNull()?.index ?: 0
            if (idx <= first) listState.animateScrollToItem(idx)
            else if (idx >= last) listState.animateScrollToItem((idx - (last - first) + 2).coerceAtLeast(0))
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                // Ctrl + scroll zooms the grid.
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Scroll && e.keyboardModifiers.isCtrlPressed && vm.state.value.active.viewMode == ViewMode.Grid) {
                            val dy = e.changes.first().scrollDelta.y
                            vm.setGridSize(vm.state.value.gridSize - dy * 12f)
                            e.changes.forEach { it.consume() }
                        }
                    }
                }
            },
    ) {
        val width = maxWidth
        when (tab.viewMode) {
            ViewMode.Grid -> {
                val cell = s.gridSize.dp + 12.dp
                val cols = (with(density) { constraints.maxWidth.toDp() } / cell).toInt().coerceAtLeast(1)
                LaunchedEffect(cols, constraints.maxHeight, active) { if (active) vm.setGridColumns(cols, (constraints.maxHeight / density.density / 120f).toInt().coerceAtLeast(3)) }
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.fillMaxSize().rubberBand(
                            state = rb,
                            currentSelection = { vm.state.value.tabById(tab.id)?.selection.orEmpty() },
                            validPaths = { visiblePaths },
                            canDragPath = { p -> canDragEntry(vm.state.value.tabById(tab.id) ?: tab, p) },
                            scrollBy = { delta -> gridState.scrollBy(delta) },
                            canScrollUp = { gridState.canScrollBackward },
                            canScrollDown = { gridState.canScrollForward },
                            onSelect = { set -> vm.setSelection(set, tab.id) },
                            onEmptyClick = { vm.clearSelection(tab.id) },
                            onSecondary = { vm.clearSelection(tab.id); menu.show(it, backgroundMenu(vm, vm.state.value)) },
                            onDragEnd = { vm.syncFocusToSelection(tab.id, interiorVisibleGridPaths(gridState)) },
                        ),
                    ) {
                        LazyVerticalGrid(
                            GridCells.Adaptive(cell), Modifier.fillMaxSize(), gridState,
                            contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 16.dp, bottom = 96.dp),
                        ) {
                            items(entries, key = { it.path }) { e -> GridCell(vm, s, tab, e, rb, isRovingTarget = active && e.path == rovingPath) }
                        }
                        MarqueeOverlay(rb)
                    }
                    LazyGridScrollbar(gridState, Modifier.align(Alignment.CenterEnd))
                }
            }
            else -> {
                val details = tab.viewMode == ViewMode.Details
                LaunchedEffect(active, details) { if (active) vm.setGridColumns(1, (constraints.maxHeight / density.density / (if (details) 48f else 44f)).toInt().coerceAtLeast(3)) }
                Column(Modifier.fillMaxSize()) {
                    if (details) DetailsHeader(vm, s, tab, width)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Box(
                            Modifier.fillMaxSize().rubberBand(
                                state = rb,
                                currentSelection = { vm.state.value.tabById(tab.id)?.selection.orEmpty() },
                                validPaths = { visiblePaths },
                                canDragPath = { p -> canDragEntry(vm.state.value.tabById(tab.id) ?: tab, p) },
                                scrollBy = { delta -> listState.scrollBy(delta) },
                                canScrollUp = { listState.canScrollBackward },
                                canScrollDown = { listState.canScrollForward },
                                onSelect = { set -> vm.setSelection(set, tab.id) },
                                onEmptyClick = { vm.clearSelection(tab.id) },
                                onSecondary = { vm.clearSelection(tab.id); menu.show(it, backgroundMenu(vm, vm.state.value)) },
                                onDragEnd = { vm.syncFocusToSelection(tab.id, interiorVisibleListPaths(listState)) },
                            ),
                        ) {
                            LazyColumn(Modifier.fillMaxSize(), listState, contentPadding = PaddingValues(vertical = 4.dp)) {
                                items(entries, key = { it.path }) { e -> EntryRow(vm, s, tab, e, rb, details, width, isRovingTarget = active && e.path == rovingPath) }
                                item("filler") { Box(Modifier.fillParentMaxHeightCompat().fillMaxWidth()) }
                            }
                            MarqueeOverlay(rb)
                        }
                        LazyListScrollbar(listState, Modifier.align(Alignment.CenterEnd))
                    }
                }
            }
        }
    }
}

// Spacer item that gives rubber-band/context-click room below the last row.
internal fun Modifier.fillParentMaxHeightCompat(): Modifier = this.height(160.dp)

internal fun interiorVisibleListPaths(state: LazyListState): List<String> {
    val info = state.layoutInfo.visibleItemsInfo
    val interior = if (info.size >= 3) info.subList(1, info.size - 1) else info
    val mapped = interior.mapNotNull { (it.key as? String)?.takeIf { k -> k != "filler" } }
    return mapped.ifEmpty { info.mapNotNull { (it.key as? String)?.takeIf { k -> k != "filler" } } }
}

private fun interiorVisibleGridPaths(state: LazyGridState): List<String> {
    val info = state.layoutInfo.visibleItemsInfo
    val interior = if (info.size >= 2) info.subList(0, info.size - 1) else info
    val mapped = interior.mapNotNull { it.key as? String }
    return mapped.ifEmpty { info.mapNotNull { it.key as? String } }
}
