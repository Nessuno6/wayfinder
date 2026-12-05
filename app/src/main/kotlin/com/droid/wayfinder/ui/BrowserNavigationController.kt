// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.MainActivity
import com.droid.wayfinder.R
import com.droid.wayfinder.data.AppShortcuts
import com.droid.wayfinder.data.Conflict
import com.droid.wayfinder.data.DirectoryIndex
import com.droid.wayfinder.data.DirectorySource
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FileKind
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.IndexedDirectory
import com.droid.wayfinder.data.LocalUriResolver
import com.droid.wayfinder.data.PickerMode
import com.droid.wayfinder.data.RemoteUri
import com.droid.wayfinder.data.SystemDocumentsBridge
import com.droid.wayfinder.data.ZipPasswordRequiredException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths

/** Manages folder navigation, history, file/archive opening, and staging for external viewers. */
internal class BrowserNavigationController(private val vm: BrowserViewModel) {

    fun navigate(path: String, id: Long = vm.tab.id, select: String? = null) {
        var p = localizeDocPath(FsPath.normalize(path))
        if (FsPath.isLocal(p) && !vm.isStagedViewArchiveZip(p) && vm.isLexicalPrivateLocalPath(FsPath.zipSplit(p)?.first ?: p)) {
            vm.toast("Can't open this location")
            vm.cancelAddressAutocomplete()
            vm._state.update { it.copy(addressEditing = false, addressTabCompletable = false) }
            return
        }
        var sel = select
        var requestedFile: String? = null
        // Asked to open a file (e.g. an .apk): open the folder that contains it, with the file selected.
        fileTarget(p)?.let { (folder, file) -> p = folder; sel = file; requestedFile = file }
            ?: archiveTarget(p)?.let { p = it }
        if (FsPath.isLocal(p) && !vm.isStagedViewArchiveZip(p) && vm.isLexicalPrivateLocalPath(FsPath.zipSplit(p)?.first ?: p)) {
            vm.toast("Can't open this location")
            vm.cancelAddressAutocomplete()
            vm._state.update { it.copy(addressEditing = false, addressTabCompletable = false) }
            return
        }
        if (p != FsPath.TRASH_ROOT && vm.trash.isInTrash(p)) {
            val outer = FsPath.zipSplit(p)?.takeIf { it.second.isEmpty() }?.first ?: p
            if (!vm.trash.isTopLevelItem(outer) && !vm.trash.isNestedItem(outer)) {
                p = FsPath.TRASH_ROOT
            }
        }
        revealHiddenFor(p, requestedFile)
        if ((p == FsPath.SMB_ROOT || FsPath.isSmb(p)) && !vm.discovery.isStarted) {
            vm.discovery.start()
            if (p == FsPath.SMB_ROOT) vm.discovery.scan(force = true)
        }
        vm.updateTab(id) { it.navigatedTo(p) }
        vm.load(id, select = sel, recordRecent = true); vm.persist()
        if (id == vm.tab.id) vm.revealInTree(p)
        vm.cancelAddressAutocomplete()
        vm._state.update { it.copy(addressEditing = false, addressTabCompletable = false, compactSidebarOpen = false) }
    }

    /**
     * doc:// paths from providers that mirror shared storage with relative-path IDs map to the
     * local path. Locations Wayfinder can already browse (phone, Linux files, Drive and SAF mounts) are left alone.
     */
    fun localizeDocPath(p: String): String {
        if (!FsPath.isDoc(p) || SystemDocumentsBridge.isPhonePath(p)) return p
        val s = vm._state.value
        val browsable = listOfNotNull(s.pairedPhone?.path, s.linuxRootPath) +
            s.driveAccounts.filter { it.isMounted }.mapNotNull { it.mountPath } + s.mounts.map { it.path }
        if (browsable.any { FsPath.isWithin(it, p) }) return p
        return SystemDocumentsBridge.localPathForRelativeDocId(p.removePrefix("doc://").substringAfter('/', ""), vm.primary) ?: p
    }

    /** Opens a location requested by another app (folder, archive, or a file such as an .apk) in the active tab. */
    fun openExternalPath(path: String) {
        if (path.isBlank() || path.contains('\u0000')) return
        navigate(path)
    }

