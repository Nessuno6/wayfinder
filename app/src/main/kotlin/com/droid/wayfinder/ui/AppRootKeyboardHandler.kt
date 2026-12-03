// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.content.Context
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import com.droid.wayfinder.QuickLookActivity
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.MediaPreviewSupport
import com.droid.wayfinder.data.ShortcutAction
import com.droid.wayfinder.data.ViewMode

private fun digitIndex(k: Key): Int = when (k) {
    Key.One -> 0; Key.Two -> 1; Key.Three -> 2; Key.Four -> 3; Key.Five -> 4
    Key.Six -> 5; Key.Seven -> 6; Key.Eight -> 7; Key.Nine -> 8
    else -> -1
}

internal fun handleAppRootKeyEvent(
    e: KeyEvent,
    vm: BrowserViewModel,
    ctx: Context,
    fm: FocusManager,
    focusCoord: FocusCoordinator,
    focusState: AppRootFocusState,
    inputModeManager: InputModeManager,
    menu: MenuController,
    isRtl: Boolean,
): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val isSystemPhoneKey = e.key == Key.Back || e.key == Key.VolumeUp || e.key == Key.VolumeDown || e.key == Key.VolumeMute
    if (!isSystemPhoneKey) {
        focusCoord.keyboardFocusVisible = true
        if (inputModeManager.inputMode != InputMode.Keyboard) {
            runCatching { inputModeManager.requestInputMode(InputMode.Keyboard) }
        }
    }
    val st = vm.state.value
    val ctrl = e.isCtrlPressed || e.isMetaPressed
    val shift = e.isShiftPressed
    val alt = e.isAltPressed
    val k = e.key
    val tab = st.active

    // The command palette handles its own keys (Ctrl+K toggles it closed).
    if (st.paletteOpen) {
        if (ctrl && !shift && k == Key.K) { vm.closePalette(); return true }
        return false
    }
    if (st.dialog != null) return false

    // Quick Look overlay owns the keyboard while open.
    if (st.quickLook != null) {
        return handleQuickLookKeyEvent(e, vm, st, tab, fm, focusCoord, focusState, ctrl, shift, alt, k)
    }

    // User-customized keyboard shortcuts (Settings -> Keyboard shortcuts) take highest priority when not typing.
    if (!st.textFocus && !st.addressEditing) {
        val matchedCustom = st.shortcutBindings.matchCustomOverride(e.nativeKeyEvent)
        if (matchedCustom != null) {
            dispatchCustomShortcut(matchedCustom, vm, st, ctx, focusState)
            return true
        }
        if (alt && !ctrl && !shift && k == Key.Spacebar && !st.shortcutBindings.isExplicitlyDisabled(ShortcutAction.FreeformQuickLook)) {
            val sel = st.active.selectedEntries(st.showHidden).firstOrNull { !it.isDir && FsPath.isLocalFile(it.path) }
            if (sel != null) {
                QuickLookActivity.launchFreeform(ctx, sel.path)
                return true
            }
        }
    }

    // Shortcuts that work everywhere, even while typing.
    if (ctrl && !alt) {
        when {
            k == Key.T && !shift -> { vm.newTab(); return true }
            k == Key.T && shift -> { vm.reopenClosedTab(); return true }
            k == Key.W -> { vm.closeTab(st.active.id); return true }
            k == Key.Tab -> { vm.cycleTab(if (shift) -1 else 1); return true }
            k == Key.PageDown && shift -> { vm.moveTabBy(st.activeId, if (isRtl) -1 else 1); return true }
            k == Key.PageUp && shift -> { vm.moveTabBy(st.activeId, if (isRtl) 1 else -1); return true }
            k == Key.PageDown -> { vm.cycleTab(1); return true }
            k == Key.PageUp -> { vm.cycleTab(-1); return true }
            k == Key.L -> { vm.setAddressEditing(true); return true }
            k == Key.F -> { vm.requestSearchFocus(); return true }
            k == Key.K && shift -> { vm.showConnectDialog(); return true }
            k == Key.K -> { vm.openPalette(); return true }
            k == Key.Comma && !shift -> { vm.showSettings(); return true }
            k == Key.N && !shift -> { vm.newWindow(); return true }
            k == Key.Equals || k == Key.Plus || k == Key.NumPadAdd -> { vm.zoomBy(1); return true }
            k == Key.Minus || k == Key.NumPadSubtract -> { vm.zoomBy(-1); return true }
            k == Key.Zero || k == Key.NumPad0 -> { vm.zoomBy(0); return true }
        }
    }
    if (alt && !ctrl && !shift && digitIndex(k) >= 0) { vm.selectTabIndex(digitIndex(k)); return true }
    if (alt && !ctrl && shift && k == Key.N) {
        if (e.nativeKeyEvent.repeatCount == 0) vm.moveTabToNewWindow(st.active.id)
        return true
    }
    if (alt && !ctrl && k == Key.D) { vm.setAddressEditing(true); return true }
    if (k == Key.F1) { vm.showDialog(Dialog.Shortcuts); return true }

    val showSidebarNow = st.sidebarVisible && !focusState.isCompactViewport
    val showPreviewNow = st.previewVisible && focusState.isPreviewViewport
    val showDrawerNow = st.compactSidebarOpen && focusState.isCompactViewport

    // Handle Tab / Shift+Tab before textFocus early-return so single-line SearchField / AddressBar never trap Tab.
    if (!ctrl && !alt && k == Key.Tab) {
        return handleTabTraversal(vm, st, fm, focusCoord, focusState, shift, showSidebarNow, showPreviewNow, showDrawerNow)
    }

    if (st.textFocus) return false

    val columns = tab.viewMode == ViewMode.Columns
    if (ctrl && !alt) {
        val di = digitIndex(k)
        when {
            !shift && di == 0 -> { vm.setViewMode(ViewMode.Details); return true }
            !shift && di == 1 -> { vm.setViewMode(ViewMode.Grid); return true }
            !shift && di == 2 -> { vm.setViewMode(ViewMode.Columns); return true }
            !shift && di == 3 -> { vm.toggleDualPane(); return true }
            k == Key.A && !shift -> { vm.selectAll(); return true }
            k == Key.A -> { vm.clearSelection(); return true }
            k == Key.C && shift -> { vm.copyPathToClipboard(); return true }
            k == Key.C -> { vm.copy(); return true }
            k == Key.X -> { vm.cut(); return true }
            k == Key.V -> { vm.paste(); return true }
            k == Key.Z && shift -> { vm.redo(); return true }
            k == Key.Z -> { vm.undo(); return true }
            k == Key.Y -> { vm.redo(); return true }
            k == Key.I && shift -> { vm.invertSelection(); return true }
            k == Key.I -> { vm.showProperties(); return true }
            k == Key.H -> { vm.toggleHidden(); return true }
            k == Key.R && shift -> { vm.requestBatchRename(); return true }
            k == Key.R -> { vm.refresh(); return true }
            k == Key.Backslash -> { if (focusState.isCompactViewport) vm.toggleCompactSidebar() else vm.toggleSidebar(); return true }
            k == Key.Grave -> { vm.toggleTerminal(); return true }
            k == Key.E && !shift -> { vm.openTextEditor(); return true }
            k == Key.U && shift -> { vm.openStorageAnalyzer(); return true }
            k == Key.B -> {
                val targets = tab.selectedEntries(st.showHidden).filter { !it.isServer && !it.isShare && !FsPath.isZip(it.path) }.map { it.path }
                if (targets.isNotEmpty()) vm.togglePins(targets) else vm.togglePin(tab.path)
                return true
            }
            k == Key.D && !shift -> { vm.duplicate(); return true }
            k == Key.N && shift -> { vm.requestNewItem(true); return true }
            k == Key.M && shift -> { vm.requestNewItem(false); return true }
            k == Key.Enter || k == Key.NumPadEnter -> { vm.openSelection(newTab = true); return true }
            k == Key.Spacebar -> { vm.toggleFocusedSelection(); return true }
            k == Key.DirectionDown || k == Key.DirectionUp || k == Key.DirectionLeft || k == Key.DirectionRight -> {
                if (focusCoord.nonListZoneFocused) return false
                val cols = if (tab.viewMode == ViewMode.Grid) st.gridColumns else 1
                val d = when (k) { Key.DirectionDown -> cols; Key.DirectionUp -> -cols; Key.DirectionRight -> 1; else -> -1 }
                if (cols == 1 && (k == Key.DirectionLeft || k == Key.DirectionRight)) return false
                vm.moveFocus(d, extend = shift, keepSelection = true); return true
            }
        }
        return false
    }
    if (alt && ctrl) {
        if (k == Key.N) { vm.requestNewItem(false); return true }
        return false
    }
    if (alt) {
        when (k) {
            Key.DirectionLeft -> vm.back()
            Key.DirectionRight -> vm.forward()
            Key.DirectionUp -> vm.up()
            Key.P -> vm.togglePreview()
            Key.L -> if (shift) vm.locateInTree() else return false
            Key.Enter, Key.NumPadEnter -> vm.showProperties()
            else -> return false
        }
        return true
    }

    // When keyboard focus is inside TitleBar, Toolbar, Sidebar, PreviewPane, or CompactSidebarDrawer,
    // let focused controls receive Enter, Spacebar, Arrow keys, and Menu natively.
    if (focusCoord.nonListZoneFocused) {
        when (k) {
            Key.F2 -> { vm.requestRename(); return true }
            Key.F3 -> { vm.toggleDualPane(); return true }
            Key.F5 -> { if (st.dualPane) vm.transferToOtherPane(move = false) else vm.refresh(); return true }
            Key.F6 -> {
                when {
                    focusState.sidebarZoneFocused -> focusCoord.requestTitleBarFirst()
                    focusState.titleZoneFocused -> fm.moveFocus(FocusDirection.Down)
                    else -> focusCoord.focusFileList()
                }
                return true
            }
            Key.Escape -> {
                if (st.compactSidebarOpen) vm.setCompactSidebarOpen(false) else focusCoord.focusFileList()
                return true
            }
            else -> return false
        }
    }

    val cols = if (tab.viewMode == ViewMode.Grid) st.gridColumns else 1
    when (k) {
        Key.F2 -> vm.requestRename()
        Key.F3 -> vm.toggleDualPane()
        Key.F5 -> if (st.dualPane) vm.transferToOtherPane(move = false) else vm.refresh()
        Key.F6 -> if (st.dualPane) {
            if (tab.selectedEntries(st.showHidden).isNotEmpty()) vm.transferToOtherPane(move = true) else vm.switchPane()
        } else {
            return moveFocusWithWrap(fm, focusCoord, shift, showSidebarNow, fromFileList = true)
        }
        Key.Delete -> vm.requestDelete(permanent = shift)
        Key.Enter, Key.NumPadEnter -> vm.openSelection()
        Key.Spacebar -> {
            if (st.freeformQuickLookByDefault) {
                val sel = st.active.selectedEntries(st.showHidden).firstOrNull { !it.isDir && FsPath.isLocalFile(it.path) }
                if (sel != null) QuickLookActivity.launchFreeform(ctx, sel.path) else vm.toggleQuickLook()
            } else {
                vm.toggleQuickLook()
            }
        }
        Key.Backspace, Key.Back -> vm.back()
        Key.Forward -> vm.forward()
        Key.Escape -> if (st.compactSidebarOpen) vm.setCompactSidebarOpen(false) else if (tab.selectedEntries(st.showHidden).isNotEmpty()) vm.clearSelection() else if (tab.query.isNotEmpty()) vm.setQuery("") else return false
        Key.DirectionDown -> vm.moveFocus(cols, shift)
        Key.DirectionUp -> vm.moveFocus(-cols, shift)
        Key.DirectionRight -> if (columns) vm.columnEnter() else if (cols > 1) vm.moveFocus(1, shift) else return false
        Key.DirectionLeft -> if (columns) vm.up() else if (cols > 1) vm.moveFocus(-1, shift) else return false
        Key.PageDown -> vm.moveFocus(st.pageSize.coerceAtLeast(1) * cols, shift)
        Key.PageUp -> vm.moveFocus(-st.pageSize.coerceAtLeast(1) * cols, shift)
        Key.MoveHome -> vm.focusEdge(false, shift)
        Key.MoveEnd -> vm.focusEdge(true, shift)
        Key.Menu -> {
            menu.show(focusState.lastPointer, tab.selectedEntries(st.showHidden).firstOrNull()?.let { fileMenu(vm, st, it) } ?: backgroundMenu(vm, st))
        }
        else -> {
            val cp = e.utf16CodePoint
            if (cp > 32 && !Character.isISOControl(cp)) {
                val now = System.currentTimeMillis()
                focusState.typeBuffer = if (now - focusState.typeTime > 900) cp.toChar().toString() else focusState.typeBuffer + cp.toChar()
                focusState.typeTime = now
                vm.typeAhead(focusState.typeBuffer)
            } else return false
        }
    }
    return true
}

