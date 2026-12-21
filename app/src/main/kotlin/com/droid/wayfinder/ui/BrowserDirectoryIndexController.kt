// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.ColorTag
import com.droid.wayfinder.data.DirectoryIndex
import com.droid.wayfinder.data.DirectorySource
import com.droid.wayfinder.data.FileRepository
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.IndexedDirectory
import com.droid.wayfinder.data.SystemDocumentsBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** Manages background directory indexing and live address bar segment autocomplete. */
internal class BrowserDirectoryIndexController(private val vm: BrowserViewModel) {

    private var directoryIndexJob: Job? = null
    private val directoryIndexGen = AtomicLong(0L)
    private val lastDirectoryScanCompletedMs = AtomicLong(-1L)
    private var addressSegmentJob: Job? = null
    private val addressSegmentGen = AtomicLong(0L)
    private var activeAddressSegmentParent: String? = null
    private val liveListedParents = LinkedHashSet<String>()

    fun resetScanTimestamp() {
        lastDirectoryScanCompletedMs.set(-1L)
    }

    fun cancelAddressAutocomplete() {
        addressSegmentGen.incrementAndGet()
        addressSegmentJob?.cancel()
        addressSegmentJob = null
        activeAddressSegmentParent = null
        liveListedParents.clear()
    }

    fun cancelJobs() {
        directoryIndexGen.incrementAndGet()
        directoryIndexJob?.cancel()
        directoryIndexJob = null
        addressSegmentGen.incrementAndGet()
        addressSegmentJob?.cancel()
        addressSegmentJob = null
    }

    fun allKnownRootPaths(s: AppState = vm._state.value): List<String> = buildList {
        s.roots.forEach { add(FsPath.normalize(it.path)) }
        s.mounts.forEach { add(FsPath.normalize(it.path)) }
        s.driveAccounts.filter { it.isMounted }.mapNotNull { it.mountPath }.forEach { add(FsPath.normalize(it)) }
        s.oneDriveAccounts.forEach { add(FsPath.normalize(it.rootPath)) }
        s.pairedPhone?.takeIf { it.isMounted && it.path != FsPath.PHONE_ROOT }?.let { add(FsPath.normalize(it.path)) }
        if (s.phoneConnected) add(FsPath.PHONE_ROOT)
        s.linuxRootPath?.let { add(FsPath.normalize(it)) }
    }

    fun isWithinKnownRoots(path: String, knownRoots: Collection<String>): Boolean {
        val norm = FsPath.normalize(path)
        val checkPath = if (FsPath.isLocal(norm)) FsPath.normalize(FsPath.zipSplit(norm)?.first ?: norm) else norm
        if (knownRoots.any { FsPath.isWithin(it, checkPath) }) return true
        if (FsPath.isDoc(checkPath)) {
            var cur = SystemDocumentsBridge.parentOf(checkPath)
            var steps = 0
            while (cur != null && steps++ < FsPath.MAX_DEPTH) {
                val c = cur
                if (knownRoots.any { FsPath.isWithin(it, c) }) return true
                cur = SystemDocumentsBridge.parentOf(c)
            }
        }
        return false
    }

    private fun seedKnownDirectories(s: AppState): List<IndexedDirectory> {
        val knownRoots = allKnownRootPaths(s)
        val pickerMode = s.picker?.mode
        return buildList {
            add(IndexedDirectory(FsPath.HOME_ROOT, "Home", depth = 0, source = DirectorySource.VIRTUAL))
            add(IndexedDirectory(FsPath.RECENTS_ROOT, "Recents", depth = 0, source = DirectorySource.VIRTUAL))
            add(IndexedDirectory(FsPath.STARRED_ROOT, "Starred", depth = 0, source = DirectorySource.VIRTUAL))
            add(IndexedDirectory(FsPath.TRASH_ROOT, "Trash", depth = 0, source = DirectorySource.VIRTUAL))
            add(IndexedDirectory(FsPath.SMB_ROOT, "Network", depth = 0, source = DirectorySource.VIRTUAL))
            if (s.phoneConnected || s.pairedPhone != null) {
                val phonePath = s.pairedPhone?.takeIf { it.isMounted && it.path != FsPath.PHONE_ROOT }?.path ?: FsPath.PHONE_ROOT
                add(IndexedDirectory(FsPath.normalize(phonePath), s.pairedPhone?.name ?: "Phone", depth = 0, source = DirectorySource.ROOT))
            }
            ColorTag.entries.forEach { tag ->
                add(IndexedDirectory(FsPath.tagPath(tag), tag.label, depth = 0, source = DirectorySource.VIRTUAL))
            }
            s.roots.forEach { r ->
                add(IndexedDirectory(FsPath.normalize(r.path), r.label, depth = 0, source = DirectorySource.ROOT))
            }
            s.mounts.forEach { m ->
                add(IndexedDirectory(FsPath.normalize(m.path), m.label, depth = 0, source = DirectorySource.ROOT))
            }
            s.driveAccounts.filter { it.isMounted }.forEach { acc ->
                acc.mountPath?.let { mp ->
                    add(IndexedDirectory(FsPath.normalize(mp), "Drive (${acc.email})", depth = 0, source = DirectorySource.ROOT))
                }
            }
            s.oneDriveAccounts.forEach { acc ->
                add(IndexedDirectory(FsPath.normalize(acc.rootPath), acc.sidebarTitle, depth = 0, source = DirectorySource.ROOT))
            }
            s.linuxRootPath?.let { lp ->
                add(IndexedDirectory(FsPath.normalize(lp), "Linux files", depth = 0, source = DirectorySource.ROOT))
            }
            s.recentFolders.forEach { rf ->
                val norm = FsPath.normalize(rf)
                val localCheck = FsPath.zipSplit(norm)?.first ?: norm
                if (!FsPath.isVirtual(norm) && !vm.trash.isInTrash(norm) &&
                    DirectoryIndex.isIndexablePath(norm) &&
                    isWithinKnownRoots(norm, knownRoots) &&
                    (!FsPath.isLocal(localCheck) || !vm.isLexicalPrivateLocalPath(localCheck))
                ) {
                    add(
                        IndexedDirectory(
                            path = norm,
                            name = FsPath.name(norm),
                            isHidden = vm.hasHiddenSegment(norm),
                            depth = DirectoryIndex.depthRelativeToRoots(norm, knownRoots),
                            source = DirectorySource.RECENT,
                        ),
                    )
                }
            }
        }.filter { DirectoryIndex.isAllowedForPicker(it.path, pickerMode) }
    }

