// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.app.Application
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

/** Thin coordinator ViewModel delegating state, domain logic, and side effects to focused controllers. */
class BrowserViewModel(internal val app: Application, internal val handle: SavedStateHandle) : AndroidViewModel(app) {
    companion object {
        const val EXTRA_PATH = "com.droid.wayfinder.extra.PATH"
        const val EXTRA_NEW_WINDOW = "com.droid.wayfinder.extra.NEW_WINDOW"
        const val EXTRA_OPEN_IN_NEW_TAB = "com.droid.wayfinder.extra.OPEN_IN_NEW_TAB"
        const val EXTRA_PICKER = "com.droid.wayfinder.extra.PICKER"
        const val EXTRA_PICKER_MULTIPLE = "com.droid.wayfinder.extra.PICKER_MULTIPLE"
        const val EXTRA_PICKER_MIME = "com.droid.wayfinder.extra.PICKER_MIME"
        const val EXTRA_PICKER_MODE = "com.droid.wayfinder.extra.PICKER_MODE"
        const val EXTRA_PICKER_TITLE = "com.droid.wayfinder.extra.PICKER_TITLE"
        internal const val STATE_SECONDARY_TABS = "com.droid.wayfinder.state.SECONDARY_TABS"
        internal const val RECENTS_CACHE_TTL_MS = 60_000L
        internal const val THUMBS_DIR = "thumbs"
        internal const val REMOTE_THUMB_MAX_IMAGE_BYTES = 40L * 1024 * 1024
        internal const val REMOTE_THUMB_VIDEO_PREFIX_BYTES = 16L * 1024 * 1024
        internal const val EPHEMERAL_TOAST_DURATION_MS = 1_500L
        internal val ADDRESS_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    }

    internal val settings = Settings(app)
    internal var secondaryWindow: Boolean = handle.get<Any>(EXTRA_NEW_WINDOW) as? Boolean == true
    internal val openStartInNewTab: Boolean = handle.get<Any>(EXTRA_OPEN_IN_NEW_TAB) as? Boolean == true
    internal val startPath: String? = (handle.get<Any>(EXTRA_PATH) as? String)?.takeIf { it.isNotBlank() && !it.contains('\u0000') }
    internal val initialTearSessionId: String? = handle.get<Any>(EXTRA_TEAR_SESSION_ID) as? String
    internal val initialTearLaunchSecret: String? = handle.get<Any>(EXTRA_TEAR_LAUNCH_SECRET) as? String
    internal val vmOwnerId: Int = System.identityHashCode(this)
    internal var registeredWindowId: Int = vmOwnerId
    internal val picker: PickerRequest? = if (handle.get<Any>(EXTRA_PICKER) as? Boolean == true) {
        val rawMode = handle.get<Any>(EXTRA_PICKER_MODE) as? String
        val mode = runCatching { PickerMode.valueOf(rawMode.orEmpty()) }.getOrDefault(PickerMode.OpenFile)
        val suggested = (handle.get<Any>(EXTRA_PICKER_TITLE) as? String)?.takeIf { it.isNotBlank() }.orEmpty()
        PickerRequest(
            allowMultiple = handle.get<Any>(EXTRA_PICKER_MULTIPLE) as? Boolean == true,
            mimeTypes = (handle.get<Any>(EXTRA_PICKER_MIME) as? Array<*>)?.filterIsInstance<String>().orEmpty(),
            mode = mode,
            suggestedName = if (mode == PickerMode.CreateDocument && suggested.isEmpty()) "Untitled" else suggested,
        )
    } else null
    internal val servers = ServerStore(app)
    internal val privilegedAccess = PrivilegedAccessManager()
    internal val smb = SmbFileSystem(servers)
    internal val sftp = SftpFileSystem(servers)
    internal val dav = WebDavFileSystem(servers)
    internal val ftp = FtpFileSystem(servers)
    internal var safMounts: List<SafMount> = settings.safMounts
    internal val saf = SafFileSystem(app) { safMounts }
    internal val gdrive = DriveRestFileSystem(app)
    internal val oneDriveStore = OneDriveAccountStore(app)
    internal val oneDriveAuth = OneDriveAuthManager(oneDriveStore)
    internal val onedrive = OneDriveRestFileSystem(app, oneDriveAuth)
    internal val dropboxStore = DropboxAccountStore(app)
    internal val dropboxAuth = DropboxAuthManager(dropboxStore)
    internal val dropbox = DropboxRestFileSystem(app, dropboxStore, dropboxAuth)
    internal val docFs = DocFileSystem(app)
    internal val phoneFs = PhoneFileSystem(app)
    internal val primary: String = Environment.getExternalStorageDirectory().path
    internal val trash = TrashManager(File(primary, ".Wayfinder-Trash"))
    internal val discovery = NetworkDiscovery(app, viewModelScope)
    internal val repo = FileRepository(
        PrivilegedLocalFileSystem(LocalFileSystem(), privilegedAccess), smb, trash, networkRoot = { networkCtl.networkEntries() },
        byScheme = mapOf(
            "sftp" to sftp, "dav" to dav, "davs" to dav, "ftp" to ftp, "ftps" to ftp,
            RemoteUri.SAF_SCHEME to saf, RemoteUri.GDRIVE_SCHEME to gdrive,
            RemoteUri.ONEDRIVE_SCHEME to onedrive, RemoteUri.DROPBOX_SCHEME to dropbox,
            RemoteUri.DOC_SCHEME to docFs, RemoteUri.PHONE_SCHEME to phoneFs,
        ),
    )
    internal val vmSessionId: String = UUID.randomUUID().toString()
    internal val ops = FileOperations(repo, stagingRoot = File(app.cacheDir, "zip-stage/$vmSessionId"))