private fun handleQuickLookKeyEvent(
    e: KeyEvent,
    vm: BrowserViewModel,
    st: AppState,
    tab: TabState,
    fm: FocusManager,
    focusCoord: FocusCoordinator,
    focusState: AppRootFocusState,
    ctrl: Boolean,
    shift: Boolean,
    alt: Boolean,
    k: Key,
): Boolean {
    if (!ctrl && !alt && k == Key.Tab) {
        if (!shift) {
            if (!focusState.quickLookZoneFocused) {
                focusCoord.requestQuickLookFirst()
            } else {
                val moved = fm.moveFocus(FocusDirection.Next)
                if (!moved || !focusState.quickLookZoneFocused) {
                    focusCoord.requestQuickLookFirst()
                }
            }
        } else {
            if (!focusState.quickLookZoneFocused) {
                focusCoord.requestQuickLookLast()
            } else {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || !focusState.quickLookZoneFocused) {
                    focusCoord.requestQuickLookLast()
                }
            }
        }
        return true
    }
    val mediaActions = focusCoord.activeQuickLookMediaActions
    if (focusState.quickLookZoneFocused && !ctrl && !alt && (k == Key.Enter || k == Key.NumPadEnter || k == Key.Spacebar)) {
        if (mediaActions?.isSliderFocused?.invoke() == true) {
            mediaActions.togglePlayPause()
            return true
        }
        return false
    }
    if (!ctrl && !alt && mediaActions != null) {
        when {
            k == Key.K || k == Key.P || k == Key.MediaPlayPause -> {
                mediaActions.togglePlayPause()
                return true
            }
            (k == Key.J || k == Key.MediaRewind) && mediaActions.seekBy != null -> {
                mediaActions.seekBy.invoke(-MediaPreviewSupport.SEEK_STEP_MS)
                return true
            }
            (k == Key.L || k == Key.MediaFastForward) && mediaActions.seekBy != null -> {
                mediaActions.seekBy.invoke(MediaPreviewSupport.SEEK_STEP_MS)
                return true
            }
            k == Key.M && mediaActions.toggleMute != null -> {
                mediaActions.toggleMute.invoke()
                return true
            }
            k == Key.DirectionLeft && (shift || mediaActions.isSliderFocused()) && mediaActions.seekBy != null -> {
                val step = if (shift) {
                    MediaPreviewSupport.SEEK_STEP_MS
                } else {
                    MediaPreviewSupport.SLIDER_KEY_STEP_MS
                }
                mediaActions.seekBy.invoke(-step)
                return true
            }
            k == Key.DirectionRight && (shift || mediaActions.isSliderFocused()) && mediaActions.seekBy != null -> {
                val step = if (shift) {
                    MediaPreviewSupport.SEEK_STEP_MS
                } else {
                    MediaPreviewSupport.SLIDER_KEY_STEP_MS
                }
                mediaActions.seekBy.invoke(step)
                return true
            }
        }
    }
    val cols = if (tab.viewMode == ViewMode.Grid) st.gridColumns else 1
    when (k) {
        Key.Spacebar, Key.Escape, Key.Back -> vm.closeQuickLook()
        Key.Enter, Key.NumPadEnter -> { vm.closeQuickLook(); vm.openSelection() }
        Key.DirectionLeft -> vm.quickLookMove(-1)
        Key.DirectionRight -> vm.quickLookMove(1)
        Key.DirectionUp -> vm.quickLookMove(-cols)
        Key.DirectionDown -> vm.quickLookMove(cols)
        else -> if (ctrl && k == Key.W) vm.closeQuickLook()
    }
    return true
}

