// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

enum class PhotoExportFormat(val label: String, val ext: String, val mimeType: String) {
    PNG("PNG (Lossless)", "png", "image/png"),
    JPEG("JPEG (92%)", "jpg", "image/jpeg"),
    WEBP("WebP (90%)", "webp", "image/webp"),
}

data class PhotoMetadata(
    val formatBadge: String,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val camera: String? = null,
    val focalLength: String? = null,
    val aperture: String? = null,
    val exposure: String? = null,
    val iso: String? = null,
    val dateTaken: String? = null,
    val isRaw: Boolean = false,
    val isHdr: Boolean = false,
    val colorSpaceName: String? = null,
) {
    val megapixels: String?
        get() {
            if (width <= 0 || height <= 0) return null
            val mp = (width.toLong() * height.toLong()) / 1_000_000.0
            return if (mp >= 0.1) String.format(Locale.US, "%.1f MP", mp) else null
        }
}

data class DecodedPhoto(
    val bitmap: Bitmap,
    val metadata: PhotoMetadata,
    val usedEmbeddedPreview: Boolean = false,
)

/**
 * Multi-format photo & RAW decoder engine for the optional Wayfinder Photos plugin.
 * Supports PNG, JPG/JPEG, HEIC, HEIF, AVIF, WebP, GIF, BMP, TIFF, ICO, and Camera RAW
 * (DNG / Expert RAW, CR2, CR3, NEF, ARW, RAF, ORF, RW2, PEF, SRW) with safe downsampling,
 * EXIF auto-rotation, EXIF metadata extraction, and lossless/lossy format conversion.
 */
object PhotoFormatEngine {

    private val standardExtensions = setOf(
        "png", "jpg", "jpeg", "jpe", "heic", "heif", "hif", "avif",
        "webp", "gif", "bmp", "dib", "tif", "tiff", "ico", "jxl",
    )

    private val rawExtensions = setOf(
        "dng", "cr2", "cr3", "nef", "nrw", "arw", "srf", "sr2",
        "raf", "orf", "rw2", "pef", "srw", "raw",
    )

    val allSupportedExtensions: Set<String> = standardExtensions + rawExtensions

    fun isSupportedPhoto(name: String): Boolean {
        val ext = name.lowercase(Locale.ROOT).substringAfterLast('.', "")
        return ext.isNotEmpty() && ext in allSupportedExtensions
    }

    fun isRawPhoto(name: String): Boolean {
        val ext = name.lowercase(Locale.ROOT).substringAfterLast('.', "")
        return ext.isNotEmpty() && ext in rawExtensions
    }

    fun formatBadgeForName(name: String): String {
        val ext = name.lowercase(Locale.ROOT).substringAfterLast('.', "")
        return when (ext) {
            "dng" -> "DNG RAW"
            "cr2", "cr3" -> "${ext.uppercase(Locale.ROOT)} RAW"
            "nef", "nrw", "arw", "raf", "orf", "rw2", "pef", "srw", "raw" -> "${ext.uppercase(Locale.ROOT)} RAW"
            "heic", "heif", "hif" -> "HEIF"
            "jpg", "jpeg", "jpe" -> "JPEG"
            "tif", "tiff" -> "TIFF"
            "png", "webp", "avif", "gif", "bmp", "ico", "jxl" -> ext.uppercase(Locale.ROOT)
            else -> "IMAGE"
        }
    }

    fun decodeFile(file: File, maxDimension: Int = 2400): Result<DecodedPhoto> = runCatching {
        val exif = runCatching { ExifInterface(file.absolutePath) }.getOrNull()
        val isRaw = isRawPhoto(file.name)
        val badge = formatBadgeForName(file.name)

        // Tier 1: Android ImageDecoder (hardware-accelerated HEIC/HEIF/AVIF/PNG/JPEG/WebP/DNG)
        var usedPreview = false
        var bmp: Bitmap? = runCatching {
            val src = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
                val w = info.size.width
                val h = info.size.height
                if (w > maxDimension || h > maxDimension) {
                    val scale = maxDimension.toFloat() / max(w, h).toFloat()
                    decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
                }
            }
        }.getOrNull()

        // Tier 2: Embedded EXIF preview/thumbnail (ideal for proprietary RAW like CR2/NEF/ARW/RAF)
        if (bmp == null && exif != null) {
            val thumb = runCatching { exif.thumbnailBitmap }.getOrNull()
            if (thumb != null) {
                bmp = applyExifOrientation(thumb, exif)
                usedPreview = true
            }
        }

