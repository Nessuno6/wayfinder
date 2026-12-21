// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

data class GitHubReleaseInfo(
    val tag: String,
    val title: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val updatedAtMs: Long,
    val htmlUrl: String,
    val isNewer: Boolean,
)

/**
 * In-app GitHub Releases auto-updater for `Nessuno6/wayfinder`.
 * Checks the latest release via GitHub's public REST API, compares the release APK timestamp against
 * the installed package's `lastUpdateTime`, and downloads the signed APK into app cache for handoff
 * to Android's system PackageInstaller.
 */
object GitHubUpdater {
    const val REPO = "Nessuno6/wayfinder"
    private const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val LATEST_WEB = "https://github.com/$REPO/releases/latest"
    private val APK_HREF_REGEX = Regex("""href="(/${Regex.escape(REPO)}/releases/download/[^"]+\.apk)"""", RegexOption.IGNORE_CASE)

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun parseReleaseJson(jsonText: String, installedUpdateTimeMs: Long): GitHubReleaseInfo? {
        val obj = JSONObject(jsonText)
        val tag = obj.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
        val title = obj.optString("name").ifBlank { tag }
        val notes = obj.optString("body").orEmpty()
        val htmlUrl = obj.optString("html_url").ifBlank { "https://github.com/$REPO/releases/tag/$tag" }
        val assets = obj.optJSONArray("assets") ?: return null
        var apkAsset: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val n = a.optString("name")
            if (n.endsWith(".apk", ignoreCase = true)) {
                apkAsset = a
                break
            }
        }
        val asset = apkAsset ?: return null
        val apkUrl = asset.optString("browser_download_url").takeIf { it.startsWith("https://") } ?: return null
        val apkName = asset.optString("name").ifBlank { "Wayfinder-update.apk" }
        val apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
        val updatedIso = asset.optString("updated_at").ifBlank { obj.optString("published_at") }
        val updatedMs = runCatching { Instant.parse(updatedIso).toEpochMilli() }.getOrDefault(0L)
        // Consider newer when the published APK is at least 3 minutes newer than the installed APK.
        val isNewer = updatedMs > 0L && (installedUpdateTimeMs <= 0L || updatedMs > installedUpdateTimeMs + 180_000L)
        return GitHubReleaseInfo(
            tag = tag,
            title = title,
            notes = notes,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = apkSize,
            updatedAtMs = updatedMs,
            htmlUrl = htmlUrl,
            isNewer = isNewer,
        )
    }

    private fun fetchLatestViaWebFallback(installedVer: String): GitHubReleaseInfo {
        val req = Request.Builder()
            .url(LATEST_WEB)
            .header("User-Agent", "Wayfinder-OneUI9")
            .build()
        val finalUrl = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("GitHub web fallback failed (HTTP ${resp.code})")
            resp.request.url.toString()
        }
        val tag = finalUrl.substringAfter("/releases/tag/", "").substringBefore('?').substringBefore('#').trim()
        if (tag.isEmpty()) throw IOException("Could not resolve latest release tag")

