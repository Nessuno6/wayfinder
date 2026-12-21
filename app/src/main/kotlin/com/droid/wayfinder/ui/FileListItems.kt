// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.MIN_NAME_COLUMN_WIDTH_DP
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.formatSize

/** Pin, star, and color-tag badges shown next to an item's name. */
@Composable
fun MarkBadges(s: AppState, path: String, modifier: Modifier = Modifier, dot: Dp = 8.dp, showStar: Boolean = true, showTags: Boolean = true) {
    val starred = showStar && s.marks.isStarred(path)
    val pinned = showStar && path in s.pins
    val tags = if (showTags) s.marks.tagsOf(path).sortedBy { it.ordinal } else emptyList()
    if (!starred && !pinned && tags.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (pinned) Icon(Icons.Filled.PushPin, "Pinned", Modifier.size(dot + 6.dp), tint = MaterialTheme.colorScheme.primary)
        if (starred) Icon(Icons.Filled.Star, "Starred", Modifier.size(dot + 6.dp), tint = StarColor)
        tags.forEach { t ->
            Box(
                Modifier.size(dot)
                    .semantics { contentDescription = "Tagged ${t.label}" }
                    .clip(CircleShape)
                    .background(Color(t.argb)),
            )
        }
    }
}

internal fun canDragEntry(tab: TabState, path: String): Boolean =
    !FsPath.isVirtual(path) && tab.path != FsPath.SMB_ROOT

/** Tracks icon + name (+ optional subtitle) bounds in root coordinates so row whitespace can start marquee selection. */
internal class RowHandleTracker(private val rb: RubberBandState, private val path: String) {
    private var row: androidx.compose.ui.geometry.Rect? = null
    private var icon: androidx.compose.ui.geometry.Rect? = null
    private var name: androidx.compose.ui.geometry.Rect? = null
    private var sub: androidx.compose.ui.geometry.Rect? = null

    fun onRow(r: androidx.compose.ui.geometry.Rect?) {
        row = r
        if (r == null) rb.dragHandleBounds.remove(path) else sync()
    }
    fun onIcon(r: androidx.compose.ui.geometry.Rect) { icon = r; sync() }
    fun onName(r: androidx.compose.ui.geometry.Rect) { name = r; sync() }
    fun onSub(r: androidx.compose.ui.geometry.Rect?) { sub = r; sync() }

    private fun sync() {
        val r = row ?: return
        val parts = listOfNotNull(icon, name, sub)
        if (parts.isEmpty()) {
            rb.dragHandleBounds.remove(path)
            return
        }
        val left = parts.minOf { it.left }.coerceAtLeast(r.left)
        val right = parts.maxOf { it.right }.coerceAtMost(r.right)
        rb.dragHandleBounds[path] = androidx.compose.ui.geometry.Rect(left, r.top, right, r.bottom)
    }
}

/** Selection, drag-and-drop, click, keyboard focus, and context-menu behaviour shared by rows and grid cells. */
@Composable
internal fun Modifier.entryInteractions(
    vm: BrowserViewModel,
    tab: TabState,
    e: FileEntry,
    rb: RubberBandState,
    focusShape: Shape,
    isRovingTarget: Boolean,
    handleTracker: RowHandleTracker? = null,
): Modifier {
    val menu = LocalMenu.current
    val focusCoord = LocalFocusCoordinator.current
    val touchLongPressSelectsOnly = LocalTouchLongPressSelectsOnly.current
    val haptics = LocalHapticFeedback.current
    val itemFocusRequester = remember { FocusRequester() }
    val selected = e.path in tab.selection
    DisposableEffect(rb, e.path) {
        onDispose {
            rb.itemBounds.remove(e.path)
            rb.dragHandleBounds.remove(e.path)
        }
    }
    DisposableEffect(isRovingTarget, itemFocusRequester) {
        if (isRovingTarget) focusCoord.activeFileListRequester = itemFocusRequester
        onDispose {
            if (focusCoord.activeFileListRequester === itemFocusRequester) {
                focusCoord.activeFileListRequester = null
            }
        }
    }
    LaunchedEffect(isRovingTarget) {
        val st = vm.state.value
        if (isRovingTarget && !focusCoord.nonListZoneFocused && st.dialog == null && !st.addressEditing && !st.paletteOpen && !st.textFocus) {
            runCatching { itemFocusRequester.requestFocus() }
        }
    }
    val dropPath = if (e.isDir && !selected && !e.isServer) e.path else null
    return this
        .onGloballyPositioned {
            val bounds = rb.recordItemCoordinates(e.path, it)
            handleTracker?.onRow(bounds)
        }
        .keyboardFocusableItem(
            shape = focusShape,
            canFocus = isRovingTarget,
            allowSpacebar = false,
            focusRequester = if (isRovingTarget) itemFocusRequester else null,
            onActivate = { _, _ -> vm.open(e) },
            onContextMenu = { off ->
                vm.setSelectionIfNotSelected(e.path)
                menu.show(off, fileMenu(vm, vm.state.value, e))
            },
        )
        .dropTarget(dropPath)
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
                if (touch) {
                    val st = vm.state.value
                    val t = st.tabById(tab.id) ?: st.active
                    if (t.selectedEntries(st.showHidden).isNotEmpty()) vm.click(e.path, ctrl = true, shift = false) else vm.open(e)
                } else vm.click(e.path, ctrl, shift)
            },
            onDoubleClick = { vm.open(e) },
            onSecondary = { off ->
                vm.setSelectionIfNotSelected(e.path)
                menu.show(off, fileMenu(vm, vm.state.value, e))
            },
            onMiddle = { if (e.isDir) vm.open(e, newTab = true) },
            onLongPress = { off ->
                handleFileLongPress(vm, tab.id, e, off, menu, touchLongPressSelectsOnly, haptics)
            },
        )
}