    internal val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()
    internal val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    internal var directoryScanMinIntervalMs: Long = 60_000L
    internal var directoryScanClockMs: () -> Long = { SystemClock.elapsedRealtime() }
    internal var remoteAddressDebounceMs: Long = 200L
    internal var remoteAddressTimeoutMs: Long = 4_000L
    internal var returnToSettingsSection: SettingsSection? = null
    internal val isNetworkDiscoveryRunning: Boolean get() = discovery.isStarted
    internal var phoneConnectRetryDelaysMs: LongArray = longArrayOf(0L, 1_000L, 3_000L, 6_000L)
    internal var phoneDisconnectRetryDelaysMs: LongArray = longArrayOf(0L, 1_000L)
    internal var safPhoneMountReachabilityOverride: ((SafMount) -> Boolean)? = null

    internal val startupCtl = BrowserStartupController(this)
    internal val networkCtl = BrowserNetworkServersController(this)
    internal val oneDriveCtl = BrowserOneDriveController(this)
    internal val dropboxCtl = BrowserDropboxController(this)
    internal val phoneCtl = BrowserPhoneDeviceController(this)
    internal val safImportCtl = BrowserSafAndImportController(this)
    internal val loaderCtl = BrowserLoaderController(this)
    internal val tabsCtl = BrowserTabsController(this)
    internal val windowTransferCtl = BrowserWindowTransferController(this)
    internal val navCtl = BrowserNavigationController(this)
    internal val thumbsCtl = BrowserThumbnailsController(this)
    internal val selectionSearchCtl = BrowserSelectionAndSearchController(this)
    internal val viewPrefsCtl = BrowserViewPrefsController(this)
    internal val columnPrefsCtl = BrowserColumnPrefsController(this)
    internal val treePinsCtl = BrowserTreeAndPinsController(this)
    internal val directoryIndexCtl = BrowserDirectoryIndexController(this)
    internal val systemIntelligenceCtl = BrowserSystemIntelligenceController(this)
    internal val addressCtl = BrowserAddressController(this)
    internal val fileOpsCtl = BrowserFileOpsController(this)
    internal val shareDropCtl = BrowserShareAndDropController(this)
    internal val archiveInspectorCtl = BrowserArchiveAndInspectorController(this)
    internal val undoCtl = BrowserUndoController(this)
    internal val pickerSecurityCtl = BrowserPickerAndSecurityController(this)
    internal val toolsCtl = BrowserToolsController(this)

    init { startupCtl.initialize() }
    override fun onCleared() = startupCtl.onCleared()

    // Core shared helpers used by controllers
    internal val tab: TabState get() = _state.value.active
    internal val hidden: Boolean get() = _state.value.showHidden
    internal fun roots() = _state.value.roots
    internal fun updateTab(id: Long, f: (TabState) -> TabState) =
        _state.update { s -> s.copy(tabs = s.tabs.map { if (it.id == id) f(it) else it }, secondary = s.secondary?.let { if (it.id == id) f(it) else it }) }
    internal fun emit(e: UiEvent) { _events.tryEmit(e) }
    internal fun toast(msg: String, undo: Boolean = false, key: String? = null, durationMs: Long? = null) = emit(UiEvent.Toast(msg, undo, key, durationMs))
    internal fun str(@StringRes id: Int, vararg args: Any): String = if (args.isEmpty()) app.getString(id) else app.getString(id, *args)
    internal fun icuStr(@StringRes id: Int, vararg args: Any): String = app.icuString(id, *args)
    internal fun promoteToPrimaryWindow() = startupCtl.promoteToPrimaryWindow()
    internal fun demoteToSecondaryWindow() = startupCtl.demoteToSecondaryWindow()
    internal fun persist() = startupCtl.persist()

    // Phone & Device
    fun requestBluetoothPermission() = phoneCtl.requestBluetoothPermission()
    fun onBluetoothPermissionResult(granted: Boolean) = phoneCtl.onBluetoothPermissionResult(granted)
    fun refreshPhoneStatus(stagedRetry: Boolean = false, disconnectRetry: Boolean = false) = phoneCtl.refreshPhoneStatus(stagedRetry, disconnectRetry)
    fun openPairedPhone(phone: PairedPhone) = phoneCtl.openPairedPhone(phone)
    fun requestMountPhoneStorage(phone: PairedPhone? = _state.value.pairedPhone) = phoneCtl.requestMountPhoneStorage(phone)
    fun openCrossDevicePhoneInSystemFiles() = phoneCtl.openCrossDevicePhoneInSystemFiles()
    fun requestImportFromPhone() = phoneCtl.requestImportFromPhone()

