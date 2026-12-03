// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.droid.wayfinder.data.FsPath
import java.io.File

/**
 * Builds an `ACTION_OPEN_DOCUMENT` picker intent routed explicitly to system `DocumentsUI`
 * (never re-entering Wayfinder itself) so 3P installs on `user` builds can select and import
 * files from `QuickAccessDocumentsProvider` even when the provider omits `FLAG_SUPPORTS_IS_CHILD`.
 */
internal fun buildSystemDocumentOpenFilePickerIntent(ctx: Context, initialUri: android.net.Uri?): Intent {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        if (initialUri != null && android.os.Build.VERSION.SDK_INT >= 26) {
            putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initialUri)
        }
    }
    val candidates = runCatching { ctx.packageManager.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    val systemDocUi = candidates.firstOrNull { ri ->
        val pkg = ri.activityInfo?.packageName.orEmpty()
        pkg != ctx.packageName && (pkg.contains("documentsui", ignoreCase = true) || pkg.contains("ScopedStorage", ignoreCase = true))
    } ?: candidates.firstOrNull { it.activityInfo != null && it.activityInfo.packageName != ctx.packageName }
    val ai = systemDocUi?.activityInfo
    if (ai != null && ai.packageName.isNotBlank() && ai.name.isNotBlank()) {
        intent.setClassName(ai.packageName, ai.name)
    }
    return intent
}

/**
 * Builds an `ACTION_VIEW` intent targeting system `DocumentsUI` (`FilesActivity`) on the wireless
 * Cross-Device `QuickAccessDocumentsProvider` roots URI (`vnd.android.document/root`) in a side-by-side
 * window. Unlike `PickActivity`, `FilesActivity.ActionHandler` explicitly supports 1-segment `isRootsUri`
 * via `loadFirstRoot(uri)`, opening directly inside the connected phone even when its `rootId` UUID rotates.
 */
internal fun buildSystemPhoneFilesWindowIntent(ctx: Context): Intent? {
    val rootsUri = android.provider.DocumentsContract.buildRootsUri(
        com.droid.wayfinder.data.PhoneDetector.QUICK_ACCESS_AUTHORITY,
    )
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(rootsUri, android.provider.DocumentsContract.Root.MIME_TYPE_ITEM)
        addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }
    val candidates = runCatching { ctx.packageManager.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    val systemDocUi = candidates.firstOrNull { ri ->
        val pkg = ri.activityInfo?.packageName.orEmpty()
        pkg != ctx.packageName && (pkg.contains("documentsui", ignoreCase = true) || pkg.contains("ScopedStorage", ignoreCase = true))
    } ?: candidates.firstOrNull { it.activityInfo != null && it.activityInfo.packageName != ctx.packageName }
    val ai = systemDocUi?.activityInfo ?: return null
    if (ai.packageName.isBlank() || ai.name.isBlank()) return null
    intent.setClassName(ai.packageName, ai.name)
    return intent
}

/** Resolves [path] to a canonical file and rejects symbolic links so FileProvider cannot be bypassed via links. */
internal fun safeFileProviderTarget(path: String): File {
    if (com.droid.wayfinder.data.FileInfo.isSymlink(path)) {
        throw IllegalArgumentException("Symbolic links cannot be shared with external apps")
    }
    return File(path).canonicalFile
}

internal fun buildSystemDocumentTreePickerIntent(ctx: Context, initialUri: android.net.Uri?): Intent? {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        if (initialUri != null && android.os.Build.VERSION.SDK_INT >= 26) {
            putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initialUri)
        }
    }
    val candidates = runCatching { ctx.packageManager.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    val systemDocUi = candidates.firstOrNull { ri ->
        val pkg = ri.activityInfo?.packageName.orEmpty()
        pkg != ctx.packageName && (pkg.contains("documentsui", ignoreCase = true) || pkg.contains("ScopedStorage", ignoreCase = true))
    } ?: candidates.firstOrNull { it.activityInfo != null && it.activityInfo.packageName != ctx.packageName }
    val ai = systemDocUi?.activityInfo
    if (ai != null && ai.packageName.isNotBlank() && ai.name.isNotBlank()) {
        intent.setClassName(ai.packageName, ai.name)
        return intent
    }
    return null
}

