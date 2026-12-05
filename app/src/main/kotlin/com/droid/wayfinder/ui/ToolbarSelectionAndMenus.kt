// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.SelectionToolbarState
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.ViewMode

@Composable
internal fun SelectionActions(vm: BrowserViewModel, actions: SelectionToolbarState) {
    val cs = MaterialTheme.colorScheme
    val colors = IconButtonDefaults.iconButtonColors(
        contentColor = cs.onSecondaryContainer,
        disabledContentColor = cs.onSecondaryContainer.copy(alpha = 0.38f),
    )
    Box(Modifier.width(VIEW_TOGGLE_SLOT_WIDTH), contentAlignment = Alignment.CenterEnd) {
        Row(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(cs.secondaryContainer)
                .padding(2.dp),
        ) {
            SelectionActionButtons(vm, actions, colors)
        }
    }
}

@Composable
internal fun CompactSelectionBar(
    vm: BrowserViewModel,
    s: AppState,
    selectedEntries: List<FileEntry>,
    actions: SelectionToolbarState,
    wide: Dp,
    hasSubFilterRow: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val colors = IconButtonDefaults.iconButtonColors(
        contentColor = cs.onSecondaryContainer,
        disabledContentColor = cs.onSecondaryContainer.copy(alpha = 0.38f),
    )
    val selectedLabel = icuStringResource(R.string.selected_count_plural, actions.selectedCount)
    val showCutInline = wide >= 360.dp
    val showCompressInline = wide >= 480.dp
    val showCompactNumber = wide < 440.dp && !actions.inTrash
    val displayedCount = if (showCompactNumber) {
        formatLocalizedNumber(actions.selectedCount.toLong())
    } else {
        selectedLabel
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(cs.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionActionButton(
            icon = Icons.Outlined.Close,
            tooltip = stringResource(R.string.tooltip_clear_selection),
            contentDesc = stringResource(R.string.palette_clear_selection),
            enabled = true,
            colors = colors,
        ) { vm.clearSelection() }
        Text(
            text = displayedCount,
            style = MaterialTheme.typography.titleMedium,
            color = cs.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp)
                .then(
                    if (showCompactNumber) Modifier.semantics { contentDescription = selectedLabel }
                    else Modifier,
                ),
        )
        SelectionActionButtons(
            vm = vm,
            actions = actions,
            colors = colors,
            showCut = showCutInline,
            showCompress = showCompressInline,
        )
        SelectionMoreButton(vm = vm, s = s, selectedEntries = selectedEntries, colors = colors, hasSubFilterRow = hasSubFilterRow)
    }
}

