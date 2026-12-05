// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.app.Activity
import android.app.HandoffActivityData
import android.app.HandoffActivityParams
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.PersistableBundle
import androidx.annotation.RequiresApi
import java.io.File

/**
 * Android 17 (API 37) Cross-Device Handoff ("Continue On") support for Wayfinder.
 *
 * Packages lightweight, portable activity state into a [PersistableBundle] (well under Android's
 * 50 KB Handoff payload limit) so users can seamlessly continue browsing folders, editing notes in
 * Wayfinder Notepad, or viewing photos in Wayfinder Photos across their nearby Android 17 devices.
 */
object WayfinderHandoff {
    const val HANDOFF_VERSION = 1

    const val EXTRA_VERSION = "com.droid.wayfinder.handoff.VERSION"
    const val EXTRA_KIND = "com.droid.wayfinder.handoff.KIND"
    const val EXTRA_PATH = "com.droid.wayfinder.handoff.PATH"
    const val EXTRA_SEARCH = "com.droid.wayfinder.handoff.SEARCH"
    const val EXTRA_VIEW_MODE = "com.droid.wayfinder.handoff.VIEW_MODE"
    const val EXTRA_NOTE_TITLE = "com.droid.wayfinder.handoff.NOTE_TITLE"
    const val EXTRA_NOTE_TEXT = "com.droid.wayfinder.handoff.NOTE_TEXT"
    const val EXTRA_NOTE_MARKDOWN = "com.droid.wayfinder.handoff.NOTE_MARKDOWN"
    const val EXTRA_NOTE_LINE_ENDING = "com.droid.wayfinder.handoff.NOTE_LINE_ENDING"
    const val EXTRA_PHOTO_NAME = "com.droid.wayfinder.handoff.PHOTO_NAME"
    const val EXTRA_VIDEO_NAME = "com.droid.wayfinder.handoff.VIDEO_NAME"
    const val EXTRA_VIDEO_POSITION_MS = "com.droid.wayfinder.handoff.VIDEO_POSITION_MS"

    const val KIND_BROWSER = "browser"
    const val KIND_NOTEPAD = "notepad"
    const val KIND_PHOTO = "photo"
    const val KIND_VIDEO = "video"

    private const val PORTABLE_STORAGE_PREFIX = "storage://"
    private const val MAX_PATH_CHARS = 2048
    private const val MAX_SEARCH_CHARS = 256
    private const val MAX_TITLE_CHARS = 255

    /** Keep inline Notepad draft text comfortably under Android's ~50 KB Handoff payload cap. */
    const val MAX_INLINE_NOTE_BYTES = 32 * 1024

    val isSupportedOnDevice: Boolean
        get() = Build.VERSION.SDK_INT >= 37

    sealed interface HandoffPayload {
        data class Browser(
            val portablePath: String,
            val searchQuery: String = "",
            val viewMode: ViewMode? = null,
        ) : HandoffPayload

        data class Notepad(
            val title: String,
            val portablePath: String? = null,
            val inlineText: String? = null,
            val isMarkdown: Boolean = false,
            val lineEnding: LineEnding = LineEnding.LF,
        ) : HandoffPayload

        data class Photo(
            val portablePath: String,
            val fileName: String,
        ) : HandoffPayload

        data class Video(
            val portablePath: String,
            val fileName: String,
            val positionMs: Long = 0L,
        ) : HandoffPayload
    }

    /**
     * Enables or disables Android 17 Handoff on [activity]. No-op on Android 16 and earlier.
     */
    fun applyHandoffEnabled(activity: Activity, enabled: Boolean) {
        if (Build.VERSION.SDK_INT < 37) return
        applyHandoffEnabledApi37(activity, enabled)
    }

    @RequiresApi(37)
    private fun applyHandoffEnabledApi37(activity: Activity, enabled: Boolean) {
        runCatching {
            val params = if (enabled) {
                HandoffActivityParams.Builder()
                    .setAllowHandoffWithoutPackageInstalled(false)
                    .build()
            } else {
                null
            }
            activity.setHandoffEnabled(enabled, params)
        }
    }