    /** Opens a taskbar / launcher app shortcut folder in a new active tab in this window. */
    fun openShortcutPath(path: String) {
        if (vm.picker != null || path.isBlank() || path.contains('\u0000')) return
        val target = localizeDocPath(FsPath.normalize(path))
        val fileHit = fileTarget(target) ?: if (
            FsPath.isRemote(target) &&
            RemoteUri.relOf(target).isNotEmpty() &&
            AppShortcuts.looksLikeRegularFileName(FsPath.name(target))
        ) {
            FsPath.parent(target)?.takeIf { it != FsPath.SMB_ROOT }?.let { it to target }
        } else {
            null
        }
        val tabDir = fileHit?.first ?: archiveTarget(target) ?: target
        val selectFile = fileHit?.second
        revealHiddenFor(tabDir, selectFile)
        val t = vm.tabsCtl.newTabState(tabDir)
        vm._state.update { s ->
            val idx = s.tabs.indexOfFirst { it.id == s.activeId } + 1
            s.copy(
                tabs = s.tabs.toMutableList().also { it.add(idx.coerceIn(0, it.size), t) },
                activeId = t.id,
                rightActive = false,
                compactSidebarOpen = false,
                paletteOpen = false,
                quickLook = null,
            )
        }
        vm.load(t.id, select = selectFile)
        vm.persist()
        vm.revealInTree(t.path)
    }

    /**
     * If [p] points at a file rather than a folder (e.g. `/…/app-debug.apk`), returns the enclosing folder
     * and the file. Browsable archives, folders and virtual locations return null.
     */
    fun fileTarget(p: String): Pair<String, String>? {
        if (FsPath.isVirtual(p) || FsPath.isZip(p) || FsPath.isDoc(p) || FsPath.isPhone(p)) return null
        val name = FsPath.name(p)
        val apk = MainActivity.isApkName(name)
        val isFile = if (FsPath.isLocalFile(p)) {
            val f = File(p)
            if (f.isDirectory) false
            else if (f.isFile) apk || !MainActivity.isSupportedArchiveName(name)
            else apk
        } else {
            apk
        }
        if (!isFile) return null
        if (vm.trash.isTopLevelItem(p)) return FsPath.TRASH_ROOT to p
        val parent = FsPath.parent(p) ?: return null
        return parent to p
    }

    /** A local archive file path opens as its browsable root. */
    fun archiveTarget(p: String): String? =
        p.takeIf {
            FsPath.isLocalFile(it) && MainActivity.isSupportedArchiveName(FsPath.name(it)) &&
                runCatching {
                    Files.isRegularFile(
                        Paths.get(it),
                        LinkOption.NOFOLLOW_LINKS,
                    )
                }.getOrDefault(false)
        }?.let { FsPath.zipRoot(it) }

    /** True when [p] goes through a hidden (dot) folder or names a hidden file. */
    fun hasHiddenSegment(p: String): Boolean {
        if (FsPath.isVirtual(p) || FsPath.isDoc(p) || vm.trash.isInTrash(p)) return false
        return p.split('/', '!').any { it.length > 1 && it.startsWith('.') && it != ".." }
    }

    /**
     * Opening a path that goes through hidden folders (or selects a hidden file) turns hidden files on for
     * this session so the requested location is actually visible. The saved preference is left alone.
     */
    fun revealHiddenFor(path: String, select: String?) {
        if (vm.hidden) return
        if (hasHiddenSegment(path) || (select != null && hasHiddenSegment(select))) {
            vm._state.update { it.copy(showHidden = true) }
            vm.toast(vm.str(R.string.toast_showing_hidden))
        }
    }

