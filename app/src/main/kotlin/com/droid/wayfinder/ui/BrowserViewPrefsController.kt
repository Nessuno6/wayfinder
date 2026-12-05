// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.PhoneDetector
import com.droid.wayfinder.data.SettingsSection
import com.droid.wayfinder.data.SidebarModule
import com.droid.wayfinder.data.SidebarVisibility
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.ThemeMode
import com.droid.wayfinder.data.ViewMode
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

/** Manages view mode, sort, dialogs, sidebar modules, zoom, theme, status bar, and window creation. */
internal class BrowserViewPrefsController(private val vm: BrowserViewModel) {

    fun setViewMode(m: ViewMode) {
        vm.settings.viewMode = m
        val s = vm._state.value
        val t = vm.tab
        if (m == ViewMode.Details && !s.isColumnVisible(t.sortKey) && vm.settings.sortKey == t.sortKey) {
            vm.settings.sortKey = SortKey.Name
            vm.settings.sortAsc = true
        }
        vm.updateTab(t.id) { cur ->
            if (m == ViewMode.Details && !s.isColumnVisible(cur.sortKey)) {
                cur.copy(viewMode = m, sortKey = SortKey.Name, sortAsc = true)
            } else {
                cur.copy(viewMode = m)
            }
        }
    }

    fun setSort(key: SortKey, asc: Boolean? = null) {
        val t = vm.tab
        val a = asc ?: if (t.sortKey == key) !t.sortAsc else true
        vm.settings.sortKey = key; vm.settings.sortAsc = a
        vm.updateTab(t.id) { it.copy(sortKey = key, sortAsc = a) }
    }

    fun toggleHidden() {
        val next = !vm.hidden
        vm.settings.showHidden = next
        val now = System.currentTimeMillis()
        vm._state.update { s ->
            val tabs = s.tabs.map { if (next) it else vm.selectionSearchCtl.pruneTabToVisible(it, next, if (it.recentsNowMs != 0L) it.recentsNowMs else now) }
            val sec = s.secondary?.let { if (next) it else vm.selectionSearchCtl.pruneTabToVisible(it, next, if (it.recentsNowMs != 0L) it.recentsNowMs else now) }
            val activeAfter = (if (s.rightActive && s.dualPane) sec else null)
                ?: tabs.firstOrNull { it.id == s.activeId }
                ?: tabs.first()
            val visibleActive = activeAfter.visible(next, if (activeAfter.recentsNowMs != 0L) activeAfter.recentsNowMs else now).mapTo(HashSet()) { it.path }
            s.copy(
                showHidden = next,
                tabs = tabs,
                secondary = sec,
                quickLook = s.quickLook?.takeIf { it in visibleActive },
            )
        }
    }

    fun toggleSidebar() {
        vm.settings.sidebarVisible = !vm._state.value.sidebarVisible
        vm._state.update { it.copy(sidebarVisible = !it.sidebarVisible) }
    }

    fun setCompactSidebarOpen(open: Boolean) {
        if (vm._state.value.compactSidebarOpen != open) {
            vm._state.update { it.copy(compactSidebarOpen = open) }
        }
    }

    fun toggleCompactSidebar() = setCompactSidebarOpen(!vm._state.value.compactSidebarOpen)

    fun togglePreview() {
        vm.settings.previewVisible = !vm._state.value.previewVisible
        vm._state.update { it.copy(previewVisible = !it.previewVisible) }
    }

    fun setSidebarWidth(w: Float) {
        vm.settings.sidebarWidth = w
        vm._state.update { it.copy(sidebarWidth = w) }
    }

    fun setGridSize(s: Float) {
        val v = s.coerceIn(80f, 280f)
        vm.settings.gridSize = v
        vm._state.update { it.copy(gridSize = v) }
    }

    fun setGridColumns(c: Int, page: Int) {
        if (c != vm._state.value.gridColumns || page != vm._state.value.pageSize) {
            vm._state.update { it.copy(gridColumns = c, pageSize = page) }
        }
    }

    fun setAddressEditing(on: Boolean) {
        val wasEditing = vm._state.value.addressEditing
        if (!on) vm.cancelAddressAutocomplete()
        vm._state.update { it.copy(addressEditing = on, addressTabCompletable = if (on) it.addressTabCompletable else false) }
        if (on && !wasEditing) vm.refreshDirectoryIndex(force = false)
    }