    /**
     * Seeds only instant known roots, mounts, virtual folders, and recent locations without running
     * any background filesystem indexing crawl (indexing is delegated to System Intelligence).
     */
    fun seedDirectoryIndex() {
        val snapshotState = vm._state.value
        val seeds = seedKnownDirectories(snapshotState)
        vm._state.update { s -> s.copy(directoryIndex = s.directoryIndex.withEntries(seeds), directoryIndexing = false) }
    }

    /** Seeds known roots/recents immediately and launches a bounded background BFS across local storage roots. */
    fun refreshDirectoryIndex(force: Boolean = true) {
        val snapshotState = vm._state.value
        val seeds = seedKnownDirectories(snapshotState)
        if (!force) {
            val lastMs = lastDirectoryScanCompletedMs.get()
            val recentlyScanned = lastMs >= 0L && vm.directoryScanClockMs() - lastMs < vm.directoryScanMinIntervalMs
            if (snapshotState.directoryIndexing || recentlyScanned) {
                vm._state.update { s -> s.copy(directoryIndex = s.directoryIndex.withEntries(seeds)) }
                return
            }
        }
        val gen = directoryIndexGen.incrementAndGet()
        directoryIndexJob?.cancel()
        vm._state.update { s ->
            s.copy(
                directoryIndex = s.directoryIndex.withEntries(seeds),
                directoryIndexing = true,
            )
        }
        val localRoots = snapshotState.roots
            .map { it.path }
            .filter { FsPath.isLocalFile(it) && !vm.isLexicalPrivateLocalPath(it) }
        val pinCandidates = snapshotState.pins
        val pickerMode = snapshotState.picker?.mode
        directoryIndexJob = vm.viewModelScope.launch {
            try {
                val (pinnedDirs, scanned) = withContext(Dispatchers.IO) {
                    val ioCtx = coroutineContext
                    val overrideFs = FileRepository.localTestOverride
                    val rootPathsNow = allKnownRootPaths()
                    val pinsResolved = pinCandidates.mapNotNull { rawPin ->
                        val normPin = FsPath.normalize(rawPin)
                        if (!DirectoryIndex.isIndexablePath(normPin) ||
                            !DirectoryIndex.isAllowedForPicker(normPin, pickerMode) ||
                            FsPath.isVirtual(normPin) ||
                            FsPath.isZip(normPin) ||
                            vm.trash.isInTrash(normPin) ||
                            !isWithinKnownRoots(normPin, rootPathsNow)
                        ) {
                            return@mapNotNull null
                        }
                        if (FsPath.isLocalFile(normPin) && vm.isUnsafeLocalAddressTarget(normPin, rootPathsNow)) {
                            return@mapNotNull null
                        }
                        val isDir = when {
                            FsPath.isLocalFile(normPin) && overrideFs == null ->
                                runCatching {
                                    Files.isDirectory(Paths.get(normPin), LinkOption.NOFOLLOW_LINKS)
                                }.getOrDefault(false)
                            FsPath.isLocalFile(normPin) -> runCatching {
                                val st = overrideFs?.stat(normPin)
                                st?.isDir == true && !st.isLink
                            }.getOrDefault(false)
                            else -> true
                        }
                        if (!isDir) null
                        else IndexedDirectory(
                            path = normPin,
                            name = FsPath.name(normPin),
                            isHidden = vm.hasHiddenSegment(normPin),
                            depth = DirectoryIndex.depthRelativeToRoots(normPin, rootPathsNow),
                            source = DirectorySource.PINNED,
                        )
                    }
                    val allowedWalkRoots = localRoots.filter { !vm.isUnsafeLocalAddressTarget(it, rootPathsNow) }
                    val walked = DirectoryIndex.scanLocalRoots(
                        roots = allowedWalkRoots,
                        includeHidden = true,
                        listSubdirectories = overrideFs?.let { fs -> { dirPath -> fs.list(dirPath) } },
                        onShallowPass = { shallow ->
                            if (directoryIndexGen.get() == gen) {
                                val allowedShallow = shallow.filter { DirectoryIndex.isAllowedForPicker(it.path, pickerMode) }
                                vm._state.update { s -> s.copy(directoryIndex = s.directoryIndex.withEntries(pinsResolved + allowedShallow)) }
                            }
                        },
                        isActive = { ioCtx.isActive && directoryIndexGen.get() == gen },
                    )
                    pinsResolved to walked.filter { DirectoryIndex.isAllowedForPicker(it.path, pickerMode) }
                }
                if (directoryIndexGen.get() == gen) {
                    lastDirectoryScanCompletedMs.set(vm.directoryScanClockMs())
                    vm._state.update { s ->
                        s.copy(directoryIndex = s.directoryIndex.withEntries(pinnedDirs + scanned))
                    }
                }
            } finally {
                if (directoryIndexGen.get() == gen) {
                    vm._state.update { it.copy(directoryIndexing = false) }
                }
            }
        }
    }