    // Loader & Refresh
    internal fun load(id: Long, keepSelection: Boolean = false, select: String? = null, recordRecent: Boolean = false) =
        loaderCtl.load(id, keepSelection, select, recordRecent)
    internal fun hasCachedRecents(now: Long = System.currentTimeMillis()): Boolean = loaderCtl.hasCachedRecents(now)
    @VisibleForTesting internal fun putRecentsCacheForTest(timestampMs: Long, entries: List<FileEntry>) = loaderCtl.putRecentsCacheForTest(timestampMs, entries)
    @VisibleForTesting internal fun bumpRecentsGenerationForTest(): Long = loaderCtl.bumpRecentsGenerationForTest()
    fun openQuickShareFolder() = loaderCtl.openQuickShareFolder()
    fun openPhoneHubSettings() = loaderCtl.openPhoneHubSettings()
    fun refresh() = loaderCtl.refresh()
    fun refreshAll() = loaderCtl.refreshAll()
    internal fun refreshMounts() = networkCtl.refreshMounts()

    // Tabs, Dual Pane & Window Transfer
    fun newTab(path: String? = null, activate: Boolean = true) = tabsCtl.newTab(path, activate)
    fun newTabAfter(anchorTabId: Long, path: String? = null, activate: Boolean = true) = tabsCtl.newTabAfter(anchorTabId, path, activate)
    fun duplicateTab(id: Long) = tabsCtl.duplicateTab(id)
    fun closeTab(id: Long) = tabsCtl.closeTab(id)
    fun closeOtherTabs(id: Long) = tabsCtl.closeOtherTabs(id)
    fun closeTabsToRight(id: Long) = tabsCtl.closeTabsToRight(id)
    fun reopenClosedTab() = tabsCtl.reopenClosedTab()
    fun selectTab(id: Long) = tabsCtl.selectTab(id)
    fun cycleTab(delta: Int) = tabsCtl.cycleTab(delta)
    fun selectTabIndex(i: Int) = tabsCtl.selectTabIndex(i)
    fun moveTabBy(id: Long, delta: Int) = tabsCtl.moveTabBy(id, delta)
    fun moveTabToEdge(id: Long, toEnd: Boolean) = tabsCtl.moveTabToEdge(id, toEnd)
    fun moveTab(from: Int, to: Int) = tabsCtl.moveTab(from, to)
    fun moveTabToInsertionSlot(id: Long, slotInRemaining: Int) = tabsCtl.moveTabToInsertionSlot(id, slotInRemaining)
    fun setDetachedTab(id: Long?) = tabsCtl.setDetachedTab(id)
    fun snapshotTabForTransfer(
        id: Long,
        willDrainWindow: Boolean = _state.value.tabs.size <= 1 && !(_state.value.dualPane && _state.value.secondary != null),
    ): TransferredTab? = windowTransferCtl.snapshotTabForTransfer(id, willDrainWindow)
    fun commitDetachedTab(id: Long) = windowTransferCtl.commitDetachedTab(id)
    fun adoptTransferredTab(transferred: TransferredTab, insertIndex: Int? = null): Boolean = windowTransferCtl.adoptTransferredTab(transferred, insertIndex)
    fun moveTabToNewWindow(
        id: Long = _state.value.active.id,
        targetDisplayId: Int? = null,
        dropX: Int? = null,
        dropY: Int? = null,
    ): Boolean = windowTransferCtl.moveTabToNewWindow(id, targetDisplayId, dropX, dropY)
    fun moveTabToDisplay(id: Long, targetDisplayId: Int): Boolean = windowTransferCtl.moveTabToDisplay(id, targetDisplayId)
    fun moveTabToWindow(id: Long, targetWindowId: Int): Boolean = windowTransferCtl.moveTabToWindow(id, targetWindowId)
    internal fun launchDetachedSessionWindow(
        sessionId: String,
        launchSecret: String,
        promoteToPrimary: Boolean,
        targetDisplayId: Int? = null,
        dropX: Int? = null,
        dropY: Int? = null,
        onLaunchFailed: (() -> Unit)? = null,
    ) = windowTransferCtl.launchDetachedSessionWindow(sessionId, launchSecret, promoteToPrimary, targetDisplayId, dropX, dropY, onLaunchFailed)
    fun toggleDualPane() = windowTransferCtl.toggleDualPane()
    fun activatePane(right: Boolean) = windowTransferCtl.activatePane(right)
    fun switchPane() = windowTransferCtl.switchPane()
    fun transferToOtherPane(move: Boolean) = windowTransferCtl.transferToOtherPane(move)

