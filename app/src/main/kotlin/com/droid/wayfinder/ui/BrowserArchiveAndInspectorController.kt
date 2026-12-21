// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.ApkInfo
import com.droid.wayfinder.data.ApkInspector
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FileKind
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.ImageInfo
import com.droid.wayfinder.data.ImageInspector
import com.droid.wayfinder.data.MediaInfo
import com.droid.wayfinder.data.MediaInspector
import com.droid.wayfinder.data.SystemDocumentsBridge
import com.droid.wayfinder.data.ZipCompressOptions
import com.droid.wayfinder.data.ZipCrypto
import com.droid.wayfinder.data.ZipPasswordRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Manages encrypted ZIP prompts/compression/extraction and file Properties metadata/checksum inspection. */
internal class BrowserArchiveAndInspectorController(private val vm: BrowserViewModel) {

    private var hashJob: Job? = null
    private var mediaJob: Job? = null
    private var imageJob: Job? = null
    private var apkJob: Job? = null
    private var zipVerifyJob: Job? = null
    private var pendingZipAction: (() -> Unit)? = null
    private var pendingZipCancel: (() -> Unit)? = null
    private var pendingZipRemoteStamp: Long? = null

    fun onPropertiesDismissed() {
        hashJob?.cancel(); hashJob = null
        mediaJob?.cancel(); mediaJob = null
        imageJob?.cancel(); imageJob = null
        apkJob?.cancel(); apkJob = null
    }

    fun onZipPasswordDismissed() {
        zipVerifyJob?.cancel(); zipVerifyJob = null
        val onCancel = pendingZipCancel
        pendingZipAction = null
        pendingZipCancel = null
        pendingZipRemoteStamp = null
        onCancel?.invoke()
    }

    fun cancelJobs() {
        zipVerifyJob?.cancel()
        zipVerifyJob = null
        pendingZipAction = null
        pendingZipCancel = null
        pendingZipRemoteStamp = null
    }

    fun zipPasswordErrorMessage(e: ZipPasswordRequiredException): String? =
        if (e.wrongPassword && !e.fromArchiveFallback) {
            vm.str(R.string.dialog_zip_password_incorrect)
        } else {
            null
        }

    fun promptZipPassword(
        archivePath: String,
        targetInnerPath: String? = null,
        remoteStamp: Long? = null,
        error: String? = null,
        onCancel: (() -> Unit)? = null,
        retry: () -> Unit,
    ) {
        pendingZipAction = retry
        pendingZipCancel = onCancel
        pendingZipRemoteStamp = remoteStamp
        vm.showDialog(
            Dialog.ZipPassword(
                archivePath = archivePath,
                archiveName = FsPath.name(archivePath),
                error = error,
                targetInnerPath = targetInnerPath,
            ),
        )
    }