    fun noteRecent(p: String) {
        if (FsPath.isVirtual(p) || vm.trash.isInTrash(p) || vm.isStagedViewArchiveZip(p)) return
        val norm = FsPath.normalize(p)
        val localCheck = FsPath.zipSplit(norm)?.first ?: norm
        if (FsPath.isLocal(localCheck) && vm.isLexicalPrivateLocalPath(localCheck)) return
        vm._state.update { s ->
            val rootsNow = vm.allKnownRootPaths(s)
            val nextIndex = if (
                DirectoryIndex.isIndexablePath(norm) &&
                DirectoryIndex.isAllowedForPicker(norm, s.picker?.mode) &&
                vm.isWithinKnownRoots(norm, rootsNow)
            ) {
                val entry = IndexedDirectory(
                    path = norm,
                    name = FsPath.name(norm),
                    isHidden = hasHiddenSegment(norm),
                    depth = DirectoryIndex.depthRelativeToRoots(norm, rootsNow),
                    source = DirectorySource.RECENT,
                )
                s.directoryIndex.withEntries(listOf(entry))
            } else {
                s.directoryIndex
            }
            s.copy(
                recentFolders = (listOf(p) + s.recentFolders.filter { it != p }).take(20),
                directoryIndex = nextIndex,
            )
        }
    }

    fun back() = step { it.goBack() }
    fun forward() = step { it.goForward() }

    fun up() {
        val cur = vm.tab.path
        val outerRoot = FsPath.zipSplit(cur)?.takeIf { it.second.isEmpty() }?.first ?: cur
        if (cur != FsPath.TRASH_ROOT && vm.trash.isInTrash(cur)) {
            if (vm.trash.isTopLevelItem(outerRoot) || !vm.trash.isNestedItem(outerRoot)) {
                navigate(FsPath.TRASH_ROOT, select = outerRoot.takeIf { vm.trash.isTopLevelItem(it) })
                return
            }
        }
        FsPath.parent(cur)?.let { parent ->
            val selectTarget = if (outerRoot != cur && FsPath.parent(outerRoot) == parent) outerRoot else cur
            navigate(parent, select = selectTarget)
        }
    }

    private fun step(f: (TabState) -> TabState) {
        val id = vm.tab.id
        val from = vm.tab.path
        vm.updateTab(id, f)
        // Going back to an ancestor re-selects the folder we came from.
        vm.load(id, select = from.takeIf { FsPath.parent(it) == vm.tab.path }); vm.persist(); vm.revealInTree(vm.tab.path)
    }

    fun open(entry: FileEntry, newTab: Boolean = false) {
        // Picker mode: double-clicking a file selects it and returns it to the calling app.
        if (vm.picker != null && vm.picker.mode == PickerMode.OpenFile && !entry.isDir) { vm.pick(listOf(entry)); return }
        if (!entry.isDir && !newTab && vm._state.value.photoViewerPluginEnabled &&
            FsPath.isLocalFile(entry.path) &&
            com.droid.wayfinder.data.PhotoFormatEngine.isSupportedPhoto(entry.name)
        ) {
            vm.openPhotoViewer(entry.path)
            return
        }
        if (!entry.isDir && !newTab && vm._state.value.videoPlayerPluginEnabled &&
            FsPath.isLocalFile(entry.path) &&
            com.droid.wayfinder.data.VideoPlayerEngine.isSupportedVideo(entry.name)
        ) {
            vm.openVideoPlayer(entry.path)
            return
        }
        if (!entry.isDir && entry.kind == FileKind.Image && !newTab && vm._state.value.imageTapOpensQuickLook) {
            vm.setSelection(setOf(entry.path), vm.tab.id)
            vm._state.update { it.copy(quickLook = entry.path) }
            return
        }
        if (!entry.isDir && !newTab && vm._state.value.notepadPluginEnabled &&
            com.droid.wayfinder.data.NotepadEngine.isNotepadFile(entry.name)
        ) {
            vm.launchNotepad(entry.path)
            return
        }
        when {
            entry.isDir && newTab -> vm.newTab(entry.path, activate = false)
            entry.isDir -> navigate(entry.path)
            isBrowsableArchive(entry) && newTab -> vm.newTab(FsPath.zipRoot(entry.path), activate = false)
            isBrowsableArchive(entry) -> navigate(FsPath.zipRoot(entry.path))
            // APKs found via Recents / Starred / tags / search open their containing folder, with the APK selected.
            MainActivity.isApkName(entry.name) &&
                (FsPath.isVirtual(vm.tab.path) || vm.tab.searchResults != null || FsPath.parent(entry.path) != vm.tab.path) ->
                showInEnclosingFolder(entry.path)
            else -> openFile(entry.path, displayName = entry.name)
        }
    }

