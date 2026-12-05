// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context

enum class PluginKind(val label: String) {
    Bundled("Built-in plugin"),
    External("External APK"),
}

data class WayfinderPluginInfo(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val kind: PluginKind,
    val toggleable: Boolean = true,
    val launchable: Boolean = false,
    val githubRepo: String = GitHubUpdater.REPO,
    val packageName: String? = null,
)

data class PluginUpdateEntry(
    val pluginId: String,
    val name: String,
    val installedVersion: String,
    val latestVersion: String,
    val updateAvailable: Boolean,
    val release: GitHubReleaseInfo? = null,
    val note: String? = null,
)

data class UnifiedUpdateReport(
    val checkedAtMs: Long,
    val appInstalledVersion: String,
    val appLatestVersion: String,
    val appRelease: GitHubReleaseInfo?,
    val appUpdateAvailable: Boolean,
    val pluginUpdates: List<PluginUpdateEntry>,
) {
    val totalUpdatesAvailable: Int
        get() = (if (appUpdateAvailable) 1 else 0) + pluginUpdates.count { it.updateAvailable }
}

/**
 * Registry of built-in optional Wayfinder plugins plus any installed external `com.droid.wayfinder.plugin.*` APKs.
 */
object WayfinderPluginRegistry {
    const val ID_NOTEPAD = "notepad"
    const val ID_PHOTO_VIEWER = "photo_viewer"
    const val ID_VIDEO_PLAYER = "video_player"
    const val ID_TERMINAL = "terminal"
    const val ID_STORAGE_ANALYZER = "storage_analyzer"
    const val ID_PRIVILEGED = "privileged"

    fun listPlugins(context: Context): List<WayfinderPluginInfo> {
        val appVer = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "3.7"

        val builtIn = listOf(
            WayfinderPluginInfo(
                id = ID_NOTEPAD,
                name = "Wayfinder Notepad",
                description = "Windows 11 Notepad–style multi-tab TXT, Markdown & Code editor with live Split Preview, Find & Replace, and Android text file handler.",
                version = appVer,
                kind = PluginKind.Bundled,
                toggleable = true,
                launchable = true,
            ),
            WayfinderPluginInfo(
                id = ID_PHOTO_VIEWER,
                name = "Wayfinder Photos & RAW Studio",
                description = "Pro photo & RAW viewer/editor for PNG, JPEG, HEIC, HEIF, AVIF, WebP, TIFF, DNG (Expert RAW), CR2/CR3, NEF, ARW, and RAF with GPU AGSL non-destructive editing, histogram, presets, EXIF metadata, and converter.",
                version = appVer,
                kind = PluginKind.Bundled,
                toggleable = true,
                launchable = false,
            ),
            WayfinderPluginInfo(
                id = ID_VIDEO_PLAYER,
                name = "Wayfinder Video Player",
                description = "Hardware-accelerated Media3 video player for MP4, MKV, WebM, MOV, AVI, and TS with NextPlayer-style swipe gestures (brightness, volume, seek), playback speed, audio & subtitle tracks, screen lock, and Android 17 Handoff.",
                version = appVer,
                kind = PluginKind.Bundled,
                toggleable = true,
                launchable = false,
            ),
            WayfinderPluginInfo(
                id = ID_TERMINAL,
                name = "Embedded Terminal",
                description = "Integrated local shell, remote SSH (sftp://), and Shizuku/Root (#) terminal drawer tracking your active folder.",
                version = appVer,
                kind = PluginKind.Bundled,
                toggleable = false,
                launchable = true,
            ),
            WayfinderPluginInfo(
                id = ID_STORAGE_ANALYZER,
                name = "Storage Analyzer",
                description = "Visual disk usage breakdown by file category, top folders, and largest files.",
                version = appVer,
                kind = PluginKind.Bundled,
                toggleable = false,
                launchable = true,
            ),
            WayfinderPluginInfo(
                id = ID_PRIVILEGED,
                name = "Shizuku & Root Bridge",
                description = "Privileged access for /Android/data, /Android/obb, system paths, and Cross-Device Phone storage.",
                version = appVer,
                kind = PluginKind.Bundled,
                toggleable = true,
                launchable = false,
            ),
        )

        val external = runCatching {
            context.packageManager.getInstalledPackages(0)
                .filter { it.packageName.startsWith("com.droid.wayfinder.plugin.") }
                .map { pi ->
                    val label = pi.applicationInfo?.loadLabel(context.packageManager)?.toString()?.takeIf { it.isNotBlank() }
                        ?: pi.packageName.substringAfterLast('.')
                    WayfinderPluginInfo(
                        id = pi.packageName.removePrefix("com.droid.wayfinder.plugin."),
                        name = label,
                        description = "External Wayfinder plugin (${pi.packageName})",
                        version = pi.versionName?.takeIf { it.isNotBlank() } ?: "1.0",
                        kind = PluginKind.External,
                        toggleable = false,
                        launchable = context.packageManager.getLaunchIntentForPackage(pi.packageName) != null,
                        packageName = pi.packageName,
                    )
                }
        }.getOrDefault(emptyList())

        return builtIn + external
    }
}
