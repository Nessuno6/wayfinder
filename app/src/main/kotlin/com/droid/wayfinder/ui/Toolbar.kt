// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ViewHeadline
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.ViewMode
import com.droid.wayfinder.data.selectionToolbarState

internal val VIEW_TOGGLE_SLOT_WIDTH = 244.dp

@Composable
fun Toolbar(
    vm: BrowserViewModel,
    s: AppState,
    hasDesktopCaption: Boolean = WindowInsets.captionBar.getTop(LocalDensity.current) > 0,
) {
    val cs = MaterialTheme.colorScheme
    val tab = s.active
    val focusManager = LocalFocusManager.current
    var compactSearchOpen by remember { mutableStateOf(false) }
    var searchFocusPending by remember { mutableStateOf(false) }
    var searchFieldFocused by remember { mutableStateOf(false) }
    var lastHandledFocusSearch by remember { mutableStateOf(s.focusSearch) }
    BoxWithConstraints(Modifier.fillMaxWidth().background(cs.surfaceContainerLow)) {
        val wide = maxWidth
        val isCompact = wide < 600.dp
        val isNarrowCompact = wide < 480.dp
        LaunchedEffect(s.focusSearch) {
            if (s.focusSearch > lastHandledFocusSearch) {
                lastHandledFocusSearch = s.focusSearch
                if (s.addressEditing) vm.setAddressEditing(false)
                searchFocusPending = true
                if (isCompact) compactSearchOpen = true
            }
        }
        LaunchedEffect(s.addressEditing) {
            if (s.addressEditing) {
                searchFocusPending = false
                compactSearchOpen = false
            }
        }
        LaunchedEffect(isCompact) {
            if (!isCompact && compactSearchOpen) compactSearchOpen = false
        }
        val showExpandedCompactAddress = isCompact && s.addressEditing
        val showExpandedCompactSearch = isCompact && !s.addressEditing && (compactSearchOpen || tab.query.isNotEmpty())
        val iconBtnColors = IconButtonDefaults.iconButtonColors(
            contentColor = cs.onSurfaceVariant,
            disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
        )
        val selectedEntries = remember(tab.entries, tab.searchResults, tab.recentsFilter, tab.recentsNowMs, tab.selection, s.showHidden) {
            if (tab.selection.isEmpty()) emptyList()
            else tab.visible(s.showHidden).filter { it.path in tab.selection }
        }
        val showRecentsFilterRow = tab.query.isBlank() && tab.path == FsPath.RECENTS_ROOT && !showExpandedCompactAddress
        val hasSubFilterRow = tab.query.isNotBlank() || showRecentsFilterRow
        val tabInTrash = remember(tab.path) { vm.isInTrash(tab.path) }
        val selectionActions = remember(tab.path, selectedEntries, tabInTrash) {
            selectionToolbarState(tab.path, selectedEntries, inTrash = tabInTrash)
        }
        val inputTakesPrecedence = s.addressEditing || searchFocusPending || searchFieldFocused || tab.query.isNotEmpty() || showExpandedCompactSearch
        val showCompactSelectionMode = wide <= 960.dp && selectionActions.showToolbarActions && !inputTakesPrecedence
        BackHandler(enabled = s.addressEditing) {
            vm.setAddressEditing(false)
            vm.setTextFocus(false)
            focusManager.clearFocus()
        }
        BackHandler(enabled = showExpandedCompactSearch && !showCompactSelectionMode) {
            vm.setQuery("")
            focusManager.clearFocus()
            compactSearchOpen = false
            searchFocusPending = false
        }
        BackHandler(enabled = showCompactSelectionMode) {
            vm.clearSelection()
        }
        Column(Modifier.fillMaxWidth()) {
            if (showCompactSelectionMode) {
                CompactSelectionBar(vm, s, selectedEntries, selectionActions, wide, hasSubFilterRow)
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (showExpandedCompactAddress) {
                        ActionTooltip(stringResource(R.string.action_close_address)) {
                            IconButton(
                                {
                                    vm.setAddressEditing(false)
                                    vm.setTextFocus(false)
                                    focusManager.clearFocus()
                                },
                                Modifier.size(48.dp).focusRing(CircleShape),
                                colors = iconBtnColors,
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_close_address))
                            }
                        }
                        PathBar(vm, s, Modifier.weight(1f))
                        OverflowMenu(
                            vm = vm,
                            s = s,
                            showViewItems = true,
                            showSortItems = true,
                            hasDesktopCaption = hasDesktopCaption,
                            isCompactViewport = true,
                            showCompactNavItems = isNarrowCompact,
                            hasSubFilterRow = hasSubFilterRow,
                        )
                    } else if (showExpandedCompactSearch) {
                        ActionTooltip(stringResource(R.string.action_close_search)) {
                            IconButton(
                                {
                                    vm.setQuery("")
                                    focusManager.clearFocus()
                                    compactSearchOpen = false
                                    searchFocusPending = false
                                },
                                Modifier.size(48.dp).focusRing(CircleShape),
                                colors = iconBtnColors,
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_close_search))
                            }
                        }
                        SearchField(
                            vm = vm,
                            s = s,
                            modifier = Modifier.weight(1f),
                            autoFocusOnMount = compactSearchOpen,
                            focusRequested = searchFocusPending,
                            onFocusChange = { searchFieldFocused = it },
                            onFocusRequestConsumed = { searchFocusPending = false },
                            onEscapeCollapse = {
                                compactSearchOpen = false
                                searchFocusPending = false
                            },
                        )
                        OverflowMenu(
                            vm = vm,
                            s = s,
                            showViewItems = true,
                            showSortItems = true,
                            hasDesktopCaption = hasDesktopCaption,
                            isCompactViewport = true,
                            showCompactNavItems = isNarrowCompact,
                            hasSubFilterRow = hasSubFilterRow,
                        )
                    } else {
                        if (isCompact) {
                            ActionTooltip(stringResource(R.string.nav_open_sidebar)) {
                                IconButton(
                                    { vm.toggleCompactSidebar() },
                                    Modifier.size(48.dp).focusRing(CircleShape),
                                    colors = iconBtnColors,
                                ) {
                                    Icon(Icons.Outlined.Menu, stringResource(R.string.nav_open_sidebar))
                                }
                            }
                        }
                        NavButton(
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            tooltip = stringResource(R.string.tooltip_back),
                            contentDesc = stringResource(R.string.action_back),
                            enabled = tab.canGoBack,
                        ) { vm.back() }
                        if (!isNarrowCompact) {
                            NavButton(
                                icon = Icons.AutoMirrored.Outlined.ArrowForward,
                                tooltip = stringResource(R.string.tooltip_forward),
                                contentDesc = stringResource(R.string.palette_forward),
                                enabled = tab.canGoForward,
                            ) { vm.forward() }
                        }
                        NavButton(
                            icon = Icons.Outlined.ArrowUpward,
                            tooltip = stringResource(R.string.tooltip_up),
                            contentDesc = stringResource(R.string.action_up),
                            enabled = FsPath.parent(tab.path) != null,
                        ) { vm.up() }
                        PathBar(vm, s, Modifier.weight(1f))
                        if (!isNarrowCompact) {
                            val refreshTooltip = stringResource(if (s.dualPane) R.string.tooltip_refresh_ctrl_r else R.string.tooltip_refresh_f5)
                            val refreshDesc = stringResource(R.string.action_refresh)
                            ActionTooltip(refreshTooltip) {
                                IconButton({ vm.refresh() }, Modifier.size(48.dp).focusRing(CircleShape), colors = iconBtnColors) {
                                    Icon(Icons.Outlined.Refresh, refreshDesc)
                                }
                            }
                        }
                        if (wide > 1120.dp) {
                            ActionTooltip(stringResource(R.string.tooltip_undo)) {
                                IconButton({ vm.undo() }, Modifier.size(48.dp).focusRing(CircleShape), enabled = s.canUndo, colors = iconBtnColors) {
                                    Icon(Icons.AutoMirrored.Outlined.Undo, stringResource(R.string.action_undo))
                                }
                            }
                            ActionTooltip(stringResource(R.string.tooltip_redo)) {
                                IconButton({ vm.redo() }, Modifier.size(48.dp).focusRing(CircleShape), enabled = s.canRedo, colors = iconBtnColors) {
                                    Icon(Icons.AutoMirrored.Outlined.Redo, stringResource(R.string.action_redo))
                                }
                            }
                        }
                        if (isCompact) {
                            ActionTooltip(stringResource(R.string.search_placeholder)) {
                                IconButton(
                                    {
                                        compactSearchOpen = true
                                        vm.requestSearchFocus()
                                    },
                                    Modifier.size(48.dp).focusRing(CircleShape),
                                    colors = iconBtnColors,
                                ) {
                                    Icon(Icons.Outlined.Search, stringResource(R.string.search_placeholder))
                                }
                            }
                        } else {
                            SearchField(
                                vm = vm,
                                s = s,
                                modifier = Modifier.width(if (wide > 1160.dp) 260.dp else if (wide > 1000.dp) 200.dp else 176.dp),
                                focusRequested = searchFocusPending,
                                onFocusChange = { searchFieldFocused = it },
                                onFocusRequestConsumed = { searchFocusPending = false },
                                onEscapeCollapse = { searchFocusPending = false },
                            )
                        }
                        if (wide > 960.dp) {
                            if (selectionActions.showToolbarActions) SelectionActions(vm, selectionActions)
                            else ViewToggle(vm, tab.viewMode, s.dualPane)
                        }
                        if (wide > 760.dp) SortButton(vm, s)
                        OverflowMenu(
                            vm = vm,
                            s = s,
                            showViewItems = wide <= 960.dp || selectionActions.showToolbarActions,
                            showSortItems = wide <= 760.dp,
                            hasDesktopCaption = hasDesktopCaption,
                            isCompactViewport = isCompact,
                            showCompactNavItems = isNarrowCompact,
                            hasSubFilterRow = hasSubFilterRow,
                        )
                    }
                }
            }
            if (tab.query.isNotBlank()) SearchFilterRow(vm, tab)
            else if (showRecentsFilterRow) RecentsFilterRow(vm, tab, wide)
        }
        if (tab.loading || tab.searching) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).align(Alignment.BottomStart))
        }
    }
}

