// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.DriveAccount
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.GoogleDriveManager
import com.droid.wayfinder.data.GooglebookEcosystem
import com.droid.wayfinder.data.PhoneDetector
import com.droid.wayfinder.data.Progress
import com.droid.wayfinder.data.SafLabels
import com.droid.wayfinder.data.SafMount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** Manages SAF tree mounts, Google Drive account picking, Linux files mounting, and external URI import. */
internal class BrowserSafAndImportController(private val vm: BrowserViewModel) {

    private var pendingMountAccount: String? = null

    /**
     * Synchronizes any persisted SAF tree URI permissions held by the app into `safMounts`
     * so tree grants received on startup or across sessions are automatically mounted.
     */
    fun syncPersistedSafMounts() {
        val persisted = runCatching {
            vm.app.contentResolver.persistedUriPermissions.filter { perm ->
                perm.isReadPermission && DocumentsContract.isTreeUri(perm.uri)
            }
        }.getOrDefault(emptyList())
        if (persisted.isEmpty()) return
        var updated = vm.safMounts
        var changed = false
        for (perm in persisted) {
            val rawUri = perm.uri
            val auth = rawUri.authority.orEmpty()
            val uri = if (auth.contains('@')) rawUri.buildUpon().authority(auth.substringAfter('@')).build() else rawUri
            val uriStr = uri.toString()
            if (updated.any { it.uri == uriStr }) continue
            val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
            val provider = SafLabels.providerLabel(uri.authority.orEmpty(), treeId)
            val name = GoogleDriveManager.queryTreeDisplayName(vm.app, uri)
            val label = when {
                !name.isNullOrBlank() && name.contains("@") && uri.authority == GoogleDriveManager.DOCS_AUTHORITY ->
                    "Drive ($name)"
                PhoneDetector.isPhoneAuthority(uri.authority) ->
                    name?.takeIf { it.isNotBlank() } ?: provider
                name.isNullOrBlank() || name == provider -> provider
                else -> "$provider · $name"
            }
            val mount = SafMount(UUID.randomUUID().toString().replace("-", "").take(8), label, uriStr)
            updated = updated + mount
            changed = true
        }
        if (changed) {
            vm.safMounts = updated
            vm.settings.safMounts = updated
        }
    }

    fun requestGoogleAccountSignIn() {
        vm.setCompactSidebarOpen(false)
        vm.emit(UiEvent.PickGoogleAccount)
    }

    fun onGoogleAccountPicked(email: String?) {
        vm.refreshMounts()
        if (!email.isNullOrBlank()) {
            val existing = vm._state.value.driveAccounts.firstOrNull { it.email.equals(email, ignoreCase = true) }
            if (existing != null && existing.isMounted && existing.mountPath != null) {
                vm.navigate(existing.mountPath)
            } else {
                requestMountSaf(email)
            }
        }
    }

    fun openDriveAccount(acc: DriveAccount) {
        if (acc.isMounted && acc.mountPath != null) {
            vm.navigate(acc.mountPath)
        } else {
            requestMountSaf(acc.email)
        }
    }

    fun requestMountLinuxFiles() {
        vm.setCompactSidebarOpen(false)
        val auth = vm._state.value.linuxProviderAuthority
            ?: GooglebookEcosystem.findInstalledLinuxProviderAuthority(vm.app)
        val initialUri = auth?.let {
            runCatching { GooglebookEcosystem.buildInitialLinuxRootUri(it) }.getOrNull()
        }
        vm.emit(UiEvent.PickDocumentTree(initialUri = initialUri))
    }