    fun setAddressTabCompletable(completable: Boolean) {
        if (vm._state.value.addressTabCompletable != completable) {
            vm._state.update { it.copy(addressTabCompletable = completable) }
        }
    }

    fun setTextFocus(on: Boolean) {
        if (vm._state.value.textFocus != on) vm._state.update { it.copy(textFocus = on) }
    }

    fun requestSearchFocus() = vm._state.update { it.copy(focusSearch = it.focusSearch + 1) }

    fun showDialog(d: Dialog?) {
        if (d !is Dialog.Properties) {
            vm.archiveInspectorCtl.onPropertiesDismissed()
        }
        val cur = vm._state.value.dialog
        if (d != null && d !is Dialog.Settings && cur is Dialog.Settings) {
            vm.returnToSettingsSection = cur.initialSection
        } else if (d == null || d is Dialog.Settings) {
            vm.returnToSettingsSection = null
        }
        if (d !is Dialog.ZipPassword) {
            vm.archiveInspectorCtl.onZipPasswordDismissed()
        }
        if (d != null) vm.cancelAddressAutocomplete()
        vm._state.update {
            it.copy(
                dialog = d,
                compactSidebarOpen = if (d != null) false else it.compactSidebarOpen,
                addressEditing = if (d != null) false else it.addressEditing,
                addressTabCompletable = if (d != null) false else it.addressTabCompletable,
            )
        }
    }

    fun dismissDialog() {
        val cur = vm._state.value.dialog
        if (cur is Dialog.Settings) {
            vm.returnToSettingsSection = null
            showDialog(null)
        } else {
            val back = vm.returnToSettingsSection
            vm.returnToSettingsSection = null
            showDialog(back?.let { Dialog.Settings(it) })
        }
    }

    fun showSettings(section: SettingsSection = SettingsSection.Integrations) {
        vm.returnToSettingsSection = null
        showDialog(Dialog.Settings(section))
    }

    fun updateSettingsSection(section: SettingsSection) {
        if (vm._state.value.dialog is Dialog.Settings) {
            vm._state.update { it.copy(dialog = Dialog.Settings(section)) }
        }
    }

    fun closeSettings() {
        vm.returnToSettingsSection = null
        showDialog(null)
    }

    fun setShowSafMountTip(enabled: Boolean) {
        vm.settings.showSafMountTip = enabled
        vm._state.update { it.copy(showSafMountTip = enabled) }
    }

    fun sidebarModuleTitle(module: SidebarModule): String = when (module) {
        SidebarModule.GoogleDrive -> vm.str(R.string.google_drive_section)
        SidebarModule.OneDrive -> vm.str(R.string.onedrive_section)
        SidebarModule.Dropbox -> vm.str(R.string.dropbox_section)
        SidebarModule.NetworkAndCloud -> vm.str(R.string.network_and_cloud_section)
        SidebarModule.Phone -> "Phone"
        SidebarModule.LinuxFiles -> "Linux files"
        SidebarModule.ColorTags -> vm.str(R.string.color_tags_section)
    }

    fun onSidebarVisibilityUpdated(vis: SidebarVisibility) {
        val prev = vm._state.value.sidebarVisibility
        if (prev != vis) {
            vm._state.update { it.copy(sidebarVisibility = vis) }
        }
        if (!vis.networkAndCloud) {
            vm.discovery.stop()
        } else if (!vm.discovery.isStarted) {
            vm.discovery.start()
        }
        if (!vis.phone) {
            vm.phoneCtl.cancelRetryJob()
            if (prev.phone) vm.refreshMounts()
        } else if (!prev.phone) {
            vm.refreshMounts()
            PhoneDetector.warmConnectedClassicProfiles(vm.app) {
                if (vm._state.value.sidebarVisibility.phone) vm.refreshPhoneStatus()
            }
            vm.refreshPhoneStatus()
        }
    }

    fun setSidebarModuleVisible(module: SidebarModule, visible: Boolean, withUndoToast: Boolean = false) {
        val prev = vm._state.value.sidebarVisibility.isVisible(module)
        if (prev == visible) return
        val next = SharedUi.setSidebarModuleVisible(module, visible)
        onSidebarVisibilityUpdated(next)
        if (withUndoToast && !visible) {
            vm.record(Undo.SidebarModuleToggle(module, previousVisible = true))
            vm.toast(
                msg = vm.str(R.string.toast_sidebar_section_hidden, sidebarModuleTitle(module)),
                undo = true,
            )
        }
    }

