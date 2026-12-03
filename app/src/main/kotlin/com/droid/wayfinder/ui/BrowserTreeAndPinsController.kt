// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.AppShortcutSync
import com.droid.wayfinder.IntentGuard
import com.droid.wayfinder.R
import com.droid.wayfinder.data.AppShortcutSpec
import com.droid.wayfinder.data.AppShortcuts
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.RemoteAuthException
import com.droid.wayfinder.data.naturalCompare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Manages the sidebar directory tree, pinned locations, and Android dynamic app shortcut syncing. */
internal class BrowserTreeAndPinsController(private val vm: BrowserViewModel) {

    private val pendingPinOpens = AtomicInteger(0)
    val isOpeningPin: Boolean get() = pendingPinOpens.get() > 0
    private var shortcutSyncJob: Job? = null
    @Volatile private var lastPublishedShortcuts: Pair<Locale, List<AppShortcutSpec>>? = null

    fun cancelJobs() {
        shortcutSyncJob?.cancel()
        shortcutSyncJob = null
    }

    fun toggleTree(path: String) {
        if (path in vm._state.value.tree.expanded) {
            vm._state.update { it.copy(tree = it.tree.copy(expanded = it.tree.expanded - path)) }
        } else {
            vm._state.update { it.copy(tree = it.tree.copy(expanded = it.tree.expanded + path)) }
            ensureChildren(path)
        }
    }

    private fun expandTree(path: String) {
        vm._state.update { it.copy(tree = it.tree.copy(expanded = it.tree.expanded + path)) }
        ensureChildren(path)
    }

