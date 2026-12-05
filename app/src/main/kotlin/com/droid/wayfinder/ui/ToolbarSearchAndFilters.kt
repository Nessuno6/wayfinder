// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.ModifiedRange
import com.droid.wayfinder.data.RecentsFilter
import com.droid.wayfinder.data.SearchCategory
import com.droid.wayfinder.data.SearchScope

internal const val RECENTS_INLINE_CATEGORY_MIN_WIDTH_DP = 1020f

@Composable
internal fun SearchField(
    vm: BrowserViewModel,
    s: AppState,
    modifier: Modifier,
    autoFocusOnMount: Boolean = false,
    focusRequested: Boolean = false,
    onFocusChange: (Boolean) -> Unit = {},
    onFocusRequestConsumed: () -> Unit = {},
    onEscapeCollapse: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val tab = s.active
    val fr = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val focusCoord = LocalFocusCoordinator.current
    val searchA11yLabel = stringResource(R.string.search_placeholder)
    val clearSearchLabel = stringResource(R.string.tooltip_clear_search)
    var fieldFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    DisposableEffect(Unit) {
        onDispose { onFocusChange(false) }
    }
    LaunchedEffect(focusRequested, autoFocusOnMount) {
        if (focusRequested || autoFocusOnMount) {
            if (fieldFocused) onFocusRequestConsumed()
            else fr.requestFocus()
        }
    }
    Row(
        modifier.heightIn(min = 48.dp).clip(shape).background(cs.surfaceContainerLowest)
            .then(if (fieldFocused) Modifier.border(2.dp, cs.primary, shape) else Modifier)
            .padding(start = 12.dp, end = if (tab.query.isNotEmpty()) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OneUiIcon(OneUiIcons.Search, null, Modifier.size(19.dp), tint = cs.onSurfaceVariant)
        Box(
            Modifier.weight(1f).heightIn(min = 48.dp).padding(start = 8.dp, end = if (tab.query.isNotEmpty()) 0.dp else 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                tab.query, { vm.setQuery(it) },
                Modifier.fillMaxWidth().sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRequester(fr)
                    .semantics { contentDescription = searchA11yLabel }
                    .onFocusChanged {
                        fieldFocused = it.isFocused
                        vm.setTextFocus(it.isFocused)
                        onFocusChange(it.isFocused)
                        if (it.isFocused) onFocusRequestConsumed()
                    }
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                            vm.setQuery("")
                            focus.clearFocus()
                            onFocusRequestConsumed()
                            onEscapeCollapse?.invoke()
                            focusCoord.focusFileList()
                            true
                        } else if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
                            focus.clearFocus()
                            onFocusRequestConsumed()
                            vm.moveFocus(1)
                            focusCoord.focusFileList()
                            true
                        } else false
                    },
                singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); focusCoord.focusFileList() }),
                decorationBox = { innerTextField ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        if (tab.query.isEmpty()) {
                            val folderTitle = s.titleOf(tab.path)
                            Text(
                                if (folderTitle.isNotBlank()) "Search $folderTitle" else stringResource(R.string.search_files_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
        if (tab.query.isNotEmpty()) {
            ActionTooltip(clearSearchLabel) {
                Box(
                    Modifier.size(48.dp).focusRing(CircleShape).clip(CircleShape).clickable(role = Role.Button, onClickLabel = clearSearchLabel) { vm.setQuery("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Clear, clearSearchLabel, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                }
            }
        }
    }
}

@StringRes
internal fun SearchScope.labelRes(): Int = when (this) {
    SearchScope.Folder -> R.string.filter_scope_folder
    SearchScope.Everywhere -> R.string.filter_scope_everywhere
}

@StringRes
internal fun SearchCategory.labelRes(): Int = when (this) {
    SearchCategory.All -> R.string.filter_cat_all
    SearchCategory.Images -> R.string.filter_cat_images
    SearchCategory.Videos -> R.string.filter_cat_videos
    SearchCategory.Audio -> R.string.filter_cat_audio
    SearchCategory.Docs -> R.string.filter_cat_docs
    SearchCategory.Archives -> R.string.filter_cat_archives
    SearchCategory.Code -> R.string.filter_cat_code
    SearchCategory.Apks -> R.string.filter_cat_apks
    SearchCategory.Other -> R.string.filter_cat_other
}

@StringRes
internal fun ModifiedRange.labelRes(): Int = when (this) {
    ModifiedRange.Any -> R.string.filter_date_any
    ModifiedRange.Today -> R.string.filter_date_today
    ModifiedRange.Week -> R.string.filter_date_week
    ModifiedRange.Month -> R.string.filter_date_month
    ModifiedRange.Year -> R.string.filter_date_year
}

/** Chip row under the toolbar while searching: scope, category and modified-date filters. */
@Composable
internal fun SearchFilterRow(vm: BrowserViewModel, tab: TabState) {
    val cs = MaterialTheme.colorScheme
    val f = tab.searchFilter
    val focusCoord = LocalFocusCoordinator.current
    val modifiedRequester = remember { FocusRequester() }
    val clearRequester = remember { FocusRequester() }
    var clearFocused by remember { mutableStateOf(false) }
    val showClear = f.category != SearchCategory.All || f.modified != ModifiedRange.Any
    val effectiveLastRequester = if (showClear) clearRequester else modifiedRequester
    SideEffect {
        focusCoord.activeToolbarLastRequester = effectiveLastRequester
    }
    DisposableEffect(modifiedRequester, clearRequester) {
        onDispose {
            if (
                focusCoord.activeToolbarLastRequester === modifiedRequester ||
                focusCoord.activeToolbarLastRequester === clearRequester
            ) {
                focusCoord.activeToolbarLastRequester = null
            }
        }
    }
    val hScroll = rememberScrollState()
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp).horizontalScroll(hScroll),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SearchScope.entries.forEach { sc ->
            FilterChip(
                selected = f.scope == sc,
                onClick = { vm.setSearchFilter(f.copy(scope = sc)) },
                // Material 3's default FilterChip elevation applies 1.dp shadowElevation on hover
                // even for transparent unselected chips, causing HWUI's opaque-occluder shadow
                // cutout to draw a white inner rectangle surrounded by gray edges.
                elevation = null,
                label = { Text(stringResource(sc.labelRes()), maxLines = 1, softWrap = false) },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(RoundedCornerShape(8.dp)),
            )
        }
        VerticalDivider(Modifier.height(20.dp), color = cs.outlineVariant)
        ChipMenu(SearchCategory.entries, f.category, { stringResource(it.labelRes()) }, active = f.category != SearchCategory.All) { vm.setSearchFilter(f.copy(category = it)) }
        ChipMenu(
            options = ModifiedRange.entries,
            selected = f.modified,
            label = { stringResource(it.labelRes()) },
            active = f.modified != ModifiedRange.Any,
            focusRequester = modifiedRequester,
        ) { vm.setSearchFilter(f.copy(modified = it)) }
        if (showClear) {
            TextButton(
                onClick = {
                    val restoreFocus = clearFocused
                    if (restoreFocus) runCatching { modifiedRequester.requestFocus() }
                    vm.setSearchFilter(f.copy(category = SearchCategory.All, modified = ModifiedRange.Any))
                },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .focusRequester(clearRequester)
                    .onFocusChanged { clearFocused = it.isFocused }
                    .focusRing(RoundedCornerShape(20.dp)),
            ) { Text(stringResource(R.string.action_clear_filters), maxLines = 1, softWrap = false) }
        }
        val n = tab.searchResults?.size
        if (n != null) Text(
            if (tab.searching) "${formatLocalizedNumber(n.toLong())} found so far…" else icuStringResource(R.string.search_result_count_plural, n),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
    }
    HorizontalScrollbar(hScroll, tag = "searchFilterRow")
}

/**
 * Always-visible filter bar in the Recents view: shows inline one-tap category chips when [wide]
 * fits the full row, and collapses categories into a single dropdown [ChipMenu] (matching
 * [SearchFilterRow]) on narrow viewports or enlarged font scales.
 */
@Composable
internal fun RecentsFilterRow(vm: BrowserViewModel, tab: TabState, wide: Dp) {
    val cs = MaterialTheme.colorScheme
    val rf = tab.recentsFilter
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 2.0f)
    val collapseCategories = wide < (RECENTS_INLINE_CATEGORY_MIN_WIDTH_DP * fontScale).dp
    val focusCoord = LocalFocusCoordinator.current
    val modifiedRequester = remember { FocusRequester() }
    val clearRequester = remember { FocusRequester() }
    var clearFocused by remember { mutableStateOf(false) }
    val showClear = !rf.isDefault
    val effectiveLastRequester = if (showClear) clearRequester else modifiedRequester
    SideEffect {
        focusCoord.activeToolbarLastRequester = effectiveLastRequester
    }
    DisposableEffect(modifiedRequester, clearRequester) {
        onDispose {
            if (
                focusCoord.activeToolbarLastRequester === modifiedRequester ||
                focusCoord.activeToolbarLastRequester === clearRequester
            ) {
                focusCoord.activeToolbarLastRequester = null
            }
        }
    }
    val hScroll = rememberScrollState()
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp).horizontalScroll(hScroll),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (collapseCategories) {
            ChipMenu(
                options = RecentsFilter.CATEGORIES,
                selected = rf.category,
                label = { stringResource(it.labelRes()) },
                active = rf.category != SearchCategory.All,
            ) { vm.setRecentsFilter(rf.copy(category = it), tab.id) }
        } else {
            RecentsFilter.CATEGORIES.forEach { cat ->
                val selected = rf.category == cat
                FilterChip(
                    selected = selected,
                    onClick = {
                        val nextCat = if (selected && cat != SearchCategory.All) SearchCategory.All else cat
                        vm.setRecentsFilter(rf.copy(category = nextCat), tab.id)
                    },
                    elevation = null,
                    label = { Text(stringResource(cat.labelRes()), maxLines = 1, softWrap = false) },
                    leadingIcon = if (selected && cat != SearchCategory.All) {
                        { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) }
                    } else null,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(RoundedCornerShape(8.dp)),
                )
            }
            VerticalDivider(Modifier.height(20.dp), color = cs.outlineVariant)
        }
        ChipMenu(
            options = RecentsFilter.MODIFIED_RANGES,
            selected = rf.modified,
            label = { stringResource(it.labelRes()) },
            active = rf.modified != ModifiedRange.Month,
            focusRequester = modifiedRequester,
        ) { vm.setRecentsFilter(rf.copy(modified = it), tab.id) }
        if (showClear) {
            TextButton(
                onClick = {
                    val restoreFocus = clearFocused
                    if (restoreFocus) runCatching { modifiedRequester.requestFocus() }
                    vm.setRecentsFilter(RecentsFilter(), tab.id)
                },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .focusRequester(clearRequester)
                    .onFocusChanged { clearFocused = it.isFocused }
                    .focusRing(RoundedCornerShape(20.dp)),
            ) { Text(stringResource(R.string.action_clear_filters), maxLines = 1, softWrap = false) }
        }
    }
    HorizontalScrollbar(hScroll, tag = "recentsFilterRow")
}

