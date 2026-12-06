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
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Packed on-device neural analysis masks for a photo (all with opaque alpha = 255 to avoid
 * Skia premultiplication artifacts in BitmapShader):
 * - [maskBitmap] (ARGB_8888):
 *   - Red channel   (R): Foreground Subject mask from ML Kit Subject Segmentation
 *   - Green channel (G): Face Skin mask from ML Kit Face Contours (face oval minus eyes/eyebrows/lips)
 *   - Blue channel  (B): Cheek & Lip Makeup mask from ML Kit Face Contours
 * - [skyMaskBitmap] (ARGB_8888):
 *   - Red channel   (R): Real semantic Sky mask from Qualcomm AI Hub SegFormer-Base ADE20K (class 2 = sky)
 */
data class NeuralSceneAnalysis(
    val maskBitmap: Bitmap,
    val skyMaskBitmap: Bitmap?,
    val hasSubjectMask: Boolean,
    val hasSkyMask: Boolean,
    val skyCoveragePercent: Int,
    val faceCount: Int,
    val acceleratorLabel: String,
)

/**
 * On-device Neural Vision Engine combining:
 * 1. **Qualcomm AI Hub SegFormer-Base ADE20K (W8A8 LiteRT)** for true semantic Sky Segmentation (class 2 = sky),
 *    working on day, sunset, overcast, and dark night skies without confusing streetlamps or windows.
 * 2. **Google Play Services ML Kit Subject Segmentation** (Snapdragon NPU / MediaTek NeuroPilot accelerated).
 * 3. **Google Play Services ML Kit Face Contour Detection** (accurate face skin, cheek & lip masks).
 */
object NeuralPhotoEngine {
    private const val TAG = "NeuralPhotoEngine"
    private const val ANALYSIS_MAX_DIM = 512
    private const val SEGFORMER_ASSET = "ai/segformer_base.tflite"
    private const val SEGFORMER_INPUT_SIZE = 512
    private const val SEGFORMER_OUT_SIZE = 128
    private const val ADE20K_NUM_CLASSES = 150
    private const val ADE20K_CLASS_SKY = 2

    @Volatile private var cachedSegFormerModel: MappedByteBuffer? = null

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

    private fun loadSegFormerModel(context: Context): MappedByteBuffer? {
        cachedSegFormerModel?.let { return it }
        return runCatching {
            context.assets.openFd(SEGFORMER_ASSET).use { fd ->
                FileInputStream(fd.fileDescriptor).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }.also { cachedSegFormerModel = it }
        }.onFailure { e ->
            Log.e(TAG, "Failed to mmap $SEGFORMER_ASSET: ${e.message}", e)
        }.getOrNull()
    }

