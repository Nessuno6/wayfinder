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

    fun checkLatest(context: Context): Result<GitHubReleaseInfo> = runCatching {
        val installedMs = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(0L)
        val req = Request.Builder()
            .url(LATEST_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Wayfinder-OneUI9")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("GitHub API error (${resp.code})")
            val body = resp.body?.string().orEmpty()
            parseReleaseJson(body, installedMs) ?: throw IOException("No APK asset found in latest release")
        }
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
