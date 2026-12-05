// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes

private enum class HomeBottomTab { Recent, Favourites }

/**
 * Windows 11 Explorer–inspired Home dashboard styled in Samsung One UI 9:
 * - Collapsible "Quick access" multi-column folder grid with One UI My Files–style folder icons
 * - Collapsible "Recent" / "Favourites" segmented pill switcher with a clean 2-line Details table
 */
@Composable
fun HomeView(
    vm: BrowserViewModel,
    s: AppState,
    tab: TabState,
    visibleRecents: List<FileEntry>,
    active: Boolean,
) {
    val menu = LocalMenu.current
    var quickAccessExpanded by rememberSaveable { mutableStateOf(true) }
    var filesExpanded by rememberSaveable { mutableStateOf(true) }
    var selectedHomeTab by rememberSaveable { mutableStateOf(HomeBottomTab.Recent) }

    val displayedFiles = remember(selectedHomeTab, visibleRecents, s.homeFavourites, s.showHidden) {
        when (selectedHomeTab) {
            HomeBottomTab.Recent -> visibleRecents.take(60)
            HomeBottomTab.Favourites -> s.homeFavourites.filter { s.showHidden || !it.isHidden }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthDp = maxWidth
        val horizontalPad = if (widthDp >= 720.dp) 24.dp else 14.dp
        val quickColumns = when {
            widthDp >= 940.dp -> 4
            widthDp >= 640.dp -> 3
            widthDp >= 400.dp -> 2
            else -> 1
        }
        val showDateColumn = widthDp >= 460.dp
        val showSizeColumn = widthDp >= 700.dp

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Section 1: Collapsible Quick access header
            item(key = "home_quick_access_header") {
                HomeSectionHeader(
                    expanded = quickAccessExpanded,
                    onToggle = { quickAccessExpanded = !quickAccessExpanded },
                ) {
                    Text(
                        text = stringResource(R.string.quick_access_section),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        ),
                        color = OneUi.colors.onSurface,
                    )
                }
            }

            // Section 1: Quick access multi-column grid
            item(key = "home_quick_access_grid") {
                AnimatedVisibility(
                    visible = quickAccessExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    val quickItems = s.pins
                    if (quickItems.isEmpty()) {
                        Text(
                            text = "Pin your favourite folders to access them quickly here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = OneUi.colors.onSurfaceVariant,
                            modifier = Modifier.padding(start = 28.dp, top = 6.dp, bottom = 14.dp),
                        )
                    } else {
                        val rows = remember(quickItems, quickColumns) { quickItems.chunked(quickColumns) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 18.dp, top = 6.dp, bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            rows.forEach { rowPaths ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    rowPaths.forEach { pinPath ->
                                        QuickAccessFolderTile(
                                            vm = vm,
                                            s = s,
                                            path = pinPath,
                                            modifier = Modifier.weight(1f),
                                            onSecondary = { pos -> menu.show(pos, sidebarMenu(vm, s, pinPath, pinned = true)) },
                                        )
                                    }
                                    repeat(quickColumns - rowPaths.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 2: Collapsible Recent / Favourites segmented pill switcher
            item(key = "home_files_header") {
                HomeSectionHeader(
                    expanded = filesExpanded,
                    onToggle = { filesExpanded = !filesExpanded },
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HomeSegmentPill(
                            label = stringResource(R.string.home_recent_tab),
                            iconRes = OneUiIcons.Recent,
                            selected = selectedHomeTab == HomeBottomTab.Recent,
                            onClick = {
                                selectedHomeTab = HomeBottomTab.Recent
                                if (!filesExpanded) filesExpanded = true
                            },
                        )
                        HomeSegmentPill(
                            label = stringResource(R.string.home_favourites_tab),
                            iconRes = if (selectedHomeTab == HomeBottomTab.Favourites) OneUiIcons.StarFilled else OneUiIcons.Star,
                            selected = selectedHomeTab == HomeBottomTab.Favourites,
                            onClick = {
                                selectedHomeTab = HomeBottomTab.Favourites
                                if (!filesExpanded) filesExpanded = true
                            },
                        )
                    }
                }
            }

            if (filesExpanded) {
                // Table column header
                item(key = "home_table_header") {
                    Column(Modifier.fillMaxWidth().padding(start = 18.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Name",
                                style = MaterialTheme.typography.labelMedium,
                                color = OneUi.colors.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (showDateColumn) {
                                Text(
                                    text = stringResource(R.string.home_date_accessed),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = OneUi.colors.onSurfaceVariant,
                                    modifier = Modifier.width(156.dp),
                                )
                            }
                            if (showSizeColumn) {
                                Text(
                                    text = stringResource(R.string.home_size_column),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = OneUi.colors.onSurfaceVariant,
                                    modifier = Modifier.width(88.dp),
                                )
                            }
                        }
                        HorizontalDivider(color = OneUi.colors.divider)
                    }
                }

                if (selectedHomeTab == HomeBottomTab.Recent && tab.loading && displayedFiles.isEmpty()) {
                    item(key = "home_loading") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        }
                    }
                } else if (displayedFiles.isEmpty()) {
                    item(key = "home_empty") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OneUiIcon(
                                resId = if (selectedHomeTab == HomeBottomTab.Recent) OneUiIcons.Recent else OneUiIcons.Star,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = OneUi.colors.onSurfaceTertiary,
                            )
                            Text(
                                text = stringResource(
                                    if (selectedHomeTab == HomeBottomTab.Recent) R.string.empty_recents_title
                                    else R.string.empty_starred_title,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = OneUi.colors.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(displayedFiles, key = { "home_file_${selectedHomeTab.name}_${it.path}" }) { entry ->
                        HomeFileRow(
                            vm = vm,
                            s = s,
                            entry = entry,
                            selected = active && entry.path in tab.selection,
                            showDateColumn = showDateColumn,
                            showSizeColumn = showSizeColumn,
                            modifier = Modifier.padding(start = 18.dp),
                            onSecondary = { pos ->
                                if (entry.path !in tab.selection) vm.click(entry.path, ctrl = false, shift = false)
                                menu.show(pos, fileMenu(vm, s, entry))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSectionHeader(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(OneUiShapes.Capsule)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            OneUiIcon(
                resId = if (expanded) OneUiIcons.ChevronDown else OneUiIcons.ChevronRight,
                contentDescription = if (expanded) "Collapse section" else "Expand section",
                modifier = Modifier.size(16.dp),
                tint = OneUi.colors.onSurfaceVariant,
            )
        }
        content()
    }
}

@Composable
private fun HomeSegmentPill(
    label: String,
    iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val bg = if (selected) cs.primary else OneUi.colors.background.copy(alpha = 0.7f)
    val fg = if (selected) cs.onPrimary else OneUi.colors.onSurface
    val borderColor = if (selected) Color.Transparent else OneUi.colors.divider

    Row(
        modifier = Modifier
            .clip(OneUiShapes.Capsule)
            .background(bg)
            .border(1.dp, borderColor, OneUiShapes.Capsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        OneUiIcon(
            resId = iconRes,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = fg,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun QuickAccessFolderTile(
    vm: BrowserViewModel,
    s: AppState,
    path: String,
    modifier: Modifier = Modifier,
    onSecondary: (Offset) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var origin by remember { mutableStateOf(Offset.Zero) }

    val primaryRoot = s.primaryRootPath
    val storedLocally = stringResource(R.string.home_stored_locally)
    val subtitle = remember(path, primaryRoot, storedLocally) {
        val parent = FsPath.parent(path)
        when {
            primaryRoot != null && parent == primaryRoot -> storedLocally
            parent != null -> FsPath.name(parent)
            else -> storedLocally
        }
    }

    val tileBg = if (hovered) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
    } else {
        Color.Transparent
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tileBg)
            .dropTarget(path.takeIf { !FsPath.isVirtual(it) })
            .hoverable(interactionSource)
            .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
            .pointerInput(path) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull() ?: continue
                        if (ch.pressed && !ch.previousPressed) {
                            when {
                                ev.buttons.isSecondaryPressed -> {
                                    ch.consume()
                                    onSecondary(origin + ch.position)
                                }
                                ev.buttons.isTertiaryPressed -> {
                                    ch.consume()
                                    vm.openPinned(path, newTab = true)
                                }
                            }
                        }
                    }
                }
            }
            .clickable { vm.openPinned(path) }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OneUiFolderBadge(path = path, size = 40.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = s.titleOf(path),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                ),
                color = OneUi.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = OneUi.colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            OneUiIcon(
                resId = OneUiIcons.Pin,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = OneUi.colors.onSurfaceTertiary,
            )
        }
    }
}

@Composable
private fun HomeFileRow(
    vm: BrowserViewModel,
    s: AppState,
    entry: FileEntry,
    selected: Boolean,
    showDateColumn: Boolean,
    showSizeColumn: Boolean,
    modifier: Modifier = Modifier,
    onSecondary: (Offset) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var origin by remember { mutableStateOf(Offset.Zero) }
    val thumbPx = with(LocalDensity.current) { 32.dp.roundToPx() }

    val bg = when {
        selected -> cs.secondaryContainer
        hovered -> OneUi.colors.background.copy(alpha = 0.8f)
        else -> Color.Transparent
    }

    val parentDisplay = remember(entry.path, s.primaryRootPath) {
        val parent = FsPath.parent(entry.path) ?: return@remember ""
        val root = s.primaryRootPath
        if (root != null && parent.startsWith(root)) {
            parent.removePrefix(root).trimStart('/').ifEmpty { "Internal storage" }
        } else {
            s.displayPath(parent, " / ")
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .hoverable(interactionSource)
            .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
            .pointerInput(entry.path) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull() ?: continue
                        if (ch.pressed && !ch.previousPressed && ev.buttons.isSecondaryPressed) {
                            ch.consume()
                            onSecondary(origin + ch.position)
                        }
                    }
                }
            }
            .pointerInput(entry.path) {
                detectTapGestures(
                    onTap = { vm.click(entry.path, ctrl = false, shift = false) },
                    onDoubleTap = { vm.open(entry) },
                )
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.isDir) {
                OneUiFolderBadge(path = entry.path, size = 26.dp)
            } else {
                EntryThumbnail(
                    vm = vm,
                    e = entry,
                    sizePx = thumbPx,
                    iconSize = 22.dp,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    ),
                    color = OneUi.colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                MarkBadges(s = s, path = entry.path)
            }
            if (parentDisplay.isNotEmpty()) {
                Text(
                    text = parentDisplay,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                    color = OneUi.colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (showDateColumn) {
            Text(
                text = formatDate(entry.modified),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                color = OneUi.colors.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.width(156.dp),
            )
        }

        if (showSizeColumn) {
            Text(
                text = if (entry.isDir) "—" else formatSize(entry.size),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                color = OneUi.colors.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.width(88.dp),
            )
        }
    }
}