    fun hideSidebarModuleWithUndo(module: SidebarModule) =
        setSidebarModuleVisible(module, visible = false, withUndoToast = true)

    /**
     * Returns true if Wayfinder is already the system default handler for Downloads / folder browsing
     * (or holds a system Files role if the OS exposes one).
     */
    fun isDefaultFileHandler(): Boolean {
        val ctx = vm.app
        val pkg = ctx.packageName
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val rm = ctx.getSystemService(android.app.role.RoleManager::class.java)
            if (rm != null && runCatching { rm.isRoleAvailable("android.app.role.FILES") && rm.isRoleHeld("android.app.role.FILES") }.getOrDefault(false)) {
                return true
            }
        }
        val downloadsResolve = runCatching {
            ctx.packageManager.resolveActivity(
                android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
            )
        }.getOrNull()
        return downloadsResolve?.activityInfo?.packageName == pkg
    }

    /**
     * Shows the "Make Wayfinder your default file handler?" prompt on startup whenever Wayfinder is
     * not yet the default file manager and the user hasn't opted out with "Don't ask again"
     * (skipped in secondary windows and file-picker mode).
     */
    fun maybeShowDefaultHandlerPrompt() {
        if (!vm.secondaryWindow &&
            vm.picker == null &&
            !vm.settings.shownDefaultHandlerPrompt &&
            !isDefaultFileHandler() &&
            vm._state.value.dialog == null
        ) {
            showDialog(Dialog.DefaultHandler)
        }
    }

    fun showDefaultHandlerDialog() {
        showDialog(Dialog.DefaultHandler)
    }

    fun dismissDefaultHandlerDialog(dontAskAgain: Boolean) {
        if (dontAskAgain) vm.settings.shownDefaultHandlerPrompt = true
        dismissDialog()
    }

    /** Ctrl+= / Ctrl+- in 10% steps; [steps] = 0 resets to 100%. Range 70%–160%. */
    fun zoomBy(steps: Int) {
        val z = if (steps == 0) 1f else (((vm._state.value.zoom * 10).roundToInt() + steps).coerceIn(7, 16)) / 10f
        vm.settings.zoom = z
        vm._state.update { it.copy(zoom = z) }
        vm.toast(
            msg = vm.str(R.string.toast_zoom_percent, (z * 100).roundToInt()),
            key = "zoom",
            durationMs = BrowserViewModel.EPHEMERAL_TOAST_DURATION_MS,
        )
    }

    fun setZoom(zoomFactor: Float) {
        val z = ((zoomFactor * 20f).roundToInt().coerceIn(14, 32)) / 20f
        vm.settings.zoom = z
        vm._state.update { it.copy(zoom = z) }
    }

    fun setThemeMode(mode: ThemeMode) {
        if (vm._state.value.theme == mode) return
        SharedUi.setTheme(mode)
        vm.toast(
            msg = vm.str(R.string.toast_theme_changed, mode.label),
            key = "theme",
            durationMs = BrowserViewModel.EPHEMERAL_TOAST_DURATION_MS,
        )
    }

    /** System -> Light -> Dark -> System. */
    fun cycleTheme() {
        val next = ThemeMode.entries[(vm._state.value.theme.ordinal + 1) % ThemeMode.entries.size]
        SharedUi.setTheme(next)
        vm.toast(
            msg = vm.str(R.string.toast_theme_changed, next.label),
            key = "theme",
            durationMs = BrowserViewModel.EPHEMERAL_TOAST_DURATION_MS,
        )
    }

    fun toggleStatusBar() {
        val next = !vm._state.value.statusBarVisible
        vm.settings.statusBarVisible = next
        vm._state.update { it.copy(statusBarVisible = next) }
    }

    fun toggleHideStatusBar() {
        val next = !vm._state.value.hideStatusBar
        SharedUi.setHideStatusBar(next)
        vm.toast(vm.str(if (next) R.string.toast_status_bar_hidden else R.string.toast_status_bar_shown))
    }

    /** Ctrl+N / "Open in new window". */
    fun newWindow(path: String? = null, targetDisplayId: Int? = null) =
        vm.emit(UiEvent.NewWindow(path ?: FsPath.RECENTS_ROOT, targetDisplayId))
}
