// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.droid.wayfinder.MainActivity
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import java.io.File

/** Opens a new independent window (own task and view model), optionally showing [path]. */
private fun openNewWindow(ctx: Context, path: String?) {
    openNewWindowOnDisplay(ctx, path)
}

internal fun buildOpenWithSystemIntent(
    ctx: Context,
    path: String,
    preferredUri: android.net.Uri? = null,
    forceFileProvider: Boolean = false,
    allowSyncLookup: Boolean = true,
    allowMediaStore: Boolean = true,
): Intent? {
    val localTarget: File? = if (FsPath.isLocalFile(path)) {
        try {
            safeFileProviderTarget(path)
        } catch (_: Exception) {
            return null
        }
    } else {
        null
    }

    val isApkPath = MainActivity.isApkName(localTarget?.name ?: FsPath.name(path))
    val candidateUri: android.net.Uri? = when {
        forceFileProvider || (isApkPath && localTarget != null) -> null
        preferredUri != null -> preferredUri.takeUnless { !allowMediaStore && com.droid.wayfinder.data.LocalUriResolver.isMediaUri(it) }
        allowSyncLookup && localTarget != null && !isStagedCacheFile(ctx, localTarget) ->
            com.droid.wayfinder.data.LocalUriResolver.resolvePreferredLocalUriSync(ctx, localTarget.path)
                ?.takeUnless { !allowMediaStore && com.droid.wayfinder.data.LocalUriResolver.isMediaUri(it) }
        FsPath.isSaf(path) || FsPath.isDoc(path) ->
            com.droid.wayfinder.data.SystemDocumentsBridge.toDocumentsContractUri(path, tree = false)
        else -> null
    }

    if (candidateUri != null && com.droid.wayfinder.data.LocalUriResolver.isMediaUri(candidateUri)) {
        if (com.droid.wayfinder.data.LocalUriResolver.canGrantMediaUri(ctx, candidateUri, write = false)) {
            val queriedMime = runCatching { ctx.contentResolver.getType(candidateUri) }.getOrNull()
                ?.takeIf { it.isNotBlank() && it != "*/*" }
            val mime = queriedMime
                ?: com.droid.wayfinder.data.LocalUriResolver.mimeTypeForPath(localTarget?.name ?: path)
                ?: "*/*"
            val isApk = mime == MainActivity.APK_MIME ||
                MainActivity.isApkName(localTarget?.name ?: FsPath.name(path))
            val effectiveMime = if (mime == MainActivity.APK_MIME || MainActivity.isSingleApkName(localTarget?.name ?: FsPath.name(path))) MainActivity.APK_MIME else mime
            val writable = (localTarget == null || (localTarget.canWrite() && !isStagedCacheFile(ctx, localTarget))) &&
                !isApk &&
                com.droid.wayfinder.data.LocalUriResolver.canGrantMediaUri(ctx, candidateUri, write = true)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                (if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            return Intent(Intent.ACTION_VIEW)
                .setDataAndType(candidateUri, effectiveMime)
                .addFlags(flags)
                .apply { clipData = ClipData.newRawUri("", candidateUri) }
        }
        if (!FsPath.isLocalFile(path)) return null
    } else if (candidateUri != null || FsPath.isSaf(path) || FsPath.isDoc(path)) {
        val docUri = candidateUri
        if (docUri != null && hasSelfReadUriGrant(ctx, docUri)) {
            var queriedMime: String? = null
            var providerSupportsWrite = true
            runCatching {
                ctx.contentResolver.query(
                    docUri,
                    arrayOf(
                        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                        android.provider.DocumentsContract.Document.COLUMN_FLAGS,
                    ),
                    null,
                    null,
                    null,
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val mimeIdx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
                        if (mimeIdx >= 0 && !c.isNull(mimeIdx)) {
                            queriedMime = c.getString(mimeIdx)
                                ?.takeIf { it.isNotBlank() && it != android.provider.DocumentsContract.Document.MIME_TYPE_DIR }
                        }
                        val flagsIdx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_FLAGS)
                        if (flagsIdx >= 0 && !c.isNull(flagsIdx)) {
                            providerSupportsWrite =
                                (c.getInt(flagsIdx) and android.provider.DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0
                        }
                    }
                }
            }
            val fileName = localTarget?.name ?: FsPath.name(path)
            val mime = queriedMime
                ?: com.droid.wayfinder.data.LocalUriResolver.mimeTypeForPath(fileName)
                ?: "*/*"
            val diskWritable = localTarget == null || (localTarget.canWrite() && !isStagedCacheFile(ctx, localTarget))
            val isApk = mime == MainActivity.APK_MIME || MainActivity.isApkName(fileName)
            val effectiveMime = if (mime == MainActivity.APK_MIME || MainActivity.isSingleApkName(fileName)) MainActivity.APK_MIME else mime
            val writable = diskWritable && !isApk && hasSelfWriteUriGrant(ctx, docUri) && providerSupportsWrite
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                (if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            return Intent(Intent.ACTION_VIEW)
                .setDataAndType(docUri, effectiveMime)
                .addFlags(flags)
                .apply { clipData = ClipData.newRawUri("", docUri) }
        }
        if (!FsPath.isLocalFile(path)) return null
    }

    // Local file fallback: FileProvider only serves shared storage and our download caches (see res/xml/file_paths.xml).
    val target = localTarget ?: return null
    val uri = try {
        FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", target)
    } catch (_: Exception) {
        return null
    }
    val mime = com.droid.wayfinder.data.LocalUriResolver.mimeTypeForPath(target.name) ?: "*/*"
    val isApk = mime == MainActivity.APK_MIME || MainActivity.isApkName(target.name)
    val effectiveMime = if (mime == MainActivity.APK_MIME || MainActivity.isSingleApkName(target.name)) MainActivity.APK_MIME else mime
    val writable = target.canWrite() && !isStagedCacheFile(ctx, target) && !isApk
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
        (if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, effectiveMime)
        .addFlags(flags)
        .apply { clipData = ClipData.newRawUri("", uri) }
}

internal fun isApkInstallRestrictedByPolicy(ctx: Context): Boolean {
    val um = runCatching { ctx.getSystemService(android.os.UserManager::class.java) }.getOrNull() ?: return false
    return runCatching {
        um.hasUserRestriction(android.os.UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES) ||
            um.hasUserRestriction(android.os.UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY)
    }.getOrDefault(false)
}

internal fun openWithSystem(
    ctx: Context,
    path: String,
    chooser: Boolean = false,
    preferredUri: android.net.Uri? = null,
) {
    val displayName = FsPath.name(path).ifEmpty { File(path).name }
    val i = buildOpenWithSystemIntent(ctx, path, preferredUri, allowSyncLookup = false)
        ?: buildOpenWithSystemIntent(ctx, path, preferredUri = null, forceFileProvider = true, allowSyncLookup = false)
    if (i == null) {
        android.widget.Toast.makeText(ctx, "$displayName can't be opened by other apps from this location", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val isApk = i.type == MainActivity.APK_MIME || MainActivity.isSingleApkName(displayName)
    if (isApk && !chooser && isApkInstallRestrictedByPolicy(ctx)) {
        android.widget.Toast.makeText(
            ctx,
            ctx.getString(R.string.apk_install_restricted_by_admin),
            android.widget.Toast.LENGTH_LONG,
        ).show()
        return
    }
    val selfComponent = android.content.ComponentName(ctx, MainActivity::class.java)
    fun chooserExcludingSelf(target: Intent): Intent = Intent.createChooser(target, "Open with").apply {
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(selfComponent))
        }
    }
    fun selectLaunchIntent(base: Intent): Intent = if (chooser) {
        chooserExcludingSelf(base)
    } else {
        val resolved = runCatching { ctx.packageManager.queryIntentActivities(base, 0) }.getOrDefault(emptyList())
        val matchesSelf = resolved.any { it.activityInfo?.packageName == ctx.packageName }
        if (!matchesSelf) {
            base
        } else {
            val external = resolved.mapNotNull { it.activityInfo }
                .filter { it.packageName != ctx.packageName && it.packageName.isNotBlank() && it.name.isNotBlank() }
            if (external.size == 1) {
                Intent(base).setClassName(external[0].packageName, external[0].name)
            } else {
                chooserExcludingSelf(base)
            }
        }
    }
    val uri = i.data ?: return
    try {
        ctx.startActivity(selectLaunchIntent(i))
    } catch (_: SecurityException) {
        val fpFallback = if (uri.authority != "${ctx.packageName}.fileprovider") {
            buildOpenWithSystemIntent(ctx, path, preferredUri = null, forceFileProvider = true, allowSyncLookup = false)
        } else {
            null
        }
        if (fpFallback != null) {
            try {
                ctx.startActivity(selectLaunchIntent(fpFallback))
                return
            } catch (_: Exception) {}
        }
        val msg = if (isApk && !chooser) {
            ctx.getString(R.string.apk_install_failed, displayName)
        } else {
            "$displayName can't be opened by other apps from this location"
        }
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
    } catch (_: ActivityNotFoundException) {
        if (isApk && !chooser) {
            android.widget.Toast.makeText(
                ctx,
                ctx.getString(R.string.apk_install_no_installer, displayName),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            return
        }
        try {
            val fallback = Intent(i).setDataAndType(uri, "*/*").apply {
                clipData = ClipData.newRawUri("", uri)
            }
            ctx.startActivity(chooserExcludingSelf(fallback))
        } catch (_: Exception) {
            android.widget.Toast.makeText(ctx, "No app can open $displayName", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

internal fun buildShareFilesIntent(
    ctx: Context,
    paths: List<String>,
    preResolvedUris: Map<String, android.net.Uri> = emptyMap(),
    forceFileProvider: Boolean = false,
    allowSyncLookup: Boolean = true,
): Intent? {
    if (paths.isEmpty()) return null
    val uris = ArrayList<android.net.Uri>(paths.size)
    for (p in paths) {
        val target = try {
            safeFileProviderTarget(p)
        } catch (_: Exception) {
            return null
        }
        val preferred = if (forceFileProvider) {
            null
        } else {
            preResolvedUris[p]?.takeIf { candidate ->
                if (com.droid.wayfinder.data.LocalUriResolver.isMediaUri(candidate)) {
                    com.droid.wayfinder.data.LocalUriResolver.canGrantMediaUri(ctx, candidate, write = false)
                } else {
                    hasSelfReadUriGrant(ctx, candidate)
                }
            }
        }
        val resolved = preferred
            ?: (if (!forceFileProvider && allowSyncLookup && !isStagedCacheFile(ctx, target)) {
                com.droid.wayfinder.data.LocalUriResolver.resolvePreferredLocalUriSync(ctx, target.path)
            } else {
                null
            })
            ?: try {
                FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", target)
            } catch (_: Exception) {
                return null
            }
        uris += resolved
    }
    val mime = if (paths.size == 1) {
        com.droid.wayfinder.data.LocalUriResolver.mimeTypeForPath(paths[0]) ?: "*/*"
    } else {
        val mimes = paths.map { com.droid.wayfinder.data.LocalUriResolver.mimeTypeForPath(it) ?: "*/*" }
        val topTypes = mimes.map { it.substringBefore('/') }.distinct()
        if (topTypes.size == 1 && topTypes[0] != "*") "${topTypes[0]}/*" else "*/*"
    }
    val clip = ClipData(ClipDescription("Shared files", arrayOf(mime)), ClipData.Item(uris[0])).apply {
        uris.drop(1).forEach { addItem(ClipData.Item(it)) }
    }
    return if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }.setType(mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = clip }
}

internal fun shareFiles(
    ctx: Context,
    paths: List<String>,
    preResolvedUris: Map<String, android.net.Uri> = emptyMap(),
) {
    val i = buildShareFilesIntent(ctx, paths, preResolvedUris, allowSyncLookup = false)
        ?: buildShareFilesIntent(ctx, paths, emptyMap(), forceFileProvider = true, allowSyncLookup = false)
    if (i == null) {
        android.widget.Toast.makeText(ctx, "These files can't be shared from this location", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    try {
        ctx.startActivity(Intent.createChooser(i, "Share"))
    } catch (_: SecurityException) {
        val fpFallback = buildShareFilesIntent(ctx, paths, emptyMap(), forceFileProvider = true, allowSyncLookup = false)
        if (fpFallback != null) {
            try {
                ctx.startActivity(Intent.createChooser(fpFallback, "Share"))
                return
            } catch (_: Exception) {}
        }
        android.widget.Toast.makeText(ctx, "These files can't be shared from this location", android.widget.Toast.LENGTH_SHORT).show()
    } catch (_: ActivityNotFoundException) {}
}

internal fun openFloatingWindow(ctx: Context, path: String?) {
    val intent = Intent(ctx, MainActivity::class.java)
        .addFlags(
            Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        .putExtra(BrowserViewModel.EXTRA_NEW_WINDOW, true)
    if (path != null) intent.putExtra(BrowserViewModel.EXTRA_PATH, path)
    com.droid.wayfinder.IntentGuard.sign(ctx, intent)
    val dm = ctx.resources.displayMetrics
    val w = (dm.widthPixels * 0.65f).toInt().coerceAtLeast(680)
    val h = (dm.heightPixels * 0.75f).toInt().coerceAtLeast(520)
    val left = ((dm.widthPixels - w) / 2).coerceAtLeast(0)
    val top = ((dm.heightPixels - h) / 2).coerceAtLeast(0)
    val opts = android.app.ActivityOptions.makeBasic()
    runCatching { opts.setLaunchBounds(android.graphics.Rect(left, top, left + w, top + h)) }
    runCatching {
        val m = android.app.ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
        m.invoke(opts, 5) // WINDOWING_MODE_FREEFORM
    }
    try {
        ctx.startActivity(intent, opts.toBundle())
    } catch (_: Exception) {
        ctx.startActivity(intent)
    }
}
