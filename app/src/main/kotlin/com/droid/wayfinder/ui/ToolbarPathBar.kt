// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.droid.wayfinder.R
import com.droid.wayfinder.data.AddressSuggestion
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.computeAddressInlineHint
import com.droid.wayfinder.data.sanitizeAddressDisplay

@Composable
internal fun PathBar(vm: BrowserViewModel, s: AppState, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val tab = s.active
    val shape = RoundedCornerShape(24.dp)
    val addressBarA11yLabel = stringResource(R.string.a11y_address_bar)
    if (s.addressEditing) {
        val fr = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current
        val density = LocalDensity.current
        val initialAddress = remember(tab.id, tab.path, s.rootLabels, s.roots) {
            if (vm.isInTrash(tab.path)) "" else sanitizeAddressDisplay(s.addressBarPath(tab.path))
        }
        var tf by remember(tab.id, tab.path) { mutableStateOf(TextFieldValue(initialAddress, TextRange(0, initialAddress.length))) }
        var userEdited by remember(tab.id, tab.path) { mutableStateOf(false) }
        var dropdownDismissed by remember(tab.id, tab.path) { mutableStateOf(false) }
        var selectedIndex by remember(tab.id, tab.path) { mutableIntStateOf(0) }
        var userMovedSelection by remember(tab.id, tab.path) { mutableStateOf(false) }
        var textOverflowing by remember { mutableStateOf(false) }
        var barSize by remember { mutableStateOf(IntSize.Zero) }
        var hadFocus by remember(tab.id) { mutableStateOf(false) }

        val suggestions = remember(tf.text, userEdited, s.directoryIndex, s.rootLabels, s.primaryRootPath, tab.path, s.showHidden, s.picker?.mode) {
            if (!userEdited) emptyList()
            else s.directoryIndex.suggest(
                query = tf.text,
                rootLabels = s.rootLabels,
                currentPath = tab.path,
                showHidden = s.showHidden,
                compactRootPath = s.primaryRootPath,
                pickerMode = s.picker?.mode,
            )
        }
        val clampedIndex = if (suggestions.isEmpty()) 0 else selectedIndex.coerceIn(0, suggestions.lastIndex)
        val dropdownOpen = !dropdownDismissed && suggestions.isNotEmpty()
        val activeSuggestion = if (dropdownOpen) suggestions.getOrNull(clampedIndex) else null
        val canFillSuggestion = activeSuggestion != null &&
            !tf.text.trim().replace('\\', '/').trimEnd('/').equals(activeSuggestion.completionText.trimEnd('/'), ignoreCase = true)
        val inlineHint = remember(tf.text, tf.selection, activeSuggestion, textOverflowing) {
            if (activeSuggestion == null || textOverflowing || !tf.selection.collapsed || tf.selection.end != tf.text.length) {
                null
            } else {
                computeAddressInlineHint(tf.text, activeSuggestion)
            }
        }

        BackHandler(enabled = dropdownOpen) {
            dropdownDismissed = true
        }

        fun fillSuggestion(suggestion: AddressSuggestion) {
            val completed = suggestion.completionText
            tf = TextFieldValue(completed, TextRange(completed.length))
            userEdited = true
            dropdownDismissed = false
            selectedIndex = 0
            userMovedSelection = false
            vm.onAddressInputChanged(completed)
        }

        fun submitAddress() {
            if (!userEdited && tf.text == initialAddress) {
                hadFocus = false
                vm.setAddressEditing(false)
                vm.setTextFocus(false)
                focusManager.clearFocus()
                return
            }
            hadFocus = false
            vm.setTextFocus(false)
            focusManager.clearFocus()
            vm.submitAddressInput(
                rawInput = tf.text,
                suggestionPath = activeSuggestion?.path,
                userPickedSuggestion = userMovedSelection,
            )
        }

        LaunchedEffect(canFillSuggestion) { vm.setAddressTabCompletable(canFillSuggestion) }
        DisposableEffect(tab.id) {
            onDispose {
                vm.setAddressTabCompletable(false)
                if (hadFocus) {
                    hadFocus = false
                    vm.setTextFocus(false)
                }
            }
        }
        LaunchedEffect(tab.id) { fr.requestFocus() }

        val ltrBodyStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr)
        val liveAnnouncement = if (activeSuggestion != null) {
            stringResource(
                R.string.a11y_address_suggestion_selected,
                activeSuggestion.displayPath,
                clampedIndex + 1,
                suggestions.size,
            )
        } else {
            ""
        }

        Box(modifier.onSizeChanged { barSize = it }) {
            if (liveAnnouncement.isNotEmpty()) {
                Box(
                    Modifier
                        .size(0.dp)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = liveAnnouncement
                        },
                )
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
                        .background(cs.surfaceContainerLowest)
                        .border(2.dp, cs.primary, shape),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        value = tf,
                        onValueChange = { next ->
                            val textChanged = next.text != tf.text
                            tf = next
                            if (textChanged) {
                                userEdited = true
                                dropdownDismissed = false
                                selectedIndex = 0
                                userMovedSelection = false
                                vm.onAddressInputChanged(next.text)
                            }
                        },
                        modifier = Modifier.weight(1f).sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRequester(fr)
                            .testTag("address_bar_field")
                            .semantics { contentDescription = addressBarA11yLabel }
                            .onFocusChanged {
                                // The initial (unfocused) event arrives before requestFocus(); only a real blur ends editing.
                                if (it.isFocused) {
                                    hadFocus = true
                                    vm.setTextFocus(true)
                                } else if (hadFocus) {
                                    hadFocus = false
                                    vm.setTextFocus(false)
                                    if (s.addressEditing) vm.setAddressEditing(false)
                                }
                            }
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val hasCtrlOrMeta = e.isCtrlPressed || e.isMetaPressed
                                when (e.key) {
                                    Key.Escape -> {
                                        if (!dropdownDismissed && suggestions.isNotEmpty()) {
                                            dropdownDismissed = true
                                        } else {
                                            hadFocus = false
                                            vm.setAddressEditing(false)
                                            vm.setTextFocus(false)
                                            focusManager.clearFocus()
                                        }
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        if (!userEdited) {
                                            userEdited = true
                                            dropdownDismissed = false
                                            selectedIndex = 0
                                            userMovedSelection = false
                                            true
                                        } else if (dropdownDismissed && suggestions.isNotEmpty()) {
                                            dropdownDismissed = false
                                            selectedIndex = 0
                                            userMovedSelection = false
                                            true
                                        } else if (suggestions.isNotEmpty()) {
                                            selectedIndex = (clampedIndex + 1) % suggestions.size
                                            userMovedSelection = true
                                            true
                                        } else false
                                    }
                                    Key.DirectionUp -> {
                                        if (!dropdownDismissed && suggestions.isNotEmpty()) {
                                            selectedIndex = (clampedIndex - 1).mod(suggestions.size)
                                            userMovedSelection = true
                                            true
                                        } else false
                                    }
                                    Key.Tab -> {
                                        if (!e.isShiftPressed && !hasCtrlOrMeta && !e.isAltPressed && canFillSuggestion) {
                                            fillSuggestion(activeSuggestion)
                                            true
                                        } else false
                                    }
                                    Key.DirectionRight -> {
                                        if (!e.isShiftPressed && !hasCtrlOrMeta && !e.isAltPressed &&
                                            tf.selection.collapsed && tf.selection.end == tf.text.length &&
                                            canFillSuggestion
                                        ) {
                                            fillSuggestion(activeSuggestion)
                                            true
                                        } else false
                                    }
                                    Key.Enter, Key.NumPadEnter -> {
                                        if (!hasCtrlOrMeta && !e.isAltPressed) {
                                            submitAddress()
                                            true
                                        } else false
                                    }
                                    else -> false
                                }
                            },
                        singleLine = true,
                        textStyle = ltrBodyStyle.copy(color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submitAddress() }),
                        onTextLayout = { res -> textOverflowing = res.hasVisualOverflow },
                        decorationBox = { innerTextField ->
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                                if (tf.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.address_bar_placeholder),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.clearAndSetSemantics {},
                                    )
                                } else if (inlineHint != null) {
                                    val ghost = remember(tf.text, inlineHint, cs.onSurfaceVariant) {
                                        buildAnnotatedString {
                                            withStyle(SpanStyle(color = Color.Transparent)) {
                                                append(tf.text)
                                            }
                                            withStyle(SpanStyle(color = cs.onSurfaceVariant.copy(alpha = 0.62f))) {
                                                append(inlineHint)
                                            }
                                        }
                                    }
                                    Text(
                                        text = ghost,
                                        style = ltrBodyStyle,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip,
                                        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                }
            }
            if (dropdownOpen && barSize.height > 0) {
                val gapPx = with(density) { 4.dp.roundToPx() }
                val barWidthDp = with(density) { barSize.width.toDp() }
                Popup(
                    alignment = Alignment.TopStart,
                    offset = IntOffset(0, barSize.height + gapPx),
                    properties = PopupProperties(focusable = false),
                ) {
                    AddressSuggestionsDropdown(
                        suggestions = suggestions,
                        selectedIndex = clampedIndex,
                        typedText = tf.text,
                        s = s,
                        widthDp = barWidthDp,
                        onFill = ::fillSuggestion,
                        onSelect = { item ->
                            hadFocus = false
                            vm.setTextFocus(false)
                            focusManager.clearFocus()
                            vm.submitAddressInput(
                                rawInput = item.completionText,
                                suggestionPath = item.path,
                                userPickedSuggestion = true,
                            )
                        },
                    )
                }
            }
        }
    } else {
        val crumbs = vm.trashBreadcrumbs(tab.path) ?: FsPath.breadcrumbs(tab.path, s.rootLabels)
        val scroll = rememberScrollState()
        val internalStorageLabel = stringResource(R.string.nav_internal_storage)
        LaunchedEffect(tab.path, crumbs.size) { scroll.scrollTo(scroll.maxValue) }
        val crumbChevron = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight
        Row(
            modifier.heightIn(min = 48.dp).focusRing(shape).clip(shape).background(cs.surfaceContainerHigh)
                .semantics { contentDescription = addressBarA11yLabel }
                .clickable { vm.setAddressEditing(true) }.padding(horizontal = 4.dp).horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            crumbs.forEachIndexed { i, (label, path) ->
                if (i > 0) Icon(crumbChevron, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                val last = i == crumbs.lastIndex
                val hideInternalStorageText = i == 0 && s.primaryRootPath != null && FsPath.normalize(path) == s.primaryRootPath
                if (hideInternalStorageText) {
                    ActionTooltip(stringResource(R.string.nav_internal_storage)) {
                        Box(
                            Modifier.size(48.dp).focusRing(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).dropTarget(path)
                                .clickable(onClickLabel = internalStorageLabel) {
                                    if (!last) vm.navigate(path) else vm.setAddressEditing(true)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = rootIcon(false),
                                contentDescription = internalStorageLabel,
                                modifier = Modifier.size(20.dp),
                                tint = if (last) cs.onSurface else cs.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Box(
                        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).dropTarget(path)
                            .clickable { if (!last) vm.navigate(path) else vm.setAddressEditing(true) }.padding(horizontal = 10.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (i == 0) {
                                if (FsPath.isOneDrive(path)) {
                                    OneDriveIcon(Modifier.size(18.dp))
                                } else if (FsPath.isDropbox(path)) {
                                    DropboxIcon(Modifier.size(18.dp))
                                } else if (FsPath.tagOf(path) != null) {
                                    Icon(Icons.Filled.Circle, null, Modifier.size(16.dp), tint = Color(FsPath.tagOf(path)!!.argb))
                                } else {
                                    val icRes = when {
                                        path == FsPath.HOME_ROOT -> OneUiIcons.Home
                                        path == FsPath.SMB_ROOT -> OneUiIcons.Network
                                        path == FsPath.TRASH_ROOT -> OneUiIcons.Trash
                                        path == FsPath.RECENTS_ROOT -> OneUiIcons.Recent
                                        path == FsPath.STARRED_ROOT -> OneUiIcons.Star
                                        com.droid.wayfinder.data.SystemDocumentsBridge.isPhonePath(path) -> OneUiIcons.Mobile
                                        s.roots.firstOrNull { it.path == path }?.removable == true -> OneUiIcons.SdCard
                                        else -> OneUiIcons.Laptop
                                    }
                                    OneUiIcon(icRes, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                                }
                                Box(Modifier.width(6.dp))
                            }
                            Text(
                                sanitizeAddressDisplay(label), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Clip,
                                color = if (last) cs.onSurface else cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
