// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs

enum class SyncMode(val label: String, val shortDesc: String) {
    Backup("One-Way Backup", "Copy new & updated files to destination without deleting extras"),
    Mirror("One-Way Mirror", "Make destination match source exactly (removes extra files in target)"),
    TwoWay("Two-Way Sync", "Keep both folders synced using newest modified timestamp"),
}

data class SyncProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val sourcePath: String,
    val targetPath: String,
    val mode: SyncMode = SyncMode.Backup,
    val ignoreHidden: Boolean = true,
    val lastSyncMs: Long = 0L,
    val lastSummary: String = "",
)

enum class SyncActionType(val badge: String) {
    CopyToTarget("→ Copy"),
    CopyToSource("← Copy"),
    DeleteFromTarget("✕ Delete"),
}

data class SyncPlanItem(
    val relativePath: String,
    val action: SyncActionType,
    val sizeBytes: Long,
)

data class SyncPlan(
    val items: List<SyncPlanItem>,
    val unchangedCount: Int,
    val totalCopyBytes: Long,
) {
    val copyToTargetCount: Int get() = items.count { it.action == SyncActionType.CopyToTarget }
    val copyToSourceCount: Int get() = items.count { it.action == SyncActionType.CopyToSource }
    val deleteCount: Int get() = items.count { it.action == SyncActionType.DeleteFromTarget }
    val isUpToDate: Boolean get() = items.isEmpty()
}

data class SyncProgress(
    val done: Int,
    val total: Int,
    val currentFile: String,
)

data class SyncResult(
    val copiedCount: Int,
    val deletedCount: Int,
    val failedCount: Int,
    val bytesTransferred: Long,
    val summary: String,
)

/**
 * Persistent JSON store for saved Folder Sync & Backup profiles (`filesDir/sync_profiles.json`).
 */
object SyncProfileStore {
    private const val FILE_NAME = "sync_profiles.json"

