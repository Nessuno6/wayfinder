// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale

/**
 * File description metadata produced by the companion **System Intelligence** app
 * (`com.nessuno6.systemintelligence`) via its `IndexedFilesProvider`.
 */
data class IndexedFileDescription(
    val path: String,
    val relativePath: String,
    val summary: String,
    val bodyText: String = "",
    val people: List<String> = emptyList(),
    val tags: String = "",
    val itemType: String = "FILE",
)

/** Snapshot of System Intelligence availability, permission, and index status. */
data class SystemIntelligenceStatus(
    val installed: Boolean = false,
    val permissionGranted: Boolean = false,
    val accessLocked: Boolean = false,
    val totalIndexedItems: Int = 0,
    val lastRunSummary: String = "",
)

/**
 * Result of fetching indexed file descriptions from System Intelligence.
 */
data class SystemIntelligenceFetchResult(
    val descriptions: Map<String, IndexedFileDescription> = emptyMap(),
    val accessLocked: Boolean = false,
)

/**
 * Client bridge to the companion **System Intelligence** app (`com.nessuno6.systemintelligence`).
 *
 * Wayfinder delegates all background file/media indexing to System Intelligence and reads
 * back concise, Samsung My Files–style file descriptions and semantic search hits over its
 * `IndexedFilesProvider` guarded by [PERMISSION_ACCESS_INDEXED_FILES].
 */
object SystemIntelligenceBridge {
    const val PACKAGE_NAME = "com.nessuno6.systemintelligence"
    const val AUTHORITY = "com.nessuno6.systemintelligence.provider"
    const val PERMISSION_ACCESS_INDEXED_FILES =
        "com.nessuno6.systemintelligence.permission.ACCESS_INDEXED_FILES"

    private const val MAX_SUMMARY_CHARS = 110
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val PEOPLE_SEGMENT_REGEX = Regex("""\|\s*people:\s*(.+)$""", RegexOption.IGNORE_CASE)

