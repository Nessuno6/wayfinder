// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileKind
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.data.sortEntries
import kotlinx.coroutines.flow.first

private val MILLER_W = 240.dp

/**
 * Columns view: one list per ancestor folder (from the volume/share root down to the current folder),
 * scrolling horizontally. The last column is the current folder; a selected file gets a preview column.
 */
@Composable
internal fun MillerColumns(vm: BrowserViewModel, s: AppState, tab: TabState, entries: List<FileEntry>, active: Boolean) {
    val cs = MaterialTheme.colorScheme
    val chain = remember(tab.path, s.roots) { FsPath.breadcrumbs(tab.path, s.rootLabels).map { it.second }.takeLast(8) }
    val cache = remember(tab.id) { HashMap<String, List<FileEntry>>() }
    val scroll = rememberScrollState()
    val rb = remember(tab.id) { RubberBandState() }
    val candidatePreview = tab.selectedEntries(s.showHidden).singleOrNull()?.takeIf { !it.isDir }
    var stablePreview by remember(tab.id, tab.path) { mutableStateOf(candidatePreview) }
    if (!rb.active) {
        stablePreview = candidatePreview
    }
    val preview = if (rb.active) stablePreview else candidatePreview
    LaunchedEffect(tab.path, preview?.path) {
        if (rb.active) {
            snapshotFlow { rb.active }.first { !it }
        }
        withFrameNanos { }
        scroll.animateScrollTo(scroll.maxValue)
    }
    LaunchedEffect(active) { if (active) vm.setGridColumns(1, 12) }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize().horizontalScroll(scroll)) {
            chain.dropLast(1).forEachIndexed { i, dir ->
                AncestorColumn(vm, s, tab, dir, chain[i + 1], cache)
                VerticalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            }
            CurrentColumn(vm, s, tab, entries, rb)
            if (preview != null) {
                VerticalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                MillerPreview(vm, preview)
            }
        }
        HorizontalScrollbar(scroll, Modifier.align(Alignment.BottomCenter), tag = "miller_h")
    }
}

