// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.ViewMode
import com.droid.wayfinder.data.SelectionToolbarState
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes

/**
 * Windows 11 Explorer–inspired Command Bar styled in Samsung One UI 9:
 * `+ New ▾ | Cut Copy Paste Rename Share Delete | Sort ▾ View ▾ Filter ▾ ···      [Details]`
 */
@Composable
internal fun ExplorerCommandBar(
    vm: BrowserViewModel,
    s: AppState,
    selectionActions: SelectionToolbarState,
    wide: Dp,
    hasDesktopCaption: Boolean,
    hasSubFilterRow: Boolean,
) {
    val tab = s.active
    val isWritable = !FsPath.isReadOnly(tab.path)
    val canPaste = isWritable && s.clipboard != null
    val hasSelection = tab.selection.isNotEmpty()
    val canMutateSelection = selectionActions.canCut
    val canRename = tab.selection.size == 1 && !FsPath.isReadOnly(tab.path)
    val canShare = selectionActions.canShare
    val canDelete = selectionActions.canDelete

    val scrollState = rememberScrollState()

    ColumnWithDivider {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(scrollState),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // + New ▾
                NewItemMenuButton(vm = vm, enabled = isWritable)

                CommandDivider()

                // Cut, Copy, Paste, Rename, Share, Delete
                CommandIconButton(
                    iconRes = OneUiIcons.Cut,
                    tooltip = stringResource(R.string.action_cut),
                    enabled = canMutateSelection,
                ) { vm.cut() }

                CommandIconButton(
                    iconRes = OneUiIcons.Copy,
                    tooltip = stringResource(R.string.action_copy),
                    enabled = hasSelection,
                ) { vm.copy() }

                CommandIconButton(
                    iconRes = OneUiIcons.Paste,
                    tooltip = stringResource(R.string.action_paste),
                    enabled = canPaste,
                ) { vm.paste() }

                CommandIconButton(
                    iconRes = OneUiIcons.Edit,
                    tooltip = stringResource(R.string.action_rename),
                    enabled = canRename,
                ) {
                    tab.selection.firstOrNull()?.let { p -> vm.showDialog(Dialog.Rename(p, FsPath.name(p))) }
                }

                CommandIconButton(
                    iconRes = OneUiIcons.Share,
                    tooltip = stringResource(R.string.action_share),
                    enabled = canShare,
                ) { vm.share() }

                CommandIconButton(
                    iconRes = OneUiIcons.Trash,
                    tooltip = stringResource(R.string.action_delete),
                    enabled = canDelete,
                ) { vm.requestDelete(permanent = false) }

                CommandDivider()

                // Sort ▾
                CommandSortMenuButton(vm = vm, tab = tab)

                // View ▾
                CommandViewMenuButton(vm = vm, s = s, tab = tab)

                // Filter ▾
                CommandFilterMenuButton(vm = vm, s = s)

                // ··· Overflow menu
                OverflowMenu(
                    vm = vm,
                    s = s,
                    showViewItems = false,
                    showSortItems = false,
                    hasDesktopCaption = hasDesktopCaption,
                    isCompactViewport = wide < 600.dp,
                    showCompactNavItems = wide < 480.dp,
                    hasSubFilterRow = hasSubFilterRow,
                )
            }

            if (wide >= 640.dp) {
                Spacer(Modifier.width(8.dp))
                CommandDetailsButton(
                    active = s.previewVisible,
                    onClick = { vm.togglePreview() },
                )
            }
        }
    }
}

@Composable
private fun ColumnWithDivider(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = OneUi.colors.divider)
        content()
    }
}

@Composable
private fun CommandDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 6.dp)
            .width(1.dp)
            .height(20.dp)
            .background(OneUi.colors.divider),
    )
}

@Composable
private fun CommandIconButton(
    @DrawableRes iconRes: Int,
    tooltip: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = if (hovered && enabled) OneUi.colors.pressed else Color.Transparent

    ActionTooltip(tooltip) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bg)
                .hoverable(interaction)
                .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
                .alpha(if (enabled) 1f else 0.36f),
            contentAlignment = Alignment.Center,
        ) {
            OneUiIcon(
                resId = iconRes,
                contentDescription = tooltip,
                modifier = Modifier.size(18.dp),
                tint = OneUi.colors.onSurface,
            )
        }
    }
}