        // Tier 3: BitmapFactory with inSampleSize + EXIF orientation
        if (bmp == null) {
            val decoded = decodeSampledBitmapFactory(file.absolutePath, maxDimension)
            if (decoded != null) {
                bmp = applyExifOrientation(decoded, exif)
            }
        }

        val finalBitmap = bmp ?: throw IllegalStateException("Unsupported or corrupted photo format (${file.extension.uppercase(Locale.ROOT)})")
        val meta = buildMetadata(
            badge = badge,
            isRaw = isRaw,
            fileSize = file.length(),
            decodedW = finalBitmap.width,
            decodedH = finalBitmap.height,
            exif = exif,
            isHdr = isHdrBitmap(finalBitmap),
            colorSpaceName = bitmapColorSpaceLabel(finalBitmap),
        )
        DecodedPhoto(finalBitmap, meta, usedEmbeddedPreview = usedPreview)
    }

    fun decodeUri(context: Context, uri: Uri, displayName: String, maxDimension: Int = 2400): Result<DecodedPhoto> = runCatching {
        val exif = runCatching {
            context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
        }.getOrNull()
        val isRaw = isRawPhoto(displayName)
        val badge = formatBadgeForName(displayName)

        var usedPreview = false
        var bmp: Bitmap? = runCatching {
            val src = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
                val w = info.size.width
                val h = info.size.height
                if (w > maxDimension || h > maxDimension) {
                    val scale = maxDimension.toFloat() / max(w, h).toFloat()
                    decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
                }
            }
        }.getOrNull()

        if (bmp == null && exif != null) {
            val thumb = runCatching { exif.thumbnailBitmap }.getOrNull()
            if (thumb != null) {
                bmp = applyExifOrientation(thumb, exif)
                usedPreview = true
            }
        }

        if (bmp == null) {
            val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            if (decoded != null) bmp = applyExifOrientation(decoded, exif)
        }

        val finalBitmap = bmp ?: throw IllegalStateException("Couldn't decode image ($badge)")
        val size = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
        }.getOrDefault(0L)
        val meta = buildMetadata(
            badge = badge,
            isRaw = isRaw,
            fileSize = size,
            decodedW = finalBitmap.width,
            decodedH = finalBitmap.height,
            exif = exif,
            isHdr = isHdrBitmap(finalBitmap),
            colorSpaceName = bitmapColorSpaceLabel(finalBitmap),
        )
        DecodedPhoto(finalBitmap, meta, usedEmbeddedPreview = usedPreview)
    }

    /**
     * Extracts and caches an ultra-low-res JPEG thumbnail (default 128px) for DNG and Camera RAW files
     * so file lists and grids display real photo previews at 60fps with minimal memory.
     * Uses the embedded EXIF thumbnail first (~2ms), falling back to a downsampled ImageDecoder pass.
     */
    fun getOrCreateLowResThumbnail(
        context: Context,
        sourceFile: File,
        modifiedMs: Long,
        targetPx: Int = 128,
    ): File? {
        val cacheDir = File(context.cacheDir, "raw_thumbs").apply { mkdirs() }
        val key = "${sourceFile.absolutePath.hashCode().toUInt().toString(16)}_${sourceFile.length()}_${modifiedMs}_${targetPx}.jpg"
        val cached = File(cacheDir, key)
        if (cached.isFile && cached.length() > 0L) return cached

        val exif = runCatching { ExifInterface(sourceFile.absolutePath) }.getOrNull()
        val exifThumb: Bitmap? = runCatching {
            exif?.thumbnailBitmap?.let { applyExifOrientation(it, exif) }
        }.getOrNull()

        val minAcceptablePx = (targetPx * 0.75f).roundToInt()
        var bmp: Bitmap? = if (exifThumb != null && max(exifThumb.width, exifThumb.height) >= minAcceptablePx) {
            exifThumb
        } else {
            null
        }

        if (bmp == null) {
            bmp = runCatching {
                val src = ImageDecoder.createSource(sourceFile)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val scale = (targetPx.toFloat() / max(w, h).toFloat()).coerceAtMost(1f)
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }.getOrNull()
            if (bmp != null) {
                exifThumb?.recycle()
            } else {
                bmp = exifThumb
            }
        }

        val finalBmp = bmp ?: return null
        return runCatching {
            val scaled = if (max(finalBmp.width, finalBmp.height) > targetPx) {
                val scale = targetPx.toFloat() / max(finalBmp.width, finalBmp.height).toFloat()
                Bitmap.createScaledBitmap(
                    finalBmp,
                    (finalBmp.width * scale).roundToInt().coerceAtLeast(1),
                    (finalBmp.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
            } else finalBmp

            val jpegQuality = if (targetPx >= 320) 88 else 72
            val tmp = File(cacheDir, "$key.tmp")
            FileOutputStream(tmp).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
                out.flush()
            }
            if (scaled !== finalBmp) scaled.recycle()
            finalBmp.recycle()
            if (!tmp.renameTo(cached)) {
                tmp.copyTo(cached, overwrite = true)
                tmp.delete()
            }
            cached
        }.getOrNull()
    }

    /** Converts and saves [bitmap] into [targetDir] as PNG, JPEG, or WebP, returning the new [File]. */
    fun exportConverted(
        bitmap: Bitmap,
        sourceName: String,
        targetDir: File,
        format: PhotoExportFormat,
    ): Result<File> = runCatching {
        val base = sourceName.substringBeforeLast('.').ifBlank { "photo" }
        var candidate = File(targetDir, "$base.${format.ext}")
        var n = 1
        while (candidate.exists()) {
            candidate = File(targetDir, "${base}_$n.${format.ext}")
            n++
        }
        val compressFormat = when (format) {
            PhotoExportFormat.PNG -> Bitmap.CompressFormat.PNG
            PhotoExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
            PhotoExportFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }
        val quality = when (format) {
            PhotoExportFormat.PNG -> 100
            PhotoExportFormat.JPEG -> 92
            PhotoExportFormat.WEBP -> 90
        }
        FileOutputStream(candidate).use { out ->
            if (!bitmap.compress(compressFormat, quality, out)) {
                throw IllegalStateException("Failed to encode ${format.label}")
            }
            out.flush()
        }
        candidate
    }

    private fun decodeSampledBitmapFactory(path: String, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, opts)
    }

    private fun applyExifOrientation(bitmap: Bitmap, exif: ExifInterface?): Bitmap {
        val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ?: return bitmap
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    fun isHdrBitmap(bitmap: Bitmap): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && bitmap.hasGainmap()) return true
        if (bitmap.config == Bitmap.Config.RGBA_F16) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && bitmap.config == Bitmap.Config.RGBA_1010102) return true
        val csName = bitmap.colorSpace?.name.orEmpty()
        return csName.contains("HLG", ignoreCase = true) ||
            csName.contains("PQ", ignoreCase = true) ||
            csName.contains("EXTENDED", ignoreCase = true) ||
            csName.contains("BT2020", ignoreCase = true)
    }

    private fun bitmapColorSpaceLabel(bitmap: Bitmap): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && bitmap.hasGainmap()) {
            return "Ultra HDR (Gainmap)"
        }
        return bitmap.colorSpace?.name?.takeIf { it.isNotBlank() }
    }

    private fun buildMetadata(
        badge: String,
        isRaw: Boolean,
        fileSize: Long,
        decodedW: Int,
        decodedH: Int,
        exif: ExifInterface?,
        isHdr: Boolean = false,
        colorSpaceName: String? = null,
    ): PhotoMetadata {
        val exifW = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0) ?: 0
        val exifH = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0) ?: 0
        val w = if (exifW > 0) exifW else decodedW
        val h = if (exifH > 0) exifH else decodedH

        val make = exif?.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
        val model = exif?.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
        val camera = when {
            model.isNotEmpty() && make.isNotEmpty() && !model.startsWith(make, ignoreCase = true) -> "$make $model"
            model.isNotEmpty() -> model
            make.isNotEmpty() -> make
            else -> null
        }

        val focal = exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)?.takeIf { it > 0 }?.let {
            String.format(Locale.US, "%.1f mm", it).replace(".0 ", " ")
        }
        val aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0)?.takeIf { it > 0 }?.let {
            String.format(Locale.US, "f/%.1f", it)
        }
        val exp = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0)?.takeIf { it > 0 }?.let { sec ->
            if (sec >= 1.0) String.format(Locale.US, "%.1fs", sec)
            else "1/${(1.0 / sec).roundToInt()}s"
        }
        val iso = exif?.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.takeIf { it.isNotBlank() }?.let { "ISO $it" }
        val dateTaken = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)

        return PhotoMetadata(
            formatBadge = badge,
            width = w,
            height = h,
            fileSizeBytes = fileSize,
            camera = camera,
            focalLength = focal,
            aperture = aperture,
            exposure = exp,
            iso = iso,
            dateTaken = dateTaken,
            isRaw = isRaw,
            isHdr = isHdr,
            colorSpaceName = colorSpaceName,
        )
    }
}