@Composable
private fun SelectionMoreButton(
    vm: BrowserViewModel,
    s: AppState,
    selectedEntries: List<FileEntry>,
    colors: IconButtonColors,
    hasSubFilterRow: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    var activeItems by remember { mutableStateOf<List<MenuEntry>>(emptyList()) }
    val moreTooltip = stringResource(R.string.tooltip_more_options)
    val moreDesc = stringResource(R.string.action_more_options)
    val focusCoord = LocalFocusCoordinator.current
    val moreRequester = remember { FocusRequester() }
    SideEffect {
        if (!hasSubFilterRow) focusCoord.activeToolbarLastRequester = moreRequester
    }
    DisposableEffect(moreRequester) {
        onDispose {
            if (focusCoord.activeToolbarLastRequester === moreRequester) {
                focusCoord.activeToolbarLastRequester = null
            }
        }
    }
    Box {
        ActionTooltip(moreTooltip) {
            IconButton(
                onClick = {
                    val tab = s.active
                    val anchor = selectedEntries.firstOrNull { it.path == tab.focused } ?: selectedEntries.firstOrNull()
                    if (anchor != null) {
                        val visibleCount = tab.visible(s.showHidden).size
                        activeItems = buildList {
                            addAll(fileMenu(vm, s, anchor))
                            if (visibleCount > selectedEntries.size) {
                                add(MenuEntry.Divider)
                                add(
                                    MenuEntry.Item(
                                        label = vm.str(R.string.action_select_all),
                                        icon = Icons.Outlined.SelectAll,
                                        shortcut = "Ctrl+A",
                                    ) { vm.selectAll() },
                                )
                            }
                        }.trimDividersPublic()
                        open = true
                    }
                },
                modifier = Modifier.size(48.dp).focusRequester(moreRequester).focusRing(CircleShape),
                colors = colors,
            ) {
                Icon(Icons.Outlined.MoreVert, moreDesc, Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            activeItems.forEach { entry ->
                when (entry) {
                    MenuEntry.Divider -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    is MenuEntry.Item -> DropdownMenuItem(
                        text = { Text(entry.label) },
                        leadingIcon = entry.icon?.let {
                            { Icon(it, null, Modifier.size(20.dp), tint = entry.tint ?: LocalContentColor.current) }
                        },
                        trailingIcon = when {
                            entry.checked -> ({ Icon(Icons.Filled.Check, "On", Modifier.size(18.dp)) })
                            entry.submenu != null -> ({ Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) })
                            entry.shortcut != null -> ({ Hint(entry.shortcut) })
                            else -> null
                        },
                        enabled = entry.enabled,
                        onClick = {
                            val sub = entry.submenu
                            if (sub != null) activeItems = sub() else { open = false; entry.action() }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionActionButtons(
    vm: BrowserViewModel,
    actions: SelectionToolbarState,
    colors: IconButtonColors,
    showCut: Boolean = true,
    showCompress: Boolean = true,
) {
    if (actions.inTrash) {
        if (actions.canRestore) {
            val restoreLabel = stringResource(R.string.action_restore)
            SelectionActionButton(
                icon = Icons.Outlined.Restore,
                tooltip = restoreLabel,
                contentDesc = restoreLabel,
                enabled = true,
                colors = colors,
            ) { vm.restoreFromTrash() }
        }
        SelectionActionButton(
            icon = Icons.Outlined.DeleteForever,
            tooltip = stringResource(R.string.tooltip_delete_permanently),
            contentDesc = stringResource(R.string.action_delete_permanently),
            enabled = actions.canDelete,
            colors = colors,
        ) { vm.requestDelete(permanent = true) }
    } else {
        if (showCut) {
            SelectionActionButton(
                icon = Icons.Outlined.ContentCut,
                tooltip = stringResource(R.string.tooltip_cut),
                contentDesc = stringResource(R.string.action_cut),
                enabled = actions.canCut,
                colors = colors,
            ) { vm.cut() }
        }
        SelectionActionButton(
            icon = Icons.Outlined.ContentCopy,
            tooltip = stringResource(R.string.tooltip_copy),
            contentDesc = stringResource(R.string.action_copy),
            enabled = actions.canCopy,
            colors = colors,
        ) { vm.copy() }
        if (showCompress) {
            val compressLabel = stringResource(R.string.action_compress_to_zip)
            SelectionActionButton(
                icon = Icons.Outlined.Archive,
                tooltip = compressLabel,
                contentDesc = compressLabel,
                enabled = actions.canCompress,
                colors = colors,
            ) { vm.requestCompress() }
        }
        val shareLabel = stringResource(R.string.action_share)
        SelectionActionButton(
            icon = Icons.Outlined.Share,
            tooltip = shareLabel,
            contentDesc = shareLabel,
            enabled = actions.canShare,
            colors = colors,
        ) { vm.share() }
        SelectionActionButton(
            icon = Icons.Outlined.Delete,
            tooltip = stringResource(R.string.tooltip_delete),
            contentDesc = stringResource(R.string.action_delete),
            enabled = actions.canDelete,
            colors = colors,
        ) { vm.requestDelete(permanent = false) }
    }
}

@Composable
private fun SelectionActionButton(
    icon: ImageVector,
    tooltip: String,
    contentDesc: String,
    enabled: Boolean,
    colors: IconButtonColors,
    onClick: () -> Unit,
) {
    ActionTooltip(tooltip) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(48.dp).focusRing(CircleShape),
            enabled = enabled,
            colors = colors,
        ) {
            Icon(icon, contentDesc, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun SortButton(vm: BrowserViewModel, s: AppState) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val tab = s.active
    Box {
        ActionTooltip(stringResource(R.string.sort_button_label)) {
            Row(
                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh)
                    .clickable { open = true }.padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.SwapVert, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                Text(stringResource(R.string.sort_button_label), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
            }
        }
        DropdownMenu(open, { open = false }) {
            listOf(
                SortKey.Name to "Name", SortKey.Modified to "Date modified", SortKey.Type to "Type", SortKey.Size to "Size",
                SortKey.Tags to "Tags", SortKey.Permissions to "Permissions",
            ).filter { (k, _) -> s.isSortKeyAvailable(k, tab.viewMode) }.forEach { (k, label) ->
                DropdownMenuItem(
                    { Text(label) },
                    { vm.setSort(k, if (tab.sortKey == k) tab.sortAsc else true); open = false },
                    leadingIcon = { if (tab.sortKey == k) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) else Box(Modifier.size(18.dp)) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                { Text("Ascending") }, { vm.setSort(tab.sortKey, true); open = false },
                leadingIcon = { if (tab.sortAsc) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) else Box(Modifier.size(18.dp)) },
            )
            DropdownMenuItem(
                { Text("Descending") }, { vm.setSort(tab.sortKey, false); open = false },
                leadingIcon = { if (!tab.sortAsc) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) else Box(Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
internal fun OverflowMenu(
    vm: BrowserViewModel,
    s: AppState,
    showViewItems: Boolean = false,
    showSortItems: Boolean = false,
    hasDesktopCaption: Boolean = false,
    isCompactViewport: Boolean = false,
    showCompactNavItems: Boolean = false,
    hasSubFilterRow: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val virtual = FsPath.isReadOnly(s.active.path) || vm.isInTrash(s.active.path)
    val moreTooltip = stringResource(R.string.tooltip_more_options)
    val moreDesc = stringResource(R.string.action_more_options)
    val focusCoord = LocalFocusCoordinator.current
    val moreRequester = remember { FocusRequester() }
    SideEffect {
        if (!hasSubFilterRow) focusCoord.activeToolbarLastRequester = moreRequester
    }
    DisposableEffect(moreRequester) {
        onDispose {
            if (focusCoord.activeToolbarLastRequester === moreRequester) {
                focusCoord.activeToolbarLastRequester = null
            }
        }
    }
    fun check(on: Boolean): @Composable () -> Unit = { if (on) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) else Box(Modifier.size(18.dp)) }
    Box {
        ActionTooltip(moreTooltip) {
            IconButton(
                { open = true },
                Modifier.size(38.dp).focusRequester(moreRequester).focusRing(CircleShape),
                colors = IconButtonDefaults.iconButtonColors(contentColor = cs.onSurfaceVariant),
            ) { OneUiIcon(OneUiIcons.MoreHoriz, moreDesc, Modifier.size(19.dp)) }
        }
        DropdownMenu(open, { open = false }) {
            if (showCompactNavItems) {
                DropdownMenuItem(
                    { Text("Forward") },
                    { open = false; vm.forward() },
                    enabled = s.active.canGoForward,
                    trailingIcon = { Hint("Alt+→") },
                )
                DropdownMenuItem(
                    { Text("Refresh") },
                    { open = false; vm.refresh() },
                    trailingIcon = { Hint(if (s.dualPane) "Ctrl+R" else "F5") },
                )
                HorizontalDivider()
            }
            DropdownMenuItem({ Text("New folder") }, { open = false; vm.requestNewItem(true) }, enabled = !virtual, trailingIcon = { Hint("Ctrl+Shift+N") })
            DropdownMenuItem({ Text("New text file") }, { open = false; vm.requestNewItem(false) }, enabled = !virtual, trailingIcon = { Hint("Ctrl+Shift+M") })
            DropdownMenuItem({ Text("Select all") }, { open = false; vm.selectAll() }, trailingIcon = { Hint("Ctrl+A") })
            val pinTargets = s.active.selectedEntries(s.showHidden).filter { !it.isServer && !it.isShare && !FsPath.isZip(it.path) && !FsPath.isVirtual(it.path) && !vm.isInTrash(it.path) }.map { it.path }
                .ifEmpty { listOf(s.active.path).filter { !FsPath.isVirtual(it) && !FsPath.isZip(it) && !vm.isInTrash(it) } }
            if (pinTargets.isNotEmpty()) {
                val pinned = pinTargets.all { it in s.pins }
                DropdownMenuItem(
                    { Text(if (pinned) "Unpin from sidebar" else "Pin to sidebar") },
                    { open = false; vm.togglePins(pinTargets) },
                    trailingIcon = { Hint("Ctrl+B") },
                )
            }
            DropdownMenuItem({ Text("Batch rename…") }, { open = false; vm.requestBatchRename() }, enabled = !virtual, trailingIcon = { Hint("Ctrl+Shift+R") })
            DropdownMenuItem({ Text("Undo") }, { open = false; vm.undo() }, enabled = s.canUndo, trailingIcon = { Hint("Ctrl+Z") })
            DropdownMenuItem({ Text("Redo") }, { open = false; vm.redo() }, enabled = s.canRedo, trailingIcon = { Hint("Ctrl+Y") })
            HorizontalDivider()
            DropdownMenuItem({ Text("Show hidden files") }, { open = false; vm.toggleHidden() }, leadingIcon = check(s.showHidden), trailingIcon = { Hint("Ctrl+H") })
            DropdownMenuItem({ Text("Preview pane") }, { open = false; vm.togglePreview() }, leadingIcon = check(s.previewVisible), trailingIcon = { Hint("Alt+P") })
            DropdownMenuItem(
                { Text("Sidebar") },
                { open = false; if (isCompactViewport) vm.toggleCompactSidebar() else vm.toggleSidebar() },
                leadingIcon = check(if (isCompactViewport) s.compactSidebarOpen else s.sidebarVisible),
                trailingIcon = { Hint("Ctrl+\\") },
            )
            DropdownMenuItem({ Text("Dual pane") }, { open = false; vm.toggleDualPane() }, leadingIcon = check(s.dualPane), trailingIcon = { Hint("Ctrl+4") })
            HorizontalDivider()
            DropdownMenuItem({ Text("New window") }, { open = false; vm.newWindow() }, trailingIcon = { Hint("Ctrl+N") })
            DropdownMenuItem({ Text("Command palette…") }, { open = false; vm.openPalette() }, trailingIcon = { Hint("Ctrl+K") })
            DropdownMenuItem({ Text(stringResource(R.string.action_settings)) }, { open = false; vm.showSettings() }, trailingIcon = { Hint("Ctrl+,") })
            DropdownMenuItem({ Text("Keyboard shortcuts") }, { open = false; vm.showDialog(Dialog.Shortcuts) }, trailingIcon = { Hint("F1") })
            if (showViewItems) {
                HorizontalDivider()
                listOf(
                    ViewMode.Details to stringResource(R.string.action_details_view),
                    ViewMode.List to stringResource(R.string.action_list_view),
                    ViewMode.Grid to stringResource(R.string.action_grid_view),
                    ViewMode.Columns to stringResource(R.string.action_columns_view),
                ).forEach { (m, label) ->
                    DropdownMenuItem(
                        { Text(label) },
                        { open = false; vm.setViewMode(m) },
                        leadingIcon = check(s.active.viewMode == m),
                    )
                }
            }
            if (showSortItems) {
                HorizontalDivider()
                listOf(
                    SortKey.Name to "Sort by Name",
                    SortKey.Modified to "Sort by Date modified",
                    SortKey.Type to "Sort by Type",
                    SortKey.Size to "Sort by Size",
                    SortKey.Tags to "Sort by Tags",
                    SortKey.Permissions to "Sort by Permissions",
                ).filter { (k, _) -> s.isSortKeyAvailable(k, s.active.viewMode) }.forEach { (k, label) ->
                    DropdownMenuItem(
                        { Text(label) },
                        { open = false; vm.setSort(k, if (s.active.sortKey == k) s.active.sortAsc else true) },
                        leadingIcon = check(s.active.sortKey == k),
                    )
                }
                DropdownMenuItem(
                    { Text(if (s.active.sortAsc) "Sort descending" else "Sort ascending") },
                    { open = false; vm.setSort(s.active.sortKey, !s.active.sortAsc) },
                    leadingIcon = { Box(Modifier.size(18.dp)) },
                )
            }
        }
    }
}
