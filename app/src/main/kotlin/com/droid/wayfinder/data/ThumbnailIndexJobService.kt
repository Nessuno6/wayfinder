// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.app.job.JobScheduler
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * On-demand disk-backed low-resolution thumbnail cache for PDFs and RAW/DNG images.
 * Background indexing is delegated to the companion System Intelligence app.
 */
object MediaThumbnailCache {
    private const val DIR_NAME = "raw_thumbs"
    private const val MAX_CACHE_BYTES = 60L * 1024 * 1024 // 60 MB cap
    private const val LEGACY_INDEX_JOB_ID = 39107

    /** Cancels any leftover legacy overnight indexing job from earlier Wayfinder builds. */
    fun cancelLegacyIndexJob(context: Context) {
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            scheduler.cancel(LEGACY_INDEX_JOB_ID)
        }
    }

    fun cacheFileFor(context: Context, sourceFile: File, modifiedMs: Long): File {
        val dir = File(context.cacheDir, DIR_NAME)
        val key = "${sourceFile.absolutePath.hashCode().toUInt().toString(16)}_${sourceFile.length()}_$modifiedMs.jpg"
        return File(dir, key)
    }

    /** Instant O(1) lookup for an already-cached low-res thumbnail (null if not yet cached). */
    fun findCached(context: Context, sourceFile: File, modifiedMs: Long): File? {
        val f = cacheFileFor(context, sourceFile, modifiedMs)
        return f.takeIf { it.isFile && it.length() > 0L }
    }

    /**
     * Renders and caches page 0 of a local PDF onto a crisp white canvas using Android's built-in
     * [PdfRenderer]. Returns the cached JPEG thumbnail file, or null if the PDF is encrypted/corrupt.
     */
    fun getOrCreatePdfThumbnail(
        context: Context,
        sourceFile: File,
        modifiedMs: Long,
        targetPx: Int = 192,
    ): File? {
        findCached(context, sourceFile, modifiedMs)?.let { return it }
        val cached = cacheFileFor(context, sourceFile, modifiedMs)
        cached.parentFile?.mkdirs()
        return runCatching {
            ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return@runCatching null
                    renderer.openPage(0).use { page ->
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val scale = targetPx.toFloat() / max(pw, ph).toFloat()
                        val bmpW = (pw * scale).roundToInt().coerceIn(32, targetPx)
                        val bmpH = (ph * scale).roundToInt().coerceIn(32, targetPx)
                        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val tmp = File(cached.parentFile, "${cached.name}.tmp")
                            FileOutputStream(tmp).use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 78, out)
                                out.flush()
                            }
                            if (!tmp.renameTo(cached)) {
                                tmp.copyTo(cached, overwrite = true)
                                tmp.delete()
                            }
                            cached.takeIf { it.isFile && it.length() > 0L }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }.getOrNull()
    }

    /** Prunes oldest cached thumbnails if the cache exceeds [MAX_CACHE_BYTES]. */
    fun pruneIfNeeded(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, DIR_NAME)
            if (!dir.isDirectory) return
            val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
            var total = files.sumOf { it.length() }
            if (total <= MAX_CACHE_BYTES) return
            val target = (MAX_CACHE_BYTES * 0.75).toLong()
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= target) break
                val sz = f.length()
                if (f.delete()) total -= sz
            }
        }
    }
}