    /**
     * Triggered while editing the address bar: when [input] contains `/` beneath a resolvable folder,
     * asynchronously lists that parent folder once per edit session so completion works at arbitrary depth.
     */
    fun onAddressInputChanged(input: String) {
        if (input.length > DirectoryIndex.MAX_PATH_CHARS) return
        val normalized = input.trim().replace('\\', '/')
        if (!normalized.contains('/')) return
        val parentInput = normalized.substringBeforeLast('/').trim()
        if (parentInput.isEmpty()) return
        val sNow = vm._state.value
        val knownRoots = allKnownRootPaths(sNow)
        val parentPath = resolveAddress(parentInput, sNow)
            ?: parentInput.takeIf { FsPath.isRemote(it) }
                ?.let(FsPath::normalize)
                ?.takeIf { norm -> isWithinKnownRoots(norm, knownRoots) }
            ?: return
        if (!DirectoryIndex.isIndexablePath(parentPath) ||
            !DirectoryIndex.isAllowedForPicker(parentPath, sNow.picker?.mode) ||
            FsPath.isVirtual(parentPath) ||
            FsPath.isZip(parentPath) ||
            vm.trash.isInTrash(parentPath) ||
            !isWithinKnownRoots(parentPath, knownRoots)
        ) {
            return
        }
        if (FsPath.isLocal(parentPath) && vm.isLexicalPrivateLocalPath(parentPath)) return
        if (parentPath in liveListedParents || parentPath == activeAddressSegmentParent) return
        val segGen = addressSegmentGen.incrementAndGet()
        addressSegmentJob?.cancel()
        activeAddressSegmentParent = parentPath
        val isRemoteParent = FsPath.isRemote(parentPath)
        val debounceMs = if (isRemoteParent) vm.remoteAddressDebounceMs else 0L
        val timeoutMs = vm.remoteAddressTimeoutMs
        addressSegmentJob = vm.viewModelScope.launch {
            try {
                if (debounceMs > 0L) {
                    withContext(Dispatchers.Default) { delay(debounceMs) }
                }
                val children = withContext(Dispatchers.IO) {
                    if (isRemoteParent) {
                        withTimeoutOrNull(timeoutMs) {
                            runCatching { vm.repo.list(parentPath) }.getOrNull()
                        }
                    } else if (vm.isUnsafeLocalAddressTarget(parentPath, knownRoots)) {
                        null
                    } else {
                        runCatching { vm.repo.list(parentPath) }.getOrNull()
                    }
                } ?: return@launch
                if (addressSegmentGen.get() == segGen) {
                    if (liveListedParents.size >= 256) {
                        liveListedParents.iterator().let { if (it.hasNext()) { it.next(); it.remove() } }
                    }
                    liveListedParents.add(parentPath)
                    vm._state.update { s ->
                        s.copy(directoryIndex = s.directoryIndex.withChildDirectories(parentPath, children, allKnownRootPaths(s)))
                    }
                }
            } finally {
                if (addressSegmentGen.get() == segGen) {
                    activeAddressSegmentParent = null
                }
            }
        }
    }
}