    // Navigation & Thumbnails
    fun navigate(path: String, id: Long = tab.id, select: String? = null) = navCtl.navigate(path, id, select)
    fun openExternalPath(path: String) = navCtl.openExternalPath(path)
    fun openShortcutPath(path: String) = navCtl.openShortcutPath(path)
    internal fun hasHiddenSegment(p: String): Boolean = navCtl.hasHiddenSegment(p)
    fun back() = navCtl.back()
    fun forward() = navCtl.forward()
    fun up() = navCtl.up()
    fun open(entry: FileEntry, newTab: Boolean = false) = navCtl.open(entry, newTab)
    fun isBrowsableArchive(e: FileEntry): Boolean = navCtl.isBrowsableArchive(e)
    fun isBrowsableZip(e: FileEntry): Boolean = navCtl.isBrowsableZip(e)
    fun browseArchive(path: String) = navCtl.browseArchive(path)
    fun showInEnclosingFolder(path: String) = navCtl.showInEnclosingFolder(path)
    fun openWith() = navCtl.openWith()
    fun openSelection(newTab: Boolean = false) = navCtl.openSelection(newTab)
    fun canThumbnail(e: FileEntry): Boolean = thumbsCtl.canThumbnail(e)
    suspend fun thumbnailSource(e: FileEntry): File? = thumbsCtl.thumbnailSource(e)

    // Selection, Quick Look, Marks, Miller & Search
    fun click(path: String, ctrl: Boolean, shift: Boolean) = selectionSearchCtl.click(path, ctrl, shift)
    fun clearSelection(tabId: Long = tab.id) = selectionSearchCtl.clearSelection(tabId)
    fun selectAll() = selectionSearchCtl.selectAll()
    fun invertSelection() = selectionSearchCtl.invertSelection()
    fun setSelection(paths: Set<String>, tabId: Long = tab.id) = selectionSearchCtl.setSelection(paths, tabId)
    fun syncFocusToSelection(tabId: Long = tab.id, preferVisible: List<String> = emptyList()) = selectionSearchCtl.syncFocusToSelection(tabId, preferVisible)
    fun setSelectionIfNotSelected(path: String) = selectionSearchCtl.setSelectionIfNotSelected(path)
    fun moveFocus(delta: Int, extend: Boolean = false, keepSelection: Boolean = false) = selectionSearchCtl.moveFocus(delta, extend, keepSelection)
    fun focusEdge(last: Boolean, extend: Boolean) = selectionSearchCtl.focusEdge(last, extend)
    fun typeAhead(prefix: String) = selectionSearchCtl.typeAhead(prefix)
    fun toggleFocusedSelection() = selectionSearchCtl.toggleFocusedSelection()
    fun toggleQuickLook() = selectionSearchCtl.toggleQuickLook()
    fun closeQuickLook() = selectionSearchCtl.closeQuickLook()
    fun quickLookMove(delta: Int) = selectionSearchCtl.quickLookMove(delta)
    suspend fun resolvePreviewUri(entry: FileEntry): Uri? = selectionSearchCtl.resolvePreviewUri(entry)
    fun toggleStar(paths: List<String> = selectionSearchCtl.markTargets()) = selectionSearchCtl.toggleStar(paths)
    fun toggleTag(tag: ColorTag, paths: List<String> = selectionSearchCtl.markTargets()) = selectionSearchCtl.toggleTag(tag, paths)
    fun openPalette() = selectionSearchCtl.openPalette()
    fun closePalette() = selectionSearchCtl.closePalette()
    suspend fun listForColumn(path: String): List<FileEntry> = selectionSearchCtl.listForColumn(path)
    fun columnClick(entry: FileEntry) = selectionSearchCtl.columnClick(entry)
    fun columnEnter() = selectionSearchCtl.columnEnter()
    internal fun cancelSearchIfForTabs(ids: Collection<Long>) = selectionSearchCtl.cancelSearchIfForTabs(ids)
    fun setSearchFilter(f: SearchFilter) = selectionSearchCtl.setSearchFilter(f)
    fun setRecentsFilter(f: RecentsFilter, tabId: Long = tab.id) = selectionSearchCtl.setRecentsFilter(f, tabId)
    fun setQuery(q: String) = selectionSearchCtl.setQuery(q)