    fun submitZipPassword(archivePath: String, password: String) {
        val cur = vm._state.value.dialog as? Dialog.ZipPassword ?: return
        if (cur.archivePath != archivePath || cur.verifying || password.isEmpty()) return
        val targetInner = cur.targetInnerPath
        val remoteStamp = pendingZipRemoteStamp
        vm._state.update { s ->
            val d = s.dialog as? Dialog.ZipPassword
            if (d?.archivePath == archivePath) s.copy(dialog = d.copy(verifying = true, error = null)) else s
        }
        zipVerifyJob?.cancel()
        zipVerifyJob = vm.viewModelScope.launch {
            var resolvedInner: String? = targetInner
            try {
                withContext(Dispatchers.IO) {
                    val verifyFile = if (FsPath.isLocal(archivePath) && File(archivePath).isFile) {
                        File(archivePath)
                    } else {
                        // Stage remote encrypted archive once under cacheDir/zip-stage/<vmSessionId>/ and reuse across retries.
                        val existing = vm.startupCtl.stagedRemoteZip?.takeIf { it.first == archivePath && it.second.isFile }?.second
                        existing ?: vm.ops.stageRemoteArchive(archivePath).also { staged ->
                            vm.startupCtl.clearStagedRemoteZip()
                            vm.startupCtl.stagedRemoteZip = archivePath to staged
                        }
                    }
                    if (resolvedInner == null) {
                        resolvedInner = ZipCrypto.firstEncryptedInnerPath(verifyFile) { inner ->
                            vm.repo.zip.passwordFor(archivePath, innerPath = inner, remoteStamp = remoteStamp) == null
                        }
                    }
                    ZipCrypto.verifyPassword(verifyFile, archivePath, password, targetInnerPath = resolvedInner)
                }
                if ((vm._state.value.dialog as? Dialog.ZipPassword)?.archivePath != archivePath) return@launch
                vm.repo.zip.setPassword(archivePath, password, innerPath = resolvedInner, remoteStamp = remoteStamp)
                val action = pendingZipAction
                pendingZipAction = null
                pendingZipCancel = null
                pendingZipRemoteStamp = null
                vm.dismissDialog()
                action?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ZipPasswordRequiredException) {
                vm._state.update { s ->
                    val d = s.dialog as? Dialog.ZipPassword
                    if (d?.archivePath == archivePath) {
                        s.copy(
                            dialog = d.copy(
                                verifying = false,
                                targetInnerPath = d.targetInnerPath ?: resolvedInner,
                                error = vm.str(R.string.dialog_zip_password_incorrect),
                            ),
                        )
                    } else s
                }
            } catch (e: Throwable) {
                vm.startupCtl.clearStagedRemoteZip()
                vm.dismissDialog()
                vm.toast(e.message ?: "Couldn't unlock archive")
            }
        }
    }

    fun requestCompress() {
        val paths = vm.selectionPaths()
        if (paths.isEmpty() || FsPath.isReadOnly(vm.tab.path) || vm.trash.isInTrash(vm.tab.path) || paths.any { vm.trash.isInTrash(it) }) return
        val suggested = if (paths.size == 1) FsPath.name(paths[0]).substringBeforeLast('.', FsPath.name(paths[0])) else FsPath.name(vm.tab.path).ifEmpty { "Archive" }
        vm.showDialog(Dialog.Compress(paths, suggested))
    }

    fun compress(sources: List<String>, name: String, options: ZipCompressOptions = ZipCompressOptions()) {
        vm.dismissDialog()
        val dir = vm.tab.path
        if (FsPath.isReadOnly(dir) || vm.trash.isInTrash(dir) || sources.any { vm.trash.isInTrash(it) }) return
        val wanted = name.trim().removeSuffix(".zip") + ".zip"
        FsPath.nameError(wanted)?.let { vm.toast(it); return }
        vm.launchOp("Compressing", { report ->
            val fileName = vm.ops.uniqueName(dir, wanted)
            vm.ops.compress(sources, FsPath.child(dir, fileName), options, report)
        }) { zip ->
            vm.record(Undo.Created(listOf(zip)))
            vm.updateTab(vm.tab.id) { it.copy(selection = setOf(zip), focused = zip) }
        }
    }

    fun extractSelection() {
        val z = vm.tab.selectedEntries(vm.hidden).filter { vm.isBrowsableArchive(it) }
        if (z.isEmpty() || FsPath.isReadOnly(vm.tab.path) || vm.trash.isInTrash(vm.tab.path) || z.any { vm.trash.isInTrash(it.path) }) return
        extractArchives(z, vm.tab.path, emptyList())
    }