@Composable
private fun NavButton(icon: ImageVector, tooltip: String, contentDesc: String, enabled: Boolean, onClick: () -> Unit) {
    ActionTooltip(tooltip) {
        FilledTonalIconButton(onClick, Modifier.size(48.dp).focusRing(CircleShape), enabled = enabled) { Icon(icon, contentDesc, Modifier.size(20.dp)) }
    }
}

private data class ViewToggleOption(
    val mode: ViewMode,
    val icon: ImageVector,
    val tooltip: String,
    val contentDesc: String,
)

@Composable
private fun ViewToggle(vm: BrowserViewModel, mode: ViewMode, dual: Boolean) {
    val cs = MaterialTheme.colorScheme
    val menu = LocalMenu.current
    val dualTooltip = stringResource(R.string.tooltip_dual_pane)
    val dualDesc = stringResource(R.string.action_dual_pane)
    val toggleDualDesc = stringResource(R.string.action_toggle_dual_pane)
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(cs.surfaceContainerHigh).padding(2.dp)) {
        listOf(
            ViewToggleOption(ViewMode.Details, Icons.AutoMirrored.Outlined.ViewList, stringResource(R.string.tooltip_details_view), stringResource(R.string.action_details_view)),
            ViewToggleOption(ViewMode.List, Icons.Outlined.ViewHeadline, stringResource(R.string.action_list_view), stringResource(R.string.action_list_view)),
            ViewToggleOption(ViewMode.Grid, Icons.Outlined.GridView, stringResource(R.string.tooltip_grid_view), stringResource(R.string.action_grid_view)),
            ViewToggleOption(ViewMode.Columns, Icons.Outlined.ViewColumn, stringResource(R.string.tooltip_columns_view) + " (right-click or hold for right-pane layout)", stringResource(R.string.action_columns_view)),
        ).forEach { opt ->
            val sel = opt.mode == mode
            val isColumns = opt.mode == ViewMode.Columns
            fun showColumnsMenu(off: androidx.compose.ui.geometry.Offset) {
                val leafGrid = vm.state.value.millerLeafGrid
                menu.show(
                    off,
                    listOf(
                        MenuEntry.Item("Right column: List view", Icons.Outlined.ViewHeadline, checked = !leafGrid) {
                            vm.setMillerLeafGrid(false)
                            vm.setViewMode(ViewMode.Columns)
                        },
                        MenuEntry.Item("Right column: Grid view", Icons.Outlined.GridView, checked = leafGrid) {
                            vm.setMillerLeafGrid(true)
                            vm.setViewMode(ViewMode.Columns)
                        },
                    ),
                )
            }
            ActionTooltip(opt.tooltip) {
                Box(
                    Modifier.size(width = 48.dp, height = 48.dp)
                        .focusRing(RoundedCornerShape(24.dp))
                        .semantics {
                            role = Role.Tab
                            this.selected = sel
                        }
                        .clip(RoundedCornerShape(24.dp))
                        .background(if (sel) cs.secondaryContainer else Color.Transparent)
                        .then(
                            if (isColumns) {
                                Modifier.mouseGestures(
                                    key = "view_columns_toggle",
                                    role = Role.Tab,
                                    onClickLabel = opt.contentDesc,
                                    onClick = { _, _, _ -> vm.setViewMode(ViewMode.Columns) },
                                    onSecondary = { off -> showColumnsMenu(off) },
                                    onLongPress = { off -> showColumnsMenu(off) },
                                )
                            } else {
                                Modifier.clickable(role = Role.Tab, onClickLabel = opt.contentDesc) { vm.setViewMode(opt.mode) }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) { Icon(opt.icon, opt.contentDesc, Modifier.size(20.dp), tint = if (sel) cs.onSecondaryContainer else cs.onSurfaceVariant) }
            }
        }
        ActionTooltip(dualTooltip) {
            Box(
                Modifier.size(width = 48.dp, height = 48.dp)
                    .focusRing(RoundedCornerShape(24.dp))
                    .semantics {
                        role = Role.Checkbox
                        this.selected = dual
                    }
                    .clip(RoundedCornerShape(24.dp))
                    .background(if (dual) cs.tertiaryContainer else Color.Transparent)
                    .clickable(role = Role.Checkbox, onClickLabel = toggleDualDesc) { vm.toggleDualPane() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.VerticalSplit, dualDesc, Modifier.size(20.dp), tint = if (dual) cs.onTertiaryContainer else cs.onSurfaceVariant) }
        }
    }
}

@Composable
fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