        // Discover the exact .apk asset from GitHub's expanded_assets fragment (no REST API rate limit).
        var apkUrl = "https://github.com/$REPO/releases/download/$tag/Wayfinder.apk"
        var apkName = "Wayfinder.apk"
        runCatching {
            val assetsReq = Request.Builder()
                .url("https://github.com/$REPO/releases/expanded_assets/$tag")
                .header("User-Agent", "Wayfinder-OneUI9")
                .build()
            client.newCall(assetsReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    val match = APK_HREF_REGEX.find(html)
                    if (match != null) {
                        val rel = match.groupValues[1]
                        apkUrl = "https://github.com$rel"
                        apkName = rel.substringAfterLast('/')
                    }
                }
            }
        }
        val latestVer = tag.removePrefix("v")
        return GitHubReleaseInfo(
            tag = tag,
            title = "Wayfinder $tag",
            notes = "",
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = 0L,
            updatedAtMs = System.currentTimeMillis(),
            htmlUrl = "https://github.com/$REPO/releases/tag/$tag",
            isNewer = isVersionNewer(latestVer, installedVer),
        )
    }

    fun checkLatest(context: Context): Result<GitHubReleaseInfo> = runCatching {
        val installedVer = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "3.7"
        val installedMs = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(0L)
        val req = Request.Builder()
            .url(LATEST_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Wayfinder-OneUI9")
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                return@runCatching fetchLatestViaWebFallback(installedVer)
            }
            if (!resp.isSuccessful) throw IOException("GitHub API error (${resp.code})")
            val body = resp.body?.string().orEmpty()
            parseReleaseJson(body, installedMs) ?: throw IOException("No APK asset found in latest release")
        }
    }

    /**
     * Checks GitHub Releases for updates to both the main Wayfinder app and all registered plugins
     * (bundled plugins follow the main Wayfinder release; external plugins also check for dedicated
     * `plugin-<id>*.apk` assets in the latest release).
     */
    fun checkAllUpdates(context: Context, plugins: List<WayfinderPluginInfo>): Result<UnifiedUpdateReport> = runCatching {
        val installedVer = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "3.7"
        val installedMs = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(0L)

        val req = Request.Builder()
            .url(LATEST_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Wayfinder-OneUI9")
            .build()

        client.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                val fallbackRelease = fetchLatestViaWebFallback(installedVer)
                val latestVer = fallbackRelease.tag.removePrefix("v").ifBlank { installedVer }
                val appIsNewer = isVersionNewer(latestVer, installedVer)
                val pluginEntries = plugins.map { plugin ->
                    val pluginNewer = plugin.kind == PluginKind.Bundled && appIsNewer
                    PluginUpdateEntry(
                        pluginId = plugin.id,
                        name = plugin.name,
                        installedVersion = plugin.version,
                        latestVersion = latestVer,
                        updateAvailable = pluginNewer,
                        release = if (pluginNewer) fallbackRelease else null,
                        note = if (plugin.kind == PluginKind.Bundled) {
                            if (pluginNewer) "Updated with Wayfinder v$latestVer" else "Up to date"
                        } else {
                            "Up to date"
                        },
                    )
                }
                return@runCatching UnifiedUpdateReport(
                    checkedAtMs = System.currentTimeMillis(),
                    appInstalledVersion = installedVer,
                    appLatestVersion = latestVer,
                    appRelease = fallbackRelease,
                    appUpdateAvailable = appIsNewer,
                    pluginUpdates = pluginEntries,
                )
            }
            if (!resp.isSuccessful) throw IOException("GitHub API error (${resp.code})")
            val body = resp.body?.string().orEmpty()
            val obj = JSONObject(body)
            val appRelease = parseReleaseJson(body, installedMs)
                ?: throw IOException("No APK asset found in latest release")
            val latestVer = appRelease.tag.removePrefix("v").ifBlank { installedVer }
            val appIsNewer = isVersionNewer(latestVer, installedVer) || appRelease.isNewer

            val assets = obj.optJSONArray("assets")
            val pluginEntries = plugins.map { plugin ->
                // Check if the release ships a standalone plugin APK asset (e.g. wayfinder-plugin-notepad.apk)
                var pluginRelease: GitHubReleaseInfo? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name")
                        if (name.endsWith(".apk", ignoreCase = true) &&
                            name.contains("plugin", ignoreCase = true) &&
                            name.contains(plugin.id, ignoreCase = true)
                        ) {
                            val url = a.optString("browser_download_url").takeIf { it.startsWith("https://") }
                            if (url != null) {
                                pluginRelease = appRelease.copy(
                                    apkName = name,
                                    apkUrl = url,
                                    apkSizeBytes = a.optLong("size", 0L).coerceAtLeast(0L),
                                )
                                break
                            }
                        }
                    }
                }
                val pluginNewer = if (plugin.kind == PluginKind.Bundled) {
                    appIsNewer
                } else {
                    pluginRelease != null && isVersionNewer(latestVer, plugin.version)
                }
                PluginUpdateEntry(
                    pluginId = plugin.id,
                    name = plugin.name,
                    installedVersion = plugin.version,
                    latestVersion = latestVer,
                    updateAvailable = pluginNewer,
                    release = pluginRelease ?: if (pluginNewer) appRelease else null,
                    note = if (plugin.kind == PluginKind.Bundled) {
                        if (pluginNewer) "Updated with Wayfinder v$latestVer" else "Up to date"
                    } else {
                        if (pluginNewer) "Update available (v$latestVer)" else "Up to date"
                    },
                )
            }

            UnifiedUpdateReport(
                checkedAtMs = System.currentTimeMillis(),
                appInstalledVersion = installedVer,
                appLatestVersion = latestVer,
                appRelease = appRelease,
                appUpdateAvailable = appIsNewer,
                pluginUpdates = pluginEntries,
            )
        }
    }

    internal fun isVersionNewer(candidate: String, installed: String): Boolean {
        val cParts = candidate.removePrefix("v").split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val iParts = installed.removePrefix("v").split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        if (cParts.isEmpty() || iParts.isEmpty()) return false
        val len = maxOf(cParts.size, iParts.size)
        for (idx in 0 until len) {
            val c = cParts.getOrElse(idx) { 0 }
            val i = iParts.getOrElse(idx) { 0 }
            if (c != i) return c > i
        }
        return false
    }

    fun downloadApk(
        context: Context,
        release: GitHubReleaseInfo,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): Result<File> = runCatching {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val outFile = File(dir, "Wayfinder-update.apk")
        val req = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", "Wayfinder-OneUI9")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Download failed (HTTP ${resp.code})")
            val body = resp.body ?: throw IOException("Empty response body")
            val total = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
            var done = 0L
            body.byteStream().use { input ->
                outFile.outputStream().buffered(64 * 1024).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
        }
        outFile
    }
}
