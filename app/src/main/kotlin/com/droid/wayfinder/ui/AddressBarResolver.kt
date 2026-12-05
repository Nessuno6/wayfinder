// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import com.droid.wayfinder.data.DirectoryIndex
import com.droid.wayfinder.data.FsPath

private fun sanitizeLocalResolvedAddress(raw: String): String? {
    val slashNormalized = raw.replace('\\', '/')
    val zipParts = FsPath.zipSplit(slashNormalized)
    if (zipParts != null) {
        val (archive, inner) = zipParts
        val archSegs = archive.split('/').filter { it.isNotEmpty() }
        if (archSegs.isEmpty() || archSegs.size > FsPath.MAX_DEPTH ||
            archSegs.any { !FsPath.isSafeName(it) || it == ".Wayfinder-Trash" }
        ) {
            return null
        }
        val cleanArchive = "/" + archSegs.joinToString("/")
        if (DirectoryIndex.FORBIDDEN_LOCAL_PREFIXES.any { FsPath.isWithin(it, cleanArchive) }) return null
        if (DirectoryIndex.hasRestrictedAndroidAppSegment(cleanArchive)) return null
        if (inner.isEmpty()) return "$cleanArchive!"
        val innerSegs = inner.split('/').filter { it.isNotEmpty() }
        if (innerSegs.size > FsPath.MAX_DEPTH ||
            innerSegs.any { !FsPath.isSafeName(it) || it == ".Wayfinder-Trash" }
        ) {
            return null
        }
        return "$cleanArchive!/${innerSegs.joinToString("/")}"
    }
    val segs = slashNormalized.split('/').filter { it.isNotEmpty() }
    if (segs.isEmpty() || segs.size > FsPath.MAX_DEPTH ||
        segs.any { !FsPath.isSafeName(it) || it == ".Wayfinder-Trash" }
    ) {
        return null
    }
    val clean = "/" + segs.joinToString("/")
    if (DirectoryIndex.FORBIDDEN_LOCAL_PREFIXES.any { FsPath.isWithin(it, clean) }) return null
    if (DirectoryIndex.hasRestrictedAndroidAppSegment(clean)) return null
    return clean
}

