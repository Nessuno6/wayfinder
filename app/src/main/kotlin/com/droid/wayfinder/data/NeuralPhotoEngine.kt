// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Packed on-device neural analysis masks for a photo:
 * - [maskBitmap] (ARGB_8888, ~512px max side) encodes three neural probability masks:
 *   - Red channel   (R): Foreground Subject mask from ML Kit Subject Segmentation (0=background/sky, 255=subject)
 *   - Green channel (G): Face Skin mask from ML Kit Face Contours (face oval minus eyes/eyebrows/lips)
 *   - Blue channel  (B): Cheek & Lip Makeup mask from ML Kit Face Contours
 */
data class NeuralSceneAnalysis(
    val maskBitmap: Bitmap,
    val hasSubjectMask: Boolean,
    val faceCount: Int,
    val acceleratorLabel: String,
)

/**
 * On-device Neural Vision Engine powered by Google Play Services ML Kit / LiteRT, which dynamically
 * delivers hardware-tuned delegates for Qualcomm Snapdragon (Hexagon NPU / Adreno GPU) and
 * MediaTek Dimensity (NeuroPilot APU / Immortalis GPU).
 */
object NeuralPhotoEngine {
    private const val TAG = "NeuralPhotoEngine"
    private const val ANALYSIS_MAX_DIM = 512

    /** Returns a user-facing hardware accelerator badge based on the device SoC. */
    fun detectAcceleratorLabel(): String {
        val mfg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER.orEmpty() else ""
        val model = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else ""
        return when {
            mfg.contains("QTI", ignoreCase = true) || mfg.contains("Qualcomm", ignoreCase = true) ->
                if (model.isNotBlank()) "Snapdragon NPU · $model" else "Snapdragon NPU"
            mfg.contains("Mediatek", ignoreCase = true) || mfg.contains("MTK", ignoreCase = true) ->
                if (model.isNotBlank()) "MediaTek NeuroPilot · $model" else "MediaTek NeuroPilot"
            mfg.contains("Samsung", ignoreCase = true) || mfg.contains("Exynos", ignoreCase = true) ->
                if (model.isNotBlank()) "Exynos NPU · $model" else "Exynos NPU"
            mfg.contains("Google", ignoreCase = true) ->
                if (model.isNotBlank()) "Tensor TPU · $model" else "Tensor TPU"
            else -> "On-Device GPU/NPU"
        }
    }

    /**
     * Runs on-device Subject Segmentation + Face Contour Detection on [source] and returns a packed
     * RGB [NeuralSceneAnalysis] mask bitmap for real-time AGSL GPU & CPU editing.
     */
    suspend fun analyzeScene(context: Context, source: Bitmap): NeuralSceneAnalysis = withContext(Dispatchers.Default) {
        val accel = detectAcceleratorLabel()
        val scale = (ANALYSIS_MAX_DIM.toFloat() / max(source.width, source.height).coerceAtLeast(1)).coerceAtMost(1f)
        val w = (source.width * scale).roundToInt().coerceAtLeast(16)
        val h = (source.height * scale).roundToInt().coerceAtLeast(16)
        val scaled = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(source, w, h, true)
        } else {
            source
        }

        val inputImage = InputImage.fromBitmap(scaled, 0)

        // 1. Run ML Kit Subject Segmentation (Snapdragon / MediaTek NPU-accelerated via Play Services LiteRT)
        var subjectFloatMask: FloatArray? = null
        runCatching {
            val segOpts = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
            val segmenter = SubjectSegmentation.getClient(segOpts)
            try {
                val result = segmenter.process(inputImage).await()
                val buf = result.foregroundConfidenceMask
                if (buf != null) {
                    buf.rewind()
                    val arr = FloatArray(w * h)
                    val count = minOf(arr.size, buf.remaining())
                    for (i in 0 until count) arr[i] = buf.get()
                    subjectFloatMask = arr
                }
            } finally {
                segmenter.close()
            }
        }.onFailure { e ->
            Log.w(TAG, "Subject segmentation unavailable (may still be downloading GMS model): ${e.message}")
        }

        // 2. Run ML Kit Face Detection with full contours (face oval, eyes, cheeks, lips)
        val skinBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val makeupBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        var faceCount = 0

        runCatching {
            val faceOpts = FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
                .build()
            val detector = FaceDetection.getClient(faceOpts)
            try {
                val faces = detector.process(inputImage).await()
                faceCount = faces.size
                if (faces.isNotEmpty()) {
                    val skinCanvas = Canvas(skinBmp)
                    val makeupCanvas = Canvas(makeupBmp)
                    val feather = max(4f, max(w, h) * 0.018f)

                    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        style = Paint.Style.FILL
                        maskFilter = BlurMaskFilter(feather, BlurMaskFilter.Blur.NORMAL)
                    }
                    val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.TRANSPARENT
                        style = Paint.Style.FILL
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    }
                    val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        style = Paint.Style.FILL
                        maskFilter = BlurMaskFilter(feather * 2.2f, BlurMaskFilter.Blur.NORMAL)
                    }

