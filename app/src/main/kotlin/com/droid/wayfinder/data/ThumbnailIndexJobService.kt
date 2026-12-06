// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Environment
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Disk-backed low-resolution (128px) thumbnail cache populated both on-demand and overnight
 * while charging & idle by [ThumbnailIndexJobService].
 */
object MediaThumbnailCache {
    private const val DIR_NAME = "raw_thumbs"
    private const val MAX_CACHE_BYTES = 60L * 1024 * 1024 // 60 MB cap

    fun cacheFileFor(context: Context, sourceFile: File, modifiedMs: Long): File {
        val dir = File(context.cacheDir, DIR_NAME)
        val key = "${sourceFile.absolutePath.hashCode().toUInt().toString(16)}_${sourceFile.length()}_$modifiedMs.jpg"
        return File(dir, key)
    }

    /** Instant O(1) lookup for an already-indexed low-res thumbnail (null if not yet cached). */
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

/**
 * Battery-friendly background thumbnail indexer scheduled via Android [JobScheduler]:
 * runs once every 24 hours ONLY while the device is **charging** and **idle** (overnight),
 * pre-generating fast 128px JPEG thumbnails for photos & RAW/DNG files across shared storage.
 */
class ThumbnailIndexJobService : JobService() {
    companion object {
        private const val JOB_ID = 39107

        fun scheduleOvernight(context: Context) {
            runCatching {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                if (scheduler.getPendingJob(JOB_ID) != null) return
                val job = JobInfo.Builder(JOB_ID, ComponentName(context, ThumbnailIndexJobService::class.java))
                    .setRequiresCharging(true)
                    .setRequiresDeviceIdle(true)
                    .setPeriodic(TimeUnit.HOURS.toMillis(24))
                    .build()
                scheduler.schedule(job)
            }
        }
    }

    private var scope: CoroutineScope? = null
    private var workJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)) {
            return false
        }
        val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = jobScope
        workJob = jobScope.launch {
            try {
                indexStorageThumbnails()
                MediaThumbnailCache.pruneIfNeeded(applicationContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        workJob?.cancel()
        scope?.cancel()
        workJob = null
        scope = null
        // Reschedule for the next idle+charging window if interrupted (e.g. user woke/unplugged device).
        return true
    }

    private suspend fun indexStorageThumbnails() {
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: return
        val rootsToScan = listOf(
            File(root, "DCIM"),
            File(root, "Pictures"),
            File(root, "Documents"),
            File(root, "Download"),
        ).filter { it.isDirectory }

        var processed = 0
        val maxPerRun = 2500
        for (dir in rootsToScan) {
            for (file in dir.walkTopDown().maxDepth(5)) {
                if (scope?.isActive != true || processed >= maxPerRun) return
                if (!file.isFile || file.name.startsWith('.')) continue
                val isPdf = file.extension.equals("pdf", ignoreCase = true)
                val isPhoto = !isPdf && PhotoFormatEngine.isSupportedPhoto(file.name)
                if (!isPdf && !isPhoto) continue
                val mod = file.lastModified()
                if (MediaThumbnailCache.findCached(applicationContext, file, mod) != null) continue
                runCatching {
                    if (isPdf) {
                        MediaThumbnailCache.getOrCreatePdfThumbnail(
                            context = applicationContext,
                            sourceFile = file,
                            modifiedMs = mod,
                            targetPx = 192,
                        )
                    } else {
                        PhotoFormatEngine.getOrCreateLowResThumbnail(
                            context = applicationContext,
                            sourceFile = file,
                            modifiedMs = mod,
                            targetPx = 128,
                        )
                    }
                }
                processed++
            }
        }
    }
}