    // View Prefs, Dialogs & Details Columns
    fun setViewMode(m: ViewMode) = viewPrefsCtl.setViewMode(m)
    fun setSort(key: SortKey, asc: Boolean? = null) = viewPrefsCtl.setSort(key, asc)
    fun toggleHidden() = viewPrefsCtl.toggleHidden()
    fun toggleSidebar() = viewPrefsCtl.toggleSidebar()
    fun setCompactSidebarOpen(open: Boolean) = viewPrefsCtl.setCompactSidebarOpen(open)
    fun toggleCompactSidebar() = viewPrefsCtl.toggleCompactSidebar()
    fun togglePreview() = viewPrefsCtl.togglePreview()
    fun setSidebarWidth(w: Float) = viewPrefsCtl.setSidebarWidth(w)
    fun setGridSize(s: Float) = viewPrefsCtl.setGridSize(s)
    fun setGridColumns(c: Int, page: Int) = viewPrefsCtl.setGridColumns(c, page)
    fun setAddressEditing(on: Boolean) = viewPrefsCtl.setAddressEditing(on)
    fun setAddressTabCompletable(completable: Boolean) = viewPrefsCtl.setAddressTabCompletable(completable)
    fun setTextFocus(on: Boolean) = viewPrefsCtl.setTextFocus(on)
    fun requestSearchFocus() = viewPrefsCtl.requestSearchFocus()
    fun showDialog(d: Dialog?) = viewPrefsCtl.showDialog(d)
    fun dismissDialog() = viewPrefsCtl.dismissDialog()
    fun showSettings(section: SettingsSection = SettingsSection.Integrations) = viewPrefsCtl.showSettings(section)
    fun updateSettingsSection(section: SettingsSection) = viewPrefsCtl.updateSettingsSection(section)
    fun closeSettings() = viewPrefsCtl.closeSettings()
    fun setShowSafMountTip(enabled: Boolean) = viewPrefsCtl.setShowSafMountTip(enabled)
    fun sidebarModuleTitle(module: SidebarModule): String = viewPrefsCtl.sidebarModuleTitle(module)
    internal fun onSidebarVisibilityUpdated(vis: SidebarVisibility) = viewPrefsCtl.onSidebarVisibilityUpdated(vis)
    fun setSidebarModuleVisible(module: SidebarModule, visible: Boolean, withUndoToast: Boolean = false) =
        viewPrefsCtl.setSidebarModuleVisible(module, visible, withUndoToast)
    fun hideSidebarModuleWithUndo(module: SidebarModule) = viewPrefsCtl.hideSidebarModuleWithUndo(module)
    fun maybeShowDefaultHandlerPrompt() = viewPrefsCtl.maybeShowDefaultHandlerPrompt()
    fun showDefaultHandlerDialog() = viewPrefsCtl.showDefaultHandlerDialog()
    fun dismissDefaultHandlerDialog(dontAskAgain: Boolean) = viewPrefsCtl.dismissDefaultHandlerDialog(dontAskAgain)
    fun zoomBy(steps: Int) = viewPrefsCtl.zoomBy(steps)
    fun setZoom(zoomFactor: Float) = viewPrefsCtl.setZoom(zoomFactor)
    fun setThemeMode(mode: ThemeMode) = viewPrefsCtl.setThemeMode(mode)
    fun cycleTheme() = viewPrefsCtl.cycleTheme()
    fun setColumnVisible(key: SortKey, visible: Boolean) = columnPrefsCtl.setColumnVisible(key, visible)
    fun toggleColumn(key: SortKey) = columnPrefsCtl.toggleColumn(key)
    fun toggleModifiedColumn() = columnPrefsCtl.toggleColumn(SortKey.Modified)
    fun toggleTypeColumn() = columnPrefsCtl.toggleColumn(SortKey.Type)
    fun toggleSizeColumn() = columnPrefsCtl.toggleColumn(SortKey.Size)
    fun toggleTagsColumn() = columnPrefsCtl.toggleColumn(SortKey.Tags)
    fun togglePermsColumn() = columnPrefsCtl.toggleColumn(SortKey.Permissions)
    fun setColumnWidth(key: SortKey, widthDp: Float) = columnPrefsCtl.setColumnWidth(key, widthDp)
    fun setColumnWidths(updates: Map<SortKey, Float>) = columnPrefsCtl.setColumnWidths(updates)
    fun resetColumnWidth(key: SortKey) = columnPrefsCtl.resetColumnWidth(key)
    fun resetColumnWidths(vararg keys: SortKey) = columnPrefsCtl.resetColumnWidths(*keys)
    fun setActiveDetailsViewport(widthDp: Float?, fontScale: Float = 1f) = columnPrefsCtl.setActiveDetailsViewport(widthDp, fontScale)
    fun moveColumn(key: SortKey, delta: Int, scope: List<SortKey>? = null) = columnPrefsCtl.moveColumn(key, delta, scope)
    fun setColumnOrder(order: List<SortKey>) = columnPrefsCtl.setColumnOrder(order)
    fun resetColumns() = columnPrefsCtl.resetColumns()
    fun toggleStatusBar() = viewPrefsCtl.toggleStatusBar()
    fun toggleHideStatusBar() = viewPrefsCtl.toggleHideStatusBar()
    fun newWindow(path: String? = null, targetDisplayId: Int? = null) = viewPrefsCtl.newWindow(path, targetDisplayId)

    // Tree & Pins
    internal val isOpeningPin: Boolean get() = treePinsCtl.isOpeningPin
    fun toggleTree(path: String) = treePinsCtl.toggleTree(path)
    internal fun ensureChildren(path: String, force: Boolean = false) = treePinsCtl.ensureChildren(path, force)
    fun locateInTree() = treePinsCtl.locateInTree()
    fun collapseTree() = treePinsCtl.collapseTree()
    internal fun revealInTree(p: String) = treePinsCtl.revealInTree(p)
    fun togglePin(path: String) = treePinsCtl.togglePin(path)
    fun togglePins(paths: List<String> = selectionSearchCtl.markTargets()) = treePinsCtl.togglePins(paths)
    fun pin(path: String) = treePinsCtl.pin(path)
    fun unpin(path: String) = treePinsCtl.unpin(path)
    fun openPinned(path: String, newTab: Boolean = false) = treePinsCtl.openPinned(path, newTab)
    fun movePin(path: String, delta: Int) = treePinsCtl.movePin(path, delta)
    internal fun syncAppShortcuts() = treePinsCtl.syncAppShortcuts()