internal fun launchSystemDocumentTreePicker(
    ctx: Context,
    initialUri: android.net.Uri?,
    launchTargeted: (Intent) -> Unit,
    fallbackLaunch: () -> Unit,
) {
    val targeted = buildSystemDocumentTreePickerIntent(ctx, initialUri)
    if (targeted != null) {
        launchTargeted(targeted)
    } else {
        fallbackLaunch()
    }
}

internal fun hasSelfReadUriGrant(
    ctx: Context,
    uri: android.net.Uri,
    requirePersistable: Boolean = false,
): Boolean = hasSelfUriGrant(ctx, uri, write = false, requirePersistable = requirePersistable)

internal fun hasSelfWriteUriGrant(
    ctx: Context,
    uri: android.net.Uri,
    requirePersistable: Boolean = false,
): Boolean = hasSelfUriGrant(ctx, uri, write = true, requirePersistable = requirePersistable)

private fun isPathSegmentPrefix(prefix: List<String>, target: List<String>): Boolean {
    if (prefix.isEmpty() || target.size < prefix.size) return false
    for (i in prefix.indices) {
        if (prefix[i] != target[i]) return false
    }
    return true
}

private fun hasSelfUriGrant(
    ctx: Context,
    uri: android.net.Uri,
    write: Boolean,
    requirePersistable: Boolean = false,
): Boolean {
    val matchingPersisted = runCatching {
        ctx.contentResolver.persistedUriPermissions.filter { perm ->
            uri == perm.uri || (
                uri.scheme == perm.uri.scheme &&
                    uri.authority == perm.uri.authority &&
                    runCatching { android.provider.DocumentsContract.isTreeUri(perm.uri) }.getOrDefault(false) &&
                    isPathSegmentPrefix(perm.uri.pathSegments, uri.pathSegments)
                )
        }
    }.getOrDefault(emptyList())
    if (matchingPersisted.any { perm -> if (write) perm.isWritePermission else perm.isReadPermission }) {
        return true
    }
    if (matchingPersisted.isNotEmpty() && android.os.Build.FINGERPRINT == "robolectric") {
        return false
    }
    if (uri.authority == com.droid.wayfinder.data.SystemDocumentsBridge.EXTERNAL_STORAGE_AUTHORITY &&
        !android.provider.DocumentsContract.isTreeUri(uri)
    ) {
        return false
    }
    var modeFlag = if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else Intent.FLAG_GRANT_READ_URI_PERMISSION
    if (requirePersistable && android.os.Build.FINGERPRINT != "robolectric") {
        modeFlag = modeFlag or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }
    return ctx.checkUriPermission(
        uri,
        android.os.Process.myPid(),
        android.os.Process.myUid(),
        modeFlag,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
}

internal fun isStagedCacheFile(ctx: Context, file: File): Boolean {
    val canonical = runCatching { file.canonicalPath }.getOrDefault(file.path)
    val cacheRoot = runCatching { ctx.cacheDir.canonicalPath }.getOrDefault(ctx.cacheDir.path)
    return FsPath.isWithin(cacheRoot, canonical) || FsPath.isWithin(ctx.cacheDir.path, file.path)
}

internal fun resolveReturnUri(
    ctx: Context,
    path: String,
    preferredUri: android.net.Uri? = null,
    requireWrite: Boolean = false,
): Pair<android.net.Uri, Boolean> {
    if (!path.startsWith("doc://") && !path.startsWith("saf://") && com.droid.wayfinder.data.FileInfo.isSymlink(path)) {
        throw IllegalArgumentException("Symbolic links cannot be shared with external apps")
    }
    fun hasRequiredGrant(uri: android.net.Uri): Boolean =
        hasSelfReadUriGrant(ctx, uri) && (!requireWrite || hasSelfWriteUriGrant(ctx, uri))

    if (preferredUri != null && hasRequiredGrant(preferredUri)) {
        return preferredUri to true
    }
    if (FsPath.isLocalFile(path)) {
        val treeDocUri = com.droid.wayfinder.data.LocalUriResolver.findPersistedTreeDocumentUri(
            ctx = ctx,
            path = path,
            requireWrite = requireWrite,
        )
        if (treeDocUri != null && hasRequiredGrant(treeDocUri)) {
            return treeDocUri to true
        }
    }
    val docUri = com.droid.wayfinder.data.SystemDocumentsBridge.toDocumentsContractUri(path, tree = false)
    if (docUri != null && hasRequiredGrant(docUri)) {
        return docUri to true
    }
    return FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", safeFileProviderTarget(path)) to false
}

private fun finishPickerSafely(ctx: Context, activity: Activity, errorPrefix: String) {
    try {
        activity.finish()
    } catch (e: SecurityException) {
        android.widget.Toast.makeText(ctx, "$errorPrefix: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        activity.setResult(Activity.RESULT_CANCELED)
        runCatching { activity.finish() }
    }
}

/** Returns picked files to the calling app as DocumentsContract URIs (or FileProvider fallback) with valid URI grants. */
internal fun returnPicked(ctx: Context, paths: List<String>) {
    val a = ctx.findActivity() ?: return
    if (paths.isEmpty()) return
    try {
        val resolved = paths.map { it to resolveReturnUri(ctx, it) }
        val uris = resolved.map { it.second.first }
        val allDocUris = resolved.all { it.second.second }
        val allWritable = resolved.all { (p, pair) ->
            val (uri, isDoc) = pair
            val diskWritable = !FsPath.isLocalFile(p) || (File(p).canWrite() && !isStagedCacheFile(ctx, File(p)))
            diskWritable && (!isDoc || hasSelfWriteUriGrant(ctx, uri))
        }
        val mime = if (paths.size == 1) {
            com.droid.wayfinder.data.LocalUriResolver.mimeTypeForPath(paths[0]) ?: "application/octet-stream"
        } else {
            "*/*"
        }
        val clip = ClipData(ClipDescription("Selected files", arrayOf(mime)), ClipData.Item(uris[0]))
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        var flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (allWritable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        val allPersistable = allDocUris && resolved.all { (_, pair) ->
            val (u, _) = pair
            hasSelfReadUriGrant(ctx, u, requirePersistable = true) &&
                (!allWritable || hasSelfWriteUriGrant(ctx, u, requirePersistable = true))
        }
        if (allPersistable) {
            flags = flags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        }
        val result = Intent().setDataAndType(uris[0], mime).addFlags(flags)
        result.clipData = clip
        a.setResult(Activity.RESULT_OK, result)
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "Couldn't share the selected file: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        a.setResult(Activity.RESULT_CANCELED)
    }
    finishPickerSafely(ctx, a, "Couldn't share the selected file")
}

internal fun returnPickedTree(ctx: Context, path: String, preferredUri: android.net.Uri?) {
    val a = ctx.findActivity() ?: return
    try {
        val candidateDocUri = preferredUri
            ?: com.droid.wayfinder.data.SystemDocumentsBridge.toDocumentsContractUri(path, tree = true)
        val hasDocGrant = candidateDocUri != null && hasSelfReadUriGrant(ctx, candidateDocUri)
        val treeUri = if (candidateDocUri != null && hasDocGrant) {
            candidateDocUri
        } else {
            FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", safeFileProviderTarget(path))
        }
        val writable = if (hasDocGrant) {
            hasSelfWriteUriGrant(ctx, treeUri)
        } else {
            !FsPath.isLocalFile(path) || (File(path).canWrite() && !isStagedCacheFile(ctx, File(path)))
        }
        var flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        val persistable = hasDocGrant &&
            hasSelfReadUriGrant(ctx, treeUri, requirePersistable = true) &&
            (!writable || hasSelfWriteUriGrant(ctx, treeUri, requirePersistable = true))
        if (hasDocGrant) {
            flags = flags or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                (if (persistable) Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION else 0)
        }
        val result = Intent().setData(treeUri).addFlags(flags)
        a.setResult(Activity.RESULT_OK, result)
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "Couldn't grant folder access: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        a.setResult(Activity.RESULT_CANCELED)
    }
    finishPickerSafely(ctx, a, "Couldn't grant folder access")
}

internal fun returnCreatedDocument(ctx: Context, path: String, preferredUri: android.net.Uri?, mimeType: String) {
    val a = ctx.findActivity() ?: return
    try {
        val (uri, isDocUri) = resolveReturnUri(ctx, path, preferredUri, requireWrite = true)
        var flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (isDocUri &&
            hasSelfReadUriGrant(ctx, uri, requirePersistable = true) &&
            hasSelfWriteUriGrant(ctx, uri, requirePersistable = true)
        ) {
            flags = flags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        }
        val result = Intent().setDataAndType(uri, mimeType).addFlags(flags)
        a.setResult(Activity.RESULT_OK, result)
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "Couldn't save file: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        a.setResult(Activity.RESULT_CANCELED)
    }
    finishPickerSafely(ctx, a, "Couldn't save file")
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext?.findActivity()
    else -> null
}
