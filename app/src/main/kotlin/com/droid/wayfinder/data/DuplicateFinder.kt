// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

data class DuplicateGroup(
    val sha256: String,
    val fileSize: Long,
    /** Sorted newest-first so index 0 is the copy kept by "Clean duplicates". */
    val files: List<File>,
) {
    val reclaimableBytes: Long get() = fileSize * (files.size - 1).coerceAtLeast(0)
}

data class DuplicateScanResult(
    val groups: List<DuplicateGroup> = emptyList(),
    val scanning: Boolean = false,
    val scannedFiles: Int = 0,
) {
    val totalReclaimableBytes: Long get() = groups.sumOf { it.reclaimableBytes }
    val duplicateFileCount: Int get() = groups.sumOf { (it.files.size - 1).coerceAtLeast(0) }
}

/**
 * Fast 3-stage exact duplicate file finder:
 * 1. Group regular files by exact byte size (eliminates ~95% of files in O(1) without reading disk).
 * 2. Compute a quick 64 KB head+tail fingerprint for size collisions.
 * 3. Verify exact duplicates via full SHA-256 hash.
 */
object DuplicateFinder {
    private const val MIN_SIZE_BYTES = 1024L // skip tiny < 1 KB metadata/empty files
    private const val QUICK_SAMPLE_BYTES = 32 * 1024

    suspend fun findDuplicates(
        rootPath: String,
        onProgress: (DuplicateScanResult) -> Unit = {},
    ): DuplicateScanResult {
        val root = File(rootPath)
        if (!root.isDirectory) return DuplicateScanResult()

        // Stage 1: Group by exact byte length
        val bySize = HashMap<Long, MutableList<File>>()
        var scanned = 0
        for (f in root.walkTopDown().onEnter { !it.name.startsWith('.') && it.name != "Android" }) {
            currentCoroutineContext().ensureActive()
            if (!f.isFile || f.name.startsWith('.')) continue
            val sz = f.length()
            if (sz < MIN_SIZE_BYTES) continue
            bySize.getOrPut(sz) { mutableListOf() }.add(f)
            scanned++
            if (scanned % 400 == 0) {
                onProgress(DuplicateScanResult(scanning = true, scannedFiles = scanned))
            }
        }

        // Stage 2: Quick head+tail digest for size collisions
        val byQuick = HashMap<String, MutableList<File>>()
        for ((sz, bucket) in bySize) {
            if (bucket.size < 2) continue
            for (f in bucket) {
                currentCoroutineContext().ensureActive()
                val q = quickDigest(f, sz) ?: continue
                byQuick.getOrPut("$sz:$q") { mutableListOf() }.add(f)
            }
        }

        // Stage 3: Full SHA-256 verification
        val bySha = HashMap<String, MutableList<File>>()
        for (bucket in byQuick.values) {
            if (bucket.size < 2) continue
            for (f in bucket) {
                currentCoroutineContext().ensureActive()
                val sha = fullSha256(f) ?: continue
                bySha.getOrPut(sha) { mutableListOf() }.add(f)
            }
        }

        val groups = bySha.entries
            .filter { it.value.size >= 2 }
            .map { (sha, files) ->
                val sorted = files.sortedByDescending { it.lastModified() }
                DuplicateGroup(sha256 = sha, fileSize = sorted.first().length(), files = sorted)
            }
            .sortedByDescending { it.reclaimableBytes }

        val finalRes = DuplicateScanResult(groups = groups, scanning = false, scannedFiles = scanned)
        onProgress(finalRes)
        return finalRes
    }

    /** Deletes redundant copies in [groups] (always keeping the newest copy at index 0). Returns (deletedCount, freedBytes). */
    fun cleanDuplicates(groups: List<DuplicateGroup>): Pair<Int, Long> {
        var count = 0
        var freed = 0L
        for (g in groups) {
            for (dup in g.files.drop(1)) {
                val sz = dup.length()
                if (runCatching { dup.delete() }.getOrDefault(false)) {
                    count++
                    freed += sz
                }
            }
        }
        return count to freed
    }

    private fun quickDigest(file: File, size: Long): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(QUICK_SAMPLE_BYTES)
            val headRead = raf.read(buf, 0, minOf(size, QUICK_SAMPLE_BYTES.toLong()).toInt())
            if (headRead > 0) md.update(buf, 0, headRead)
            if (size > QUICK_SAMPLE_BYTES) {
                raf.seek((size - QUICK_SAMPLE_BYTES).coerceAtLeast(0L))
                val tailRead = raf.read(buf, 0, QUICK_SAMPLE_BYTES)
                if (tailRead > 0) md.update(buf, 0, tailRead)
            }
        }
        md.digest().take(12).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun fullSha256(file: File): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}
