// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset

internal class AppRootFocusState {
    var titleZoneFocused by mutableStateOf(false)
    var pickerZoneFocused by mutableStateOf(false)
    var toolbarZoneFocused by mutableStateOf(false)
    var sidebarZoneFocused by mutableStateOf(false)
    var previewZoneFocused by mutableStateOf(false)
    var drawerZoneFocused by mutableStateOf(false)
    var quickLookZoneFocused by mutableStateOf(false)
    var contentZoneFocused by mutableStateOf(false)
    var tabExitedAddressBar by mutableStateOf(false)
    var isCompactViewport by mutableStateOf(false)
    var isPreviewViewport by mutableStateOf(false)
    var lastPointer by mutableStateOf(Offset(400f, 300f))
    var typeBuffer by mutableStateOf("")
    var typeTime by mutableStateOf(0L)

    fun nonListFocused(focusCoord: FocusCoordinator): Boolean =
        titleZoneFocused ||
            pickerZoneFocused ||
            toolbarZoneFocused ||
            sidebarZoneFocused ||
            previewZoneFocused ||
            drawerZoneFocused ||
            quickLookZoneFocused ||
            focusCoord.contentAuxControlsFocused
}

internal fun moveFocusWithWrap(
    fm: FocusManager,
    focusCoord: FocusCoordinator,
    shift: Boolean,
    showSidebar: Boolean,
    fromFileList: Boolean,
): Boolean {
    if (!shift && fromFileList) {
        if (showSidebar && focusCoord.requestSidebarFirst()) return true
        if (focusCoord.requestTitleBarFirst()) return true
    }
    if (fm.moveFocus(if (shift) FocusDirection.Previous else FocusDirection.Next)) return true
    return if (shift) focusCoord.focusFileList() else focusCoord.requestTitleBarFirst()
}

internal fun handleTabTraversal(
    vm: BrowserViewModel,
    st: AppState,
    fm: FocusManager,
    focusCoord: FocusCoordinator,
    focusState: AppRootFocusState,
    shift: Boolean,
    showSidebarNow: Boolean,
    showPreviewNow: Boolean,
    showDrawerNow: Boolean,
): Boolean {
    if (!shift && st.addressEditing && st.addressTabCompletable) return false
    if (showDrawerNow) {
        if (!shift) {
            val moved = fm.moveFocus(FocusDirection.Next)
            if (!moved || !focusState.drawerZoneFocused) {
                if (!focusCoord.requestDrawerFirst()) focusCoord.requestSidebarFirst()
            }
        } else {
            val moved = fm.moveFocus(FocusDirection.Previous)
            if (!moved || !focusState.drawerZoneFocused) {
                if (!focusCoord.requestSidebarLast()) focusCoord.requestDrawerFirst()
            }
        }
        return true
    }
    if (st.dualPane && !shift && !focusCoord.nonListZoneFocused && !st.textFocus) {
        vm.switchPane()
        return true
    }
    if (st.textFocus) {
        if (st.addressEditing) {
            focusState.tabExitedAddressBar = true
            vm.setAddressEditing(false)
        }
        vm.setTextFocus(false)
    }
    val wasSidebar = focusState.sidebarZoneFocused
    val wasTitle = focusState.titleZoneFocused
    val wasPicker = focusState.pickerZoneFocused
    val wasToolbar = focusState.toolbarZoneFocused
    val wasPreview = focusState.previewZoneFocused
    val wasContentAux = focusCoord.contentAuxControlsFocused
    val wasFileList = !focusCoord.nonListZoneFocused

    fun advanceAfterContentCard() {
        if (showPreviewNow && focusCoord.requestPreviewFirst()) return
        if (showSidebarNow && focusCoord.requestSidebarFirst()) return
        focusCoord.requestTitleBarFirst()
    }

    if (!shift) {
        when {
            wasFileList -> {
                val moved = fm.moveFocus(FocusDirection.Next)
                if (moved && focusCoord.contentAuxControlsFocused) return true
                if (moved && showPreviewNow && focusState.previewZoneFocused) return true
                advanceAfterContentCard()
            }
            wasContentAux -> {
                val moved = fm.moveFocus(FocusDirection.Next)
                if (!moved || (!focusCoord.contentAuxControlsFocused && !focusState.contentZoneFocused)) {
                    if (!(moved && showPreviewNow && focusState.previewZoneFocused)) {
                        advanceAfterContentCard()
                    }
                }
            }
            wasPreview -> {
                val moved = fm.moveFocus(FocusDirection.Next)
                if (!moved || !focusState.previewZoneFocused) {
                    if (!showSidebarNow || !focusCoord.requestSidebarFirst()) {
                        focusCoord.requestTitleBarFirst()
                    }
                }
            }
            wasSidebar -> {
                val moved = fm.moveFocus(FocusDirection.Next)
                if (!moved || !focusState.sidebarZoneFocused) {
                    focusCoord.requestTitleBarFirst()
                }
            }
            wasToolbar -> {
                val moved = fm.moveFocus(FocusDirection.Next)
                if (!moved || !focusState.toolbarZoneFocused) {
                    if (!focusCoord.focusFileList()) {
                        focusCoord.requestTitleBarFirst()
                    }
                }
            }
            else -> {
                if (!fm.moveFocus(FocusDirection.Next)) {
                    focusCoord.focusFileList()
                }
            }
        }
    } else {
        when {
            wasFileList -> {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || !focusCoord.contentAuxControlsFocused) {
                    if (!focusCoord.requestToolbarLast()) {
                        focusCoord.requestTitleBarLast()
                    }
                }
            }
            wasContentAux -> {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || (!focusCoord.contentAuxControlsFocused && !focusState.contentZoneFocused)) {
                    if (!focusCoord.requestToolbarLast()) {
                        focusCoord.requestTitleBarLast()
                    }
                }
            }
            wasToolbar -> {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || (!focusState.toolbarZoneFocused && !focusState.pickerZoneFocused)) {
                    if (!focusCoord.requestTitleBarLast()) {
                        focusCoord.focusFileList()
                    }
                }
            }
            wasPicker -> {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || !focusState.pickerZoneFocused) {
                    if (!focusCoord.requestTitleBarLast()) {
                        focusCoord.focusFileList()
                    }
                }
            }
            wasTitle -> {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || !focusState.titleZoneFocused) {
                    when {
                        showSidebarNow && focusCoord.requestSidebarLast() -> Unit
                        showPreviewNow && focusCoord.requestPreviewFirst() -> Unit
                        else -> focusCoord.focusFileList()
                    }
                }
            }
            wasSidebar -> {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || !focusState.sidebarZoneFocused) {
                    if (!showPreviewNow || !focusCoord.requestPreviewFirst()) {
                        focusCoord.focusFileList()
                    }
                }
            }
            wasPreview -> {
                val moved = fm.moveFocus(FocusDirection.Previous)
                if (!moved || !focusState.previewZoneFocused) {
                    focusCoord.focusFileList()
                }
            }
            else -> {
                if (!fm.moveFocus(FocusDirection.Previous)) {
                    focusCoord.requestTitleBarLast()
                }
            }
        }
    }
    return true
}
