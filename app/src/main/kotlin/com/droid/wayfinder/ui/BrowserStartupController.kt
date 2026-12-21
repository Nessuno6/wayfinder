// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.CacheJanitor
import com.droid.wayfinder.data.EXTRA_TEAR_LAUNCH_SECRET
import com.droid.wayfinder.data.EXTRA_TEAR_SESSION_ID
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.PhoneDetector
import com.droid.wayfinder.data.ShortcutBindings
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.SystemDocumentsBridge
import com.droid.wayfinder.data.TabTransferRegistry
import com.droid.wayfinder.data.TerminalState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Collections

/** Coordinates ViewModel initialization, window persistence/promotion, cache cleanup, and shutdown. */
internal class BrowserStartupController(private val vm: BrowserViewModel) {

    @Volatile internal var stagedRemoteZip: Pair<String, File>? = null
    private val encryptedStagedDirs = Collections.synchronizedSet(LinkedHashSet<File>())
    private val encryptedStagedUris = Collections.synchronizedSet(LinkedHashSet<Uri>())

    fun initialize() {
        val handle = vm.handle
        val settings = vm.settings
        val picker = vm.picker
        val primary = vm.primary
        val startPath = vm.startPath
        val openStartInNewTab = vm.openStartInNewTab

        SystemDocumentsBridge.privilegedAccess = vm.privilegedAccess
        CacheJanitor.registerSession(vm.vmSessionId)
        SharedUi.init(vm.app)
        vm.refreshPrivilegedAccess(probeRoot = false)
        if (!vm.secondaryWindow && picker == null) {
            vm.checkForGitHubUpdates(silent = true)
        }
        // Downloaded network files / extracted archive entries may be sensitive: don't keep them around forever.
        vm.viewModelScope.launch(Dispatchers.IO) { cleanCaches() }
        vm.safImportCtl.syncPersistedSafMounts()
        if (openStartInNewTab || (startPath != null && !vm.secondaryWindow && picker == null)) {
            handle.remove<Any>(BrowserViewModel.EXTRA_OPEN_IN_NEW_TAB)
            handle.remove<Any>(BrowserViewModel.EXTRA_PATH)
        }
        val roots = vm.networkCtl.loadRoots()
        val pins = settings.pins ?: vm.networkCtl.defaultPins(roots)
        // Clear one-shot launch extras immediately so process-death recreation never re-consumes stale start paths.
        handle.remove<Any>(BrowserViewModel.EXTRA_PATH)
        handle.remove<Any>(EXTRA_TEAR_SESSION_ID)
        handle.remove<Any>(EXTRA_TEAR_LAUNCH_SECRET)

        val validSavedPath: (String) -> Boolean = {
            FsPath.isVirtual(it) ||
                (FsPath.isRemote(it) &&
                    (!FsPath.isSaf(it) || vm.safMounts.any { m -> FsPath.isWithin(m.path, it) }) &&
                    (!FsPath.isOneDrive(it) || vm.oneDriveStore.getAccount(it.removePrefix("onedrive://").substringBefore('/')) != null) &&
                    (!FsPath.isDropbox(it) || vm.dropboxStore.getAccount(it.removePrefix("dropbox://").substringBefore('/')) != null)) ||
                File(it).isDirectory || FsPath.zipSplit(it)?.let { z -> File(z.first).isFile } == true
        }
        val savedTabs = settings.tabs.filter(validSavedPath)
        val savedSecondaryTabs = (handle.get<Any>(BrowserViewModel.STATE_SECONDARY_TABS) as? List<*>)
            ?.filterIsInstance<String>()
            ?.filter(validSavedPath)
            .orEmpty()

        // A torn/moved tab transferred from another Wayfinder window brings its full TabState snapshot.
        val claimedTransfer = if (picker == null) {
            TabTransferRegistry.claimForNewWindow(vm.initialTearSessionId, vm.initialTearLaunchSecret)
        } else null
        if (claimedTransfer != null) {
            vm.secondaryWindow = !claimedTransfer.promoteTargetToPrimary
            handle[BrowserViewModel.EXTRA_NEW_WINDOW] = vm.secondaryWindow
            if (!vm.secondaryWindow) handle.remove<Any>(BrowserViewModel.STATE_SECONDARY_TABS)
        }
        // A requested file (e.g. an .apk from another app) opens its enclosing folder with the file selected.
        val startNorm = startPath?.let { vm.navCtl.localizeDocPath(FsPath.normalize(it)) }
        val startFile = if (claimedTransfer == null) startNorm?.let { vm.navCtl.fileTarget(it) } else null
        val start = startFile?.first ?: startNorm?.let { p -> vm.navCtl.archiveTarget(p) ?: p }
        val startShowsHidden = if (claimedTransfer != null) {
            vm.hasHiddenSegment(claimedTransfer.path) || claimedTransfer.selection.any { vm.hasHiddenSegment(it) }
        } else {
            start != null && (vm.hasHiddenSegment(start) || startFile?.second?.let { vm.hasHiddenSegment(it) } == true)
        }
        val startPaths = when {
            claimedTransfer != null -> listOf(claimedTransfer.path)
            picker != null -> listOf(start ?: File(primary, Environment.DIRECTORY_DOWNLOADS).path.takeIf { File(it).isDirectory } ?: primary)
            vm.secondaryWindow -> if (start != null) listOf(start) else savedSecondaryTabs.ifEmpty { listOf(FsPath.HOME_ROOT) }
            start != null && openStartInNewTab -> savedTabs + start
            start != null -> listOf(start)
            else -> savedTabs.ifEmpty { listOf(FsPath.HOME_ROOT) }
        }
        if (!settings.isColumnVisible(settings.sortKey)) {
            settings.sortKey = SortKey.Name
            settings.sortAsc = true
        }
        val tabs = if (claimedTransfer != null) {
            listOf(vm.tabsCtl.tabStateFromTransfer(claimedTransfer))
        } else {
            startPaths.map { vm.tabsCtl.newTabState(it) }
        }
        val initialActiveIdx = when {
            claimedTransfer != null || vm.secondaryWindow || picker != null -> 0
            start != null && openStartInNewTab -> tabs.lastIndex
            startPath != null -> 0
            else -> settings.activeTab
        }.coerceIn(0, tabs.lastIndex)
        // Heavy provider/DocumentsContract/Shizuku discovery is deferred to async refreshMounts() on Dispatchers.IO.
        val initialBtGranted = PhoneDetector.hasBluetoothConnectPermission(vm.app)
        val initialVisibility = SharedUi.sidebarVisibility.value
        vm._state.value = AppState(
            tabs = tabs,
            activeId = tabs[initialActiveIdx].id,
            roots = roots, pins = pins, showHidden = settings.showHidden || startShowsHidden,
            sidebarVisible = settings.sidebarVisible, previewVisible = settings.previewVisible,
            sidebarWidth = settings.sidebarWidth, gridSize = settings.gridSize,
            marks = SharedUi.marks.value, zoom = settings.zoom.coerceIn(0.7f, 1.6f), theme = SharedUi.theme.value,
            modifiedColumn = settings.modifiedColumn,
            typeColumn = settings.typeColumn,
            sizeColumn = settings.sizeColumn,
            tagsColumn = settings.tagsColumn,
            permsColumn = settings.permsColumn,
            columnOrder = settings.columnOrder,
            columnWidths = settings.columnWidths,
            statusBarVisible = settings.statusBarVisible,
            hideStatusBar = SharedUi.hideStatusBar.value,
            secondaryWindow = vm.secondaryWindow,
            picker = picker,
            createFileName = picker?.suggestedName.orEmpty(),
            driveAccounts = emptyList(),
            oneDriveAccounts = vm.oneDriveStore.accounts(),
            oneDriveDefaultClientId = vm.oneDriveStore.defaultClientId,
            dropboxAccounts = vm.dropboxStore.accounts(),
            dropboxDefaultAppKey = vm.dropboxStore.defaultAppKey,
            pairedPhone = null,
            phoneConnected = false,
            bluetoothPermissionGranted = initialBtGranted,
            quickAccessAvailable = false,
            linuxRootPath = null,
            linuxProviderAuthority = null,
            workProfiles = emptyList(),
            sidebarVisibility = initialVisibility,
            showSafMountTip = settings.showSafMountTip,
            shortcutBindings = ShortcutBindings.parse(settings.customShortcuts),
            showFloatingPill = settings.showFloatingPill,
            freeformQuickLookByDefault = settings.freeformQuickLookByDefault,
            privilegedEnabled = settings.privilegedEnabled,
            terminalDefaultPrivileged = settings.terminalDefaultPrivileged,
            terminal = TerminalState(usePrivileged = settings.terminalDefaultPrivileged),
            imageTapOpensQuickLook = settings.imageTapOpensQuickLook,
            millerLeafGrid = settings.millerLeafGrid,
            notepadPluginEnabled = settings.notepadPluginEnabled,
            photoViewerPluginEnabled = settings.photoViewerPluginEnabled,
            videoPlayerPluginEnabled = settings.videoPlayerPluginEnabled,
            handoffEnabled = settings.handoffEnabled,
            developerMode = settings.developerMode,
        )
        com.droid.wayfinder.NotepadPluginAlias.sync(vm.app, settings.notepadPluginEnabled)
        com.droid.wayfinder.PhotoPluginAlias.sync(vm.app, settings.photoViewerPluginEnabled)
        com.droid.wayfinder.VideoPluginAlias.sync(vm.app, settings.videoPlayerPluginEnabled)
        vm.privilegedAccess.enabled = settings.privilegedEnabled
        vm.refreshMounts()
        vm.seedDirectoryIndex()
        vm.refreshSystemIntelligenceDescriptions()
        if (claimedTransfer != null) {
            persist()
            vm.load(tabs[0].id, keepSelection = true)
            if (claimedTransfer.wasSearching && claimedTransfer.query.isNotBlank()) {
                vm.setQuery(claimedTransfer.query)
            }
        } else {
            if (openStartInNewTab && start != null && picker == null && !vm.secondaryWindow) persist()
            if (vm.secondaryWindow && picker == null) {
                handle[BrowserViewModel.STATE_SECONDARY_TABS] = ArrayList(tabs.map { it.path })
            }
            tabs.forEachIndexed { i, t -> vm.load(t.id, select = startFile?.second?.takeIf { i == initialActiveIdx }) }
        }
        vm.revealInTree(vm._state.value.active.path)
        roots.firstOrNull()?.let { vm.ensureChildren(it.path) }
        if (initialVisibility.networkAndCloud) {
            vm.discovery.start()
        }
        vm.viewModelScope.launch {
            vm.discovery.hosts.collect { vm._state.update { s -> s.copy(network = vm.networkCtl.networkEntries()) } }
        }
        vm.viewModelScope.launch {
            vm.discovery.scanning.collect { sc -> vm._state.update { s -> s.copy(scanning = sc) } }
        }
        vm._state.update { it.copy(network = vm.networkCtl.networkEntries()) }
        vm.viewModelScope.launch {
            SharedUi.marks.collect { m ->
                val changed = m != vm._state.value.marks
                vm._state.update { it.copy(marks = m) }
                // Starred / tag views list marked items, so they follow changes (also from other windows).
                if (changed) listOfNotNull(vm._state.value.mainTab, vm._state.value.secondary)
                    .filter { it.path == FsPath.HOME_ROOT || it.path == FsPath.STARRED_ROOT || FsPath.tagOf(it.path) != null }
                    .forEach { vm.load(it.id, keepSelection = true) }
            }
        }
        vm.viewModelScope.launch { SharedUi.theme.collect { t -> vm._state.update { it.copy(theme = t) } } }
        vm.viewModelScope.launch { SharedUi.hideStatusBar.collect { h -> vm._state.update { it.copy(hideStatusBar = h) } } }
        vm.viewModelScope.launch { SharedUi.sidebarVisibility.collect { vis -> vm.onSidebarVisibilityUpdated(vis) } }

        if (initialVisibility.phone) {
            PhoneDetector.warmConnectedClassicProfiles(vm.app) {
                if (vm._state.value.sidebarVisibility.phone) vm.refreshPhoneStatus()
            }
            vm.refreshPhoneStatus()
        }
        vm.phoneCtl.registerReceiversAndObservers(initialVisibility.phone)
    }