    @RequiresApi(37)
    fun buildActivityData(targetComponent: ComponentName, extras: PersistableBundle): HandoffActivityData =
        HandoffActivityData.Builder(targetComponent)
            .setExtras(extras)
            .build()

    /**
     * Converts a device-local path under [primaryStorageRoot] into a portable `storage://...` token
     * so it resolves cleanly on another device even if storage mount paths differ.
     * Virtual roots (`home://`, `recents://`, `favorites://`) and network/cloud URIs pass through.
     */
    fun toPortablePath(
        path: String,
        primaryStorageRoot: String = defaultPrimaryStorageRoot(),
    ): String {
        val clean = sanitizePathString(path) ?: return FsPath.HOME_ROOT
        val normRoot = primaryStorageRoot.trimEnd('/')
        if (normRoot.isNotEmpty()) {
            if (clean == normRoot) return PORTABLE_STORAGE_PREFIX
            if (clean.startsWith("$normRoot/")) {
                val rel = clean.removePrefix("$normRoot/").trimStart('/')
                return "$PORTABLE_STORAGE_PREFIX$rel"
            }
        }
        return clean
    }

    /**
     * Resolves a portable path received via Handoff into a navigable Wayfinder path on this device.
     * If a local subfolder doesn't exist on the receiving device, walks up to the nearest existing
     * parent folder (or [FsPath.HOME_ROOT] if none exist).
     */
    fun resolvePortablePath(
        portablePath: String?,
        primaryStorageRoot: String = defaultPrimaryStorageRoot(),
        existsCheck: (String) -> Boolean = { File(it).exists() },
        isDirCheck: (String) -> Boolean = { File(it).isDirectory },
    ): String {
        val raw = sanitizePathString(portablePath) ?: return FsPath.HOME_ROOT
        if (FsPath.isVirtual(raw) || FsPath.isRemote(raw)) return raw

        val normRoot = primaryStorageRoot.trimEnd('/')
        val candidate = if (raw.startsWith(PORTABLE_STORAGE_PREFIX)) {
            val rel = raw.removePrefix(PORTABLE_STORAGE_PREFIX).trimStart('/')
            if (rel.isEmpty()) normRoot else "$normRoot/$rel"
        } else {
            raw
        }

        if (!isSafeLocalPath(candidate, normRoot)) return FsPath.HOME_ROOT
        if (existsCheck(candidate)) return candidate

        // Walk up to nearest existing parent directory inside primary storage so Handoff never hits a dead end.
        var cur = candidate
        while (cur.length > normRoot.length && cur.contains('/')) {
            cur = cur.substringBeforeLast('/')
            if (cur.length >= normRoot.length && isDirCheck(cur)) return cur
        }
        return if (normRoot.isNotEmpty() && isDirCheck(normRoot)) normRoot else FsPath.HOME_ROOT
    }

    /** Resolves a portable path strictly for a local file (returns null if the exact file is absent). */
    fun resolveExactLocalFile(
        portablePath: String?,
        primaryStorageRoot: String = defaultPrimaryStorageRoot(),
        isFileCheck: (String) -> Boolean = { File(it).isFile },
    ): String? {
        val raw = sanitizePathString(portablePath) ?: return null
        val normRoot = primaryStorageRoot.trimEnd('/')
        val candidate = if (raw.startsWith(PORTABLE_STORAGE_PREFIX)) {
            val rel = raw.removePrefix(PORTABLE_STORAGE_PREFIX).trimStart('/')
            if (rel.isEmpty()) return null else "$normRoot/$rel"
        } else {
            raw
        }
        if (!isSafeLocalPath(candidate, normRoot)) return null
        return candidate.takeIf(isFileCheck)
    }