    /**
     * Runs Qualcomm SegFormer-Base ADE20K (UINT8 W8A8, 512x512 -> 128x128x150) via LiteRT
     * and returns a smoothly upscaled Sky probability mask Bitmap (R channel = sky 0..255)
     * paired with sky coverage percentage (0..100).
     */
    private fun runSegFormerSkySegmentation(context: Context, source: Bitmap, outW: Int, outH: Int): Triple<Bitmap, Int, String>? {
        val modelBuf = loadSegFormerModel(context) ?: return null
        // Prepare [1, 512, 512, 3] UINT8 RGB input buffer once so fallback retries are instant.
        val resized = Bitmap.createScaledBitmap(source, SEGFORMER_INPUT_SIZE, SEGFORMER_INPUT_SIZE, true)
        val px = IntArray(SEGFORMER_INPUT_SIZE * SEGFORMER_INPUT_SIZE)
        resized.getPixels(px, 0, SEGFORMER_INPUT_SIZE, 0, 0, SEGFORMER_INPUT_SIZE, SEGFORMER_INPUT_SIZE)
        if (resized !== source) resized.recycle()

        val inputBuf = ByteBuffer.allocateDirect(SEGFORMER_INPUT_SIZE * SEGFORMER_INPUT_SIZE * 3)
            .order(ByteOrder.nativeOrder())
        for (p in px) {
            inputBuf.put(((p ushr 16) and 0xFF).toByte())
            inputBuf.put(((p ushr 8) and 0xFF).toByte())
            inputBuf.put((p and 0xFF).toByte())
        }

        // Try hardware accelerators in priority order:
        // 1. NNAPI -> routes W8A8 INT8 directly to Snapdragon HTP, MediaTek NeuroPilot APU, Tensor TPU, or Exynos NPU
        // 2. GPU   -> Adreno / ARM Immortalis-Mali / Samsung Xclipse
        // 3. CPU   -> 4-thread ARM64 XNNPACK NEON fallback
        val backends = listOf("NPU/NNAPI", "GPU", "CPU")
        for (backend in backends) {
            var nnApiDelegate: NnApiDelegate? = null
            var gpuDelegate: GpuDelegate? = null
            try {
                val opts = Interpreter.Options().apply {
                    numThreads = 4
                    when (backend) {
                        "NPU/NNAPI" -> {
                            val nnOpts = NnApiDelegate.Options().apply {
                                setExecutionPreference(NnApiDelegate.Options.EXECUTION_PREFERENCE_SUSTAINED_SPEED)
                                setAllowFp16(true)
                                setUseNnapiCpu(false)
                            }
                            nnApiDelegate = NnApiDelegate(nnOpts)
                            addDelegate(nnApiDelegate)
                        }
                        "GPU" -> {
                            if (!CompatibilityList().isDelegateSupportedOnThisDevice) continue
                            gpuDelegate = GpuDelegate()
                            addDelegate(gpuDelegate)
                        }
                        else -> {
                            useXNNPACK = true
                        }
                    }
                }
                Interpreter(modelBuf, opts).use { interpreter ->
                    inputBuf.rewind()
                    val outTensor = interpreter.getOutputTensor(0)
                    val qParams = outTensor.quantizationParams()
                    val scale = if (qParams.scale > 0f) qParams.scale else 0.186588f
                    val outBytes = ByteBuffer.allocateDirect(SEGFORMER_OUT_SIZE * SEGFORMER_OUT_SIZE * ADE20K_NUM_CLASSES)
                        .order(ByteOrder.nativeOrder())

                    interpreter.run(inputBuf, outBytes)
                    outBytes.rewind()
                    val raw = ByteArray(outBytes.remaining())
                    outBytes.get(raw)

                    val mask128 = Bitmap.createBitmap(SEGFORMER_OUT_SIZE, SEGFORMER_OUT_SIZE, Bitmap.Config.ARGB_8888)
                    val maskPx = IntArray(SEGFORMER_OUT_SIZE * SEGFORMER_OUT_SIZE)
                    var skyPixels = 0

                    for (i in 0 until SEGFORMER_OUT_SIZE * SEGFORMER_OUT_SIZE) {
                        val base = i * ADE20K_NUM_CLASSES
                        var bestClass = 0
                        var bestVal = -1
                        var secondVal = -1
                        val skyRaw = raw[base + ADE20K_CLASS_SKY].toInt() and 0xFF

                        for (c in 0 until ADE20K_NUM_CLASSES) {
                            val v = raw[base + c].toInt() and 0xFF
                            if (v > bestVal) {
                                secondVal = bestVal
                                bestVal = v
                                bestClass = c
                            } else if (v > secondVal) {
                                secondVal = v
                            }
                        }

                        val prob: Float = if (bestClass == ADE20K_CLASS_SKY) {
                            val margin = (skyRaw - secondVal) * scale
                            (1f / (1f + exp(-margin.coerceIn(-6f, 6f))))
                        } else {
                            val margin = (skyRaw - bestVal) * scale
                            if (margin > -2.0f) (1f / (1f + exp(-margin))) * 0.5f else 0f
                        }
                        val v = (prob.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                        if (v > 127) skyPixels++
                        maskPx[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                    }
                    mask128.setPixels(maskPx, 0, SEGFORMER_OUT_SIZE, 0, 0, SEGFORMER_OUT_SIZE, SEGFORMER_OUT_SIZE)

                    val upscaled = Bitmap.createScaledBitmap(mask128, outW, outH, true)
                    mask128.recycle()
                    val coveragePct = ((skyPixels * 100f) / (SEGFORMER_OUT_SIZE * SEGFORMER_OUT_SIZE)).roundToInt()
                    return Triple(upscaled, coveragePct, backend)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "SegFormer $backend delegate unavailable, falling back: ${e.message}")
            } finally {
                runCatching { nnApiDelegate?.close() }
                runCatching { gpuDelegate?.close() }
            }
        }
        return null
    }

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

        // 1. Real Semantic Sky Segmentation via SegFormer-Base ADE20K (LiteRT NNAPI/GPU/CPU)
        val skyResult = runSegFormerSkySegmentation(context, scaled, w, h)
        val skyBitmap = skyResult?.first
        val skyCoverage = skyResult?.second ?: 0
        val activeBackend = skyResult?.third
        val accelDisplay = if (activeBackend != null) "$accel [$activeBackend]" else accel

        val inputImage = InputImage.fromBitmap(scaled, 0)

        // 2. Real Subject Segmentation via ML Kit (Snapdragon / MediaTek NPU via Play Services LiteRT)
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
            Log.w(TAG, "Subject segmentation unavailable: ${e.message}")
        }

        // 3. Real Face Contours via ML Kit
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
                            val bb = face.boundingBox
                            skinCanvas.drawOval(bb.left.toFloat(), bb.top.toFloat(), bb.right.toFloat(), bb.bottom.toFloat(), fillPaint)
                        }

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

        // Pack (R = Subject, G = Face Skin, B = Makeup, A = 255)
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
                0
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
            skyMaskBitmap = skyBitmap,
            hasSubjectMask = subj != null,
            hasSkyMask = skyBitmap != null,
            skyCoveragePercent = skyCoverage,
            faceCount = faceCount,
            acceleratorLabel = accelDisplay,
        )
    }
}