    fun isInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(PACKAGE_NAME, 0)
        true
    }.getOrDefault(false)

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION_ACCESS_INDEXED_FILES) ==
            PackageManager.PERMISSION_GRANTED

    /** Launches the companion System Intelligence app (e.g. so the user can approve Wayfinder in Zero-Trust settings). */
    fun launchCompanionApp(context: Context): Boolean = runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return false
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    /** Queries summary statistics from System Intelligence, detecting if external access is locked. */
    fun queryStatus(context: Context): SystemIntelligenceStatus {
        val installed = isInstalled(context)
        if (!installed) return SystemIntelligenceStatus(installed = false)
        val granted = hasPermission(context)
        if (!granted) return SystemIntelligenceStatus(installed = true, permissionGranted = false)

        val uri = Uri.parse("content://$AUTHORITY/stats")
        return try {
            var total = 0
            var summary = ""
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val totalIdx = c.getColumnIndex("total_items")
                    val sumIdx = c.getColumnIndex("last_run_summary")
                    if (totalIdx >= 0) total = c.getInt(totalIdx)
                    if (sumIdx >= 0) summary = c.getString(sumIdx).orEmpty()
                }
            }
            SystemIntelligenceStatus(
                installed = true,
                permissionGranted = true,
                accessLocked = false,
                totalIndexedItems = total,
                lastRunSummary = summary,
            )
        } catch (_: SecurityException) {
            SystemIntelligenceStatus(
                installed = true,
                permissionGranted = true,
                accessLocked = true,
            )
        } catch (_: Exception) {
            SystemIntelligenceStatus(
                installed = true,
                permissionGranted = true,
                accessLocked = false,
            )
        }
    }

    /**
     * Fetches indexed descriptions for files, photos, and videos from System Intelligence.
     * Returned map is keyed by normalized absolute local path (e.g. `/storage/emulated/0/Documents/report.pdf`).
     */
    fun fetchDescriptions(
        context: Context,
        primaryRoot: String,
        limitPerType: Int = 500,
    ): SystemIntelligenceFetchResult {
        if (!isInstalled(context) || !hasPermission(context)) {
            return SystemIntelligenceFetchResult()
        }
        val out = LinkedHashMap<String, IndexedFileDescription>()
        val types = listOf("FILE", "PHOTO", "VIDEO")
        for (type in types) {
            val uri = Uri.parse("content://$AUTHORITY/items").buildUpon()
                .appendQueryParameter("type", type)
                .appendQueryParameter("limit", limitPerType.coerceIn(1, 500).toString())
                .build()
            try {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    readDescriptionsFromCursor(c, primaryRoot, out)
                }
            } catch (_: SecurityException) {
                return SystemIntelligenceFetchResult(descriptions = out, accessLocked = true)
            } catch (_: Exception) {
                // Ignore transient provider failures for individual types.
            }
        }
        return SystemIntelligenceFetchResult(descriptions = out, accessLocked = false)
    }

    /**
     * Queries System Intelligence's hybrid semantic + keyword index for [query], returning matching
     * file descriptions resolved to normalized absolute local paths.
     */
    fun searchIndexedFiles(
        context: Context,
        query: String,
        primaryRoot: String,
        limit: Int = 60,
    ): List<IndexedFileDescription> {
        val trimmed = query.trim()
        if (trimmed.length < 2 || !isInstalled(context) || !hasPermission(context)) return emptyList()
        val uri = Uri.parse("content://$AUTHORITY/search").buildUpon()
            .appendQueryParameter("q", trimmed)
            .appendQueryParameter("semantic", "true")
            .appendQueryParameter("limit", limit.coerceIn(1, 200).toString())
            .build()
        val out = LinkedHashMap<String, IndexedFileDescription>()
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                readDescriptionsFromCursor(c, primaryRoot, out)
            }
            out.values.toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Queries `content://com.nessuno6.systemintelligence.provider/describe?path=...&ai=true`
     * to fetch (or generate on-device via System Intelligence's `FileDescriptionEngine`)
     * the `short_description` for a single local file.
     */
    fun describeFile(
        context: Context,
        absolutePath: String,
        primaryRoot: String,
        preferAi: Boolean = true,
    ): IndexedFileDescription? {
        if (!isInstalled(context) || !hasPermission(context)) return null
        val relPath = toRelativePath(absolutePath, primaryRoot) ?: return null
        val uri = Uri.parse("content://$AUTHORITY/describe").buildUpon()
            .appendQueryParameter("path", relPath)
            .appendQueryParameter("ai", preferAi.toString())
            .build()
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return null
                val typeIdx = c.getColumnIndex("type")
                val descIdx = c.getColumnIndex("short_description")
                val tagsIdx = c.getColumnIndex("tags")
                val pathIdx = c.getColumnIndex("path")
                val desc = if (descIdx >= 0) c.getString(descIdx).orEmpty().trim() else ""
                if (desc.isEmpty()) return null
                val tags = if (tagsIdx >= 0) c.getString(tagsIdx).orEmpty() else ""
                val type = if (typeIdx >= 0) c.getString(typeIdx).orEmpty().ifBlank { "FILE" } else "FILE"
                val rawPath = if (pathIdx >= 0) c.getString(pathIdx).orEmpty().ifBlank { relPath } else relPath
                val normAbs = FsPath.normalize(absolutePath.replace('\\', '/'))
                IndexedFileDescription(
                    path = normAbs,
                    relativePath = rawPath.trimStart('/'),
                    summary = desc,
                    people = parsePeople(tags),
                    tags = tags,
                    itemType = type.uppercase(Locale.ROOT),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Converts an absolute local path under [primaryRoot] to the relative path expected by `IndexedFilesProvider`. */
    internal fun toRelativePath(absolutePath: String, primaryRoot: String): String? {
        val normAbs = FsPath.normalize(absolutePath.replace('\\', '/'))
        val normRoot = FsPath.normalize(primaryRoot.replace('\\', '/')).trimEnd('/')
        if (normAbs.isEmpty() || !FsPath.isLocalFile(normAbs)) return null
        if (normAbs == normRoot || !normAbs.startsWith("$normRoot/")) return null
        return normAbs.removePrefix("$normRoot/").takeIf { it.isNotBlank() }
    }

    private fun readDescriptionsFromCursor(
        cursor: android.database.Cursor,
        primaryRoot: String,
        out: MutableMap<String, IndexedFileDescription>,
    ) {
        val typeIdx = cursor.getColumnIndex("type")
        val titleIdx = cursor.getColumnIndex("title")
        val subIdx = cursor.getColumnIndex("subtitle")
        val shortDescIdx = cursor.getColumnIndex("short_description")
        val bodyIdx = cursor.getColumnIndex("body_text")
        val tagsIdx = cursor.getColumnIndex("tags")
        val pathIdx = cursor.getColumnIndex("path")

        while (cursor.moveToNext()) {
            val type = if (typeIdx >= 0) cursor.getString(typeIdx).orEmpty() else "FILE"
            if (!type.equals("FILE", ignoreCase = true) &&
                !type.equals("PHOTO", ignoreCase = true) &&
                !type.equals("VIDEO", ignoreCase = true)
            ) {
                continue
            }
            val title = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty() else ""
            val rawSubtitle = if (subIdx >= 0) cursor.getString(subIdx).orEmpty() else ""
            val providerShortDesc = if (shortDescIdx >= 0) cursor.getString(shortDescIdx).orEmpty().trim() else ""
            val bodyText = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
            val tags = if (tagsIdx >= 0) cursor.getString(tagsIdx).orEmpty() else ""
            val rawPath = if (pathIdx >= 0) cursor.getString(pathIdx).orEmpty() else ""

            val absPath = resolveAbsolutePath(rawPath, primaryRoot) ?: continue
            val people = parsePeople(tags)
            val summary = providerShortDesc.ifBlank {
                formatDescription(
                    itemType = type,
                    title = title,
                    rawSubtitle = rawSubtitle,
                    bodyText = bodyText,
                    tags = tags,
                    people = people,
                )
            }
            if (summary.isBlank()) continue

            out[absPath] = IndexedFileDescription(
                path = absPath,
                relativePath = rawPath.trimStart('/'),
                summary = summary,
                bodyText = bodyText.trim(),
                people = people,
                tags = tags,
                itemType = type.uppercase(Locale.ROOT),
            )
        }
    }

    /** Resolves System Intelligence's relative `path` (e.g. `Documents/report.pdf`) to a normalized absolute path. */
    internal fun resolveAbsolutePath(rawPath: String, primaryRoot: String): String? {
        val trimmed = rawPath.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed.contains('\u0000')) return null
        val normRoot = FsPath.normalize(primaryRoot.replace('\\', '/'))
        val combined = if (trimmed.startsWith("/")) {
            trimmed
        } else {
            "${normRoot.trimEnd('/')}/${trimmed.trimStart('/')}"
        }
        val norm = FsPath.normalize(combined)
        return norm.takeIf { FsPath.isLocalFile(it) }
    }

    /** Extracts person names from System Intelligence's `tags` field (`... | people: Alice, Bob`). */
    internal fun parsePeople(tags: String): List<String> {
        val match = PEOPLE_SEGMENT_REGEX.find(tags) ?: return emptyList()
        return match.groupValues[1]
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * Builds a concise, Samsung My Files–style single-line description from System Intelligence's
     * indexed fields (`body_text`, `people`, `tags`, `subtitle`).
     */
    internal fun formatDescription(
        itemType: String,
        title: String,
        rawSubtitle: String,
        bodyText: String,
        tags: String,
        people: List<String> = parsePeople(tags),
    ): String {
        val cleanBody = collapseSnippet(bodyText, MAX_SUMMARY_CHARS)
        val isPhoto = itemType.equals("PHOTO", ignoreCase = true)
        val isVideo = itemType.equals("VIDEO", ignoreCase = true)
        val isScreenshot = tags.contains("screenshot", ignoreCase = true)
        val isGeotagged = tags.contains("geotagged", ignoreCase = true)

        val parts = ArrayList<String>(3)
        if (people.isNotEmpty()) {
            val label = if (people.size <= 3) people.joinToString(", ")
            else people.take(2).joinToString(", ") + " +${people.size - 2}"
            parts += label
        }

        if (cleanBody.isNotEmpty()) {
            if (isPhoto) {
                if (isScreenshot && parts.isEmpty()) parts += "Screenshot"
                parts += "\"$cleanBody\""
            } else {
                parts += cleanBody
            }
            return truncateClean(parts.joinToString(" · "), MAX_SUMMARY_CHARS)
        }

        // No extracted text/OCR body: distill useful metadata (camera, duration, screenshot, location).
        if (isPhoto) {
            if (isScreenshot) parts += "Screenshot"
            val subParts = rawSubtitle.split("•").map { it.trim() }.filter { it.isNotEmpty() }
            // PhotoVideoIndexer subtitle format: "Bucket • yyyy-MM-dd • CameraModel"
            val camera = subParts.getOrNull(2)
            val bucket = subParts.getOrNull(0)
            if (!camera.isNullOrBlank()) parts += camera
            else if (!bucket.isNullOrBlank() && !bucket.equals(title, ignoreCase = true) && parts.isEmpty()) parts += bucket
            if (isGeotagged) parts += "Location tagged"
        } else if (isVideo) {
            val subParts = rawSubtitle.split("•").map { it.trim() }.filter { it.isNotEmpty() }
            // PhotoVideoIndexer video subtitle format: "Bucket • yyyy-MM-dd • duration"
            subParts.forEach { p ->
                if (!p.matches(Regex("""\d{4}-\d{2}-\d{2}"""))) parts += p
            }
        } else {
            // FILE without extracted text: only show subtitle if it has meaningful info beyond filename
            val subParts = rawSubtitle.split("•").map { it.trim() }.filter { it.isNotEmpty() }
            if (subParts.isNotEmpty()) parts += subParts.joinToString(" · ")
        }

        return truncateClean(parts.distinct().joinToString(" · "), MAX_SUMMARY_CHARS)
    }

    private fun collapseSnippet(raw: String, maxChars: Int): String {
        val collapsed = WHITESPACE_REGEX.replace(raw.trim(), " ")
        if (collapsed.isEmpty()) return ""
        return truncateClean(collapsed, maxChars)
    }

    private fun truncateClean(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val cut = text.substring(0, maxChars - 1)
        val lastSpace = cut.lastIndexOf(' ')
        val trimmed = if (lastSpace >= maxChars / 2) cut.substring(0, lastSpace) else cut
        return trimmed.trimEnd('.', ',', ';', ':') + "…"
    }
}