@Composable
private fun AncestorColumn(vm: BrowserViewModel, s: AppState, tab: TabState, dir: String, next: String, cache: HashMap<String, List<FileEntry>>) {
    val menu = LocalMenu.current
    val list by produceState(cache[dir] ?: emptyList(), dir, tab.entries) { value = vm.listForColumn(dir).also { cache[dir] = it } }
    val visible = remember(list, tab.sortKey, tab.sortAsc, s.showHidden) { sortEntries(list.filter { s.showHidden || !it.isHidden }, tab.sortKey, tab.sortAsc) }
    val state = rememberLazyListState()
    LaunchedEffect(visible.size, next) {
        val i = visible.indexOfFirst { it.path == next }
        val info = state.layoutInfo.visibleItemsInfo
        if (i >= 0 && (info.isEmpty() || i < info.first().index || i > info.last().index)) state.scrollToItem((i - 3).coerceAtLeast(0))
    }
    Box(Modifier.width(MILLER_W).fillMaxHeight()) {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(vertical = 4.dp)) {
            items(visible, key = { it.path }) { e ->
                MillerRow(
                    s, e, highlighted = e.path == next, selected = false, focused = false,
                    Modifier
                        .keyboardFocusableItem(
                            shape = RoundedCornerShape(10.dp),
                            canFocus = e.path == next,
                            allowSpacebar = false,
                            onActivate = { _, _ -> vm.columnClick(e) },
                            onContextMenu = { off -> if (e.isDir) menu.show(off, sidebarMenu(vm, vm.state.value, e.path, e.path in vm.state.value.pins)) },
                        )
                        .dropTarget(if (e.isDir && !e.isServer) e.path else null)
                        .mouseGestures(
                            e.path,
                            role = Role.Button,
                            onClickLabel = "Open ${e.name}",
                            onClick = { _, _, _ -> vm.columnClick(e) },
                            onDoubleClick = { if (!e.isDir) vm.open(e) },
                            onSecondary = { off -> if (e.isDir) menu.show(off, sidebarMenu(vm, vm.state.value, e.path, e.path in vm.state.value.pins)) },
                            onLongPress = { off -> if (e.isDir) menu.show(off, sidebarMenu(vm, vm.state.value, e.path, e.path in vm.state.value.pins)) },
                            onMiddle = { if (e.isDir) vm.open(e, newTab = true) },
                        ),
                )
            }
        }
        LazyListScrollbar(state, Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun CurrentColumn(vm: BrowserViewModel, s: AppState, tab: TabState, entries: List<FileEntry>, rb: RubberBandState) {
    val menu = LocalMenu.current
    val focusCoord = LocalFocusCoordinator.current
    val touchLongPressSelectsOnly = LocalTouchLongPressSelectsOnly.current
    val haptics = LocalHapticFeedback.current
    val cs = MaterialTheme.colorScheme
    val active = s.active.id == tab.id
    val state = rememberLazyListState()
    val visiblePaths = remember(entries) { entries.mapTo(HashSet(entries.size)) { it.path } }
    val rovingPath = remember(entries, tab.focused) {
        tab.focused?.takeIf { f -> entries.any { it.path == f } } ?: entries.firstOrNull()?.path
    }
    LaunchedEffect(tab.id, tab.path) {
        rb.clear()
        state.scrollToItem(0)
    }
    LaunchedEffect(active, tab.id, tab.path, rovingPath) {
        if (active && rovingPath != null && !focusCoord.nonListZoneFocused && s.dialog == null && !s.addressEditing && !s.paletteOpen && !s.textFocus) {
            withFrameNanos { }
            focusCoord.focusFileList()
        }
    }
    LaunchedEffect(tab.focused) {
        val idx = entries.indexOfFirst { it.path == tab.focused }
        val info = state.layoutInfo.visibleItemsInfo
        if (idx >= 0 && info.isNotEmpty() && (idx <= info.first().index || idx >= info.last().index)) state.animateScrollToItem((idx - 3).coerceAtLeast(0))
    }
    Box(Modifier.width(if (s.millerLeafGrid) 520.dp else MILLER_W + 20.dp).fillMaxHeight()) {
        Box(
            Modifier.fillMaxSize().rubberBand(
                state = rb,
                currentSelection = { vm.state.value.tabById(tab.id)?.selection.orEmpty() },
                validPaths = { visiblePaths },
                canDragPath = { p -> canDragEntry(vm.state.value.tabById(tab.id) ?: tab, p) },
                scrollBy = { delta -> state.scrollBy(delta) },
                canScrollUp = { state.canScrollBackward },
                canScrollDown = { state.canScrollForward },
                onSelect = { set -> vm.setSelection(set, tab.id) },
                onEmptyClick = { vm.clearSelection(tab.id) },
                onSecondary = { vm.clearSelection(tab.id); menu.show(it, backgroundMenu(vm, vm.state.value)) },
                onDragEnd = { vm.syncFocusToSelection(tab.id, interiorVisibleListPaths(state)) },
            ),
        ) {
            when {
                tab.loading && tab.entries.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp))
                entries.isEmpty() -> Text("Empty folder", Modifier.align(Alignment.Center), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                s.millerLeafGrid -> {
                    val gridState = rememberLazyGridState()
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 112.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(entries, key = { it.path }) { e ->
                            val selected = e.path in tab.selection
                            Surface(
                                shape = com.droid.wayfinder.ui.theme.OneUiShapes.TileSmall,
                                color = if (selected) cs.secondaryContainer else cs.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .mouseGestures(
                                        e.path,
                                        role = Role.Button,
                                        onClickLabel = e.name,
                                        onClick = { ctrl, shift, _ ->
                                            vm.click(e.path, ctrl, shift)
                                            if (!ctrl && !shift && !e.isDir && e.kind == FileKind.Image && s.imageTapOpensQuickLook) {
                                                vm.open(e)
                                            }
                                        },
                                        onDoubleClick = { vm.open(e) },
                                        onSecondary = { off ->
                                            if (e.path !in tab.selection) vm.setSelection(setOf(e.path), tab.id)
                                            menu.show(off, fileMenu(vm, vm.state.value, e))
                                        },
                                        onLongPress = { off ->
                                            if (e.path !in tab.selection) vm.setSelection(setOf(e.path), tab.id)
                                            menu.show(off, fileMenu(vm, vm.state.value, e))
                                        },
                                        onMiddle = { if (e.isDir) vm.open(e, newTab = true) },
                                    ),
                            ) {
                                Column(
                                    Modifier.padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(Modifier.size(72.dp).clip(com.droid.wayfinder.ui.theme.OneUiShapes.Thumb), contentAlignment = Alignment.Center) {
                                        EntryThumbnail(vm, e, sizePx = 256, iconSize = 36.dp, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                    Text(
                                        e.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) cs.onSecondaryContainer else cs.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(vertical = 4.dp)) {
                        items(entries, key = { it.path }) { e ->
                            val selected = e.path in tab.selection
                            val isRoving = active && e.path == rovingPath
                            val millerFocusRequester = remember { FocusRequester() }
                            val tracker = remember(rb, e.path) { RowHandleTracker(rb, e.path) }
                            DisposableEffect(rb, e.path) {
                                onDispose {
                                    rb.itemBounds.remove(e.path)
                                    rb.dragHandleBounds.remove(e.path)
                                }
                            }
                            DisposableEffect(isRoving, millerFocusRequester) {
                                if (isRoving) focusCoord.activeFileListRequester = millerFocusRequester
                                onDispose {
                                    if (focusCoord.activeFileListRequester === millerFocusRequester) {
                                        focusCoord.activeFileListRequester = null
                                    }
                                }
                            }
                            LaunchedEffect(isRoving) {
                                val st = vm.state.value
                                if (isRoving && !focusCoord.nonListZoneFocused && st.dialog == null && !st.addressEditing && !st.paletteOpen && !st.textFocus) {
                                    runCatching { millerFocusRequester.requestFocus() }
                                }
                            }
                            MillerRow(
                                s, e, highlighted = false, selected = selected, focused = e.path == tab.focused,
                                Modifier.onGloballyPositioned {
                                    val bounds = rb.recordItemCoordinates(e.path, it)
                                    tracker.onRow(bounds)
                                }
                                    .keyboardFocusableItem(
                                        shape = RoundedCornerShape(10.dp),
                                        canFocus = isRoving,
                                        allowSpacebar = false,
                                        focusRequester = if (isRoving) millerFocusRequester else null,
                                        onActivate = { _, _ -> vm.open(e) },
                                        onContextMenu = { off -> vm.setSelectionIfNotSelected(e.path); menu.show(off, fileMenu(vm, vm.state.value, e)) },
                                    )
                                    .dropTarget(if (e.isDir && !selected && !e.isServer) e.path else null)
                                    .dragSource(
                                        e.path,
                                        paths = {
                                            val st = vm.state.value
                                            val t = st.tabById(tab.id) ?: st.active
                                            val visibleSel = t.selectedEntries(st.showHidden).map { it.path }
                                            (if (e.path in visibleSel) visibleSel else listOf(e.path)).filter { canDragEntry(t, it) }
                                        },
                                        onStart = { vm.setSelectionIfNotSelected(e.path) },
                                        canDrag = { rootPos ->
                                            val st = vm.state.value
                                            val t = st.tabById(tab.id) ?: st.active
                                            val visibleSel = t.selectedEntries(st.showHidden).mapTo(HashSet()) { it.path }
                                            canDragEntry(t, e.path) && (e.path in visibleSel || rb.isOnDragHandle(e.path, rootPos))
                                        },
                                    )
                                    .mouseGestures(
                                        e.path,
                                        role = Role.Button,
                                        selected = selected,
                                        onClickLabel = "Open ${e.name}",
                                        onClick = { ctrl, shift, touch ->
                                            val st = vm.state.value
                                            val t = st.tabById(tab.id) ?: st.active
                                            when {
                                                touch && t.selectedEntries(st.showHidden).isNotEmpty() -> vm.click(e.path, ctrl = true, shift = false)
                                                e.isDir && !ctrl && !shift -> vm.navigate(e.path)
                                                touch -> vm.open(e)
                                                else -> vm.click(e.path, ctrl, shift)
                                            }
                                        },
                                        onDoubleClick = { if (!e.isDir) vm.open(e) },
                                        onSecondary = { off -> vm.setSelectionIfNotSelected(e.path); menu.show(off, fileMenu(vm, vm.state.value, e)) },
                                        onMiddle = { if (e.isDir) vm.open(e, newTab = true) },
                                        onLongPress = { off -> handleFileLongPress(vm, tab.id, e, off, menu, touchLongPressSelectsOnly, haptics) },
                                    ),
                                handleTracker = tracker,
                            )
                        }
                        item("filler") { Box(Modifier.fillParentMaxHeightCompat().fillMaxWidth()) }
                    }
                    MarqueeOverlay(rb)
                }
            }
        }
        if (entries.isNotEmpty()) {
            LazyListScrollbar(state, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun MillerRow(
    s: AppState,
    e: FileEntry,
    highlighted: Boolean,
    selected: Boolean,
    focused: Boolean,
    modifier: Modifier,
    handleTracker: RowHandleTracker? = null,
) {
    val cs = MaterialTheme.colorScheme
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val drag = LocalDrag.current
    val cut = s.clipboard?.cut == true && e.path in s.clipboard.paths
    val shape = RoundedCornerShape(10.dp)
    val keyboardMode = LocalFocusCoordinator.current.keyboardFocusVisible
    val bg = when {
        drag.active && drag.hover == e.path -> cs.primaryContainer
        selected -> cs.secondaryContainer
        highlighted -> cs.surfaceContainerHighest
        hovered -> cs.onSurface.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 48.dp).alpha(if (cut) 0.5f else 1f)
            .clip(shape).background(bg)
            .then(if (focused && keyboardMode) Modifier.border(2.dp, cs.primary.copy(alpha = 0.7f), shape) else Modifier)
            .hoverable(hover).then(modifier).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            e.icon(),
            null,
            Modifier.size(18.dp).then(
                if (handleTracker != null) Modifier.onGloballyPositioned { handleTracker.onIcon(it.boundsInRoot()) } else Modifier,
            ),
            tint = e.tint(),
        )
        Box(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(
                e.name,
                if (handleTracker != null) Modifier.onGloballyPositioned { handleTracker.onName(it.boundsInRoot()) } else Modifier,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = if (selected) cs.onSecondaryContainer else cs.onSurface,
            )
        }
        MarkBadges(s, e.path, Modifier.padding(horizontal = 4.dp), dot = 7.dp)
        if (e.isDir) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
    }
}

/** Small preview/details column shown after the current column when a single file is selected. */
@Composable
private fun MillerPreview(vm: BrowserViewModel, e: FileEntry) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.width(280.dp).fillMaxHeight().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.2f).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerLow),
            contentAlignment = Alignment.Center,
        ) {
            EntryThumbnail(vm, e, sizePx = 560, iconSize = 64.dp, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        Text(e.name, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text("${e.typeLabel} • ${formatSize(e.size)}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Text("Modified ${formatDate(e.modified)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}