    /**
     * Streams documents selected via `ACTION_OPEN_DOCUMENT` (such as wireless Cross-Device
     * `QuickAccessDocumentsProvider` items on `user` builds) into the active writable local
     * directory, or `<primaryStorage>/Download` when viewing a virtual/read-only root.
     */
    fun importExternalUrisToDownloads(uris: List<Uri>) {
        if (uris.isEmpty()) return
        uris.forEach { uri ->
            PhoneDetector.extractQuickAccessRootId(uri)?.let { vm.settings.lastQuickAccessRootId = it }
        }
        val currentPath = vm.tab.path
        val destDir = if (
            FsPath.isLocalFile(currentPath) &&
            !FsPath.isReadOnly(currentPath) &&
            !vm.trash.isInTrash(currentPath) &&
            File(currentPath).isDirectory
        ) {
            currentPath
        } else {
            File(vm.primary, Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }.path
        }
        vm.launchOp(
            title = "Importing",
            work = { report ->
                val created = mutableListOf<String>()
                for ((idx, uri) in uris.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    var displayName: String? = null
                    var declaredSize = 0L
                    runCatching {
                        vm.app.contentResolver.query(
                            uri,
                            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                            null,
                            null,
                            null,
                        )?.use { c ->
                            if (c.moveToFirst()) {
                                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (nameIdx >= 0 && !c.isNull(nameIdx)) displayName = c.getString(nameIdx)
                                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) declaredSize = c.getLong(sizeIdx).coerceAtLeast(0L)
                            }
                        }
                    }
                    val baseName = sanitizeImportedFileName(
                        displayName ?: uri.lastPathSegment?.substringAfterLast(':'),
                    )
                    val finalName = vm.ops.uniqueName(destDir, baseName)
                    val targetFile = File(destDir, finalName)
                    report(Progress("Importing", 0L, declaredSize, idx, uris.size, finalName))
                    try {
                        val inp = vm.app.contentResolver.openInputStream(uri)
                            ?: throw IOException("Couldn't read \"$finalName\"")
                        inp.use { src ->
                            targetFile.outputStream().use { dst ->
                                val buf = ByteArray(128 * 1024)
                                var copied = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = src.read(buf)
                                    if (n < 0) break
                                    dst.write(buf, 0, n)
                                    copied += n
                                    report(Progress("Importing", copied, declaredSize, idx, uris.size, finalName))
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        runCatching { targetFile.delete() }
                        throw t
                    }
                    created += targetFile.path
                }
                created
            },
            after = { imported ->
                if (imported.isNotEmpty()) {
                    vm.record(Undo.Created(imported))
                    if (vm.tab.path != destDir) {
                        vm.navigate(destDir, select = imported.first())
                    }
                    vm.updateTab(vm.tab.id) {
                        it.copy(selection = imported.toSet(), focused = imported.first())
                    }
                    vm.toast("Imported ${imported.size} file(s) to ${FsPath.name(destDir)}", undo = true)
                }
            },
        )
    }

    fun requestMountSaf(accountEmail: String? = null) {
        // Google Drive always explains why the top-level "My Drive" can't be mounted by a non-system app.
        if (accountEmail != null || vm.settings.showSafMountTip) {
            vm.showDialog(Dialog.SafMountTip(accountEmail))
        } else {
            confirmSafMountTip(dontShowAgain = false, accountEmail = accountEmail)
        }
    }

    fun confirmSafMountTip(dontShowAgain: Boolean, accountEmail: String? = null) {
        if (dontShowAgain) vm.setShowSafMountTip(false)
        if (vm._state.value.dialog is Dialog.SafMountTip) {
            vm.dismissDialog()
        }
        pendingMountAccount = accountEmail
        vm.viewModelScope.launch {
            val initialUri = if (accountEmail != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        GoogleDriveManager.buildInitialDriveRootUri(vm.app, accountEmail, vm.safMounts)
                    }.getOrNull()
                }
            } else {
                null
            }
            vm.emit(UiEvent.PickDocumentTree(initialUri = initialUri, accountEmail = accountEmail))
        }
    }

    /** Keeps access to a tree picked with ACTION_OPEN_DOCUMENT_TREE and mounts it as `saf://<id>`. */
    fun mountSaf(rawUri: Uri) {
        val cr = vm.app.contentResolver
        val auth = rawUri.authority.orEmpty()
        val uri = if (auth.contains('@')) rawUri.buildUpon().authority(auth.substringAfter('@')).build() else rawUri
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val persisted = listOf(uri, rawUri).distinct().any { candidate ->
            try {
                cr.takePersistableUriPermission(candidate, rw)
                true
            } catch (_: SecurityException) {
                try {
                    cr.takePersistableUriPermission(candidate, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    true
                } catch (_: SecurityException) {
                    false
                }
            }
        }
        if (!persisted && cr.persistedUriPermissions.none { it.uri == uri }) {
            vm.toast("Couldn't keep access to this location"); return
        }
        vm.safMounts.firstOrNull { it.uri == uri.toString() }?.let {
            if (vm._state.value.dialog is Dialog.Settings) vm.closeSettings()
            vm.refreshMounts()
            vm.navigate(it.path)
            return
        }
        vm.viewModelScope.launch {
            val targetAcc = pendingMountAccount
            pendingMountAccount = null
            val label = withContext(Dispatchers.IO) {
                val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
                val provider = SafLabels.providerLabel(uri.authority.orEmpty(), treeId)
                val name = GoogleDriveManager.queryTreeDisplayName(vm.app, uri)
                when {
                    targetAcc != null -> if (!name.isNullOrBlank() && name != targetAcc) "Drive ($targetAcc) · $name" else "Drive ($targetAcc)"
                    !name.isNullOrBlank() && name.contains("@") && uri.authority == GoogleDriveManager.DOCS_AUTHORITY -> "Drive ($name)"
                    name.isNullOrBlank() || name == provider -> provider
                    else -> "$provider · $name"
                }
            }
            val m = SafMount(UUID.randomUUID().toString().replace("-", "").take(8), label, uri.toString())
            vm.safMounts = vm.safMounts + m
            vm.settings.safMounts = vm.safMounts
            if (vm._state.value.dialog is Dialog.Settings) vm.closeSettings()
            vm.refreshMounts()
            vm.navigate(m.path)
            vm.toast(vm.str(R.string.toast_mounted_label, label))
        }
    }

    fun unmountSaf(id: String) {
        val m = vm.safMounts.firstOrNull { it.id == id } ?: return
        runCatching {
            vm.app.contentResolver.releasePersistableUriPermission(
                Uri.parse(m.uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        vm.safMounts = vm.safMounts - m
        vm.settings.safMounts = vm.safMounts
        vm.saf.disconnect(id)
    }
}

internal fun sanitizeImportedFileName(raw: String?, fallback: String = "imported-file"): String {
    if (raw.isNullOrBlank()) return fallback
    val leaf = raw.replace('\\', '/').trim().trimEnd('/').substringAfterLast('/')
    val cleaned = buildString(leaf.length) {
        for (ch in leaf) {
            if (ch == '/' || ch == '\\' || ch < ' ' || ch == '\u007f') append('_') else append(ch)
        }
    }.trim()
    if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return fallback
    if (cleaned.toByteArray(Charsets.UTF_8).size <= FsPath.MAX_NAME_BYTES) return cleaned
    val dot = cleaned.lastIndexOf('.')
    val ext = if (dot > 0 && cleaned.length - dot <= 16) cleaned.substring(dot) else ""
    val maxBaseBytes = (FsPath.MAX_NAME_BYTES - ext.toByteArray(Charsets.UTF_8).size).coerceAtLeast(16)
    val base = buildString {
        var bytes = 0
        for (ch in if (ext.isEmpty()) cleaned else cleaned.substring(0, dot)) {
            val chBytes = ch.toString().toByteArray(Charsets.UTF_8).size
            if (bytes + chBytes > maxBaseBytes) break
            append(ch)
            bytes += chBytes
        }
    }.trim().ifEmpty { fallback }
    return (base + ext).takeIf { FsPath.nameError(it) == null } ?: fallback
}