internal fun resolveAddress(
    input: String,
    s: AppState? = null,
    allowPrimaryRelativeFallback: Boolean = true,
): String? {
    val t = input.trim()
    if (t.isEmpty() || t.length > DirectoryIndex.MAX_PATH_CHARS) return null
    if (t.any { it == '\u0000' || it < ' ' || it == '\u007f' }) return null
    when {
        t.startsWith("//") && t.substring(2).substringBefore('/').substringBefore('\\').let {
            it.isNotEmpty() && it != "." && it != ".."
        } -> return null
        t.startsWith("/") -> return sanitizeLocalResolvedAddress(t)
        t == "~" || t.startsWith("~/") || t.startsWith("~\\") -> {
            val primaryRoot = s?.primaryRootPath ?: return null
            val rawSub = if (t.length > 1) t.substring(2).replace('\\', '/').trim('/') else ""
            if (rawSub.isEmpty()) return sanitizeLocalResolvedAddress(primaryRoot)
            val subSegs = rawSub.split('/').filter { it.isNotEmpty() }
            return if (subSegs.isNotEmpty() && subSegs.size <= FsPath.MAX_DEPTH &&
                subSegs.all { FsPath.isSafeName(it) && !it.contains('\\') && it != ".Wayfinder-Trash" }
            ) {
                sanitizeLocalResolvedAddress("$primaryRoot/${subSegs.joinToString("/")}")
            } else null
        }
        t.equals("home", true) || t == FsPath.HOME_ROOT -> return FsPath.HOME_ROOT
        t.equals("trash", true) -> return FsPath.TRASH_ROOT
        t.equals("network", true) -> return FsPath.SMB_ROOT
        t.equals("recents", true) || t == FsPath.RECENTS_ROOT -> return FsPath.RECENTS_ROOT
        t.equals("starred", true) || t == FsPath.STARRED_ROOT -> return FsPath.STARRED_ROOT
        t.startsWith(FsPath.TAG_PREFIX) && FsPath.tagOf(t) != null -> return t
        FsPath.isPhone(t) -> {
            val sub = t.removePrefix(FsPath.PHONE_ROOT).trim('/')
            if (sub.isEmpty()) return FsPath.PHONE_ROOT
            val segs = sub.split('/').filter { it.isNotEmpty() }
            return if (segs.isNotEmpty() && segs.size <= FsPath.MAX_DEPTH &&
                segs.all { FsPath.isSafeName(it) && !it.contains('\\') && it != ".Wayfinder-Trash" }
            ) {
                "${FsPath.PHONE_ROOT}${segs.joinToString("/")}"
            } else null
        }
        FsPath.isOneDrive(t) -> {
            val rest = t.removePrefix("onedrive://").trim('/')
            val segs = rest.split('/').filter { it.isNotEmpty() }
            return if (segs.isNotEmpty() && segs.size <= FsPath.MAX_DEPTH &&
                segs.all { FsPath.isSafeName(it) && !it.contains('\\') && it != ".Wayfinder-Trash" }
            ) {
                "onedrive://${segs.joinToString("/")}"
            } else null
        }
        FsPath.isDropbox(t) -> {
            val rest = t.removePrefix("dropbox://").trim('/')
            val segs = rest.split('/').filter { it.isNotEmpty() }
            return if (segs.isNotEmpty() && segs.size <= FsPath.MAX_DEPTH &&
                segs.all { FsPath.isSafeName(it) && !it.contains('\\') && it != ".Wayfinder-Trash" }
            ) {
                "dropbox://${segs.joinToString("/")}"
            } else null
        }
        FsPath.isDoc(t) -> {
            val rest = t.removePrefix("doc://").trimEnd('/')
            if (rest.isEmpty() || rest.contains('\\')) return null
            val rawSegs = rest.split('/')
            return if (rawSegs.size <= FsPath.MAX_DEPTH && rawSegs.none { it == "." || it == ".." || it == ".Wayfinder-Trash" }) {
                "doc://$rest"
            } else null
        }
    }
    if (t.equals("phone", ignoreCase = true) || t.startsWith("phone/", ignoreCase = true) || t.startsWith("phone\\", ignoreCase = true)) {
        val rawSub = if (t.length > 5) t.substring(6).replace('\\', '/').trim('/') else ""
        val subSegs = if (rawSub.isEmpty()) emptyList() else rawSub.split('/').filter { it.isNotEmpty() }
        if (rawSub.isNotEmpty() && (
                subSegs.isEmpty() || subSegs.size > FsPath.MAX_DEPTH ||
                    subSegs.any { !FsPath.isSafeName(it) || it.contains('\\') || it == ".Wayfinder-Trash" }
                )
        ) {
            return null
        }
        val cleanSub = subSegs.joinToString("/")
        val phoneRoot = s?.pairedPhone?.takeIf { it.isMounted && it.path != FsPath.PHONE_ROOT }?.path
        return when {
            phoneRoot != null && FsPath.isDoc(phoneRoot) -> com.droid.wayfinder.data.SystemDocumentsBridge.childPath(phoneRoot, cleanSub)
            phoneRoot != null -> {
                val cand = if (cleanSub.isEmpty()) FsPath.normalize(phoneRoot) else FsPath.normalize("$phoneRoot/$cleanSub")
                if (FsPath.isLocal(cand)) sanitizeLocalResolvedAddress(cand) else cand
            }
            cleanSub.isEmpty() -> FsPath.PHONE_ROOT
            else -> FsPath.normalize("${FsPath.PHONE_ROOT}$cleanSub")
        }
    }
    if (s != null) {
        val normalizedSlashes = t.replace('\\', '/')
        val match = s.rootLabels.entries
            .sortedByDescending { it.value.length }
            .firstOrNull { (_, label) ->
                label.isNotBlank() && (
                    normalizedSlashes.equals(label, ignoreCase = true) ||
                        normalizedSlashes.startsWith("$label/", ignoreCase = true)
                    )
            }
        if (match != null) {
            val (rootPath, label) = match
            val rawSub = if (normalizedSlashes.length > label.length) normalizedSlashes.substring(label.length + 1).trim('/') else ""
            val subSegs = if (rawSub.isEmpty()) emptyList() else rawSub.split('/').filter { it.isNotEmpty() }
            if (rawSub.isNotEmpty() && (
                    subSegs.isEmpty() || subSegs.size > FsPath.MAX_DEPTH ||
                        subSegs.any { !FsPath.isSafeName(it) || it.contains('\\') || it == ".Wayfinder-Trash" }
                    )
            ) {
                return null
            }
            val cleanSub = subSegs.joinToString("/")
            return when {
                cleanSub.isEmpty() -> if (FsPath.isLocal(rootPath)) sanitizeLocalResolvedAddress(rootPath) else FsPath.normalize(rootPath)
                FsPath.isDoc(rootPath) -> com.droid.wayfinder.data.SystemDocumentsBridge.childPath(rootPath, cleanSub)
                FsPath.isLocal(rootPath) -> sanitizeLocalResolvedAddress("$rootPath/$cleanSub")
                else -> FsPath.normalize("$rootPath/$cleanSub")
            }
        }
        val primaryRoot = s.primaryRootPath
        if (allowPrimaryRelativeFallback && primaryRoot != null &&
            !t.contains("://") && !t.startsWith("\\\\") && !t.startsWith("~")
        ) {
            val segs = normalizedSlashes.split('/').filter { it.isNotEmpty() }
            val firstSeg = segs.firstOrNull().orEmpty()
            val looksLikeAuthority = firstSeg.any { it == '@' || it == ':' || it == '[' || it == ']' }
            if (!looksLikeAuthority && segs.isNotEmpty() && segs.size <= FsPath.MAX_DEPTH &&
                segs.all { FsPath.isSafeName(it) && !it.contains('\\') && it != ".Wayfinder-Trash" }
            ) {
                return sanitizeLocalResolvedAddress("$primaryRoot/${segs.joinToString("/")}")
            }
        }
    }
    // Network addresses (smb://, \\server\share, dav(s)://, ftp(s)://, saf://, bare host/share) go through BrowserViewModel.openAddress.
    return null
}
