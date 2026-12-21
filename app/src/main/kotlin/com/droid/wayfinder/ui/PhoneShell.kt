// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.os.StatFs
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.SettingsSection
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.ViewMode
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.data.selectionToolbarState
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiDimens
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.recoilClickable
import com.droid.wayfinder.ui.theme.rememberDevicePopupShape

private enum class PhoneTab(
    val label: String,
    @param:DrawableRes val iconRes: Int,
) {
    Home("Home", OneUiIcons.Home),
    Browse("Browse", OneUiIcons.Folder),
    Recent("Recent", OneUiIcons.Recent),
    Tools("Tools", OneUiIcons.Settings),
}

/**
 * Native Samsung One UI 9 phone experience (active when viewport width < 600dp and not in desktop caption mode):
 * - Full-bleed One UI 9 canvas (`#F3F3F5` light / `#010102` true-black dark)
 * - Floating glass top-right action pill (Tabs, Search, More/Settings)
 * - Grouped 26dp flat One UI cards with 10dp page margins (My Files–style Quick Access grid, Storage bar, Recent/Favourites)
 * - Floating glass bottom navigation capsule (56dp tall, 8dp above nav bar, 48dp inner selected capsule)
 * - Progressive bottom fade veil and floating selection bar
 */
@Composable
fun PhoneShell(
    vm: BrowserViewModel,
    s: AppState,
    modifier: Modifier = Modifier,
) {
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme
    val tab = s.active
    var phoneTab by rememberSaveable { mutableStateOf(PhoneTab.Home) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var tabsSheetOpen by rememberSaveable { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var newMenuOpen by remember { mutableStateOf(false) }

    val isSubFolder = tab.path != FsPath.HOME_ROOT && tab.path != FsPath.RECENTS_ROOT && tab.path != FsPath.STARRED_ROOT && phoneTab != PhoneTab.Browse && phoneTab != PhoneTab.Tools
    val inFolderBrowser = tab.path != FsPath.HOME_ROOT && phoneTab == PhoneTab.Home ||
        (phoneTab == PhoneTab.Browse && tab.path != FsPath.HOME_ROOT && tab.path != FsPath.RECENTS_ROOT && tab.path != FsPath.STARRED_ROOT && tab.path != "__browse_hub__")
    val browsingActualDir = tab.path != FsPath.HOME_ROOT && tab.path != FsPath.RECENTS_ROOT && tab.path != FsPath.STARRED_ROOT &&
        (phoneTab == PhoneTab.Home || phoneTab == PhoneTab.Recent)

    // Keep phoneTab synced if user navigates to Home or Recents externally
    LaunchedEffect(tab.path) {
        if (tab.path == FsPath.HOME_ROOT && phoneTab == PhoneTab.Recent) {
            phoneTab = PhoneTab.Home
        }
    }

    val selectedEntries = remember(tab.entries, tab.searchResults, tab.selection, s.showHidden) {
        if (tab.selection.isEmpty()) emptyList()
        else tab.visible(s.showHidden).filter { it.path in tab.selection }
    }
    val tabInTrash = remember(tab.path) { vm.isInTrash(tab.path) }
    val selectionActions = remember(tab.path, selectedEntries, tabInTrash) {
        selectionToolbarState(tab.path, selectedEntries, inTrash = tabInTrash)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(oneUi.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            // Top bar: One UI 9 Compact/Sub-page Header + Floating Glass Action Pill
            PhoneTopHeader(
                vm = vm,
                s = s,
                tab = tab,
                phoneTab = phoneTab,
                browsingFolder = browsingActualDir || (phoneTab == PhoneTab.Browse && tab.path != FsPath.HOME_ROOT && tab.path != FsPath.RECENTS_ROOT && tab.path != FsPath.STARRED_ROOT),
                searchOpen = searchOpen || tab.query.isNotEmpty(),
                onBack = {
                    if (tab.canGoBack) vm.back()
                    else {
                        vm.navigate(FsPath.HOME_ROOT)
                        phoneTab = PhoneTab.Home
                    }
                },
                onOpenSearch = { searchOpen = true },
                onCloseSearch = {
                    searchOpen = false
                    if (tab.query.isNotEmpty()) vm.setQuery("")
                },
                onOpenTabs = { tabsSheetOpen = true },
                onOpenNew = { newMenuOpen = true },
                onOpenSort = { sortMenuOpen = true },
                onOpenMore = { moreMenuOpen = true },
                newMenuContent = {
                    DropdownMenu(expanded = newMenuOpen, onDismissRequest = { newMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_new_folder)) },
                            leadingIcon = { OneUiIcon(OneUiIcons.Folder, null, Modifier.size(18.dp)) },
                            onClick = { newMenuOpen = false; vm.showDialog(Dialog.NewItem(folder = true)) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_new_text_file)) },
                            leadingIcon = { OneUiIcon(OneUiIcons.Document, null, Modifier.size(18.dp)) },
                            onClick = { newMenuOpen = false; vm.showDialog(Dialog.NewItem(folder = false)) },
                        )
                    }
                },
                sortMenuContent = {
                    DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                        listOf(
                            SortKey.Name to "Name",
                            SortKey.Modified to "Date modified",
                            SortKey.Size to "Size",
                            SortKey.Type to "Type",
                        ).forEach { (key, title) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (tab.sortKey == key) "$title (${if (tab.sortAsc) "↑" else "↓"})" else title,
                                        fontWeight = if (tab.sortKey == key) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                onClick = { sortMenuOpen = false; vm.setSort(key) },
                            )
                        }
                    }
                },
                moreMenuContent = {
                    DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(if (tab.viewMode == ViewMode.Grid) "List view" else "Grid view") },
                            leadingIcon = {
                                OneUiIcon(
                                    if (tab.viewMode == ViewMode.Grid) OneUiIcons.ViewList else OneUiIcons.ViewGrid,
                                    null,
                                    Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                moreMenuOpen = false
                                vm.setViewMode(if (tab.viewMode == ViewMode.Grid) ViewMode.Details else ViewMode.Grid)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (s.showHidden) "Hide hidden files" else "Show hidden files") },
                            onClick = { moreMenuOpen = false; vm.toggleHidden() },
                        )
                        DropdownMenuItem(
                            text = { Text("Refresh") },
                            leadingIcon = { OneUiIcon(OneUiIcons.Refresh, null, Modifier.size(18.dp)) },
                            onClick = { moreMenuOpen = false; vm.refresh() },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Settings") },
                            leadingIcon = { OneUiIcon(OneUiIcons.Settings, null, Modifier.size(18.dp)) },
                            onClick = { moreMenuOpen = false; vm.showSettings() },
                        )
                    }
                },
            )

            // Main content area
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    tab.query.isNotBlank() -> {
                        PhoneFolderContent(vm, s, tab)
                    }
                    phoneTab == PhoneTab.Tools -> {
                        PhoneToolsScreen(vm, s)
                    }
                    phoneTab == PhoneTab.Browse && (tab.path == FsPath.HOME_ROOT || tab.path == FsPath.RECENTS_ROOT) -> {
                        PhoneBrowseHubScreen(
                            vm = vm,
                            s = s,
                            onOpenPath = { path ->
                                vm.navigate(path)
                                phoneTab = PhoneTab.Home
                            },
                        )
                    }
                    phoneTab == PhoneTab.Recent && (tab.path == FsPath.HOME_ROOT || tab.path == FsPath.RECENTS_ROOT) -> {
                        PhoneRecentScreen(vm, s, tab)
                    }
                    tab.path == FsPath.HOME_ROOT -> {
                        PhoneHomeScreen(
                            vm = vm,
                            s = s,
                            tab = tab,
                            onNavigateToPath = { path -> vm.navigate(path) },
                        )
                    }
                    else -> {
                        PhoneFolderContent(vm, s, tab)
                    }
                }
            }
        }

        // Progressive bottom edge veil (One UI 9 Rule #7)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(OneUiDimens.EdgeVeilBottom)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            oneUi.background.copy(alpha = 0.85f),
                            oneUi.background,
                        ),
                    ),
                ),
        )

        // Bottom Floating Glass Capsule: Selection Actions OR 4-Tab Navigation Pill (One UI 9 Rule #2)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = OneUiDimens.BottomNavOffset, start = 16.dp, end = 16.dp),
        ) {
            androidx.compose.animation.AnimatedContent(
                targetState = selectionActions.showToolbarActions,
                transitionSpec = {
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                        androidx.compose.animation.scaleIn(
                            initialScale = 0.92f,
                            animationSpec = androidx.compose.animation.core.tween(220),
                        ) +
                        androidx.compose.animation.slideInVertically(
                            animationSpec = androidx.compose.animation.core.tween(220),
                        ) { it / 3 })
                        .togetherWith(
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) +
                                androidx.compose.animation.scaleOut(
                                    targetScale = 0.92f,
                                    animationSpec = androidx.compose.animation.core.tween(150),
                                ) +
                                androidx.compose.animation.slideOutVertically(
                                    animationSpec = androidx.compose.animation.core.tween(150),
                                ) { it / 3 },
                        )
                },
                label = "bottomGlassPillSwitch",
            ) { showSelection ->
                if (showSelection) {
                    PhoneSelectionGlassPill(
                        vm = vm,
                        count = selectedEntries.size,
                        actions = selectionActions,
                    )
                } else {
                    PhoneFloatingNavPill(
                        activeTab = phoneTab,
                        onSelect = { selected ->
                            phoneTab = selected
                            when (selected) {
                                PhoneTab.Home -> if (tab.path != FsPath.HOME_ROOT) vm.navigate(FsPath.HOME_ROOT)
                                PhoneTab.Browse -> if (tab.path != FsPath.HOME_ROOT && tab.path != FsPath.RECENTS_ROOT) {
                                    vm.navigate(FsPath.HOME_ROOT)
                                }
                                PhoneTab.Recent -> if (tab.path != FsPath.RECENTS_ROOT) vm.navigate(FsPath.RECENTS_ROOT)
                                PhoneTab.Tools -> Unit
                            }
                        },
                    )
                }
            }
        }
    }

    // One UI 9 Tabs Switcher Dialog
    if (tabsSheetOpen) {
        AlertDialog(
            onDismissRequest = { tabsSheetOpen = false },
            shape = rememberDevicePopupShape(),
            containerColor = oneUi.surface,
            title = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Open tabs (${s.tabs.size})", style = OneUi.type.subpageTitle, modifier = Modifier.weight(1f))
                    FilledTonalButton(
                        onClick = {
                            tabsSheetOpen = false
                            vm.newTab(FsPath.HOME_ROOT)
                            phoneTab = PhoneTab.Home
                        },
                        shape = OneUiShapes.Capsule,
                    ) {
                        OneUiIcon(OneUiIcons.Add, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New")
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.tabs.forEach { t ->
                        val isCurrent = t.id == s.activeId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isCurrent) cs.secondaryContainer else oneUi.background)
                                .clickable {
                                    vm.selectTab(t.id)
                                    tabsSheetOpen = false
                                    if (t.path == FsPath.HOME_ROOT) phoneTab = PhoneTab.Home
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OneUiIcon(
                                resId = if (t.path == FsPath.HOME_ROOT) OneUiIcons.Home else OneUiIcons.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (isCurrent) cs.onSecondaryContainer else oneUi.onSurfaceVariant,
                            )
                            Text(
                                text = s.titleOf(t.path),
                                style = OneUi.type.body,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) cs.onSecondaryContainer else oneUi.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (s.tabs.size > 1) {
                                Box(
                                    modifier = Modifier.size(28.dp).clip(CircleShape).clickable { vm.closeTab(t.id) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OneUiIcon(OneUiIcons.Close, "Close tab", Modifier.size(15.dp), tint = oneUi.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { tabsSheetOpen = false }) { Text("Done") }
            },
        )
    }
}

@Composable
private fun PhoneTopHeader(
    vm: BrowserViewModel,
    s: AppState,
    tab: TabState,
    phoneTab: PhoneTab,
    browsingFolder: Boolean,
    searchOpen: Boolean,
    onBack: () -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenNew: () -> Unit,
    onOpenSort: () -> Unit,
    onOpenMore: () -> Unit,
    newMenuContent: @Composable () -> Unit,
    sortMenuContent: @Composable () -> Unit,
    moreMenuContent: @Composable () -> Unit,
) {
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme
    val searchFocus = remember { FocusRequester() }

    LaunchedEffect(searchOpen) {
        if (searchOpen) runCatching { searchFocus.requestFocus() }
    }

    if (searchOpen) {
        // Floating One UI 9 Search Capsule
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(oneUi.glass)
                    .border(1.dp, oneUi.glassRim, CircleShape)
                    .clickable(onClick = onCloseSearch),
                contentAlignment = Alignment.Center,
            ) {
                OneUiIcon(OneUiIcons.Back, "Close search", Modifier.size(20.dp), tint = oneUi.onSurface)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(OneUiShapes.Capsule)
                    .background(oneUi.searchPill)
                    .border(1.dp, oneUi.glassRim, OneUiShapes.Capsule)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OneUiIcon(OneUiIcons.Search, null, Modifier.size(18.dp), tint = oneUi.onSurfaceVariant)
                Box(Modifier.weight(1f)) {
                    if (tab.query.isEmpty()) {
                        Text(
                            "Search ${s.titleOf(tab.path)}…",
                            style = OneUi.type.body,
                            color = oneUi.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = tab.query,
                        onValueChange = { vm.setQuery(it) },
                        singleLine = true,
                        textStyle = OneUi.type.body.copy(color = oneUi.onSurface),
                        cursorBrush = SolidColor(cs.primary),
                        modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                    )
                }
                if (tab.query.isNotEmpty()) {
                    Box(
                        modifier = Modifier.size(28.dp).clip(CircleShape).clickable { vm.setQuery("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        OneUiIcon(OneUiIcons.Close, "Clear", Modifier.size(16.dp), tint = oneUi.onSurfaceVariant)
                    }
                }
            }
        }
        return
    }

    val title = when {
        browsingFolder -> s.titleOf(tab.path)
        phoneTab == PhoneTab.Home -> "Wayfinder"
        phoneTab == PhoneTab.Browse -> "Browse"
        phoneTab == PhoneTab.Recent -> "Recent"
        phoneTab == PhoneTab.Tools -> "Tools"
        else -> "Wayfinder"
    }

    val pillElevation = if (oneUi.isDark) 0.dp else OneUiDimens.ElevationMd

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(start = if (browsingFolder) 12.dp else 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (browsingFolder) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .shadow(pillElevation, CircleShape, clip = false)
                        .clip(CircleShape)
                        .background(oneUi.glass)
                        .border(1.dp, oneUi.glassRim, CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.Back, "Back", Modifier.size(20.dp), tint = oneUi.onSurface)
                }
            }

            Text(
                text = title,
                style = if (browsingFolder) OneUi.type.subpageTitle else OneUi.type.toolbarTitle.copy(fontSize = 24.sp),
                color = oneUi.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            // One UI 9 Top-Right Floating Glass Action Pill (48dp tall, 40dp slots, 4dp pad)
            Row(
                modifier = Modifier
                    .height(OneUiDimens.TopPillHeight)
                    .shadow(pillElevation, OneUiShapes.Capsule, clip = false)
                    .clip(OneUiShapes.Capsule)
                    .background(oneUi.glass)
                    .border(1.dp, oneUi.glassRim, OneUiShapes.Capsule)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (browsingFolder && !FsPath.isReadOnly(tab.path)) {
                    Box {
                        Box(
                            modifier = Modifier.size(OneUiDimens.ActionSlot).clip(CircleShape).clickable(onClick = onOpenNew),
                            contentAlignment = Alignment.Center,
                        ) {
                            OneUiIcon(OneUiIcons.Add, "New", Modifier.size(20.dp), tint = oneUi.onSurface)
                        }
                        newMenuContent()
                    }
                    Box {
                        Box(
                            modifier = Modifier.size(OneUiDimens.ActionSlot).clip(CircleShape).clickable(onClick = onOpenSort),
                            contentAlignment = Alignment.Center,
                        ) {
                            OneUiIcon(OneUiIcons.Sort, "Sort", Modifier.size(20.dp), tint = oneUi.onSurface)
                        }
                        sortMenuContent()
                    }
                } else {
                    // Tab count pill slot
                    Box(
                        modifier = Modifier.size(OneUiDimens.ActionSlot).clip(CircleShape).clickable(onClick = onOpenTabs),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .border(1.6.dp, oneUi.onSurface, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = s.tabs.size.toString(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = oneUi.onSurface,
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.size(OneUiDimens.ActionSlot).clip(CircleShape).clickable(onClick = onOpenSearch),
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.Search, "Search", Modifier.size(20.dp), tint = oneUi.onSurface)
                }

                Box {
                    Box(
                        modifier = Modifier.size(OneUiDimens.ActionSlot).clip(CircleShape).clickable(onClick = onOpenMore),
                        contentAlignment = Alignment.Center,
                    ) {
                        OneUiIcon(OneUiIcons.MoreHoriz, "More options", Modifier.size(20.dp), tint = oneUi.onSurface)
                    }
                    moreMenuContent()
                }
            }
        }

        // Compact breadcrumb strip when inside a nested folder
        if (browsingFolder) {
            val crumbs = remember(tab.path, s.roots) {
                FsPath.breadcrumbs(tab.path, s.roots.associate { it.path to it.label })
            }
            if (crumbs.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    crumbs.forEachIndexed { idx, (label, path) ->
                        if (idx > 0) {
                            OneUiIcon(OneUiIcons.ChevronRight, null, Modifier.size(14.dp), tint = oneUi.onSurfaceTertiary)
                        }
                        val isLast = idx == crumbs.lastIndex
                        Text(
                            text = label,
                            style = OneUi.type.caption.copy(fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal),
                            color = if (isLast) cs.primary else oneUi.onSurfaceVariant,
                            modifier = Modifier
                                .clip(OneUiShapes.Capsule)
                                .clickable(enabled = !isLast) { vm.navigate(path) }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneHomeScreen(
    vm: BrowserViewModel,
    s: AppState,
    tab: TabState,
    onNavigateToPath: (String) -> Unit,
) {
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme
    var showFavourites by rememberSaveable { mutableStateOf(false) }

    val visibleRecents = remember(tab.entries, tab.recentsFilter, tab.recentsNowMs, s.showHidden) {
        tab.visible(s.showHidden).take(40)
    }
    val displayedFiles = remember(showFavourites, visibleRecents, s.homeFavourites, s.showHidden) {
        if (showFavourites) s.homeFavourites.filter { s.showHidden || !it.isHidden }
        else visibleRecents
    }

    val storageStats = remember(s.primaryRootPath) {
        val root = s.primaryRootPath ?: return@remember null
        runCatching {
            val sf = StatFs(root)
            val total = sf.totalBytes
            val free = sf.availableBytes
            val used = (total - free).coerceAtLeast(0L)
            Triple(used, total, if (total > 0L) (used.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f)
        }.getOrNull()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = OneUiDimens.PageMargin, end = OneUiDimens.PageMargin, top = 4.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Card 1: Quick Access — Compact 2-column One UI My Files Grid
        item(key = "phone_quick_access") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.quick_access_section),
                    style = OneUi.type.sectionLabel,
                    color = oneUi.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = OneUiShapes.Card,
                    color = oneUi.surface,
                    tonalElevation = 0.dp,
                ) {
                    val rows = remember(s.pins) { s.pins.chunked(2) }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rows.forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                pair.forEach { pinPath ->
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(OneUiShapes.TileSmall)
                                            .background(oneUi.background.copy(alpha = 0.65f))
                                            .clickable { vm.openPinned(pinPath) }
                                            .padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        OneUiFolderBadge(path = pinPath, size = 32.dp)
                                        Text(
                                            text = s.titleOf(pinPath),
                                            style = OneUi.type.body.copy(fontWeight = FontWeight.Medium, fontSize = 14.sp),
                                            color = oneUi.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        // Card 2: Storage & Devices (Samsung My Files style)
        item(key = "phone_storage_card") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Storage",
                    style = OneUi.type.sectionLabel,
                    color = oneUi.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = OneUiShapes.Card,
                    color = oneUi.surface,
                    tonalElevation = 0.dp,
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        s.roots.forEachIndexed { idx, root ->
                            if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onNavigateToPath(root.path) }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    OneUiIcon(
                                        resId = if (root.removable) OneUiIcons.SdCard else OneUiIcons.Mobile,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                        tint = cs.primary,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(root.label, style = OneUi.type.listPrimary, fontSize = 16.sp)
                                        if (!root.removable && storageStats != null) {
                                            Text(
                                                "${formatSize(storageStats.first)} / ${formatSize(storageStats.second)}",
                                                style = OneUi.type.listSecondary,
                                                color = oneUi.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    OneUiIcon(OneUiIcons.ChevronRight, null, Modifier.size(16.dp), tint = oneUi.onSurfaceTertiary)
                                }
                                if (!root.removable && storageStats != null) {
                                    LinearProgressIndicator(
                                        progress = { storageStats.third },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 36.dp)
                                            .height(5.dp)
                                            .clip(OneUiShapes.Capsule),
                                        color = cs.primary,
                                        trackColor = oneUi.surfaceContainer,
                                    )
                                }
                            }
                        }

                        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                        PhoneLocationRow(
                            iconRes = OneUiIcons.Network,
                            label = "Network & Servers",
                            subtitle = if (s.mounts.isEmpty()) "SMB, SFTP, WebDAV, FTP" else "${s.mounts.size} mounted",
                            onClick = { onNavigateToPath(FsPath.SMB_ROOT) },
                        )
                        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                        PhoneLocationRow(
                            iconRes = OneUiIcons.Trash,
                            label = stringResource(R.string.nav_trash),
                            subtitle = "Deleted items",
                            onClick = { onNavigateToPath(FsPath.TRASH_ROOT) },
                        )
                    }
                }
            }
        }

        // Card 3: Recent & Favourites
        item(key = "phone_recent_header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhonePillChip(
                    label = stringResource(R.string.home_recent_tab),
                    iconRes = OneUiIcons.Recent,
                    selected = !showFavourites,
                    onClick = { showFavourites = false },
                )
                PhonePillChip(
                    label = stringResource(R.string.home_favourites_tab),
                    iconRes = if (showFavourites) OneUiIcons.StarFilled else OneUiIcons.Star,
                    selected = showFavourites,
                    onClick = { showFavourites = true },
                )
            }
        }

        item(key = "phone_recent_card") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = OneUiShapes.Card,
                color = oneUi.surface,
                tonalElevation = 0.dp,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    when {
                        !showFavourites && tab.loading && displayedFiles.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
                            }
                        }
                        displayedFiles.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = stringResource(if (showFavourites) R.string.empty_starred_title else R.string.empty_recents_title),
                                    style = OneUi.type.body,
                                    color = oneUi.onSurfaceVariant,
                                )
                            }
                        }
                        else -> {
                            displayedFiles.forEachIndexed { idx, entry ->
                                if (idx > 0) HorizontalDivider(Modifier.padding(start = 62.dp, end = 18.dp), color = oneUi.divider)
                                PhoneFileRow(vm = vm, s = s, entry = entry, onOpen = { vm.open(entry) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneBrowseHubScreen(
    vm: BrowserViewModel,
    s: AppState,
    onOpenPath: (String) -> Unit,
) {
    val oneUi = OneUi.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = OneUiDimens.PageMargin, end = OneUiDimens.PageMargin, top = 4.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Locations", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
            Spacer(Modifier.height(6.dp))
            Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface) {
                Column(Modifier.fillMaxWidth()) {
                    s.roots.forEachIndexed { idx, root ->
                        if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                        PhoneLocationRow(
                            iconRes = if (root.removable) OneUiIcons.SdCard else OneUiIcons.Mobile,
                            label = root.label,
                            subtitle = if (s.developerMode) (root.subtitle ?: root.path) else (root.subtitle ?: if (root.removable) "External storage" else "Device storage"),
                            onClick = { onOpenPath(root.path) },
                        )
                    }
                    s.pairedPhone?.let { phone ->
                        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                        PhoneLocationRow(
                            iconRes = OneUiIcons.Mobile,
                            label = phone.name,
                            subtitle = phone.subtitle,
                            onClick = { onOpenPath(phone.path) },
                        )
                    }
                }
            }
        }

        item {
            Text("Cloud & Network", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
            Spacer(Modifier.height(6.dp))
            Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface) {
                Column(Modifier.fillMaxWidth()) {
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Network,
                        label = "Network & Servers",
                        subtitle = if (s.developerMode) "SMB, SFTP, WebDAV, FTP" else "Shared folders",
                        onClick = { onOpenPath(FsPath.SMB_ROOT) },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Add,
                        label = "Connect to Server…",
                        subtitle = if (s.developerMode) "Add SMB, SFTP, WebDAV, or FTP mount" else "Add a network drive",
                        onClick = { vm.showConnectDialog() },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Cloud,
                        label = "Mount Cloud / SAF…",
                        subtitle = if (s.developerMode) "Google Drive, OneDrive, Dropbox, or system provider" else "Cloud storage",
                        onClick = { vm.requestMountSaf() },
                    )
                }
            }
        }

        item {
            Text("Collections", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
            Spacer(Modifier.height(6.dp))
            Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface) {
                Column(Modifier.fillMaxWidth()) {
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Star,
                        label = stringResource(R.string.nav_starred),
                        subtitle = "${s.marks.starred.size} starred items",
                        onClick = { onOpenPath(FsPath.STARRED_ROOT) },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Trash,
                        label = stringResource(R.string.nav_trash),
                        subtitle = "Recover or empty deleted files",
                        onClick = { onOpenPath(FsPath.TRASH_ROOT) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneRecentScreen(
    vm: BrowserViewModel,
    s: AppState,
    tab: TabState,
) {
    val oneUi = OneUi.colors
    val visible = remember(tab.entries, tab.recentsFilter, tab.recentsNowMs, s.showHidden) {
        tab.visible(s.showHidden)
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = OneUiDimens.PageMargin, end = OneUiDimens.PageMargin, top = 4.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface) {
                Column(Modifier.fillMaxWidth()) {
                    if (tab.loading && visible.isEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        }
                    } else if (visible.isEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.empty_recents_title), style = OneUi.type.body, color = oneUi.onSurfaceVariant)
                        }
                    } else {
                        visible.forEachIndexed { idx, entry ->
                            if (idx > 0) HorizontalDivider(Modifier.padding(start = 62.dp, end = 18.dp), color = oneUi.divider)
                            PhoneFileRow(vm = vm, s = s, entry = entry, onOpen = { vm.open(entry) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneToolsScreen(
    vm: BrowserViewModel,
    s: AppState,
) {
    val oneUi = OneUi.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = OneUiDimens.PageMargin, end = OneUiDimens.PageMargin, top = 4.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Plugins & Power Tools", style = OneUi.type.sectionLabel, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp))
            Spacer(Modifier.height(6.dp))
            Surface(Modifier.fillMaxWidth(), shape = OneUiShapes.Card, color = oneUi.surface) {
                Column(Modifier.fillMaxWidth()) {
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Document,
                        label = "Wayfinder Notepad",
                        subtitle = if (s.developerMode) "Multi-tab TXT, Markdown & Code editor" else "Notes & text",
                        onClick = { vm.launchNotepad(null) },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Storage,
                        label = "Storage Analyzer",
                        subtitle = if (s.developerMode) "Inspect disk usage, top folders & largest files" else "Disk usage",
                        onClick = { vm.openStorageAnalyzer() },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Refresh,
                        label = "Folder Sync & Backup",
                        subtitle = if (s.developerMode) "One-Way Backup, Mirror & Two-Way Sync" else "Sync folders",
                        onClick = { vm.openFolderSync() },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Connections,
                        label = "Connect to Server",
                        subtitle = if (s.developerMode) "Mount SMB, SFTP, WebDAV, or FTP" else "Network servers",
                        onClick = { vm.showConnectDialog() },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Settings,
                        label = "Plugins & Updates",
                        subtitle = "Manage installed plugins and check for updates",
                        onClick = { vm.showSettings(SettingsSection.Plugins) },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PhoneLocationRow(
                        iconRes = OneUiIcons.Settings,
                        label = "All Settings",
                        subtitle = "Appearance, Integrations, Shortcuts, Default handler",
                        onClick = { vm.showSettings() },
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneFolderContent(
    vm: BrowserViewModel,
    s: AppState,
    tab: TabState,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = OneUiDimens.PageMargin, end = OneUiDimens.PageMargin, bottom = 84.dp),
    ) {
        ContentCard(vm = vm, s = s, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun PhoneLocationRow(
    @DrawableRes iconRes: Int,
    label: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val oneUi = OneUi.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        OneUiIcon(iconRes, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = OneUi.type.listPrimary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = OneUi.type.listSecondary, color = oneUi.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OneUiIcon(OneUiIcons.ChevronRight, null, Modifier.size(16.dp), tint = oneUi.onSurfaceTertiary)
    }
}

@Composable
private fun PhoneFileRow(
    vm: BrowserViewModel,
    s: AppState,
    entry: FileEntry,
    onOpen: () -> Unit,
) {
    val oneUi = OneUi.colors
    val thumbPx = with(LocalDensity.current) { 36.dp.roundToPx() }
    val parentDisplay = remember(entry.path, s.primaryRootPath) {
        val parent = FsPath.parent(entry.path) ?: return@remember ""
        val root = s.primaryRootPath
        if (root != null && parent.startsWith(root)) parent.removePrefix(root).trimStart('/').ifEmpty { "Internal storage" }
        else FsPath.name(parent)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.isDir) {
                OneUiFolderBadge(path = entry.path, size = 30.dp)
            } else {
                EntryThumbnail(
                    vm = vm,
                    e = entry,
                    sizePx = thumbPx,
                    iconSize = 24.dp,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.name,
                style = OneUi.type.body.copy(fontWeight = FontWeight.Medium, fontSize = 14.5.sp),
                color = oneUi.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val siDesc = s.systemIntelligenceDescriptions[entry.path]?.summary ?: entry.subtitle
            if (!siDesc.isNullOrBlank()) {
                Text(
                    text = siDesc,
                    style = OneUi.type.caption,
                    color = oneUi.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = buildString {
                if (parentDisplay.isNotEmpty()) append(parentDisplay)
                val dt = formatDate(entry.modified)
                if (dt.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(dt)
                }
            }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = OneUi.type.caption,
                    color = oneUi.onSurfaceTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PhonePillChip(
    label: String,
    @DrawableRes iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val oneUi = OneUi.colors
    Row(
        modifier = Modifier
            .clip(OneUiShapes.Capsule)
            .background(if (selected) cs.primary else oneUi.surface)
            .border(1.dp, if (selected) Color.Transparent else oneUi.divider, OneUiShapes.Capsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OneUiIcon(iconRes, null, Modifier.size(16.dp), tint = if (selected) cs.onPrimary else oneUi.onSurface)
        Text(
            text = label,
            style = OneUi.type.chip.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) cs.onPrimary else oneUi.onSurface,
        )
    }
}

/**
 * Exact Samsung One UI 9 Floating Glass Bottom Navigation Capsule (`06-navigation.md` §1):
 * 56dp tall, 4dp inner padding, 48dp tall inner selected capsule, 24dp icons, 10sp labels,
 * with One UI 9 recoil press, capsule selection pulse, and per-tab semantic icon animations.
 */
@Composable
private fun PhoneFloatingNavPill(
    activeTab: PhoneTab,
    onSelect: (PhoneTab) -> Unit,
) {
    val oneUi = OneUi.colors
    val elevation = if (oneUi.isDark) 0.dp else OneUiDimens.ElevationMd
    val selectedIndex = PhoneTab.entries.indexOf(activeTab).coerceAtLeast(0)
    val prevIndexRef = remember { androidx.compose.runtime.mutableIntStateOf(selectedIndex) }
    val travelDirRef = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val switchTick = remember { androidx.compose.runtime.mutableIntStateOf(0) }

    LaunchedEffect(selectedIndex) {
        if (selectedIndex != prevIndexRef.intValue) {
            travelDirRef.floatValue = if (selectedIndex > prevIndexRef.intValue) 1f else -1f
            prevIndexRef.intValue = selectedIndex
            switchTick.intValue++
        }
    }

    Row(
        modifier = Modifier
            .height(OneUiDimens.BottomNavHeight)
            .widthIn(min = 264.dp, max = 430.dp)
            .shadow(elevation, OneUiShapes.Capsule, clip = false)
            .clip(OneUiShapes.Capsule)
            .background(oneUi.glass)
            .border(1.dp, oneUi.glassRim, OneUiShapes.Capsule)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PhoneTab.entries.forEach { item ->
            val selected = item == activeTab
            val pulse = remember { androidx.compose.animation.core.Animatable(0f) }
            val iconAnim = remember { androidx.compose.animation.core.Animatable(1f) }
            val itemDir = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
            val contentColor by androidx.compose.animation.animateColorAsState(
                targetValue = if (selected) oneUi.onSurface else oneUi.onSurfaceVariant,
                animationSpec = androidx.compose.animation.core.tween(220),
                label = "navItemColor",
            )

            LaunchedEffect(selected) {
                if (selected) {
                    pulse.snapTo(1f)
                    pulse.animateTo(
                        0f,
                        androidx.compose.animation.core.tween(
                            durationMillis = 320,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing,
                        ),
                    )
                }
            }
            LaunchedEffect(switchTick.intValue) {
                if (selected && switchTick.intValue > 0) {
                    itemDir.floatValue = travelDirRef.floatValue
                    iconAnim.snapTo(0f)
                    iconAnim.animateTo(
                        1f,
                        androidx.compose.animation.core.tween(
                            durationMillis = 360,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing,
                        ),
                    )
                } else if (!selected) {
                    iconAnim.snapTo(1f)
                }
            }

            Box(
                modifier = Modifier
                    .height(48.dp)
                    .widthIn(min = 66.dp, max = 96.dp)
                    .recoilClickable(
                        kind = com.droid.wayfinder.ui.theme.RecoilKind.Button,
                        shape = OneUiShapes.Capsule,
                    ) { onSelect(item) },
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                val s = 1f - 0.045f * pulse.value
                                scaleX = s
                                scaleY = s
                            }
                            .clip(OneUiShapes.Capsule)
                            .background(
                                oneUi.selectedCapsule.copy(
                                    alpha = (oneUi.selectedCapsule.alpha * (1f + 1.4f * pulse.value)).coerceAtMost(0.45f),
                                ),
                            ),
                    )
                }
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    OneUiIcon(
                        resId = item.iconRes,
                        contentDescription = item.label,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer {
                                val t = iconAnim.value
                                if (t >= 0.999f) return@graphicsLayer
                                val clamped = t.coerceIn(0f, 1f)
                                val arch = kotlin.math.sin(clamped * kotlin.math.PI.toFloat())
                                when (item) {
                                    PhoneTab.Home -> {
                                        val s = 0.86f + 0.14f * clamped + 0.08f * arch
                                        scaleX = s
                                        scaleY = s
                                        translationY = -2.5.dp.toPx() * arch
                                    }
                                    PhoneTab.Browse -> {
                                        translationX = -itemDir.floatValue * 3.5.dp.toPx() * (1f - clamped)
                                        val s = 0.90f + 0.10f * clamped
                                        scaleX = s
                                        scaleY = s
                                    }
                                    PhoneTab.Recent -> {
                                        rotationZ = -14f * arch
                                        val s = 1f + 0.06f * arch
                                        scaleX = s
                                        scaleY = s
                                    }
                                    PhoneTab.Tools -> {
                                        rotationZ = -60f * (1f - clamped)
                                    }
                                }
                            },
                        tint = contentColor,
                    )
                    Text(
                        text = item.label,
                        style = OneUi.type.navLabel.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        ),
                        color = contentColor,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneSelectionGlassPill(
    vm: BrowserViewModel,
    count: Int,
    actions: com.droid.wayfinder.data.SelectionToolbarState,
) {
    val oneUi = OneUi.colors
    val elevation = if (oneUi.isDark) 0.dp else OneUiDimens.ElevationMd
    Row(
        modifier = Modifier
            .height(OneUiDimens.BottomNavHeight)
            .shadow(elevation, OneUiShapes.Capsule, clip = false)
            .clip(OneUiShapes.Capsule)
            .background(oneUi.glass)
            .border(1.dp, oneUi.glassRim, OneUiShapes.Capsule)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape).clickable { vm.clearSelection() },
            contentAlignment = Alignment.Center,
        ) {
            OneUiIcon(OneUiIcons.Close, "Clear selection", Modifier.size(18.dp), tint = oneUi.onSurface)
        }
        Text(
            text = "$count",
            style = OneUi.type.button,
            color = oneUi.onSurface,
            modifier = Modifier.padding(end = 4.dp),
        )
        if (actions.canCopy) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).clickable { vm.copy() },
                contentAlignment = Alignment.Center,
            ) { OneUiIcon(OneUiIcons.Copy, "Copy", Modifier.size(19.dp), tint = oneUi.onSurface) }
        }
        if (actions.canCut) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).clickable { vm.cut() },
                contentAlignment = Alignment.Center,
            ) { OneUiIcon(OneUiIcons.Cut, "Cut", Modifier.size(19.dp), tint = oneUi.onSurface) }
        }
        if (actions.canShare) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).clickable { vm.share() },
                contentAlignment = Alignment.Center,
            ) { OneUiIcon(OneUiIcons.Share, "Share", Modifier.size(19.dp), tint = oneUi.onSurface) }
        }
        if (actions.canDelete) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).clickable { vm.requestDelete(permanent = false) },
                contentAlignment = Alignment.Center,
            ) { OneUiIcon(OneUiIcons.Trash, "Delete", Modifier.size(19.dp), tint = oneUi.negative) }
        }
    }
}
