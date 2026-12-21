// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.content.Intent
import android.os.CancellationSignal
import android.os.Environment
import android.provider.Settings as AndroidSettings
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.PhoneDetector
import com.droid.wayfinder.data.RecentFiles
import com.droid.wayfinder.data.RemoteAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** Manages tab content loading, 3-tier Recents cache/MediaStore/NIO scanning, Phone files listing, and refreshes. */
internal class BrowserLoaderController(private val vm: BrowserViewModel) {

    internal val loadJobs = HashMap<Long, Job>()
    internal val stale = HashSet<Long>()
    private var recentsCache: Pair<Long, List<FileEntry>>? = null
    private val recentsGeneration = AtomicLong(0L)

    /** Loads the listing of tab [id]; [select] (a child path) is selected and focused once loaded. */
    fun load(
        id: Long,
        keepSelection: Boolean = false,
        select: String? = null,
        recordRecent: Boolean = false,
    ) {
        val path = vm._state.value.tabById(id)?.path ?: return
        loadJobs[id]?.cancel()
        stale.remove(id)
        if (path == FsPath.RECENTS_ROOT || path == FsPath.HOME_ROOT) {
            if (path == FsPath.HOME_ROOT) loadHomeFavourites()
            loadRecents(id, expectedPath = path, keepSelection = keepSelection, select = select)
            return
        }
        vm.updateTab(id) { it.copy(loading = true, error = null) }
        loadJobs[id] = vm.viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    if (FsPath.isLocal(path) && vm.isUnsafeLocalLoadTarget(path, vm.allKnownRootPaths())) {
                        throw IOException("Access denied")
                    }
                    listAny(path)
                }
                if (recordRecent && vm._state.value.tabById(id)?.path == path) {
                    vm.navCtl.noteRecent(path)
                }
                if (!FsPath.isVirtual(path) && !FsPath.isZip(path) && !vm.trash.isInTrash(path) &&
                    (!FsPath.isLocal(path) || !vm.isLexicalPrivateLocalPath(path))
                ) {
                    vm._state.update { s ->
                        val knownRoots = vm.allKnownRootPaths(s)
                        if (s.tabById(id)?.path != path || !vm.isWithinKnownRoots(path, knownRoots)) {
                            s
                        } else {
                            s.copy(directoryIndex = s.directoryIndex.withChildDirectories(path, list, knownRoots))
                        }
                    }
                }
                vm.updateTab(id) { t -> applyLoadedEntries(t, path, list, stillLoading = false, keepSelection = keepSelection, select = select) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteAuthException) {
                vm.updateTab(id) { if (it.path == path) it.copy(loading = false, entries = emptyList(), error = TabError(e.message ?: "Sign in required", e.host)) else it }
                if (vm.tab.id == id) promptAuth(e.host)
            } catch (e: Exception) {
                vm.updateTab(id) { if (it.path == path) it.copy(loading = false, entries = emptyList(), error = TabError(e.message ?: "Couldn't open this folder")) else it }
            }
        }
    }

    fun hasCachedRecents(now: Long = System.currentTimeMillis()): Boolean =
        freshCachedRecents(now) != null

    private fun freshCachedRecents(now: Long = System.currentTimeMillis()): List<FileEntry>? =
        recentsCache?.takeIf { now - it.first < BrowserViewModel.RECENTS_CACHE_TTL_MS }?.second

    fun invalidateRecentsCache() {
        recentsGeneration.incrementAndGet()
        recentsCache = null
    }

    fun putRecentsCacheForTest(timestampMs: Long, entries: List<FileEntry>) {
        recentsCache = timestampMs to entries
    }

    fun bumpRecentsGenerationForTest(): Long = recentsGeneration.incrementAndGet()

    private fun applyLoadedEntries(
        t: TabState,
        expectedPath: String,
        list: List<FileEntry>,
        stillLoading: Boolean,
        keepSelection: Boolean,
        select: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): TabState {
        if (t.path != expectedPath) return t
        val base = t.copy(
            entries = list,
            loading = stillLoading,
            error = null,
            recentsNowMs = if (expectedPath == FsPath.RECENTS_ROOT || expectedPath == FsPath.HOME_ROOT) nowMs else t.recentsNowMs,
        )
        val validPaths = if (expectedPath == FsPath.RECENTS_ROOT || expectedPath == FsPath.HOME_ROOT) {
            base.visible(vm.hidden, nowMs).mapTo(HashSet()) { it.path }
        } else {
            val paths = list.mapTo(HashSet()) { it.path }
            t.searchResults?.let { sr ->
                HashSet<String>(paths.size + sr.size).apply {
                    addAll(paths)
                    sr.forEach { add(it.path) }
                }
            } ?: paths
        }
        val sel = select?.takeIf { it in validPaths }
        return base.copy(
            selection = if (sel != null) setOf(sel) else if (keepSelection) t.selection.filterTo(HashSet()) { it in validPaths } else emptySet(),
            focused = sel ?: t.focused?.takeIf { keepSelection && it in validPaths },
            anchor = sel ?: t.anchor?.takeIf { keepSelection && it in validPaths },
        )
    }

    private suspend fun queryMediaStoreCancellable(
        roots: List<String>,
        since: Long,
        skip: (File) -> Boolean,
    ): List<FileEntry> {
        val ctx = currentCoroutineContext()
        val signal = CancellationSignal()
        val handle = ctx[Job]?.invokeOnCompletion { err ->
            if (err != null) signal.cancel()
        }
        if (!ctx.isActive) signal.cancel()
        return try {
            RecentFiles.queryMediaStore(
                context = vm.app,
                roots = roots,
                since = since,
                limit = 200,
                skip = skip,
                isActive = { ctx.isActive },
                cancellationSignal = signal,
            )
        } finally {
            handle?.dispose()
        }
    }

    /**
     * Loads `recents://` with a 3-tier fast path:
     *  1. Warm `recentsCache` renders cached entries immediately on the main thread.
     *  2. Cold/expired cache queries MediaStore first and prunes deleted items right away.
     *  3. Runs a pruned single-syscall NIO scan on IO to merge any unindexed POSIX / Linux VM files.
     */
    private fun loadHomeFavourites() {
        vm.viewModelScope.launch {
            val favs = withContext(Dispatchers.IO) {
                statAll(vm._state.value.marks.starred)
            }
            vm._state.update { it.copy(homeFavourites = favs) }
        }
    }

    private fun loadRecents(id: Long, expectedPath: String = FsPath.RECENTS_ROOT, keepSelection: Boolean = false, select: String? = null) {
        val initialNow = System.currentTimeMillis()
        val cached = freshCachedRecents(initialNow)
        val gen = recentsGeneration.get()
        vm.updateTab(id) { cur ->
            if (cached != null && cur.entries.isEmpty()) {
                applyLoadedEntries(cur, expectedPath, cached, stillLoading = true, keepSelection = keepSelection, select = select, nowMs = initialNow)
            } else if (keepSelection) {
                cur.copy(loading = true, error = null, recentsNowMs = initialNow)
            } else {
                cur.copy(loading = true, error = null, selection = emptySet(), focused = null, anchor = null, recentsNowMs = initialNow)
            }
        }
        loadJobs[id] = vm.viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val since = now - RECENT_DAYS * 24L * 3600 * 1000
                val rootPaths = vm.roots().map { it.path }.filter { FsPath.isLocalFile(it) }
                val trashDir = File(vm.primary, ".Wayfinder-Trash").path
                val skipFn: (File) -> Boolean = { FsPath.isWithin(trashDir, it.path) }

                val prevEntries = vm._state.value.tabById(id)?.entries.orEmpty()
                val (mediaEntries, tier2Entries) = if (cached == null) {
                    withContext(Dispatchers.IO) {
                        val media = queryMediaStoreCancellable(rootPaths, since, skipFn)
                        val surviving = if (prevEntries.isEmpty()) {
                            emptyList()
                        } else {
                            prevEntries.filter { RecentFiles.isValidRegularFileNoFollow(it.path) && !skipFn(File(it.path)) }
                        }
                        media to RecentFiles.merge(surviving, media, limitPerCategory = 200)
                    }
                } else {
                    emptyList<FileEntry>() to emptyList()
                }
                if (cached == null && (tier2Entries.isNotEmpty() || prevEntries.isNotEmpty())) {
                    val midNow = System.currentTimeMillis()
                    vm.updateTab(id) { cur ->
                        applyLoadedEntries(cur, expectedPath, tier2Entries, stillLoading = true, keepSelection = true, select = select, nowMs = midNow)
                    }
                }

                val merged = withContext(Dispatchers.IO) {
                    val ctx = coroutineContext
                    val privateDirs = RecentFiles.privateAppDirs(vm.app)
                    val baseMedia = if (cached != null) {
                        queryMediaStoreCancellable(rootPaths, since, skipFn)
                    } else {
                        mediaEntries
                    }
                    val scanned = RecentFiles.scan(
                        roots = rootPaths,
                        since = since,
                        limit = 200,
                        perCategory = true,
                        privateDirs = privateDirs,
                        skip = skipFn,
                        isActive = { ctx.isActive },
                    )
                    RecentFiles.merge(baseMedia, scanned, limitPerCategory = 200)
                }
                val endNow = System.currentTimeMillis()
                if (recentsGeneration.get() == gen) {
                    recentsCache = endNow to merged
                }
                vm.updateTab(id) { cur ->
                    applyLoadedEntries(
                        cur,
                        expectedPath,
                        merged,
                        stillLoading = false,
                        keepSelection = true,
                        select = select,
                        nowMs = endNow,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm.updateTab(id) { if (it.path == expectedPath) it.copy(loading = false, error = TabError(e.message ?: "Couldn't open Recents")) else it }
            }
        }
    }

    /** Lists real folders, archives and the virtual collections (Home, Recents, Starred, Phone, color tags). */
    suspend fun listAny(path: String, fresh: Boolean = false): List<FileEntry> = when {
        path == FsPath.HOME_ROOT || path == FsPath.RECENTS_ROOT -> recents(fresh)
        path == FsPath.STARRED_ROOT -> statAll(vm._state.value.marks.starred)
        FsPath.isPhone(path) -> vm.phoneFs.list(path)
        FsPath.tagOf(path) != null -> statAll(vm._state.value.marks.pathsWith(FsPath.tagOf(path)!!))
        else -> vm.repo.list(path)
    }

    private fun statAll(paths: Collection<String>): List<FileEntry> =
        paths.mapNotNull { p -> try { vm.repo.fs(p).stat(p) } catch (_: Exception) { null } }

    fun quickShareDir(): File =
        (runCatching { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Quick Share") }.getOrNull()
            ?: File(Environment.getExternalStorageDirectory(), "Download/Quick Share")).apply { mkdirs() }

    /** Files from phone integration (Quick Share / Nearby Share transfers, connected phone MTP storage). */
    suspend fun phoneFiles(): List<FileEntry> {
        val results = mutableListOf<FileEntry>()
        val seen = HashSet<String>()
        val downloadsDir = runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }.getOrNull()
        val candidates = listOfNotNull(
            downloadsDir?.let { File(it, "Quick Share") },
            downloadsDir?.let { File(it, "Nearby Share") },
        )
        for (dir in candidates) {
            if (dir.isDirectory) {
                dir.listFiles()?.filter { !it.name.startsWith(".") }?.forEach { f ->
                    if (seen.add(f.absolutePath)) {
                        results += FileEntry(
                            path = f.absolutePath,
                            name = f.name,
                            isDir = f.isDirectory,
                            size = f.length(),
                            modified = f.lastModified(),
                            subtitle = "Quick Share",
                        )
                    }
                }
            }
        }
        for (m in vm._state.value.mounts) {
            val lbl = m.label.lowercase()
            if (lbl.contains("phone") || lbl.contains("mtp") || lbl.contains("pixel") || lbl.contains("galaxy")) {
                try {
                    vm.repo.list(m.path).forEach { e ->
                        if (seen.add(e.path)) results += e.copy(subtitle = m.label)
                    }
                } catch (_: Exception) {}
            }
        }
        // Also check any secondary volume mounted under /storage (e.g. Pixel 9 MTP / external storage)
        runCatching {
            File("/storage").listFiles()?.forEach { sub ->
                if (sub.isDirectory && sub.name != "emulated" && sub.name != "self") {
                    sub.listFiles()?.filter { !it.name.startsWith(".") }?.forEach { f ->
                        if (seen.add(f.absolutePath)) {
                            results += FileEntry(
                                path = f.absolutePath,
                                name = f.name,
                                isDir = f.isDirectory,
                                size = if (f.isDirectory) 0L else f.length(),
                                modified = f.lastModified(),
                                subtitle = "Pixel 9",
                            )
                        }
                    }
                }
            }
        }
        return results.sortedByDescending { it.modified }
    }

    fun openQuickShareFolder() {
        vm.navigate(quickShareDir().absolutePath)
    }

    fun openPhoneHubSettings() {
        val context = vm.app
        val intents = listOf(
            Intent("android.settings.CROSS_DEVICE_SETTINGS"),
            Intent("com.google.android.gms.nearby.sharing.ACTION_NEARBY_SHARING_SETTINGS"),
            Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS),
            Intent(AndroidSettings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return
            } catch (_: Exception) {}
        }
        vm.toast("Unable to open settings")
    }

    /** Recently modified files across all storage roots (hybrid MediaStore + pruned scan, cached for a short while). */
    private suspend fun recents(fresh: Boolean): List<FileEntry> {
        val now = System.currentTimeMillis()
        if (!fresh) {
            freshCachedRecents(now)?.let { list ->
                return list.filter { RecentFiles.isValidRegularFileNoFollow(it.path) }
            }
        }
        val gen = recentsGeneration.get()
        val ctx = coroutineContext
        val trashDir = File(vm.primary, ".Wayfinder-Trash").path
        val since = now - RECENT_DAYS * 24L * 3600 * 1000
        val rootPaths = vm.roots().map { it.path }.filter { FsPath.isLocalFile(it) }
        val privateDirs = RecentFiles.privateAppDirs(vm.app)
        val skipFn: (File) -> Boolean = { FsPath.isWithin(trashDir, it.path) }
        val media = queryMediaStoreCancellable(rootPaths, since, skipFn)
        val scanned = RecentFiles.scan(
            roots = rootPaths,
            since = since,
            limit = 200,
            perCategory = true,
            privateDirs = privateDirs,
            skip = skipFn,
            isActive = { ctx.isActive },
        )
        val list = RecentFiles.merge(media, scanned, limitPerCategory = 200)
        if (recentsGeneration.get() == gen) {
            recentsCache = System.currentTimeMillis() to list
        }
        return list
    }

    fun promptAuth(host: String) {
        if (FsPath.isOneDrive(host)) {
            if (vm._state.value.dialog is Dialog.ConnectOneDrive) return
            val accId = host.removePrefix("onedrive://").substringBefore('/').takeIf { it.isNotBlank() }
            vm.showConnectOneDriveDialog(accId)
            return
        }
        if (FsPath.isDropbox(host)) {
            if (vm._state.value.dialog is Dialog.ConnectDropbox) return
            val accId = host.removePrefix("dropbox://").substringBefore('/').takeIf { it.isNotBlank() }
            vm.showConnectDropboxDialog(accId)
            return
        }
        if (vm._state.value.dialog is Dialog.SmbAuth) return
        val saved = vm.servers.get(host)
        vm._state.update { it.copy(dialog = Dialog.SmbAuth(host, saved?.user.orEmpty(), saved?.domain.orEmpty())) }
    }

    fun refresh() {
        val t = vm.tab
        if (t.path == FsPath.SMB_ROOT) {
            if (!vm.discovery.isStarted) vm.discovery.start()
            vm.discovery.scan(force = true)
        }
        if (t.path == FsPath.RECENTS_ROOT || t.path == FsPath.HOME_ROOT) invalidateRecentsCache()
        if (vm._state.value.sidebarVisibility.phone) vm.refreshPhoneStatus()
        vm.seedDirectoryIndex()
        vm.refreshSystemIntelligenceDescriptions()
        load(t.id, keepSelection = true)
        vm._state.update { s -> s.copy(tree = s.tree.copy(children = s.tree.children.filterKeys { k -> k in s.tree.expanded })) }
        vm._state.value.tree.expanded.forEach { vm.ensureChildren(it, force = true) }
    }

    fun refreshAll() {
        invalidateRecentsCache()
        vm.refreshMounts()
        if (vm._state.value.sidebarVisibility.phone) {
            PhoneDetector.warmConnectedClassicProfiles(vm.app) {
                if (vm._state.value.sidebarVisibility.phone) vm.refreshPhoneStatus()
            }
            vm.refreshPhoneStatus()
        }
        vm.seedDirectoryIndex()
        vm.refreshSystemIntelligenceDescriptions()
        val s = vm._state.value
        s.tabs.filter { it.id != s.activeId && (!s.dualPane || it.id != s.secondary?.id) }.forEach {
            loadJobs.remove(it.id)?.cancel()
            stale += it.id
        }
        load(s.activeId, keepSelection = true)
        if (s.dualPane) s.secondary?.let { load(it.id, keepSelection = true) }
        s.tree.expanded.forEach { vm.ensureChildren(it, force = true) }
    }

    companion object {
        private const val RECENT_DAYS = 30
    }
}