    private fun extractArchives(
        remaining: List<FileEntry>,
        dir: String,
        doneSoFar: List<String>,
        preStagedRemote: Pair<String, File>? = null,
    ) {
        if (remaining.isEmpty()) {
            vm.startupCtl.clearStagedRemoteZip()
            if (doneSoFar.isNotEmpty()) {
                vm.record(Undo.Created(doneSoFar))
                vm.updateTab(vm.tab.id) { it.copy(selection = doneSoFar.toSet()) }
            }
            return
        }
        var idx = 0
        val newlyDone = ArrayList<String>()
        vm.launchOp(
            title = "Extracting",
            work = { report ->
                while (idx < remaining.size) {
                    val item = remaining[idx]
                    val staged = preStagedRemote?.takeIf { it.first == item.path }?.second
                    val remoteStamp = if (FsPath.isLocal(item.path)) null else (item.modified * 31 + item.size)
                    if (staged == null && FsPath.isLocal(item.path) && vm.repo.zip.needsPassword(item.path)) {
                        throw ZipPasswordRequiredException(
                            archivePath = item.path,
                            wrongPassword = false,
                            targetInnerPath = vm.repo.zip.firstLockedInnerPath(item.path),
                        )
                    }
                    try {
                        newlyDone += vm.ops.extract(
                            zipPath = item.path,
                            destDir = dir,
                            onProgress = report,
                            stagedLocalArchive = staged,
                            remoteStamp = remoteStamp,
                        )
                        if (staged != null) {
                            if (vm.startupCtl.stagedRemoteZip?.second == staged) vm.startupCtl.stagedRemoteZip = null
                            runCatching { staged.delete() }
                        }
                    } catch (e: ZipPasswordRequiredException) {
                        throw e
                    } catch (t: Throwable) {
                        if (staged != null) {
                            if (vm.startupCtl.stagedRemoteZip?.second == staged) vm.startupCtl.stagedRemoteZip = null
                            runCatching { staged.delete() }
                        }
                        throw t
                    }
                    idx++
                }
                doneSoFar + newlyDone
            },
            onPasswordRequired = { e ->
                val combined = doneSoFar + newlyDone
                val rest = remaining.drop(idx)
                val lockedEntry = rest.firstOrNull()
                val remoteStamp = lockedEntry?.takeIf { !FsPath.isLocal(it.path) }?.let { it.modified * 31 + it.size }
                promptZipPassword(
                    archivePath = e.archivePath,
                    targetInnerPath = e.targetInnerPath,
                    remoteStamp = remoteStamp,
                    error = zipPasswordErrorMessage(e),
                    onCancel = {
                        vm.startupCtl.clearStagedRemoteZip()
                        if (combined.isNotEmpty()) {
                            vm.record(Undo.Created(combined))
                            vm.updateTab(vm.tab.id) { it.copy(selection = combined.toSet()) }
                        }
                    },
                ) {
                    extractArchives(rest, dir, combined, preStagedRemote = vm.startupCtl.stagedRemoteZip)
                }
            },
        ) { out ->
            if (out.isNotEmpty()) {
                vm.record(Undo.Created(out))
                vm.updateTab(vm.tab.id) { it.copy(selection = out.toSet()) }
            }
        }
    }