    fun buildBrowserExtras(
        path: String,
        searchQuery: String = "",
        viewMode: ViewMode? = null,
        primaryStorageRoot: String = defaultPrimaryStorageRoot(),
    ): PersistableBundle = PersistableBundle().apply {
        putInt(EXTRA_VERSION, HANDOFF_VERSION)
        putString(EXTRA_KIND, KIND_BROWSER)
        putString(EXTRA_PATH, toPortablePath(path, primaryStorageRoot))
        val cleanSearch = searchQuery.trim().take(MAX_SEARCH_CHARS)
        if (cleanSearch.isNotEmpty()) putString(EXTRA_SEARCH, cleanSearch)
        if (viewMode != null) putString(EXTRA_VIEW_MODE, viewMode.name)
    }

    fun buildNotepadExtras(
        title: String,
        path: String?,
        text: String,
        isMarkdown: Boolean,
        lineEnding: LineEnding,
        primaryStorageRoot: String = defaultPrimaryStorageRoot(),
    ): PersistableBundle = PersistableBundle().apply {
        putInt(EXTRA_VERSION, HANDOFF_VERSION)
        putString(EXTRA_KIND, KIND_NOTEPAD)
        putString(EXTRA_NOTE_TITLE, title.trim().take(MAX_TITLE_CHARS).ifEmpty { "Untitled.txt" })
        if (!path.isNullOrBlank()) {
            putString(EXTRA_PATH, toPortablePath(path, primaryStorageRoot))
        }
        putBoolean(EXTRA_NOTE_MARKDOWN, isMarkdown)
        putString(EXTRA_NOTE_LINE_ENDING, lineEnding.name)
        val utf8Bytes = text.toByteArray(Charsets.UTF_8)
        if (utf8Bytes.size <= MAX_INLINE_NOTE_BYTES) {
            putString(EXTRA_NOTE_TEXT, text)
        }
    }

    fun buildPhotoExtras(
        path: String,
        fileName: String,
        primaryStorageRoot: String = defaultPrimaryStorageRoot(),
    ): PersistableBundle = PersistableBundle().apply {
        putInt(EXTRA_VERSION, HANDOFF_VERSION)
        putString(EXTRA_KIND, KIND_PHOTO)
        putString(EXTRA_PATH, toPortablePath(path, primaryStorageRoot))
        putString(EXTRA_PHOTO_NAME, fileName.trim().take(MAX_TITLE_CHARS))
    }

    fun buildVideoExtras(
        path: String,
        fileName: String,
        positionMs: Long = 0L,
        primaryStorageRoot: String = defaultPrimaryStorageRoot(),
    ): PersistableBundle = PersistableBundle().apply {
        putInt(EXTRA_VERSION, HANDOFF_VERSION)
        putString(EXTRA_KIND, KIND_VIDEO)
        putString(EXTRA_PATH, toPortablePath(path, primaryStorageRoot))
        putString(EXTRA_VIDEO_NAME, fileName.trim().take(MAX_TITLE_CHARS))
        putLong(EXTRA_VIDEO_POSITION_MS, positionMs.coerceAtLeast(0L))
    }

    /** Returns true if [intent] carries a valid Wayfinder Handoff payload. */
    fun hasHandoffPayload(intent: Intent?): Boolean {
        if (intent == null) return false
        return runCatching {
            intent.getIntExtra(EXTRA_VERSION, 0) > 0 && !intent.getStringExtra(EXTRA_KIND).isNullOrBlank()
        }.getOrDefault(false)
    }