    fun loadAll(context: Context): List<SyncProfile> = runCatching {
        val f = File(context.filesDir, FILE_NAME)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText(Charsets.UTF_8))
        buildList {
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val modeName = j.optString("mode", SyncMode.Backup.name)
                val mode = SyncMode.entries.firstOrNull { it.name == modeName } ?: SyncMode.Backup
                add(
                    SyncProfile(
                        id = j.optString("id", UUID.randomUUID().toString()),
                        name = j.optString("name", "Sync Pair"),
                        sourcePath = j.optString("sourcePath", ""),
                        targetPath = j.optString("targetPath", ""),
                        mode = mode,
                        ignoreHidden = j.optBoolean("ignoreHidden", true),
                        lastSyncMs = j.optLong("lastSyncMs", 0L),
                        lastSummary = j.optString("lastSummary", ""),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    fun saveAll(context: Context, profiles: List<SyncProfile>) {
        runCatching {
            val arr = JSONArray()
            profiles.forEach { p ->
                arr.put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("sourcePath", p.sourcePath)
                        put("targetPath", p.targetPath)
                        put("mode", p.mode.name)
                        put("ignoreHidden", p.ignoreHidden)
                        put("lastSyncMs", p.lastSyncMs)
                        put("lastSummary", p.lastSummary)
                    },
                )
            }
            File(context.filesDir, FILE_NAME).writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    fun upsert(context: Context, profile: SyncProfile): List<SyncProfile> {
        val existing = loadAll(context).toMutableList()
        val idx = existing.indexOfFirst { it.id == profile.id }
        if (idx >= 0) existing[idx] = profile else existing.add(0, profile)
        saveAll(context, existing)
        return existing
    }

    fun delete(context: Context, profileId: String): List<SyncProfile> {
        val next = loadAll(context).filterNot { it.id == profileId }
        saveAll(context, next)
        return next
    }
}

/**
 * Pure-Kotlin Folder Sync & Backup engine supporting One-Way Backup, One-Way Mirror, and Two-Way Sync
 * with dry-run planning, 2-second FAT32/exFAT timestamp tolerance, hidden-file filtering, and live progress.
 */
object FolderSyncEngine {
    // FAT32 / exFAT / SMB timestamps have up to 2-second granularity.
    private const val TIMESTAMP_TOLERANCE_MS = 2_000L

    private data class FileMeta(val file: File, val size: Long, val modifiedMs: Long)

    private fun indexFolder(root: File, ignoreHidden: Boolean): Map<String, FileMeta> {
        if (!root.isDirectory) return emptyMap()
        val out = LinkedHashMap<String, FileMeta>(256)
        val rootPath = root.absolutePath.trimEnd(File.separatorChar)

        fun walk(dir: File) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (ignoreHidden && child.name.startsWith('.')) continue
                if (child.isDirectory) {
                    walk(child)
                } else if (child.isFile) {
                    val rel = child.absolutePath
                        .removePrefix(rootPath)
                        .trimStart(File.separatorChar)
                        .replace(File.separatorChar, '/')
                    if (rel.isNotEmpty()) {
                        out[rel] = FileMeta(child, child.length(), child.lastModified())
                    }
                }
            }
        }
        walk(root)
        return out
    }

    /**
     * Computes a dry-run [SyncPlan] comparing [profile.sourcePath] and [profile.targetPath]
     * without modifying any files on disk.
     */
    fun buildPlan(profile: SyncProfile): Result<SyncPlan> = runCatching {
        val srcDir = File(profile.sourcePath)
        val dstDir = File(profile.targetPath)
        require(srcDir.isDirectory) { "Source folder does not exist: ${profile.sourcePath}" }
        require(srcDir.canonicalPath != dstDir.canonicalPath) { "Source and destination folders must be different" }
        require(
            !dstDir.canonicalPath.startsWith(srcDir.canonicalPath + File.separator) &&
                !srcDir.canonicalPath.startsWith(dstDir.canonicalPath + File.separator),
        ) { "Source and destination folders cannot be nested inside each other" }

        val srcMap = indexFolder(srcDir, profile.ignoreHidden)
        val dstMap = if (dstDir.isDirectory) indexFolder(dstDir, profile.ignoreHidden) else emptyMap()

        val items = mutableListOf<SyncPlanItem>()
        var unchanged = 0
        var copyBytes = 0L

        for ((rel, sMeta) in srcMap) {
            val dMeta = dstMap[rel]
            if (dMeta == null) {
                items.add(SyncPlanItem(rel, SyncActionType.CopyToTarget, sMeta.size))
                copyBytes += sMeta.size
            } else {
                val sameSize = sMeta.size == dMeta.size
                val timeDiff = sMeta.modifiedMs - dMeta.modifiedMs
                val sameTime = abs(timeDiff) <= TIMESTAMP_TOLERANCE_MS
                when (profile.mode) {
                    SyncMode.Backup, SyncMode.Mirror -> {
                        if (!sameSize || timeDiff > TIMESTAMP_TOLERANCE_MS) {
                            items.add(SyncPlanItem(rel, SyncActionType.CopyToTarget, sMeta.size))
                            copyBytes += sMeta.size
                        } else {
                            unchanged++
                        }
                    }
                    SyncMode.TwoWay -> {
                        when {
                            sameSize && sameTime -> unchanged++
                            timeDiff > TIMESTAMP_TOLERANCE_MS -> {
                                items.add(SyncPlanItem(rel, SyncActionType.CopyToTarget, sMeta.size))
                                copyBytes += sMeta.size
                            }
                            timeDiff < -TIMESTAMP_TOLERANCE_MS -> {
                                items.add(SyncPlanItem(rel, SyncActionType.CopyToSource, dMeta.size))
                                copyBytes += dMeta.size
                            }
                            else -> {
                                // Same timestamp within tolerance, different size -> prefer source
                                items.add(SyncPlanItem(rel, SyncActionType.CopyToTarget, sMeta.size))
                                copyBytes += sMeta.size
                            }
                        }
                    }
                }
            }
        }

        // Handle files that exist ONLY in destination
        for ((rel, dMeta) in dstMap) {
            if (srcMap.containsKey(rel)) continue
            when (profile.mode) {
                SyncMode.Backup -> unchanged++
                SyncMode.Mirror -> items.add(SyncPlanItem(rel, SyncActionType.DeleteFromTarget, dMeta.size))
                SyncMode.TwoWay -> {
                    items.add(SyncPlanItem(rel, SyncActionType.CopyToSource, dMeta.size))
                    copyBytes += dMeta.size
                }
            }
        }

        items.sortWith(compareBy<SyncPlanItem> { it.action.ordinal }.thenBy { it.relativePath })
        SyncPlan(items = items, unchangedCount = unchanged, totalCopyBytes = copyBytes)
    }

    /**
     * Executes a computed [SyncPlan] with live progress reporting and timestamp preservation.
     */
    fun executePlan(
        profile: SyncProfile,
        plan: SyncPlan,
        onProgress: (SyncProgress) -> Unit = {},
    ): SyncResult {
        val srcRoot = File(profile.sourcePath)
        val dstRoot = File(profile.targetPath).apply { if (!exists()) mkdirs() }

        var copied = 0
        var deleted = 0
        var failed = 0
        var bytes = 0L
        val total = plan.items.size

        plan.items.forEachIndexed { idx, item ->
            onProgress(SyncProgress(done = idx, total = total, currentFile = item.relativePath))
            val ok = runCatching {
                when (item.action) {
                    SyncActionType.CopyToTarget -> {
                        val s = File(srcRoot, item.relativePath)
                        val d = File(dstRoot, item.relativePath)
                        copyFilePreservingTimestamp(s, d)
                        copied++
                        bytes += item.sizeBytes
                    }
                    SyncActionType.CopyToSource -> {
                        val s = File(dstRoot, item.relativePath)
                        val d = File(srcRoot, item.relativePath)
                        copyFilePreservingTimestamp(s, d)
                        copied++
                        bytes += item.sizeBytes
                    }
                    SyncActionType.DeleteFromTarget -> {
                        val target = File(dstRoot, item.relativePath)
                        if (target.exists() && target.delete()) {
                            deleted++
                            pruneEmptyParentDirs(target.parentFile, dstRoot)
                        }
                    }
                }
            }.isSuccess
            if (!ok) failed++
        }

        onProgress(SyncProgress(done = total, total = total, currentFile = "Done"))

        val summary = buildString {
            if (copied == 0 && deleted == 0 && failed == 0) {
                append("Already up to date")
            } else {
                val parts = mutableListOf<String>()
                if (copied > 0) parts.add("$copied copied (${formatSize(bytes)})")
                if (deleted > 0) parts.add("$deleted removed")
                if (failed > 0) parts.add("$failed failed")
                append(parts.joinToString(" · "))
            }
        }
        return SyncResult(copied, deleted, failed, bytes, summary)
    }

    private fun copyFilePreservingTimestamp(src: File, dst: File) {
        dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmp = File(dst.parentFile, ".${dst.name}.wf_sync_tmp")
        FileInputStream(src).use { input ->
            FileOutputStream(tmp).use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                }
                output.flush()
            }
        }
        tmp.setLastModified(src.lastModified())
        if (dst.exists()) dst.delete()
        if (!tmp.renameTo(dst)) {
            tmp.copyTo(dst, overwrite = true)
            tmp.delete()
        }
        dst.setLastModified(src.lastModified())
    }

    private fun pruneEmptyParentDirs(dir: File?, stopAt: File) {
        var cur = dir
        val stopCanonical = runCatching { stopAt.canonicalPath }.getOrDefault(stopAt.absolutePath)
        while (cur != null) {
            val curCanonical = runCatching { cur.canonicalPath }.getOrDefault(cur.absolutePath)
            if (curCanonical == stopCanonical) break
            val list = cur.list()
            if (list != null && list.isEmpty()) {
                cur.delete()
                cur = cur.parentFile
            } else {
                break
            }
        }
    }
}