    fun showProperties() {
        val sel = vm.tab.selectedEntries(vm.hidden)
        vm.viewModelScope.launch {
            val entries = sel.ifEmpty {
                listOfNotNull(withContext(Dispatchers.IO) { try { vm.repo.fs(vm.tab.path).stat(vm.tab.path) } catch (_: Exception) { null } })
            }
            if (entries.isEmpty()) return@launch
            vm.showDialog(Dialog.Properties(entries))
            fun patch(f: (Dialog.Properties) -> Dialog.Properties) =
                vm._state.update { s -> (s.dialog as? Dialog.Properties)?.takeIf { it.entries == entries }?.let { s.copy(dialog = f(it)) } ?: s }
            val single = entries.singleOrNull()
            if (single != null && FsPath.isLocalFile(single.path)) {
                if (!single.isDir) vm.ensureSystemIntelligenceDescription(single.path)
                val (posix, space) = withContext(Dispatchers.IO) { FileInfo.lstat(single.path) to FileInfo.space(single.path) }
                patch { it.copy(posix = posix, space = space) }
            } else if (entries.all { FsPath.isLocalFile(it.path) }) {
                val space = withContext(Dispatchers.IO) { FileInfo.space(entries.first().path) }
                patch { it.copy(space = space) }
            }
            if (single != null && !single.isDir && !single.isServer && !single.isShare) {
                if (single.kind == FileKind.Video || single.kind == FileKind.Audio) {
                    patch { it.copy(mediaLoading = true, mediaError = null) }
                    mediaJob?.cancel()
                    mediaJob = vm.viewModelScope.launch {
                        try {
                            val info = withContext(Dispatchers.IO) { inspectMediaEntry(single) }
                            if (info != null) {
                                patch { it.copy(mediaInfo = info, mediaLoading = false, mediaError = null) }
                            } else {
                                patch { it.copy(mediaLoading = false, mediaError = vm.str(R.string.properties_media_unavailable)) }
                            }
                        } catch (_: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            patch { it.copy(mediaLoading = false, mediaError = vm.str(R.string.properties_media_unavailable)) }
                        } catch (_: Exception) {
                            patch { it.copy(mediaLoading = false, mediaError = vm.str(R.string.properties_media_unavailable)) }
                        }
                    }
                } else if (ImageInspector.isInspectableImage(single)) {
                    patch { it.copy(imageLoading = true, imageError = null) }
                    imageJob?.cancel()
                    imageJob = vm.viewModelScope.launch {
                        try {
                            val info = withContext(Dispatchers.IO) { inspectImageEntry(single) }
                            if (info != null) {
                                patch { it.copy(imageInfo = info, imageLoading = false, imageError = null) }
                            } else {
                                patch { it.copy(imageLoading = false, imageError = vm.str(R.string.properties_image_unavailable)) }
                            }
                        } catch (_: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            patch { it.copy(imageLoading = false, imageError = vm.str(R.string.properties_image_unavailable)) }
                        } catch (_: Exception) {
                            patch { it.copy(imageLoading = false, imageError = vm.str(R.string.properties_image_unavailable)) }
                        }
                    }
                } else if (ApkInspector.isInspectableApk(single)) {
                    if (single.isLink) {
                        patch { it.copy(apkLoading = false, apkError = vm.str(R.string.properties_apk_unavailable)) }
                    } else if (!FsPath.isLocalFile(single.path) && !FsPath.isSaf(single.path) && !FsPath.isDoc(single.path)) {
                        patch { it.copy(apkLoading = false, apkError = vm.str(R.string.properties_apk_local_only)) }
                    } else {
                        patch { it.copy(apkLoading = true, apkError = null) }
                        apkJob?.cancel()
                        apkJob = vm.viewModelScope.launch {
                            try {
                                val (info, err) = withContext(Dispatchers.IO) {
                                    if (FsPath.isLocalFile(single.path)) {
                                        if (vm.isUnsafeToExpose(single.path)) {
                                            null to vm.str(R.string.properties_apk_unavailable)
                                        } else {
                                            val parsed = ApkInspector.inspectFile(vm.app, File(single.path))
                                            parsed to (if (parsed == null) vm.str(R.string.properties_apk_unavailable) else null)
                                        }
                                    } else if (!isLocalDocumentEntry(single)) {
                                        null to vm.str(R.string.properties_apk_local_only)
                                    } else {
                                        val parsed = ApkInspector.inspectStagedStream(
                                            context = vm.app,
                                            openInput = { vm.repo.fs(single.path).openInput(single.path) },
                                        )
                                        parsed to (if (parsed == null) vm.str(R.string.properties_apk_unavailable) else null)
                                    }
                                }
                                patch { it.copy(apkInfo = info, apkLoading = false, apkError = err) }
                            } catch (_: CancellationException) {
                                currentCoroutineContext().ensureActive()
                                patch { it.copy(apkLoading = false, apkError = vm.str(R.string.properties_apk_unavailable)) }
                            } catch (_: Exception) {
                                patch { it.copy(apkLoading = false, apkError = vm.str(R.string.properties_apk_unavailable)) }
                            }
                        }
                    }
                }
                patch { it.copy(hashProgress = "Computing SHA-256 & CRC32…") }
                hashJob?.cancel()
                hashJob = vm.viewModelScope.launch {
                    try {
                        val sums = withContext(Dispatchers.IO) {
                            FileInfo.checksums(vm.repo.fs(single.path).openInput(single.path)) { done ->
                                val pct = if (single.size > 0) " ${(done * 100 / single.size).coerceIn(0, 100)}%" else ""
                                patch { it.copy(hashProgress = "Computing SHA-256 & CRC32…$pct") }
                            }
                        }
                        patch { it.copy(checksums = sums, hashProgress = null) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        patch { it.copy(hashProgress = "Couldn't read file: ${e.message}") }
                    }
                }
            }
            val (bytes, items) = withContext(Dispatchers.IO) {
                try { vm.ops.measure(entries.map { it.path }) } catch (_: Exception) { 0L to 0 }
            }
            patch { it.copy(bytes = bytes, items = items) }
        }
    }

    fun copyValue(text: String, what: String) = vm.emit(UiEvent.CopyText(text, what))

    private suspend fun inspectMediaEntry(entry: FileEntry): MediaInfo? {
        val ext = entry.extension.takeIf { it.isNotBlank() }
        val directUri = when {
            FsPath.isLocalFile(entry.path) -> Uri.fromFile(File(entry.path))
            FsPath.isSaf(entry.path) -> vm.saf.documentUriOf(entry.path)
                ?.takeIf { MediaInspector.isLocalSeekableContentUri(it) }
            FsPath.isDoc(entry.path) -> SystemDocumentsBridge.toDocumentsContractUri(entry.path, tree = false)
                ?.takeIf { MediaInspector.isLocalSeekableContentUri(it) }
            else -> null
        }
        return if (directUri != null) {
            MediaInspector.inspectUri(vm.app, directUri, entry.size, ext)
        } else {
            MediaInspector.inspectStream(
                context = vm.app,
                fileName = entry.name,
                fileSizeBytes = entry.size,
                openInput = { vm.repo.fs(entry.path).openInput(entry.path) },
            )
        }
    }

    private suspend fun inspectImageEntry(entry: FileEntry): ImageInfo? {
        if (FsPath.isLocalFile(entry.path)) {
            return ImageInspector.inspectFile(File(entry.path))
        }
        val contentUri = when {
            FsPath.isSaf(entry.path) -> vm.saf.documentUriOf(entry.path)
            FsPath.isDoc(entry.path) -> SystemDocumentsBridge.toDocumentsContractUri(entry.path, tree = false)
            else -> null
        }
        return if (contentUri != null && ImageInspector.isLocalDocumentAuthority(contentUri.authority)) {
            ImageInspector.inspectUri(vm.app, contentUri)
        } else {
            ImageInspector.inspectStream(
                openInput = { vm.repo.fs(entry.path).openInput(entry.path) },
            )
        }
    }

    private fun isLocalDocumentEntry(entry: FileEntry): Boolean {
        val contentUri = when {
            FsPath.isSaf(entry.path) -> vm.saf.documentUriOf(entry.path)
            FsPath.isDoc(entry.path) -> SystemDocumentsBridge.toDocumentsContractUri(entry.path, tree = false)
            else -> null
        }
        return contentUri != null && ImageInspector.isLocalDocumentAuthority(contentUri.authority)
    }

    @Suppress("unused")
    private suspend fun inspectApkEntry(entry: FileEntry): ApkInfo? {
        if (entry.isLink) return null
        if (FsPath.isLocalFile(entry.path)) {
            if (vm.isUnsafeToExpose(entry.path)) return null
            return ApkInspector.inspectFile(vm.app, File(entry.path))
        }
        if (isLocalDocumentEntry(entry)) {
            return ApkInspector.inspectStagedStream(
                context = vm.app,
                openInput = { vm.repo.fs(entry.path).openInput(entry.path) },
            )
        }
        return null
    }
}