    // File Operations, Sharing & Undo
    internal fun <T> launchOp(title: String, work: suspend (report: (Progress) -> Unit) -> T, onPasswordRequired: ((ZipPasswordRequiredException) -> Unit)? = null, after: (T) -> Unit = {}) =
        fileOpsCtl.launchOp(title, work, onPasswordRequired, after)
    fun cancelOp(id: Long) = fileOpsCtl.cancelOp(id)
    internal fun selectionPaths(): List<String> = fileOpsCtl.selectionPaths()
    fun copy() = fileOpsCtl.copy()
    fun cut() = fileOpsCtl.cut()
    fun paste() = fileOpsCtl.paste()
    fun dropOn(targetDir: String, paths: List<String>, copy: Boolean) = fileOpsCtl.dropOn(targetDir, paths, copy)
    internal fun transferWithPrompt(sources: List<String>, dest: String, move: Boolean) = fileOpsCtl.transferWithPrompt(sources, dest, move)
    fun resolveConflict(d: Dialog.ConflictPrompt, how: Conflict) = fileOpsCtl.resolveConflict(d, how)
    fun requestDelete(permanent: Boolean = false) = fileOpsCtl.requestDelete(permanent)
    fun confirmDelete(paths: List<String>) = fileOpsCtl.confirmDelete(paths)
    fun isInTrash(path: String): Boolean = fileOpsCtl.isInTrash(path)
    fun canRestoreFromTrash(path: String): Boolean = fileOpsCtl.canRestoreFromTrash(path)
    internal fun trashBreadcrumbs(path: String): List<Pair<String, String>>? = fileOpsCtl.trashBreadcrumbs(path)
    fun restoreFromTrash() = fileOpsCtl.restoreFromTrash()
    fun emptyTrash() = fileOpsCtl.emptyTrash()
    fun requestRename() = fileOpsCtl.requestRename()
    fun rename(path: String, newName: String) = fileOpsCtl.rename(path, newName)
    fun requestBatchRename() = fileOpsCtl.requestBatchRename()
    fun batchRename(dir: String, plan: List<RenamePlan>) = fileOpsCtl.batchRename(dir, plan)
    fun duplicate() = fileOpsCtl.duplicate()
    fun requestNewItem(folder: Boolean) = fileOpsCtl.requestNewItem(folder)
    fun createItem(name: String, folder: Boolean) = fileOpsCtl.createItem(name, folder)
    fun share() = shareDropCtl.share()
    fun shareWithLinux() = shareDropCtl.shareWithLinux()
    fun openWorkProfile(target: WorkProfileTarget) = shareDropCtl.openWorkProfile(target)
    fun copyPathToClipboard() = shareDropCtl.copyPathToClipboard()
    fun importUris(uris: List<Uri>, dest: String, onDone: () -> Unit = {}) = shareDropCtl.importUris(uris, dest, onDone)
    internal fun record(u: Undo) = undoCtl.record(u)
    fun undo() = undoCtl.undo()
    fun redo() = undoCtl.redo()

    // Archive, ZIP Password & Properties
    internal fun zipPasswordErrorMessage(e: ZipPasswordRequiredException): String? = archiveInspectorCtl.zipPasswordErrorMessage(e)
    internal fun promptZipPassword(archivePath: String, targetInnerPath: String? = null, remoteStamp: Long? = null, error: String? = null, onCancel: (() -> Unit)? = null, retry: () -> Unit) =
        archiveInspectorCtl.promptZipPassword(archivePath, targetInnerPath, remoteStamp, error, onCancel, retry)
    fun submitZipPassword(archivePath: String, password: String) = archiveInspectorCtl.submitZipPassword(archivePath, password)
    fun requestCompress() = archiveInspectorCtl.requestCompress()
    fun compress(sources: List<String>, name: String, options: ZipCompressOptions = ZipCompressOptions()) = archiveInspectorCtl.compress(sources, name, options)
    fun extractSelection() = archiveInspectorCtl.extractSelection()
    fun showProperties() = archiveInspectorCtl.showProperties()
    fun copyValue(text: String, what: String) = archiveInspectorCtl.copyValue(text, what)

    // Servers, Address & Directory Index
    fun showConnectDialog(initial: ConnectConfig? = null) = networkCtl.showConnectDialog(initial)
    fun connectConfigFor(sv: SavedServer) = networkCtl.connectConfigFor(sv)
    suspend fun testConnection(cfg: ConnectConfig): Result<Long> = networkCtl.testConnection(cfg)
    fun connectMount(cfg: ConnectConfig) = networkCtl.connectMount(cfg)
    fun openAddress(input: String): Boolean = networkCtl.openAddress(input)
    fun submitAuth(host: String, user: String, password: String, domain: String, remember: Boolean) = networkCtl.submitAuth(host, user, password, domain, remember)
    fun forgetServer(host: String) = networkCtl.forgetServer(host)
    fun eject(m: Mount) = networkCtl.eject(m)
    fun forgetMount(m: Mount) = networkCtl.forgetMount(m)
    internal fun cancelAddressAutocomplete() = directoryIndexCtl.cancelAddressAutocomplete()
    internal fun allKnownRootPaths(s: AppState = _state.value): List<String> = directoryIndexCtl.allKnownRootPaths(s)
    internal fun isWithinKnownRoots(path: String, knownRoots: Collection<String>): Boolean = directoryIndexCtl.isWithinKnownRoots(path, knownRoots)
    fun refreshDirectoryIndex(force: Boolean = true) = directoryIndexCtl.refreshDirectoryIndex(force)
    fun seedDirectoryIndex() = directoryIndexCtl.seedDirectoryIndex()
    fun requestSystemIntelligencePermission() = systemIntelligenceCtl.requestPermission()
    fun onSystemIntelligencePermissionResult(granted: Boolean) = systemIntelligenceCtl.onPermissionResult(granted)
    fun refreshSystemIntelligenceDescriptions(notifyIfLocked: Boolean = false) =
        systemIntelligenceCtl.refreshDescriptions(notifyIfLocked)
    fun ensureSystemIntelligenceDescription(path: String) =
        systemIntelligenceCtl.ensureFileDescription(path)
    fun openSystemIntelligenceApp() = systemIntelligenceCtl.openCompanionApp()
    fun onAddressInputChanged(input: String) = directoryIndexCtl.onAddressInputChanged(input)
    fun submitAddressInput(rawInput: String, suggestionPath: String?, userPickedSuggestion: Boolean) =
        addressCtl.submitAddressInput(rawInput, suggestionPath, userPickedSuggestion)