    /** Local archives (.zip, .tar.gz, .tgz, .tar, .7z, .rar) open as read-only folders. */
    fun isBrowsableArchive(e: FileEntry): Boolean {
        if (e.isDir || !FsPath.isLocalFile(e.path)) return false
        val n = e.name.lowercase()
        return n.endsWith(".zip") || n.endsWith(".tar.gz") || n.endsWith(".tgz") || n.endsWith(".tar") ||
            n.endsWith(".7z") || n.endsWith(".rar")
    }

    fun isBrowsableZip(e: FileEntry) = isBrowsableArchive(e)

    /** "Browse archive": open the selected archive as a folder. */
    fun browseArchive(path: String) = navigate(FsPath.zipRoot(path))

    /** "Show in enclosing folder" for search results and collection items. */
    fun showInEnclosingFolder(path: String) {
        val outer = FsPath.zipSplit(path)?.takeIf { it.second.isEmpty() }?.first ?: path
        if (outer != FsPath.TRASH_ROOT && vm.trash.isInTrash(outer)) {
            if (vm.trash.isTopLevelItem(outer) || !vm.trash.isNestedItem(outer)) {
                navigate(FsPath.TRASH_ROOT, select = outer.takeIf { vm.trash.isTopLevelItem(it) })
                return
            }
        }
        val parent = FsPath.parent(path) ?: return
        revealHiddenFor(parent, path)
        navigate(parent, select = path)
    }

    /** "Open with…": always offers the app chooser. */
    fun openWith() {
        val e = vm.tab.selectedEntries(vm.hidden).singleOrNull()?.takeIf { !it.isDir && !it.isServer && !it.isShare } ?: return
        openFile(e.path, chooser = true, displayName = e.name)
    }

    fun openSelection(newTab: Boolean = false) {
        val sel = vm.tab.selectedEntries(vm.hidden)
        if (sel.size == 1) open(sel.first(), newTab)
        else if (sel.isNotEmpty()) sel.filter { it.isDir }.forEach { open(it, newTab = true) }
        else {
            val fallback = vm.tab.focused?.let { f -> vm.tab.visible(vm.hidden).firstOrNull { it.path == f } }
                ?: vm.tab.visible(vm.hidden).firstOrNull()
            if (fallback != null) open(fallback, newTab)
        }
    }

    fun openFile(path: String, chooser: Boolean = false, displayName: String = FsPath.name(path)) {
        vm.setCompactSidebarOpen(false)
        val isApk = MainActivity.isApkName(displayName) || MainActivity.isApkName(FsPath.name(path))
        val isSingleApk = MainActivity.isSingleApkName(displayName) || MainActivity.isSingleApkName(FsPath.name(path))
        if (isSingleApk && !chooser && vm.trash.isInTrash(path)) {
            vm.toast(vm.app.getString(R.string.apk_install_restore_from_trash))
            return
        }
        if (FsPath.isLocalFile(path)) {
            if (vm.isUnsafeToExpose(path)) { vm.toast("This file can't be opened"); return }
            // APKs always use a read-only WayfinderFileProvider URI rather than MediaStore or
            // persisted ExternalStorageProvider SAF trees so Android's PackageInstaller receives
            // an owned content:// grant with application/vnd.android.package-archive.
            if (isApk || !LocalUriResolver.anyMayResolveExternalLocalUri(vm.app, listOf(path))) {
                if (vm.isDirectlyServableByFileProvider(path)) {
                    vm.emit(UiEvent.OpenFile(path, chooser))
                } else {
                    stageAndOpenFile(path, chooser, displayName)
                }
                return
            }
            vm.viewModelScope.launch {
                val directUri = withContext(Dispatchers.IO) {
                    LocalUriResolver.resolvePreferredLocalUri(
                        ctx = vm.app,
                        path = path,
                        primaryStorageRoot = vm.primary,
                        allowScan = true,
                    )
                }
                when {
                    directUri != null -> vm.emit(UiEvent.OpenFile(path, chooser, uri = directUri))
                    vm.isDirectlyServableByFileProvider(path) -> vm.emit(UiEvent.OpenFile(path, chooser))
                    else -> stageAndOpenFile(path, chooser, displayName)
                }
            }
            return
        }
        if (FsPath.isSaf(path) || FsPath.isDoc(path)) {
            // Stage remote/cloud SAF & DocumentsProvider APKs to local read-only cache so
            // PackageInstaller does not rely on cross-app forwarding of external provider URIs.
            if (isApk) {
                stageAndOpenFile(path, chooser, displayName)
                return
            }
            vm.viewModelScope.launch {
                val directUri = withContext(Dispatchers.IO) { resolveDirectOpenDocumentUri(path) }
                if (directUri != null) {
                    vm.emit(UiEvent.OpenFile(path, chooser, uri = directUri))
                } else {
                    stageAndOpenFile(path, chooser, displayName)
                }
            }
            return
        }
        stageAndOpenFile(path, chooser, displayName)
    }