private fun dispatchCustomShortcut(
    matchedCustom: ShortcutAction,
    vm: BrowserViewModel,
    st: AppState,
    ctx: Context,
    focusState: AppRootFocusState,
) {
    when (matchedCustom) {
        ShortcutAction.ToggleTerminal -> vm.toggleTerminal()
        ShortcutAction.EditFile -> vm.openTextEditor()
        ShortcutAction.StorageAnalyzer -> vm.openStorageAnalyzer()
        ShortcutAction.FreeformQuickLook -> {
            val sel = st.active.selectedEntries(st.showHidden).firstOrNull { !it.isDir && FsPath.isLocalFile(it.path) }
            if (sel != null) QuickLookActivity.launchFreeform(ctx, sel.path)
        }
        ShortcutAction.CommandPalette -> vm.openPalette()
        ShortcutAction.ConnectServer -> vm.showConnectDialog()
        ShortcutAction.OpenSettings -> vm.showSettings()
        ShortcutAction.NewTab -> vm.newTab()
        ShortcutAction.CloseTab -> vm.closeTab(st.active.id)
        ShortcutAction.ReopenClosedTab -> vm.reopenClosedTab()
        ShortcutAction.NewWindow -> vm.newWindow()
        ShortcutAction.QuickLook -> {
            if (st.freeformQuickLookByDefault) {
                val sel = st.active.selectedEntries(st.showHidden).firstOrNull { !it.isDir && FsPath.isLocalFile(it.path) }
                if (sel != null) QuickLookActivity.launchFreeform(ctx, sel.path) else vm.toggleQuickLook()
            } else vm.toggleQuickLook()
        }
        ShortcutAction.ToggleDualPane -> vm.toggleDualPane()
        ShortcutAction.ToggleSidebar -> if (focusState.isCompactViewport) vm.toggleCompactSidebar() else vm.toggleSidebar()
        ShortcutAction.TogglePreviewPane -> if (focusState.isPreviewViewport) vm.togglePreview()
        ShortcutAction.ToggleHidden -> vm.toggleHidden()
        ShortcutAction.Search -> vm.requestSearchFocus()
        ShortcutAction.AddressBar -> vm.setAddressEditing(true)
        ShortcutAction.Refresh -> vm.refresh()
        ShortcutAction.NewFolder -> vm.requestNewItem(true)
        ShortcutAction.NewFile -> vm.requestNewItem(false)
        ShortcutAction.BatchRename -> vm.requestBatchRename()
        ShortcutAction.Duplicate -> vm.duplicate()
        ShortcutAction.CopyPath -> vm.copyPathToClipboard()
        ShortcutAction.Properties -> vm.showProperties()
    }
}