    fun ensureChildren(path: String, force: Boolean = false) {
        val t = vm._state.value.tree
        if ((!force && path in t.children) || path in t.loading) return
        if (FsPath.isLocal(path) && vm.isLexicalPrivateLocalPath(path)) return
        vm._state.update { it.copy(tree = it.tree.copy(loading = it.tree.loading + path)) }
        vm.viewModelScope.launch {
            var accessDenied = false
            try {
                val dirs = withContext(Dispatchers.IO) {
                    if (FsPath.isLocal(path) && vm.isUnsafeLocalLoadTarget(path, vm.allKnownRootPaths())) {
                        accessDenied = true
                        throw IOException("Access denied")
                    }
                    vm.repo.list(path).filter { it.isDir && !it.isLink }.sortedWith { a, b -> naturalCompare(a.name, b.name) }
                }
                vm._state.update {
                    val knownRoots = vm.allKnownRootPaths(it)
                    if (!vm.isWithinKnownRoots(path, knownRoots)) {
                        it.copy(tree = it.tree.copy(expanded = it.tree.expanded - path, loading = it.tree.loading - path))
                    } else {
                        it.copy(
                            tree = it.tree.copy(children = it.tree.children + (path to dirs), loading = it.tree.loading - path),
                            directoryIndex = it.directoryIndex.withChildDirectories(path, dirs, knownRoots),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteAuthException) {
                vm._state.update { it.copy(tree = it.tree.copy(expanded = it.tree.expanded - path, loading = it.tree.loading - path)) }
                vm.loaderCtl.promptAuth(e.host)
            } catch (_: Exception) {
                vm._state.update {
                    if (accessDenied || !vm.isWithinKnownRoots(path, vm.allKnownRootPaths(it))) {
                        it.copy(tree = it.tree.copy(expanded = it.tree.expanded - path, loading = it.tree.loading - path))
                    } else {
                        it.copy(tree = it.tree.copy(children = it.tree.children + (path to emptyList()), loading = it.tree.loading - path))
                    }
                }
            }
        }
    }

    /** Alt+Shift+L: expand the tree down to the current folder and scroll the sidebar to it. */
    fun locateInTree() {
        if (!vm._state.value.sidebarVisible) vm.toggleSidebar()
        revealInTree(vm.tab.path)
        vm._state.update { it.copy(treeLocate = it.treeLocate + 1) }
    }

    fun collapseTree() = vm._state.update { it.copy(tree = it.tree.copy(expanded = emptySet())) }

    fun revealInTree(p: String) {
        // Inside an archive, reveal the folder that contains the .zip.
        val path = FsPath.zipSplit(p)?.first ?: p
        if (FsPath.isVirtual(path) || vm.trash.isInTrash(path)) return
        // Stop at the sidebar roots so we never list (and maybe prompt for) folders above a mount's base path.
        val rootPaths = vm._state.value.roots.map { it.path } +
            vm._state.value.network.map { it.path } +
            vm._state.value.mounts.map { it.path } +
            vm._state.value.driveAccounts.mapNotNull { it.mountPath } +
            vm._state.value.oneDriveAccounts.map { it.rootPath } +
            vm._state.value.dropboxAccounts.map { it.rootPath } +
            listOfNotNull(vm._state.value.pairedPhone?.path).filter { it != FsPath.PHONE_ROOT }
        if (rootPaths.none { FsPath.isWithin(it, path) }) return
        var cur = FsPath.parent(path)
        while (cur != null && cur != FsPath.SMB_ROOT) {
            if (cur !in vm._state.value.tree.expanded) expandTree(cur) else ensureChildren(cur)
            if (cur in rootPaths) break
            cur = FsPath.parent(cur)
        }
    }

    fun currentPins(): List<String> = vm.settings.pins ?: vm._state.value.pins

    fun togglePin(path: String) {
        if (path in currentPins()) unpin(path) else pin(path)
    }

    /** Pins all [paths] unless every one is already pinned, in which case they are all unpinned. */
    fun togglePins(paths: List<String> = vm.selectionSearchCtl.markTargets()) {
        val valid = paths.filter { !FsPath.isVirtual(it) && !vm.trash.isInTrash(it) }
        if (valid.isEmpty()) return
        if (valid.any { FsPath.isZip(it) }) { vm.toast(vm.str(R.string.toast_archive_pin_unsupported)); return }
        val cur = currentPins()
        if (valid.all { it in cur }) {
            val next = cur.filter { it !in valid.toSet() }
            setPins(next)
            vm.toast(if (valid.size == 1) vm.str(R.string.toast_unpinned_single, FsPath.name(valid[0])) else vm.icuStr(R.string.toast_unpinned_many_plural, valid.size))
        } else {
            val added = valid.filter { it !in cur }
            setPins(cur + added)
            vm.toast(if (added.size == 1) vm.str(R.string.toast_pinned_single, FsPath.name(added[0])) else vm.icuStr(R.string.toast_pinned_many_plural, added.size))
        }
    }

    fun pin(path: String) {
        val cur = currentPins()
        if (path in cur || FsPath.isVirtual(path) || vm.trash.isInTrash(path)) return
        if (FsPath.isZip(path)) { vm.toast("Folders inside archives can't be pinned"); return }
        setPins(cur + path)
        vm.toast(vm.str(R.string.toast_pinned_single, FsPath.name(path)))
    }

    fun unpin(path: String) {
        val cur = currentPins()
        if (path !in cur) return
        setPins(cur - path)
        vm.toast("Unpinned ${FsPath.name(path)}")
    }

    /** Opens a pinned folder or file from the sidebar (navigates into folders/archives, opens and reveals regular files). */
    fun openPinned(path: String, newTab: Boolean = false) {
        pendingPinOpens.incrementAndGet()
        vm.viewModelScope.launch {
            try {
                if (FsPath.isLocalFile(path)) {
                    val localEntry = withContext(Dispatchers.IO) {
                        val f = File(path)
                        if (f.isFile) FileEntry(path = path, name = f.name, isDir = false, size = f.length(), modified = f.lastModified()) else null
                    }
                    if (localEntry != null) {
                        if (vm.isBrowsableArchive(localEntry)) {
                            if (newTab) vm.newTab(FsPath.zipRoot(path), activate = false) else vm.navigate(FsPath.zipRoot(path))
                        } else {
                            val parent = FsPath.parent(path)
                            if (newTab && parent != null) {
                                vm.newTab(parent, activate = true)
                            } else {
                                if (parent != null && vm.tab.path != parent) vm.navigate(parent, select = path)
                                else if (parent != null) vm.updateTab(vm.tab.id) { it.copy(selection = setOf(path), anchor = path, focused = path) }
                                vm.navCtl.openFile(path, displayName = localEntry.name)
                            }
                        }
                        return@launch
                    }
                    if (newTab) vm.newTab(path, activate = false) else vm.navigate(path)
                    return@launch
                }
                val stat = withContext(Dispatchers.IO) { runCatching { vm.repo.fs(path).stat(path) }.getOrNull() }
                if (stat != null && !stat.isDir) {
                    val parent = FsPath.parent(path)
                    if (newTab && parent != null) {
                        vm.newTab(parent, activate = true)
                    } else {
                        if (parent != null && vm.tab.path != parent) vm.navigate(parent, select = path)
                        else if (parent != null) vm.updateTab(vm.tab.id) { it.copy(selection = setOf(path), anchor = path, focused = path) }
                        vm.navCtl.openFile(path, displayName = stat.name)
                    }
                } else {
                    if (newTab) vm.newTab(path, activate = false) else vm.navigate(path)
                }
            } finally {
                pendingPinOpens.decrementAndGet()
            }
        }
    }

    fun movePin(path: String, delta: Int) {
        val l = currentPins().toMutableList()
        val i = l.indexOf(path)
        val j = i + delta
        if (i < 0 || j !in l.indices) return
        l.add(j, l.removeAt(i))
        setPins(l)
    }

    fun setPins(l: List<String>) {
        val prev = vm._state.value.pins.toSet()
        vm.settings.pins = l
        if (l.any { it !in prev }) vm.directoryIndexCtl.resetScanTimestamp()
        vm._state.update { it.copy(pins = l) }
        syncAppShortcuts()
    }

    fun pruneDeletedPins(deletedPaths: Collection<String>) {
        val normalizedDeleted = deletedPaths.map { FsPath.normalize(it) }
        if (normalizedDeleted.isEmpty()) return
        val cur = currentPins()
        val remaining = cur.filter { pin ->
            val normPin = FsPath.normalize(pin)
            normalizedDeleted.none { del -> FsPath.isWithin(del, normPin) }
        }
        if (remaining != cur) {
            setPins(remaining)
        }
        vm.viewModelScope.launch(Dispatchers.IO) {
            AppShortcutSync.disablePinnedShortcutsForPaths(vm.app, normalizedDeleted)
        }
    }

    /** Mirrors the top sidebar folder pins into Android's dynamic launcher / taskbar app shortcuts. */
    fun syncAppShortcuts() {
        if (vm.picker != null) return
        val snapshot = vm._state.value
        val pins = vm.settings.pins ?: snapshot.pins
        val knownEntries = HashMap<String, FileEntry>()
        (snapshot.tabs + listOfNotNull(snapshot.secondary)).forEach { t ->
            t.entries.forEach { e -> knownEntries[FsPath.normalize(e.path)] = e }
            t.searchResults?.forEach { e -> knownEntries[FsPath.normalize(e.path)] = e }
        }
        snapshot.tree.children.values.flatten().forEach { e -> knownEntries[FsPath.normalize(e.path)] = e }
        val knownDriveTitles = knownEntries.values
            .filter { it.isDir && FsPath.isGdrive(it.path) }
            .associate { FsPath.normalize(it.path) to it.name }
        val rootLabels = knownDriveTitles + snapshot.rootLabels
        val primaryRoot = vm.primary
        val trashRoot = File(primaryRoot, ".Wayfinder-Trash").path
        shortcutSyncJob?.cancel()
        shortcutSyncJob = vm.viewModelScope.launch(Dispatchers.IO) {
            val maxCount = AppShortcutSync.maxShortcutCount(vm.app)
            val labels = AppShortcutSync.standardLabels(vm.app)
            val secretKey = IntentGuard.token(vm.app)
            val allowedRoots = AppShortcutSync.allowedLocalStorageRoots(vm.app, primaryRoot)
            val specs = AppShortcuts.planShortcuts(
                pins = pins,
                maxCount = maxCount,
                primaryStorageRoot = primaryRoot,
                rootLabels = rootLabels,
                standardLabels = labels,
                trashRoot = trashRoot,
                secretKey = secretKey,
                isPinEligible = { path ->
                    when {
                        FsPath.isLocalFile(path) ->
                            AppShortcutSync.isSafeLocalDirectory(vm.app, path, trashRoot, allowedRoots)
                        FsPath.isRemote(path) -> {
                            val known = knownEntries[path]
                            if (known != null && !known.isDir) {
                                false
                            } else if (!AppShortcutSync.isValidRemotePin(vm.app, path)) {
                                false
                            } else if (known == null && (FsPath.isSaf(path) || FsPath.isDoc(path))) {
                                runCatching { vm.repo.fs(path).stat(path)?.isDir == true }.getOrDefault(false)
                            } else {
                                true
                            }
                        }
                        else -> false
                    }
                },
            )
            currentCoroutineContext().ensureActive()
            val key = Locale.getDefault() to specs
            val changed = lastPublishedShortcuts != key
            if (AppShortcutSync.publish(vm.app, specs, updateDynamic = changed)) {
                lastPublishedShortcuts = key
            }
        }
    }
}