    /** Removes cached downloads (open / picker results) older than TTL, and sweeps orphaned encrypted staging. */
    fun cleanCaches() {
        CacheJanitor.sweepOrphanedEncryptedStaging(vm.app.cacheDir)
        CacheJanitor.pruneStaleCaches(vm.app.cacheDir)
    }

    fun trackEncryptedStagedFile(dir: File, filePath: String) {
        encryptedStagedDirs += dir
        runCatching {
            val uri = FileProvider.getUriForFile(
                vm.app,
                "${vm.app.packageName}.fileprovider",
                File(filePath),
            )
            encryptedStagedUris += uri
        }
    }

    fun clearStagedRemoteZip() {
        val prev = stagedRemoteZip
        stagedRemoteZip = null
        prev?.second?.let { runCatching { it.delete() } }
    }

    private fun wipeEncryptedStagedFiles() {
        clearStagedRemoteZip()
        val uris = synchronized(encryptedStagedUris) { encryptedStagedUris.toList().also { encryptedStagedUris.clear() } }
        for (uri in uris) {
            runCatching {
                vm.app.revokeUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        val dirs = synchronized(encryptedStagedDirs) { encryptedStagedDirs.toList().also { encryptedStagedDirs.clear() } }
        for (dir in dirs) {
            runCatching { FileInfo.deleteTree(dir) }
        }
        // Unregister and delete only this window's encrypted staging subtrees so sibling desktop
        // windows and freshly returned picker/enc/ URIs remain undisturbed.
        runCatching { CacheJanitor.unregisterSession(vm.app.cacheDir, vm.vmSessionId) }
    }

    fun onCleared() {
        vm.discovery.stop()
        vm.archiveInspectorCtl.cancelJobs()
        vm.repo.zip.clearAllPasswords()
        wipeEncryptedStagedFiles()
        vm.networkCtl.cancelJobs()
        vm.oneDriveCtl.cancelJobs()
        vm.dropboxCtl.cancelJobs()
        vm.treePinsCtl.cancelJobs()
        vm.directoryIndexCtl.cancelJobs()
        vm.systemIntelligenceCtl.cancelJobs()
        vm.phoneCtl.unregisterReceiversAndObservers()
    }

    fun promoteToPrimaryWindow() {
        if (vm.picker != null) return
        vm.secondaryWindow = false
        vm.handle[BrowserViewModel.EXTRA_NEW_WINDOW] = false
        vm.handle.remove<Any>(BrowserViewModel.EXTRA_PATH)
        vm.handle.remove<Any>(BrowserViewModel.STATE_SECONDARY_TABS)
        if (vm._state.value.secondaryWindow) {
            vm._state.update { it.copy(secondaryWindow = false) }
        }
        persist()
    }

    fun demoteToSecondaryWindow() {
        if (vm.picker != null) return
        vm.secondaryWindow = true
        vm.handle[BrowserViewModel.EXTRA_NEW_WINDOW] = true
        vm.handle[BrowserViewModel.STATE_SECONDARY_TABS] = ArrayList(vm._state.value.tabs.map { it.path })
        if (!vm._state.value.secondaryWindow) {
            vm._state.update { it.copy(secondaryWindow = true) }
        }
    }

    fun persist() {
        if (vm.picker != null) return
        val s = vm._state.value
        if (vm.secondaryWindow) {
            vm.handle[BrowserViewModel.STATE_SECONDARY_TABS] = ArrayList(s.tabs.map { it.path })
            return
        }
        vm.settings.tabs = s.tabs.map { it.path }
        vm.settings.activeTab = s.tabs.indexOfFirst { it.id == s.activeId }.coerceAtLeast(0)
    }
}