    // Cloud & SAF
    fun openExternalUrl(url: String) = toolsCtl.openExternalUrl(url)
    fun showConnectOneDriveDialog(reauthAccountId: String? = null) = oneDriveCtl.showConnectOneDriveDialog(reauthAccountId)
    fun dismissOneDriveDialog() = oneDriveCtl.dismissOneDriveDialog()
    fun cancelOneDriveSignIn() = oneDriveCtl.cancelOneDriveSignIn()
    fun startOneDriveBrowserSignIn(clientId: String, aliasLabel: String) = oneDriveCtl.startOneDriveBrowserSignIn(clientId, aliasLabel)
    fun startOneDriveDeviceCodeSignIn(clientId: String, aliasLabel: String) = oneDriveCtl.startOneDriveDeviceCodeSignIn(clientId, aliasLabel)
    fun signOutOneDrive(accountId: String) = oneDriveCtl.signOutOneDrive(accountId)
    fun refreshOneDriveQuota(accountId: String) = oneDriveCtl.refreshOneDriveQuota(accountId)
    fun openInOneDriveWeb(path: String) = oneDriveCtl.openInOneDriveWeb(path)
    fun showConnectDropboxDialog(reauthAccountId: String? = null) = dropboxCtl.showConnectDropboxDialog(reauthAccountId)
    fun dismissDropboxDialog() = dropboxCtl.dismissDropboxDialog()
    fun cancelDropboxSignIn() = dropboxCtl.cancelDropboxSignIn()
    fun startDropboxBrowserSignIn(appKey: String, aliasLabel: String) = dropboxCtl.startDropboxBrowserSignIn(appKey, aliasLabel)
    fun startDropboxCodePasteSession(appKey: String) = dropboxCtl.startDropboxCodePasteSession(appKey)
    fun completeDropboxCodePasteSignIn(pastedCode: String, aliasLabel: String) = dropboxCtl.completeDropboxCodePasteSignIn(pastedCode, aliasLabel)
    fun signOutDropbox(accountId: String) = dropboxCtl.signOutDropbox(accountId)
    fun refreshDropboxQuota(accountId: String) = dropboxCtl.refreshDropboxQuota(accountId)
    fun openInDropboxWeb(path: String) = dropboxCtl.openInDropboxWeb(path)
    fun requestGoogleAccountSignIn() = safImportCtl.requestGoogleAccountSignIn()
    fun onGoogleAccountPicked(email: String?) = safImportCtl.onGoogleAccountPicked(email)
    fun openDriveAccount(acc: DriveAccount) = safImportCtl.openDriveAccount(acc)
    fun requestMountLinuxFiles() = safImportCtl.requestMountLinuxFiles()
    fun importExternalUrisToDownloads(uris: List<Uri>) = safImportCtl.importExternalUrisToDownloads(uris)
    fun requestMountSaf(accountEmail: String? = null) = safImportCtl.requestMountSaf(accountEmail)
    fun confirmSafMountTip(dontShowAgain: Boolean, accountEmail: String? = null) = safImportCtl.confirmSafMountTip(dontShowAgain, accountEmail)
    fun mountSaf(rawUri: Uri) = safImportCtl.mountSaf(rawUri)

