// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.CacheJanitor
import com.droid.wayfinder.data.Conflict
import com.droid.wayfinder.data.DirectoryIndex
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FileRepository
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.LocalUriResolver
import com.droid.wayfinder.data.MimeFilter
import com.droid.wayfinder.data.PickerMode
import com.droid.wayfinder.data.SystemDocumentsBridge
import com.droid.wayfinder.data.ZipPasswordRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Manages external document/folder/create pickers and local path / symlink / FileProvider security checks. */
internal class BrowserPickerAndSecurityController(private val vm: BrowserViewModel) {

    private val privateLocalDataDirs: List<String> by lazy {
        buildList {
            vm.app.applicationInfo?.dataDir?.takeIf { it.isNotBlank() }?.let { add(FsPath.normalize(it)) }
            runCatching { vm.app.createDeviceProtectedStorageContext().dataDir?.path }
                .getOrNull()?.takeIf { it.isNotBlank() }?.let { add(FsPath.normalize(it)) }
            addAll(DirectoryIndex.FORBIDDEN_LOCAL_PREFIXES)
        }.distinct()
    }

    private fun mimeOf(name: String): String? =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())

    /** True if the requesting app accepts [e] (light MIME check on the file extension). */
    fun acceptsForPick(e: FileEntry): Boolean = !e.isDir && MimeFilter.matches(mimeOf(e.name), vm.picker?.mimeTypes.orEmpty())

    /** Files of the current selection that can be returned ("Select File" is enabled when non-empty). */
    fun pickableSelection(): List<FileEntry> =
        vm.tab.selectedEntries(vm.hidden).filter { !it.isDir && !it.isServer && !it.isShare && acceptsForPick(it) }
            .let { if (vm.picker?.allowMultiple == true) it else it.take(1) }

    fun pickSelection() = pick(vm.tab.selectedEntries(vm.hidden).filter { !it.isDir && !it.isServer && !it.isShare })

    fun setCreateFileName(name: String) {
        vm._state.update { it.copy(createFileName = name) }
    }

    /** True when the active folder (or single selected subfolder) can be granted via ACTION_OPEN_DOCUMENT_TREE. */
    fun canPickFolder(folderPath: String = targetTreeFolder()): Boolean {
        if (FsPath.isVirtual(folderPath) || FsPath.isZip(folderPath) || vm.trash.isInTrash(folderPath)) return false
        if (FsPath.isLocalFile(folderPath) && (FileInfo.isSymlink(folderPath) || isPrivatePath(folderPath))) return false
        return FsPath.isLocalFile(folderPath) || folderPath.startsWith("doc://") || folderPath.startsWith("saf://")
    }

    fun targetTreeFolder(): String =
        vm.tab.selectedEntries(vm.hidden).singleOrNull()?.takeIf { it.isDir && !it.isServer && !it.isShare }?.path ?: vm.tab.path

    /** Returns the selected (or active) folder tree URI to the calling app for ACTION_OPEN_DOCUMENT_TREE. */
    fun pickCurrentFolder() {
        val p = vm.picker ?: return
        if (p.mode != PickerMode.OpenTree) return
        val folder = targetTreeFolder()
        if (!canPickFolder(folder)) {
            vm.toast(vm.str(R.string.toast_select_tree_folder)); return
        }
        val uri = SystemDocumentsBridge.toDocumentsContractUri(
            path = folder,
            tree = true,
            safMounts = vm.safMounts,
            primaryStorageRoot = vm.primary,
        )
        vm.emit(UiEvent.PickTreeResult(folder, uri))
    }

    /** Creates the target document in the active folder and returns its URI for ACTION_CREATE_DOCUMENT. */
    fun confirmCreateDocument() {
        val p = vm.picker ?: return
        if (p.mode != PickerMode.CreateDocument) return
        val dir = vm.tab.path
        if (FsPath.isReadOnly(dir) || vm.trash.isInTrash(dir)) {
            vm.toast("Cannot save files in this location"); return
        }
        if (FsPath.isLocalFile(dir) && (
                FileInfo.isSymlink(dir) ||
                    isPrivatePath(dir) ||
                    (!isDirectlyServableByFileProvider(dir) &&
                        LocalUriResolver.findPersistedTreeDocumentUri(
                            ctx = vm.app,
                            path = dir,
                            primaryStorageRoot = vm.primary,
                            requireWrite = true,
                        ) == null)
                )
        ) {
            vm.toast("Cannot save files in this location"); return
        }
        val name = vm._state.value.createFileName.trim()
        val err = FsPath.nameError(name)
        if (err != null) {
            vm.toast(err); return
        }
        val requestedMime = p.mimeTypes.firstOrNull { it.isNotBlank() && it != "*/*" }
            ?: mimeOf(name)
            ?: "application/octet-stream"
        val candidatePath = FsPath.child(dir, name)
        vm.viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val createdPath = if (dir.startsWith("doc://")) {
                        vm.docFs.createFileWithMime(candidatePath, requestedMime)
                    } else {
                        vm.repo.fs(dir).createFile(candidatePath)
                        candidatePath
                    }
                    val uri = if (FsPath.isLocalFile(createdPath)) {
                        LocalUriResolver.findPersistedTreeDocumentUri(
                            ctx = vm.app,
                            path = createdPath,
                            primaryStorageRoot = vm.primary,
                            requireWrite = true,
                        ) ?: SystemDocumentsBridge.toDocumentsContractUri(
                            path = createdPath,
                            tree = false,
                            safMounts = vm.safMounts,
                            primaryStorageRoot = vm.primary,
                        )
                    } else {
                        SystemDocumentsBridge.toDocumentsContractUri(
                            path = createdPath,
                            tree = false,
                            safMounts = vm.safMounts,
                            primaryStorageRoot = vm.primary,
                        )
                    }
                    createdPath to uri
                }
            }
            result.onSuccess { (createdPath, uri) ->
                vm.load(vm.tab.id, select = createdPath)
                vm.emit(UiEvent.CreateDocumentResult(createdPath, uri, requestedMime))
            }.onFailure { e ->
                if (e is CancellationException) throw e
                vm.toast(e.message ?: "Couldn't create file")
            }
        }
    }

    /** Returns [entries] to the calling app; network / archive files are downloaded to the cache first. */
    fun pick(entries: List<FileEntry>) {
        val p = vm.picker ?: return
        val files = entries.filter { !it.isDir }
        if (files.isEmpty()) { vm.toast("Select a file"); return }
        if (!p.allowMultiple && files.size > 1) { vm.toast("The requesting app accepts a single file"); return }
        if (files.any { !acceptsForPick(it) }) { vm.toast("The requesting app expects ${p.description ?: "a different kind of file"}"); return }
        // Never hand out symbolic links or the app's private files (settings, saved servers) to external apps.
        if (files.any { FsPath.isLocalFile(it.path) && isUnsafeToExpose(it.path) }) { vm.toast("This file can't be shared"); return }
        val cachedPerms = runCatching { vm.app.contentResolver.persistedUriPermissions }.getOrDefault(emptyList())
        fun isServableForPick(path: String): Boolean =
            FsPath.isLocalFile(path) && (
                isDirectlyServableByFileProvider(path) ||
                    LocalUriResolver.findPersistedTreeDocumentUri(
                        ctx = vm.app,
                        path = path,
                        primaryStorageRoot = vm.primary,
                        requireWrite = false,
                        cachedPerms = cachedPerms,
                    ) != null
                )
        val directLocal = files.filter { isServableForPick(it.path) }.map { it.path }
        val toStage = files.filter { !isServableForPick(it.path) }.map { it.path }
        if (toStage.isEmpty()) { vm.emit(UiEvent.PickResult(directLocal)); return }
        val hasZip = toStage.any { FsPath.isZip(it) }
        var usedEncryptedDir = false
        vm.launchOp(
            title = "Downloading",
            work = { report ->
                if (hasZip) {
                    for (src in toStage) {
                        if (FsPath.isZip(src)) {
                            if (vm.repo.zip.hasEncryptedEntry(src)) usedEncryptedDir = true
                            if (vm.repo.zip.needsPassword(src)) {
                                val split = FsPath.zipSplit(src)
                                throw ZipPasswordRequiredException(
                                    archivePath = split?.first ?: src,
                                    wrongPassword = false,
                                    targetInnerPath = vm.repo.zip.firstLockedInnerPath(src) ?: split?.second?.ifEmpty { null },
                                )
                            }
                        }
                    }
                }
                val base = File(vm.app.cacheDir, if (usedEncryptedDir) "picker/enc" else "picker")
                val now = System.currentTimeMillis()
                val ttl = if (usedEncryptedDir) {
                    CacheJanitor.PICKER_ENC_TTL_MS
                } else {
                    CacheJanitor.DEFAULT_TTL_MS
                }
                base.listFiles()?.filter { it.name != "enc" && now - it.lastModified() > ttl }?.forEach { FileInfo.deleteTree(it) }
                val dir = File(base, now.toString()).apply { mkdirs() }
                vm.ops.transfer(toStage, dir.path, move = false, conflict = Conflict.KeepBoth, onProgress = report).map { it.target }
            },
            onPasswordRequired = { e ->
                vm.promptZipPassword(
                    archivePath = e.archivePath,
                    targetInnerPath = e.targetInnerPath,
                    error = vm.zipPasswordErrorMessage(e),
                ) { pick(entries) }
            },
        ) { got ->
            vm.emit(UiEvent.PickResult(directLocal + got))
        }
    }

    fun cancelPick() = vm.emit(UiEvent.PickCancel)

    /** True when [path] is a safe local path covered by `res/xml/file_paths.xml` so FileProvider can serve it directly. */
    fun isDirectlyServableByFileProvider(path: String): Boolean {
        if (!FsPath.isLocalFile(path) || isUnsafeToExpose(path)) return false
        val target = runCatching { File(path).canonicalPath }.getOrDefault(FsPath.normalize(path))
        val configuredRoots = listOfNotNull(
            runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull() ?: vm.primary,
            runCatching { vm.app.getExternalFilesDir(null)?.canonicalPath }.getOrNull(),
        )
        return configuredRoots.any { root -> FsPath.isWithin(root, target) }
    }

    /**
     * Verifies off-main-thread that [entry] is a safe, non-symlink regular local file (`S_ISREG`)
     * outside Wayfinder's private app storage — rejecting symlinks, named FIFOs, and internal app data.
     */
    fun isSafeLocalRegularFile(entry: FileEntry): Boolean {
        if (entry.isDir || entry.isLink || !FsPath.isLocalFile(entry.path)) return false
        if (entry.mode != 0 && FileInfo.typeChar(entry.mode) != '-') return false
        if (!FileInfo.isRegularFileNoFollow(entry.path)) return false
        return !isUnsafeToExpose(entry.path)
    }

    /**
     * Verifies off-main-thread that [entry] is a real, non-symlink local directory (`S_ISDIR`)
     * outside Wayfinder's private app storage — rejecting directory symlinks and internal app data.
     */
    fun isSafeLocalDirectory(entry: FileEntry): Boolean {
        if (!entry.isDir || entry.isLink || !FsPath.isLocalFile(entry.path)) return false
        if (entry.mode != 0 && FileInfo.typeChar(entry.mode) != 'd') return false
        if (!FileInfo.isDirectoryNoFollow(entry.path)) return false
        return !isUnsafeToExpose(entry.path)
    }

    /** True for symbolic links or files resolving inside the app's private storage, which must never leave the app. */
    fun isUnsafeToExpose(path: String): Boolean {
        if (FileInfo.isSymlink(path)) return true
        return isPrivatePath(path)
    }

    fun isStagedViewArchiveZip(path: String): Boolean {
        val zipParts = FsPath.zipSplit(path) ?: return false
        val stagedArchiveDir = FsPath.normalize(File(vm.app.cacheDir, "view-archive").path)
        val archiveFile = FsPath.normalize(zipParts.first)
        return archiveFile != stagedArchiveDir && FsPath.isWithin(stagedArchiveDir, archiveFile)
    }

    /** Pure lexical check (no disk I/O) for app-private or protected system directories. */
    fun isLexicalPrivateLocalPath(path: String): Boolean {
        val norm = FsPath.normalize(path)
        return privateLocalDataDirs.any { FsPath.isWithin(it, norm) } ||
            DirectoryIndex.hasRestrictedAndroidAppSegment(norm)
    }

    /** True for files in the app's internal/device-protected storage (resolving links) or system private roots. */
    private fun isPrivatePath(path: String): Boolean {
        if (isLexicalPrivateLocalPath(path)) return true
        val canonical = FsPath.normalize(runCatching { File(path).canonicalPath }.getOrDefault(path))
        if (DirectoryIndex.hasRestrictedAndroidAppSegment(canonical)) return true
        return privateLocalDataDirs.any { root ->
            val canonRoot = FsPath.normalize(runCatching { File(root).canonicalPath }.getOrDefault(root))
            FsPath.isWithin(canonRoot, canonical) || FsPath.isWithin(root, canonical)
        }
    }

    fun isUnsafeLocalLoadTarget(path: String, stopRoots: Collection<String>): Boolean {
        if (isStagedViewArchiveZip(path)) {
            val stagedArchiveDir = FsPath.normalize(File(vm.app.cacheDir, "view-archive").path)
            val archiveFile = FsPath.normalize(FsPath.zipSplit(path)!!.first)
            return FileInfo.isSymlink(stagedArchiveDir) || FileInfo.isSymlink(archiveFile)
        }
        return isUnsafeLocalAddressTarget(path, stopRoots)
    }

    /**
     * Off-main-thread check for local address bar / directory index targets: rejects app-private or protected
     * system paths (both lexical and canonical) and any path whose leaf or intermediate segment inside storage
     * roots is a symbolic link.
     */
    fun isUnsafeLocalAddressTarget(path: String, stopRoots: Collection<String>): Boolean {
        val localPart = FsPath.normalize(FsPath.zipSplit(path)?.first ?: path)
        if (!FsPath.isLocal(localPart)) return false
        if (isPrivatePath(localPart)) return true
        val overrideFs = FileRepository.localTestOverride
        val stopSet = buildSet {
            stopRoots.forEach { add(FsPath.normalize(it)) }
            System.getProperty("java.io.tmpdir")?.takeIf { it.isNotBlank() }?.let { add(FsPath.normalize(it)) }
        }
        var cur: File? = File(localPart)
        var steps = 0
        while (cur != null && steps++ <= FsPath.MAX_DEPTH) {
            val curNorm = FsPath.normalize(cur.path)
            if (FileInfo.isSymlink(curNorm)) return true
            if (overrideFs != null && runCatching { overrideFs.stat(curNorm)?.isLink == true }.getOrDefault(false)) {
                return true
            }
            if (curNorm in stopSet) break
            cur = cur.parentFile
        }
        return false
    }
}