@Composable
private fun CommandDropdownTrigger(
    @DrawableRes iconRes: Int,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = if (hovered && enabled) OneUi.colors.pressed else Color.Transparent

    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .hoverable(interaction)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.40f)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OneUiIcon(
            resId = iconRes,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            tint = OneUi.colors.onSurface,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = OneUi.colors.onSurface,
            maxLines = 1,
        )
        OneUiIcon(
            resId = OneUiIcons.ChevronDown,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = OneUi.colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun NewItemMenuButton(vm: BrowserViewModel, enabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        CommandDropdownTrigger(
            iconRes = OneUiIcons.Add,
            label = stringResource(R.string.cmd_new),
            enabled = enabled,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_new_folder)) },
                leadingIcon = { OneUiIcon(OneUiIcons.Folder, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.showDialog(Dialog.NewItem(folder = true)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_new_text_file)) },
                leadingIcon = { OneUiIcon(OneUiIcons.Document, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.showDialog(Dialog.NewItem(folder = false)) },
            )
        }
    }
}

@Composable
private fun CommandSortMenuButton(vm: BrowserViewModel, tab: TabState) {
    var open by remember { mutableStateOf(false) }
    Box {
        CommandDropdownTrigger(
            iconRes = OneUiIcons.Sort,
            label = stringResource(R.string.sort_button_label),
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(
                SortKey.Name to "Name",
                SortKey.Modified to "Date modified",
                SortKey.Size to "Size",
                SortKey.Type to "Type",
            ).forEach { (key, title) ->
                val selected = tab.sortKey == key
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (selected) "$title (${if (tab.sortAsc) "↑" else "↓"})" else title,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    onClick = { open = false; vm.setSort(key) },
                )
            }
        }
    }
}

@Composable
private fun CommandViewMenuButton(vm: BrowserViewModel, s: AppState, tab: TabState) {
    var open by remember { mutableStateOf(false) }
    val iconRes = when {
        s.dualPane -> OneUiIcons.SplitView
        tab.viewMode == ViewMode.Grid -> OneUiIcons.ViewGrid
        tab.viewMode == ViewMode.Columns -> OneUiIcons.ViewColumns
        else -> OneUiIcons.ViewList
    }
    Box {
        CommandDropdownTrigger(
            iconRes = iconRes,
            label = stringResource(R.string.cmd_view),
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_details_view)) },
                leadingIcon = { OneUiIcon(OneUiIcons.ViewList, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.setViewMode(ViewMode.Details) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_list_view)) },
                leadingIcon = { OneUiIcon(OneUiIcons.ViewList, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.setViewMode(ViewMode.List) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_grid_view)) },
                leadingIcon = { OneUiIcon(OneUiIcons.ViewGrid, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.setViewMode(ViewMode.Grid) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_columns_view)) },
                leadingIcon = { OneUiIcon(OneUiIcons.ViewColumns, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.setViewMode(ViewMode.Columns) },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (s.dualPane) stringResource(R.string.action_close_dual_pane) else stringResource(R.string.action_dual_pane)) },
                leadingIcon = { OneUiIcon(OneUiIcons.SplitView, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.toggleDualPane() },
            )
        }
    }
}

@Composable
private fun CommandFilterMenuButton(vm: BrowserViewModel, s: AppState) {
    var open by remember { mutableStateOf(false) }
    Box {
        CommandDropdownTrigger(
            iconRes = OneUiIcons.Filter,
            label = stringResource(R.string.cmd_filter),
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(if (s.showHidden) "Hide hidden files" else stringResource(R.string.action_show_hidden_files)) },
                onClick = { open = false; vm.toggleHidden() },
            )
            DropdownMenuItem(
                text = { Text("Search this folder (Ctrl+F)") },
                leadingIcon = { OneUiIcon(OneUiIcons.Search, null, Modifier.size(18.dp)) },
                onClick = { open = false; vm.requestSearchFocus() },
            )
        }
    }
}

@Composable
private fun CommandDetailsButton(
    active: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        active -> cs.secondaryContainer
        hovered -> OneUi.colors.pressed
        else -> Color.Transparent
    }
    val fg = if (active) cs.onSecondaryContainer else OneUi.colors.onSurface

    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(OneUiShapes.Capsule)
            .background(bg)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OneUiIcon(
            resId = OneUiIcons.DetailsPane,
            contentDescription = stringResource(R.string.cmd_details),
            modifier = Modifier.size(17.dp),
            tint = fg,
        )
        Text(
            text = stringResource(R.string.cmd_details),
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 13.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = fg,
            maxLines = 1,
        )
    }
}