    // Picker & Security
    fun acceptsForPick(e: FileEntry): Boolean = pickerSecurityCtl.acceptsForPick(e)
    fun pickableSelection(): List<FileEntry> = pickerSecurityCtl.pickableSelection()
    fun pickSelection() = pickerSecurityCtl.pickSelection()
    fun setCreateFileName(name: String) = pickerSecurityCtl.setCreateFileName(name)
    fun canPickFolder(folderPath: String = targetTreeFolder()): Boolean = pickerSecurityCtl.canPickFolder(folderPath)
    fun targetTreeFolder(): String = pickerSecurityCtl.targetTreeFolder()
    fun pickCurrentFolder() = pickerSecurityCtl.pickCurrentFolder()
    fun confirmCreateDocument() = pickerSecurityCtl.confirmCreateDocument()
    fun pick(entries: List<FileEntry>) = pickerSecurityCtl.pick(entries)
    fun cancelPick() = pickerSecurityCtl.cancelPick()
    internal fun isDirectlyServableByFileProvider(path: String): Boolean = pickerSecurityCtl.isDirectlyServableByFileProvider(path)
    internal fun isSafeLocalRegularFile(entry: FileEntry): Boolean = pickerSecurityCtl.isSafeLocalRegularFile(entry)
    internal fun isSafeLocalDirectory(entry: FileEntry): Boolean = pickerSecurityCtl.isSafeLocalDirectory(entry)
    internal fun isUnsafeToExpose(path: String): Boolean = pickerSecurityCtl.isUnsafeToExpose(path)
    internal fun isStagedViewArchiveZip(path: String): Boolean = pickerSecurityCtl.isStagedViewArchiveZip(path)
    internal fun isLexicalPrivateLocalPath(path: String): Boolean = pickerSecurityCtl.isLexicalPrivateLocalPath(path)
    internal fun isUnsafeLocalLoadTarget(path: String, stopRoots: Collection<String>): Boolean = pickerSecurityCtl.isUnsafeLocalLoadTarget(path, stopRoots)
    internal fun isUnsafeLocalAddressTarget(path: String, stopRoots: Collection<String>): Boolean = pickerSecurityCtl.isUnsafeLocalAddressTarget(path, stopRoots)

    // Tools, Terminal, Editor, Shortcuts, Prefs & Updater
    fun toggleTerminal() = toolsCtl.toggleTerminal()
    fun closeTerminal() = toolsCtl.closeTerminal()
    fun toggleTerminalExpand() = toolsCtl.toggleTerminalExpand()
    fun toggleTerminalPrivileged() = toolsCtl.toggleTerminalPrivileged()
    fun clearTerminal() = toolsCtl.clearTerminal()
    fun cancelTerminalCommand() = toolsCtl.cancelTerminalCommand()
    fun runTerminalCommand(command: String) = toolsCtl.runTerminalCommand(command)
    fun openTextEditor(path: String? = null) = toolsCtl.openTextEditor(path)
    fun launchNotepad(path: String? = null) = toolsCtl.launchNotepad(path)
    fun setNotepadPluginEnabled(enabled: Boolean) = toolsCtl.setNotepadPluginEnabled(enabled)
    fun setPhotoViewerPluginEnabled(enabled: Boolean) = toolsCtl.setPhotoViewerPluginEnabled(enabled)
    fun setVideoPlayerPluginEnabled(enabled: Boolean) = toolsCtl.setVideoPlayerPluginEnabled(enabled)
    fun setHandoffEnabled(enabled: Boolean) = toolsCtl.setHandoffEnabled(enabled)
    fun setDeveloperMode(enabled: Boolean) = toolsCtl.setDeveloperMode(enabled)
    fun openPhotoViewer(path: String) = toolsCtl.openPhotoViewer(path)
    fun openVideoPlayer(path: String) = toolsCtl.openVideoPlayer(path)
    suspend fun loadFileText(path: String): Result<String> = toolsCtl.loadFileText(path)
    suspend fun saveFileText(path: String, text: String): Result<Unit> = toolsCtl.saveFileText(path, text)
    fun openStorageAnalyzer(path: String? = null) = toolsCtl.openStorageAnalyzer(path)
    fun openFolderSync(path: String? = null) = toolsCtl.openFolderSync(path)
    fun refreshPrivilegedAccess(probeRoot: Boolean = false) = toolsCtl.refreshPrivilegedAccess(probeRoot)
    fun requestShizukuOrRoot() = toolsCtl.requestShizukuOrRoot()
    fun setShortcutBinding(action: ShortcutAction, combo: KeyCombo?) = toolsCtl.setShortcutBinding(action, combo)
    fun resetAllShortcuts() = toolsCtl.resetAllShortcuts()
    fun setShowFloatingPill(show: Boolean) = toolsCtl.setShowFloatingPill(show)
    fun setFreeformQuickLookByDefault(enabled: Boolean) = toolsCtl.setFreeformQuickLookByDefault(enabled)
    fun setPrivilegedEnabled(enabled: Boolean) = toolsCtl.setPrivilegedEnabled(enabled)
    fun setTerminalDefaultPrivileged(enabled: Boolean) = toolsCtl.setTerminalDefaultPrivileged(enabled)
    fun clearAllCachesNow() = toolsCtl.clearAllCachesNow()
    fun newFloatingWindow(path: String? = null) = toolsCtl.newFloatingWindow(path)
    fun setImageTapOpensQuickLook(enabled: Boolean) = toolsCtl.setImageTapOpensQuickLook(enabled)
    fun setMillerLeafGrid(grid: Boolean) = toolsCtl.setMillerLeafGrid(grid)
    fun checkForGitHubUpdates(silent: Boolean = false) = toolsCtl.checkForGitHubUpdates(silent)
    fun checkAllUpdates() = toolsCtl.checkAllUpdates()
    fun downloadAndInstallUpdate(release: GitHubReleaseInfo) = toolsCtl.downloadAndInstallUpdate(release)
}
