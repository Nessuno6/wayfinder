// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

enum class StorageCategory(val label: String) {
    Video("Videos"),
    Image("Images"),
    Audio("Audio"),
    Document("Documents"),
    Archive("Archives"),
    Code("Code & Text"),
    Apk("APKs"),
    Other("Other"),
}

data class FolderUsage(
    val path: String,
    val name: String,
    val bytes: Long,
    val fileCount: Int,
)

data class StorageReport(
    val rootPath: String,
    val totalBytes: Long = 0L,
    val fileCount: Int = 0,
    val dirCount: Int = 0,
    val byCategory: Map<StorageCategory, Long> = emptyMap(),
    val topFolders: List<FolderUsage> = emptyList(),
    val largestFiles: List<FileEntry> = emptyList(),
    val scanning: Boolean = false,
)

/**
 * Pure recursive disk-usage analyzer for local folders (and any [FileSystem] via [analyze]).
 * Respects coroutine cancellation and [FsPath.MAX_DEPTH] and avoids following symlinks.
 */
object StorageAnalyzer {
    private const val MAX_LARGEST = 25
    private const val MAX_FOLDERS = 30

    fun classify(name: String): StorageCategory {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "mkv", "mov", "webm", "avi", "m4v", "wmv", "flv", "ts" -> StorageCategory.Video
            "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "svg", "dng", "raw", "avif" -> StorageCategory.Image
            "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "wma" -> StorageCategory.Audio
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "epub", "rtf", "csv" -> StorageCategory.Document
            "zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso", "img" -> StorageCategory.Archive
            "apk", "apks", "xapk", "aab" -> StorageCategory.Apk
            "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "cpp", "h", "hpp", "rs", "go", "sh", "md", "txt",
            "json", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf", "log", "html", "css", "sql", "gradle", "properties" -> StorageCategory.Code
            else -> StorageCategory.Other
        }
    }

    suspend fun analyzeLocal(
        rootPath: String,
        onProgress: (StorageReport) -> Unit = {},
    ): StorageReport {
        val root = File(rootPath)
        if (!root.isDirectory) return StorageReport(rootPath = rootPath, scanning = false)

        val categories = HashMap<StorageCategory, Long>()
        val largest = ArrayList<FileEntry>(MAX_LARGEST + 1)
        val topLevelMap = HashMap<String, Pair<Long, Int>>() // path -> (bytes, files)
        var totalBytes = 0L
        var fileCount = 0
        var dirCount = 0
        var lastEmit = 0L

        fun recordLargest(f: File, size: Long) {
            if (largest.size >= MAX_LARGEST && size <= largest.last().size) return
            val entry = FileEntry(
                path = f.path,
                name = f.name,
                isDir = false,
                size = size,
                modified = f.lastModified(),
                isHidden = f.isHidden || f.name.startsWith("."),
            )
            largest += entry
            largest.sortByDescending { it.size }
            if (largest.size > MAX_LARGEST) largest.removeAt(largest.lastIndex)
        }

        fun snapshot(scanning: Boolean): StorageReport {
            val folders = topLevelMap.entries
                .map { (p, v) -> FolderUsage(p, FsPath.name(p), v.first, v.second) }
                .sortedByDescending { it.bytes }
                .take(MAX_FOLDERS)
            return StorageReport(
                rootPath = rootPath,
                totalBytes = totalBytes,
                fileCount = fileCount,
                dirCount = dirCount,
                byCategory = categories.toMap(),
                topFolders = folders,
                largestFiles = largest.toList(),
                scanning = scanning,
            )
        }

        suspend fun walk(dir: File, topBucket: String?, depth: Int) {
            currentCoroutineContext().ensureActive()
            if (depth > FsPath.MAX_DEPTH) return
            val kids = dir.listFiles() ?: return
            for (child in kids) {
                currentCoroutineContext().ensureActive()
                if (FileInfo.isSymlink(child.path)) continue
                if (child.isDirectory) {
                    dirCount++
                    val bucket = topBucket ?: child.path
                    walk(child, bucket, depth + 1)
                } else {
                    val sz = child.length().coerceAtLeast(0L)
                    totalBytes += sz
                    fileCount++
                    val cat = classify(child.name)
                    categories[cat] = (categories[cat] ?: 0L) + sz
                    val bucket = topBucket ?: rootPath
                    val prev = topLevelMap[bucket]
                    topLevelMap[bucket] = ((prev?.first ?: 0L) + sz) to ((prev?.second ?: 0) + 1)
                    recordLargest(child, sz)
                }
                val now = System.currentTimeMillis()
                if (now - lastEmit > 150L) {
                    lastEmit = now
                    onProgress(snapshot(scanning = true))
                }
            }
        }

        onProgress(StorageReport(rootPath = rootPath, scanning = true))
        walk(root, topBucket = null, depth = 0)
        val finalReport = snapshot(scanning = false)
        onProgress(finalReport)
        return finalReport
    }
}