    /** Parses and validates an incoming Handoff [Intent], returning null if invalid or not a Handoff intent. */
    fun parseIntent(intent: Intent?): HandoffPayload? {
        if (intent == null) return null
        return runCatching {
            val ver = intent.getIntExtra(EXTRA_VERSION, 0)
            if (ver <= 0) return null
            when (intent.getStringExtra(EXTRA_KIND)) {
                KIND_BROWSER -> {
                    val path = sanitizePathString(intent.getStringExtra(EXTRA_PATH)) ?: FsPath.HOME_ROOT
                    val search = intent.getStringExtra(EXTRA_SEARCH)?.trim()?.take(MAX_SEARCH_CHARS).orEmpty()
                    val viewMode = intent.getStringExtra(EXTRA_VIEW_MODE)
                        ?.let { name -> runCatching { ViewMode.valueOf(name) }.getOrNull() }
                    HandoffPayload.Browser(portablePath = path, searchQuery = search, viewMode = viewMode)
                }
                KIND_NOTEPAD -> {
                    val title = intent.getStringExtra(EXTRA_NOTE_TITLE)?.trim()?.take(MAX_TITLE_CHARS)
                        ?.ifEmpty { "Untitled.txt" } ?: "Untitled.txt"
                    val path = sanitizePathString(intent.getStringExtra(EXTRA_PATH))
                    val text = intent.getStringExtra(EXTRA_NOTE_TEXT)
                        ?.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_INLINE_NOTE_BYTES }
                    val isMd = intent.getBooleanExtra(EXTRA_NOTE_MARKDOWN, false)
                    val le = intent.getStringExtra(EXTRA_NOTE_LINE_ENDING)
                        ?.let { name -> runCatching { LineEnding.valueOf(name) }.getOrNull() }
                        ?: LineEnding.LF
                    HandoffPayload.Notepad(
                        title = title,
                        portablePath = path,
                        inlineText = text,
                        isMarkdown = isMd,
                        lineEnding = le,
                    )
                }
                KIND_PHOTO -> {
                    val path = sanitizePathString(intent.getStringExtra(EXTRA_PATH)) ?: return null
                    val name = intent.getStringExtra(EXTRA_PHOTO_NAME)?.trim()?.take(MAX_TITLE_CHARS)
                        ?.ifEmpty { FsPath.name(path) } ?: FsPath.name(path)
                    HandoffPayload.Photo(portablePath = path, fileName = name)
                }
                KIND_VIDEO -> {
                    val path = sanitizePathString(intent.getStringExtra(EXTRA_PATH)) ?: return null
                    val name = intent.getStringExtra(EXTRA_VIDEO_NAME)?.trim()?.take(MAX_TITLE_CHARS)
                        ?.ifEmpty { FsPath.name(path) } ?: FsPath.name(path)
                    val pos = intent.getLongExtra(EXTRA_VIDEO_POSITION_MS, 0L).coerceAtLeast(0L)
                    HandoffPayload.Video(portablePath = path, fileName = name, positionMs = pos)
                }
                else -> null
            }
        }.getOrNull()
    }

    /** Removes Handoff extras from [intent] after consumption so configuration changes never replay them. */
    fun clearExtras(intent: Intent?) {
        if (intent == null) return
        listOf(
            EXTRA_VERSION, EXTRA_KIND, EXTRA_PATH, EXTRA_SEARCH, EXTRA_VIEW_MODE,
            EXTRA_NOTE_TITLE, EXTRA_NOTE_TEXT, EXTRA_NOTE_MARKDOWN, EXTRA_NOTE_LINE_ENDING,
            EXTRA_PHOTO_NAME, EXTRA_VIDEO_NAME, EXTRA_VIDEO_POSITION_MS,
        ).forEach { runCatching { intent.removeExtra(it) } }
    }

    private fun sanitizePathString(raw: String?): String? {
        val t = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_PATH_CHARS } ?: return null
        if (t.contains('\u0000')) return null
        if (".." in t.split('/')) return null
        return t
    }

    private fun isSafeLocalPath(path: String, normRoot: String): Boolean {
        if (path.contains('\u0000') || ".." in path.split('/')) return false
        if (normRoot.isNotEmpty() && (path == normRoot || path.startsWith("$normRoot/"))) return true
        return path.startsWith("/storage/")
    }

    private fun defaultPrimaryStorageRoot(): String =
        runCatching { Environment.getExternalStorageDirectory().path }.getOrDefault("/storage/emulated/0")
}