    private fun resolveDirectOpenDocumentUri(path: String): Uri? {
        val docUri = when {
            FsPath.isSaf(path) -> vm.saf.documentUriOf(path)
            FsPath.isDoc(path) -> SystemDocumentsBridge.toDocumentsContractUri(path, tree = false)
            else -> null
        } ?: return null
        return docUri.takeIf { hasSelfReadUriGrant(vm.app, it) }
    }

    private fun stageAndOpenFile(path: String, chooser: Boolean, displayName: String = FsPath.name(path)) {
        // Network files, archive entries, and removable/Linux local volumes outside FileProvider roots
        // are staged into cacheDir first so external apps receive a valid FileProvider URI.
        val zip = FsPath.isZip(path)
        var stagedDir: File? = null
        var isEncryptedZipEntry = false
        vm.launchOp(
            title = if (zip) "Extracting" else if (FsPath.isLocalFile(path)) "Preparing" else "Downloading",
            work = { report ->
                if (zip) {
                    isEncryptedZipEntry = vm.repo.zip.hasEncryptedEntry(path)
                    if (vm.repo.zip.needsPassword(path)) {
                        val split = FsPath.zipSplit(path)
                        throw ZipPasswordRequiredException(
                            archivePath = split?.first ?: path,
                            wrongPassword = false,
                            targetInnerPath = vm.repo.zip.firstLockedInnerPath(path) ?: split?.second?.ifEmpty { null },
                        )
                    }
                }
                val subdir = when {
                    zip && isEncryptedZipEntry -> "zip-open/enc/${vm.vmSessionId}"
                    zip -> "zip-open"
                    else -> "remote-open"
                }
                val dir = File(vm.app.cacheDir, "$subdir/${vm.thumbsCtl.cacheKeyFor(path)}").apply { mkdirs() }
                stagedDir = dir
                vm.ops.transfer(listOf(path), dir.path, move = false, conflict = Conflict.Replace, onProgress = report)
            },
            onPasswordRequired = { e ->
                vm.promptZipPassword(
                    archivePath = e.archivePath,
                    targetInnerPath = e.targetInnerPath,
                    error = vm.zipPasswordErrorMessage(e),
                ) { stageAndOpenFile(path, chooser, displayName) }
            },
        ) { res ->
            val dir = stagedDir
            val fallbackName = FileInfo.sanitizeFileName(displayName.ifBlank { FsPath.name(path) }, "file")
            val staged = res.firstOrNull()?.target
                ?: dir?.let { File(it, fallbackName).path }
                ?: return@launchOp
            // Opaque provider IDs (e.g. doc://…/msf:1234) stage without the real extension; restore it so
            // MIME inference (e.g. application/vnd.android.package-archive for .apk) works downstream.
            val wantedExt = fallbackName.substringAfterLast('.', "").lowercase()
            val target = if (wantedExt.isNotEmpty() && !staged.lowercase().endsWith(".$wantedExt")) {
                val renamed = File(File(staged).parentFile, fallbackName)
                if (File(staged).renameTo(renamed)) renamed.path else staged
            } else staged
            if (isEncryptedZipEntry && dir != null) {
                vm.startupCtl.trackEncryptedStagedFile(dir, target)
            }
            vm.emit(UiEvent.OpenFile(target, chooser))
        }
    }
}