@Composable
private fun <T> ChipMenu(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    active: Boolean,
    focusRequester: FocusRequester? = null,
    onPick: (T) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val chipShape = RoundedCornerShape(8.dp)
    val baseBg = if (active) cs.secondaryContainer else Color.Transparent
    val labelColor = if (active) cs.onSecondaryContainer else cs.onSurfaceVariant
    Box {
        Box(
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .focusRing(chipShape)
                .semantics { role = Role.DropdownList }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.DropdownList,
                ) { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.heightIn(min = 32.dp)
                    .clip(chipShape)
                    .background(baseBg)
                    .then(
                        if (hovered) Modifier.background(labelColor.copy(alpha = 0.08f))
                        else Modifier,
                    )
                    .then(
                        if (!active) Modifier.border(1.dp, cs.outlineVariant, chipShape)
                        else Modifier,
                    )
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label(selected), style = MaterialTheme.typography.labelLarge, color = labelColor, maxLines = 1, softWrap = false)
                Icon(Icons.Outlined.ArrowDropDown, null, Modifier.padding(start = 8.dp).size(18.dp), tint = labelColor)
            }
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { o ->
                val isSelected = o == selected
                DropdownMenuItem(
                    text = { Text(label(o)) },
                    onClick = { open = false; onPick(o) },
                    modifier = Modifier.semantics { this.selected = isSelected },
                    leadingIcon = { if (isSelected) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) else Box(Modifier.size(18.dp)) },
                )
            }
        }
    }
}
