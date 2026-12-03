// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.AbortableOutputStream
import com.droid.wayfinder.data.Conflict
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.GooglebookEcosystem
import com.droid.wayfinder.data.LocalUriResolver
import com.droid.wayfinder.data.PhoneDetector
import com.droid.wayfinder.data.Progress
import com.droid.wayfinder.data.WorkProfileTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Manages outbound sharing, Linux/work-profile handoff, clipboard paths, and external drag-drop import. */
internal class BrowserShareAndDropController(private val vm: BrowserViewModel) {

    fun share() {
        val files = vm.tab.selectedEntries(vm.hidden).filter { !it.isDir && FsPath.isLocalFile(it.path) }.map { it.path }
        if (files.isEmpty()) { vm.toast("Select local files to share"); return }
        if (files.any { vm.isUnsafeToExpose(it) }) { vm.toast("This file can't be shared"); return }
        if (!LocalUriResolver.anyMayResolveExternalLocalUri(vm.app, files)) {
            val (direct, needsStaging) = files.partition { vm.isDirectlyServableByFileProvider(it) }
            if (needsStaging.isEmpty()) {
                vm.emit(UiEvent.Share(direct))
                return
            }
            stageAndShareFiles(direct, needsStaging, emptyMap())
            return
        }
        vm.viewModelScope.launch {
            val preferred = withContext(Dispatchers.IO) {
                val ioPerms = runCatching { vm.app.contentResolver.persistedUriPermissions }.getOrDefault(emptyList())
                files.mapNotNull { path ->
                    LocalUriResolver.resolvePreferredLocalUri(
                        ctx = vm.app,
                        path = path,
                        primaryStorageRoot = vm.primary,
                        allowScan = true,
                        cachedPerms = ioPerms,
                    )?.let { uri -> path to uri }
                }.toMap()
            }
            val (direct, needsStaging) = files.partition {
                it in preferred || vm.isDirectlyServableByFileProvider(it)
            }
            if (needsStaging.isEmpty()) {
                vm.emit(UiEvent.Share(direct, preferred))
            } else {
                stageAndShareFiles(direct, needsStaging, preferred)
            }
        }
    }

    private fun stageAndShareFiles(
        direct: List<String>,
        needsStaging: List<String>,
        preferredUris: Map<String, Uri>,
    ) {
        val base = File(vm.app.cacheDir, "remote-open")
        val now = System.currentTimeMillis()
        val dir = File(base, "share-$now").apply { mkdirs() }
        vm.launchOp("Preparing share", { report ->
            vm.ops.transfer(needsStaging, dir.path, move = false, conflict = Conflict.KeepBoth, onProgress = report).map { it.target }
        }) { staged -> vm.emit(UiEvent.Share(direct + staged, preferredUris)) }
    }

    /** Copies the selected items into the Googlebook Linux development environment (`Linux files`). */
    fun shareWithLinux() {
        val linuxDest = vm._state.value.linuxRootPath ?: GooglebookEcosystem.discoverLinuxRoot(vm.app, vm.primary)?.path
        if (linuxDest == null) {
            vm.toast(vm.str(R.string.toast_linux_not_enabled))
            return
        }
        val sources = vm.selectionPaths().filter { !FsPath.isVirtual(it) }
        if (sources.isEmpty()) {
            vm.toast(vm.str(R.string.toast_select_items_for_linux))
            return
        }
        if (vm.tab.path == linuxDest) {
            vm.toast(vm.str(R.string.toast_already_in_linux))
            return
        }
        vm.transferWithPrompt(sources, linuxDest, move = false)
    }

    /** Switches to the selected managed Work / Personal profile via CrossProfileApps. */
    fun openWorkProfile(target: WorkProfileTarget) {
        if (!GooglebookEcosystem.switchToWorkProfile(vm.app, target)) {
            vm.toast(vm.str(R.string.toast_unable_switch_profile, target.label))
        }
    }

    fun copyPathToClipboard() {
        val p = vm.selectionPaths().ifEmpty { listOf(vm.tab.path) }
        vm.emit(UiEvent.CopyText(p.joinToString("\n")))
    }

    /** Copies content URIs dropped from other apps into [dest]; [onDone] releases the drag permissions. */
    fun importUris(uris: List<Uri>, dest: String, onDone: () -> Unit = {}) {
        if (uris.isEmpty()) { onDone(); return }
        val destDir = if (dest == FsPath.PHONE_ROOT) {
            vm.loaderCtl.quickShareDir().absolutePath
        } else dest
        if (FsPath.isReadOnly(destDir) || vm.trash.isInTrash(destDir)) {
            vm.toast(vm.str(R.string.toast_cannot_copy_here))
            onDone()
            return
        }
        val cr = vm.app.contentResolver
        vm.launchOp(vm.str(R.string.op_importing), { report ->
            val out = ArrayList<String>()
            try {
                uris.forEachIndexed { i, uri ->
                    // Only content:// URIs from other apps: file:// (or our own provider) would let the dragging app
                    // make us copy our private files (e.g. saved server credentials) to shared storage.
                    if (!isImportable(uri)) throw IOException("Can't import this item (unsupported source)")
                    PhoneDetector.extractQuickAccessRootId(uri)?.let { vm.settings.lastQuickAccessRootId = it }
                    val raw = runCatching {
                        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
                    val name = FileInfo.sanitizeFileName(raw, "Imported file ${i + 1}")
                    report(Progress("Importing", doneItems = i, totalItems = uris.size, current = name))
                    val target = FsPath.child(destDir, vm.ops.uniqueName(destDir, name))
                    val input = cr.openInputStream(uri) ?: throw IOException("Can't read $name")
                    input.use { inp ->
                        vm.repo.fs(destDir).openOutput(target).apply {
                            try {
                                val buf = ByteArray(256 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive() // cancellable (endless / huge streams)
                                    val n = inp.read(buf)
                                    if (n < 0) break
                                    write(buf, 0, n)
                                }
                            } catch (t: Throwable) {
                                (this as? AbortableOutputStream)?.abort()
                                throw t
                            } finally {
                                close()
                            }
                        }
                    }
                    out += target
                }
            } finally { onDone() }
            out
        }) { out ->
            if (out.isNotEmpty()) {
                vm.record(Undo.Created(out))
                if (dest == FsPath.PHONE_ROOT) {
                    vm.navigate(destDir, select = out.first())
                }
                listOfNotNull(vm._state.value.active, vm._state.value.otherPane).firstOrNull { it.path == destDir || it.path == dest }?.let { t ->
                    vm.updateTab(t.id) { it.copy(selection = out.toSet()) }
                }
                vm.toast(if (out.size == 1) "Copied \"${FsPath.name(out[0])}\" here" else "Copied ${out.size} items here")
            }
        }
    }

    /** content:// URIs of other apps only (never file://, never our own FileProvider). */
    private fun isImportable(uri: Uri): Boolean =
        uri.scheme.equals("content", ignoreCase = true) && uri.authority != null && uri.authority != vm.app.packageName + ".fileprovider"
}