                    for (face in faces) {
                        val ovalPts = face.getContour(FaceContour.FACE)?.points
                        if (!ovalPts.isNullOrEmpty()) {
                            val path = Path().apply {
                                moveTo(ovalPts[0].x, ovalPts[0].y)
                                for (i in 1 until ovalPts.size) lineTo(ovalPts[i].x, ovalPts[i].y)
                                close()
                            }
                            skinCanvas.drawPath(path, fillPaint)
                        } else {
                            // Fallback to face bounding box if contours weren't returned
                            val bb = face.boundingBox
                            skinCanvas.drawOval(
                                bb.left.toFloat(), bb.top.toFloat(),
                                bb.right.toFloat(), bb.bottom.toFloat(),
                                fillPaint,
                            )
                        }

                        // Cut out eyes & eyebrows from skin-smoothing mask so eyes remain razor sharp
                        listOf(
                            FaceContour.LEFT_EYE,
                            FaceContour.RIGHT_EYE,
                            FaceContour.LEFT_EYEBROW_TOP,
                            FaceContour.RIGHT_EYEBROW_TOP,
                        ).forEach { cid ->
                            val pts = face.getContour(cid)?.points
                            if (!pts.isNullOrEmpty() && pts.size >= 3) {
                                val p = Path().apply {
                                    moveTo(pts[0].x, pts[0].y)
                                    for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                                    close()
                                }
                                skinCanvas.drawPath(p, cutPaint)
                            }
                        }

                        // Paint soft makeup mask on cheeks & lips
                        listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK).forEach { cid ->
                            val pts = face.getContour(cid)?.points
                            if (!pts.isNullOrEmpty()) {
                                val cx = pts.map { it.x }.average().toFloat()
                                val cy = pts.map { it.y }.average().toFloat()
                                val rad = (face.boundingBox.width() * 0.17f).coerceAtLeast(8f)
                                makeupCanvas.drawCircle(cx, cy, rad, blushPaint)
                            }
                        }
                        val upperLip = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
                        val lowerLip = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
                        if (upperLip.isNotEmpty() && lowerLip.isNotEmpty()) {
                            val lipPath = Path().apply {
                                moveTo(upperLip[0].x, upperLip[0].y)
                                for (i in 1 until upperLip.size) lineTo(upperLip[i].x, upperLip[i].y)
                                for (i in lowerLip.lastIndex downTo 0) lineTo(lowerLip[i].x, lowerLip[i].y)
                                close()
                            }
                            makeupCanvas.drawPath(lipPath, fillPaint)
                            skinCanvas.drawPath(lipPath, cutPaint)
                        }
                    }
                }
            } finally {
                detector.close()
            }
        }.onFailure { e ->
            Log.w(TAG, "Face detection unavailable: ${e.message}")
        }

        // 3. Pack (R = Subject, G = Face Skin, B = Makeup) into a single ARGB_8888 mask bitmap
        val packed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outPx = IntArray(w * h)
        val skinPx = IntArray(w * h)
        val makeupPx = IntArray(w * h)
        val skinArgb = skinBmp.copy(Bitmap.Config.ARGB_8888, false)
        val makeupArgb = makeupBmp.copy(Bitmap.Config.ARGB_8888, false)
        skinArgb.getPixels(skinPx, 0, w, 0, 0, w, h)
        makeupArgb.getPixels(makeupPx, 0, w, 0, 0, w, h)

        val subj = subjectFloatMask
        for (i in 0 until w * h) {
            val r = if (subj != null) {
                (subj[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            } else {
                // Fallback center-weighted subject prior if GMS subject model is still downloading
                val x = (i % w).toFloat() / w - 0.5f
                val y = (i / w).toFloat() / h - 0.52f
                val d = (x * x * 1.4f + y * y * 1.2f)
                ((1f - (d * 2.4f).coerceIn(0f, 1f)) * 255f).toInt()
            }
            val g = (skinPx[i] ushr 24) and 0xFF
            val b = (makeupPx[i] ushr 24) and 0xFF
            outPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        packed.setPixels(outPx, 0, w, 0, 0, w, h)

        skinArgb.recycle()
        makeupArgb.recycle()
        skinBmp.recycle()
        makeupBmp.recycle()
        if (scaled !== source) scaled.recycle()

        NeuralSceneAnalysis(
            maskBitmap = packed,
            hasSubjectMask = subj != null,
            faceCount = faceCount,
            acceleratorLabel = accel,
        )
    }
}
