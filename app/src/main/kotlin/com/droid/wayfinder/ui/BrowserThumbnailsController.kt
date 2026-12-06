// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FileKind
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.MediaPreviewSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Manages thumbnail eligibility and disk-cached decoding/downloading for local and remote media files. */
internal class BrowserThumbnailsController(private val vm: BrowserViewModel) {

    /** Bounds parallel downloads so scrolling a big SMB/NAS grid doesn't open dozens of streams at once. */
    private val thumbSlots = Semaphore(3)
    private val thumbLocks = ConcurrentHashMap<String, Mutex>()

    fun cacheKeyFor(path: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    /** True if [e] can get an image/video/PDF thumbnail (local files and network/cloud media). */
    fun canThumbnail(e: FileEntry): Boolean {
        if (e.isDir || e.isLink || e.isServer || e.isShare) return false
        if (e.kind == FileKind.Pdf) {
            return FsPath.isLocalFile(e.path) && (e.mode == 0 || FileInfo.typeChar(e.mode) == '-')
        }
        if (e.kind != FileKind.Image && e.kind != FileKind.Video) return false
        if (FsPath.isLocalFile(e.path)) {
            return e.mode == 0 || FileInfo.typeChar(e.mode) == '-'
        }
        if (!FsPath.isRemote(e.path) || FsPath.isZip(e.path) || FsPath.isPhone(e.path)) return false
        return e.kind == FileKind.Video || e.size <= BrowserViewModel.REMOTE_THUMB_MAX_IMAGE_BYTES
    }

    /**
     * Local file to decode a thumbnail/preview from. Local files are used after verifying regular-file
     * and non-private path safety; network and cloud files are cached under `cacheDir/thumbs`.
     */
    suspend fun thumbnailSource(e: FileEntry): File? {
        if (!canThumbnail(e)) return null
        return withContext(Dispatchers.IO) {
            if (FsPath.isLocalFile(e.path)) {
                val local = File(e.path).takeIf { vm.isSafeLocalRegularFile(e) } ?: return@withContext null
                // Instant O(1) hit if pre-indexed overnight while charging & idle
                com.droid.wayfinder.data.MediaThumbnailCache.findCached(vm.app, local, e.modified)?.let { return@withContext it }
                if (e.kind == FileKind.Pdf) {
                    return@withContext thumbSlots.withPermit {
                        com.droid.wayfinder.data.MediaThumbnailCache.getOrCreatePdfThumbnail(
                            context = vm.app,
                            sourceFile = local,
                            modifiedMs = e.modified,
                            targetPx = 192,
                        )
                    }
                }
                if (com.droid.wayfinder.data.PhotoFormatEngine.isRawPhoto(e.name)) {
                    return@withContext thumbSlots.withPermit {
                        com.droid.wayfinder.data.PhotoFormatEngine.getOrCreateLowResThumbnail(
                            context = vm.app,
                            sourceFile = local,
                            modifiedMs = e.modified,
                            targetPx = 128,
                        )
                    }
                }
                return@withContext local
            }
            val ext = e.extension.lowercase().filter { it.isLetterOrDigit() }.take(8).ifEmpty { "bin" }
            val dir = File(vm.app.cacheDir, BrowserViewModel.THUMBS_DIR)
            val target = File(dir, "${cacheKeyFor("${e.path}|${e.size}|${e.modified}")}.$ext")
            if (target.length() > 0) return@withContext target
            val lock = thumbLocks.getOrPut(target.name) { Mutex() }
            lock.withLock {
                if (target.length() > 0) return@withLock target
                thumbSlots.withPermit {
                    runCatching {
                        dir.mkdirs()
                        val limit = if (e.kind == FileKind.Video) {
                            BrowserViewModel.REMOTE_THUMB_VIDEO_PREFIX_BYTES
                        } else {
                            BrowserViewModel.REMOTE_THUMB_MAX_IMAGE_BYTES
                        }
                        val tmp = File(dir, "${target.name}.part")
                        try {
                            val canUseCloudThumb = e.kind == FileKind.Image &&
                                !MediaPreviewSupport.isAnimatedImageExtension(e.extension)
                            val fetchedCloudThumb = canUseCloudThumb && (
                                (FsPath.isOneDrive(e.path) && vm.onedrive.downloadThumbnailToFile(e.path, tmp)) ||
                                    (FsPath.isDropbox(e.path) && vm.dropbox.downloadThumbnailToFile(e.path, tmp))
                                )
                            if (!fetchedCloudThumb) {
                                vm.repo.fs(e.path).openInput(e.path).use { inp ->
                                    tmp.outputStream().use { out ->
                                        val buf = ByteArray(64 * 1024)
                                        var total = 0L
                                        while (total < limit) {
                                            currentCoroutineContext().ensureActive()
                                            val n = inp.read(buf, 0, minOf(buf.size.toLong(), limit - total).toInt())
                                            if (n < 0) break
                                            out.write(buf, 0, n)
                                            total += n
                                        }
                                    }
                                }
                            }
                            if (tmp.length() > 0 && tmp.renameTo(target)) target else null
                        } finally {
                            tmp.delete()
                        }
                    }.getOrNull()
                }
            }
        }
    }
}