internal fun handleFileLongPress(
    vm: BrowserViewModel,
    tabId: Long,
    entry: FileEntry,
    offset: Offset,
    menu: MenuController,
    selectOnly: Boolean,
    haptics: HapticFeedback,
) {
    val st = vm.state.value
    val tab = st.tabById(tabId) ?: st.active
    val actionable = !entry.isServer && !entry.isShare && !FsPath.isVirtual(entry.path)
    val toolbarInInputMode = st.addressEditing || tab.query.isNotEmpty()
    if (selectOnly && actionable && !toolbarInInputMode && entry.path !in tab.selection) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        vm.click(entry.path, ctrl = true, shift = false)
    } else {
        vm.setSelectionIfNotSelected(entry.path)
        menu.show(offset, fileMenu(vm, st, entry))
    }
}

@Composable
internal fun EntryRow(vm: BrowserViewModel, s: AppState, tab: TabState, e: FileEntry, rb: RubberBandState, details: Boolean, width: Dp, isRovingTarget: Boolean) {
    val cs = MaterialTheme.colorScheme
    val selected = e.path in tab.selection
    val focused = e.path == tab.focused
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val drag = LocalDrag.current
    val dropHover = drag.active && drag.hover == e.path
    val cut = s.clipboard?.cut == true && e.path in s.clipboard.paths
    val tracker = remember(rb, e.path) { RowHandleTracker(rb, e.path) }
    val siDesc = s.systemIntelligenceDescriptions[e.path]?.summary
    val sub = e.subtitle
        ?: siDesc
        ?: if (tab.searchResults != null || (FsPath.isCollection(tab.path) && tab.path != FsPath.RECENTS_ROOT)) FsPath.parent(e.path) else null
    LaunchedEffect(tracker, sub == null) { if (sub == null) tracker.onSub(null) }
    val bg = when {
        dropHover -> cs.primaryContainer
        selected -> cs.secondaryContainer
        hovered -> cs.onSurface.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    val shape = RoundedCornerShape(if (details) 20.dp else 16.dp)
    val keyboardMode = LocalFocusCoordinator.current.keyboardFocusVisible
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 48.dp)
            .alpha(if (cut) 0.5f else 1f)
            .clip(shape).background(bg)
            .then(if (focused && keyboardMode) Modifier.border(2.dp, cs.primary.copy(alpha = 0.7f), shape) else Modifier)
            .hoverable(hover).entryInteractions(vm, tab, e, rb, focusShape = shape, isRovingTarget = isRovingTarget, handleTracker = tracker)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val canThumb = vm.canThumbnail(e)
        if (canThumb) {
            var thumbFile by remember(e.path, e.modified, e.size) { mutableStateOf<java.io.File?>(null) }
            LaunchedEffect(e.path, e.modified, e.size) {
                thumbFile = vm.thumbnailSource(e)
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .onGloballyPositioned { tracker.onIcon(it.boundsInRoot()) }
                    .clip(RoundedCornerShape(7.dp))
                    .background(cs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(e.icon(), null, Modifier.size(18.dp), tint = e.tint())
                if (thumbFile != null) {
                    val ctx = LocalContext.current
                    val req = remember(thumbFile) {
                        coil3.request.ImageRequest.Builder(ctx)
                            .data(thumbFile)
                            .size(96, 96)
                            .build()
                    }
                    coil3.compose.AsyncImage(
                        model = req,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } else {
            Icon(e.icon(), null, Modifier.size(22.dp).onGloballyPositioned { tracker.onIcon(it.boundsInRoot()) }, tint = e.tint())
        }
        val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
        val visibleCols = if (details) visibleColumnsForWidth(s, width, fontScale) else emptyList()
        val tagsColVisible = details && SortKey.Tags in visibleCols
        Column(Modifier.weight(1f).widthIn(min = MIN_NAME_COLUMN_WIDTH_DP.dp).padding(start = 12.dp, end = COLUMN_END_PAD)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    e.name,
                    Modifier.weight(1f, fill = false).onGloballyPositioned { tracker.onName(it.boundsInRoot()) },
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (selected) cs.onSecondaryContainer else cs.onSurface,
                )
                if (e.isEncrypted) {
                    Icon(
                        Icons.Outlined.Lock,
                        contentDescription = stringResource(R.string.archive_password_protected),
                        modifier = Modifier.padding(start = 6.dp).size(14.dp),
                        tint = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                    )
                }
                MarkBadges(s, e.path, Modifier.padding(start = 8.dp), showTags = !tagsColVisible)
            }
            if (sub != null) Text(
                sub,
                Modifier.onGloballyPositioned { tracker.onSub(it.boundsInRoot()) },
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (details) {
            for (col in visibleCols) {
                val colW = (s.columnWidth(col) * fontScale).dp
                val cellMod = Modifier.width(colW).padding(start = COLUMN_DIVIDER_GUTTER, end = COLUMN_END_PAD)
                when (col) {
                    SortKey.Modified -> Text(
                        formatDate(e.modified), cellMod,
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    SortKey.Type -> Text(
                        e.typeLabel, cellMod,
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    SortKey.Size -> Text(
                        if (e.isDir) "—" else formatSize(e.size), cellMod,
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    SortKey.Tags -> Box(cellMod) { MarkBadges(s, e.path, showStar = false) }
                    SortKey.Permissions -> Text(
                        if (e.mode != 0) FileInfo.posixString(e.mode) else "—", cellMod,
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    SortKey.Name -> Unit
                }
            }
        }
    }
}

@Composable
internal fun GridCell(vm: BrowserViewModel, s: AppState, tab: TabState, e: FileEntry, rb: RubberBandState, isRovingTarget: Boolean) {
    val cs = MaterialTheme.colorScheme
    val selected = e.path in tab.selection
    val focused = e.path == tab.focused
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val drag = LocalDrag.current
    val dropHover = drag.active && drag.hover == e.path
    val cut = s.clipboard?.cut == true && e.path in s.clipboard.paths
    val shape = RoundedCornerShape(16.dp)
    val keyboardMode = LocalFocusCoordinator.current.keyboardFocusVisible
    val bg = when {
        dropHover -> cs.primaryContainer
        selected -> cs.secondaryContainer
        hovered -> cs.onSurface.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    Column(
        Modifier.padding(3.dp).alpha(if (cut) 0.5f else 1f).clip(shape).background(bg)
            .then(if (focused && keyboardMode) Modifier.border(2.dp, cs.primary.copy(alpha = 0.7f), shape) else Modifier)
            .hoverable(hover).entryInteractions(vm, tab, e, rb, focusShape = shape, isRovingTarget = isRovingTarget).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerLow),
            contentAlignment = Alignment.Center,
        ) {
            // Thumbnails for local and network/cloud (SMB, NAS, WebDAV, FTP, SAF) images and videos.
            EntryThumbnail(vm, e, sizePx = 360, iconSize = 44.dp, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            MarkBadges(s, e.path, Modifier.align(Alignment.TopEnd).padding(6.dp), dot = 10.dp)
        }
        Text(
            e.name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = if (selected) cs.onSecondaryContainer else cs.onSurface,
        )
    }
}
