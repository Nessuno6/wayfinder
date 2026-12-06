// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Normalized (0..1) brush stroke point for the RAW Studio Object Eraser. */
data class EraserPoint(val x: Float, val y: Float)

data class EraserStroke(
    val points: List<EraserPoint>,
    val radiusFraction: Float = 0.035f,
)

/**
 * Non-destructive sidecar edit recipe store (`filesDir/raw_edits/<hash>.json`) so reopening any
 * photo or RAW/DNG file automatically restores all slider, HSL, Curve, Crop, and AI Studio edits.
 */
object PhotoEditStore {
    private const val DIR_NAME = "raw_edits"

    fun pathHash(photoPath: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(photoPath.toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }

    fun editedHashes(context: Context): Set<String> {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.isDirectory) return emptySet()
        return dir.list()?.mapNotNull { name ->
            if (name.endsWith(".json")) name.removeSuffix(".json") else null
        }?.toSet().orEmpty()
    }

    private fun fileFor(context: Context, photoPath: String): File {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        return File(dir, "${pathHash(photoPath)}.json")
    }

    fun save(context: Context, photoPath: String, adj: PhotoAdjustments, rotationDeg: Float) {
        runCatching {
            val f = fileFor(context, photoPath)
            if (adj.isIdentity && rotationDeg % 360f == 0f) {
                if (f.exists()) f.delete()
                return
            }
            val j = JSONObject().apply {
                put("exposureEv", adj.exposureEv.toDouble())
                put("contrast", adj.contrast.toDouble())
                put("highlights", adj.highlights.toDouble())
                put("shadows", adj.shadows.toDouble())
                put("whites", adj.whites.toDouble())
                put("blacks", adj.blacks.toDouble())
                put("temperature", adj.temperature.toDouble())
                put("tint", adj.tint.toDouble())
                put("vibrance", adj.vibrance.toDouble())
                put("saturation", adj.saturation.toDouble())
                put("relightStrength", adj.relightStrength.toDouble())
                put("relightX", adj.relightX.toDouble())
                put("relightY", adj.relightY.toDouble())
                put("relightRadius", adj.relightRadius.toDouble())
                put("relightWarmth", adj.relightWarmth.toDouble())
                put("skyPreset", adj.skyPreset.name)
                put("skyStrength", adj.skyStrength.toDouble())
                put("skySceneMatch", adj.skySceneMatch.toDouble())
                put("skinSmooth", adj.skinSmooth.toDouble())
                put("portraitGlow", adj.portraitGlow.toDouble())
                put("colorizeBw", adj.colorizeBw.toDouble())
                put("makeupBlush", adj.makeupBlush.toDouble())
                put("stylePreset", adj.stylePreset.name)
                put("styleStrength", adj.styleStrength.toDouble())
                put("lensBlur", adj.lensBlur.toDouble())
                put("focusY", adj.focusY.toDouble())
                put("sharpen", adj.sharpen.toDouble())
                put("denoise", adj.denoise.toDouble())
                put("vignette", adj.vignette.toDouble())
                put("flipH", adj.flipH)
                put("flipV", adj.flipV)
                put("straightenDeg", adj.straightenDeg.toDouble())
                put("cropAspect", adj.cropAspect.name)
                put("curveShadows", adj.curveShadows.toDouble())
                put("curveMidtones", adj.curveMidtones.toDouble())
                put("curveHighlights", adj.curveHighlights.toDouble())
                put("hslSat", JSONArray(adj.hslSat.map { it.toDouble() }))
                put("hslLum", JSONArray(adj.hslLum.map { it.toDouble() }))
                put("rotationDeg", rotationDeg.toDouble())
            }
            f.writeText(j.toString(), Charsets.UTF_8)
        }
    }

    fun load(context: Context, photoPath: String): Pair<PhotoAdjustments, Float>? = runCatching {
        val f = fileFor(context, photoPath)
        if (!f.isFile) return null
        val j = JSONObject(f.readText(Charsets.UTF_8))
        fun fl(k: String, def: Float = 0f) = j.optDouble(k, def.toDouble()).toFloat()
        fun floatList(k: String): List<Float> {
            val arr = j.optJSONArray(k) ?: return List(8) { 0f }
            return List(8) { idx -> arr.optDouble(idx, 0.0).toFloat() }
        }
        val adj = PhotoAdjustments(
            exposureEv = fl("exposureEv"),
            contrast = fl("contrast"),
            highlights = fl("highlights"),
            shadows = fl("shadows"),
            whites = fl("whites"),
            blacks = fl("blacks"),
            temperature = fl("temperature"),
            tint = fl("tint"),
            vibrance = fl("vibrance"),
            saturation = fl("saturation"),
            relightStrength = fl("relightStrength"),
            relightX = fl("relightX"),
            relightY = fl("relightY", -35f),
            relightRadius = fl("relightRadius", 55f),
            relightWarmth = fl("relightWarmth", 25f),
            skyPreset = runCatching { SkyPreset.valueOf(j.optString("skyPreset", "None")) }.getOrDefault(SkyPreset.None),
            skyStrength = fl("skyStrength", 75f),
            skySceneMatch = fl("skySceneMatch", 50f),
            skinSmooth = fl("skinSmooth"),
            portraitGlow = fl("portraitGlow"),
            colorizeBw = fl("colorizeBw"),
            makeupBlush = fl("makeupBlush"),
            stylePreset = runCatching { NeuralStylePreset.valueOf(j.optString("stylePreset", "None")) }.getOrDefault(NeuralStylePreset.None),
            styleStrength = fl("styleStrength", 70f),
            lensBlur = fl("lensBlur"),
            focusY = fl("focusY"),
            sharpen = fl("sharpen"),
            denoise = fl("denoise"),
            vignette = fl("vignette"),
            flipH = j.optBoolean("flipH", false),
            flipV = j.optBoolean("flipV", false),
            straightenDeg = fl("straightenDeg"),
            cropAspect = runCatching { CropAspect.valueOf(j.optString("cropAspect", "Original")) }.getOrDefault(CropAspect.Original),
            curveShadows = fl("curveShadows"),
            curveMidtones = fl("curveMidtones"),
            curveHighlights = fl("curveHighlights"),
            hslSat = floatList("hslSat"),
            hslLum = floatList("hslLum"),
        )
        adj to fl("rotationDeg")
    }.getOrNull()

    /**
     * Multi-pass harmonic diffusion Object Eraser: fills brushed mask regions smoothly from surrounding
     * boundary pixels (inward onion-peel + Laplacian smoothing) while preserving HDR Gainmap if present.
     */
    fun applyObjectEraser(source: Bitmap, strokes: List<EraserStroke>): Bitmap {
        if (strokes.isEmpty()) return source
        val w = source.width
        val h = source.height
        val mask = BooleanArray(w * h)
        var minX = w; var maxX = 0; var minY = h; var maxY = 0

        for (stroke in strokes) {
            val rad = max(4, (min(w, h) * stroke.radiusFraction).roundToInt())
            val rad2 = rad * rad
            for (pt in stroke.points) {
                val cx = (pt.x * w).roundToInt().coerceIn(0, w - 1)
                val cy = (pt.y * h).roundToInt().coerceIn(0, h - 1)
                val y0 = (cy - rad).coerceAtLeast(1)
                val y1 = (cy + rad).coerceAtMost(h - 2)
                val x0 = (cx - rad).coerceAtLeast(1)
                val x1 = (cx + rad).coerceAtMost(w - 2)
                for (y in y0..y1) {
                    val dy = y - cy
                    val dy2 = dy * dy
                    val row = y * w
                    for (x in x0..x1) {
                        val dx = x - cx
                        if (dx * dx + dy2 <= rad2) {
                            mask[row + x] = true
                            if (x < minX) minX = x; if (x > maxX) maxX = x
                            if (y < minY) minY = y; if (y > maxY) maxY = y
                        }
                    }
                }
            }
        }
        if (minX > maxX || minY > maxY) return source

        val px = IntArray(w * h)
        source.getPixels(px, 0, w, 0, 0, w, h)
        val rBuf = FloatArray(w * h)
        val gBuf = FloatArray(w * h)
        val bBuf = FloatArray(w * h)
        for (i in px.indices) {
            rBuf[i] = ((px[i] ushr 16) and 0xFF).toFloat()
            gBuf[i] = ((px[i] ushr 8) and 0xFF).toFloat()
            bBuf[i] = (px[i] and 0xFF).toFloat()
        }

        // Seed masked pixels by inward boundary propagation, then run harmonic relaxation passes
        val known = BooleanArray(w * h) { !mask[it] }
        val padX0 = max(1, minX - 2); val padX1 = min(w - 2, maxX + 2)
        val padY0 = max(1, minY - 2); val padY1 = min(h - 2, maxY + 2)

        repeat(48) {
            var anyUnknown = false
            for (y in padY0..padY1) {
                val row = y * w
                for (x in padX0..padX1) {
                    val idx = row + x
                    if (known[idx]) continue
                    var sr = 0f; var sg = 0f; var sb = 0f; var cnt = 0
                    val nbs = intArrayOf(idx - 1, idx + 1, idx - w, idx + w, idx - w - 1, idx - w + 1, idx + w - 1, idx + w + 1)
                    for (nb in nbs) {
                        if (known[nb]) {
                            sr += rBuf[nb]; sg += gBuf[nb]; sb += bBuf[nb]; cnt++
                        }
                    }
                    if (cnt > 0) {
                        rBuf[idx] = sr / cnt; gBuf[idx] = sg / cnt; bBuf[idx] = sb / cnt
                        known[idx] = true
                    } else {
                        anyUnknown = true
                    }
                }
            }
            if (!anyUnknown) return@repeat
        }

        // Smooth harmonic diffusion inside the erased patch
        repeat(24) {
            for (y in padY0..padY1) {
                val row = y * w
                for (x in padX0..padX1) {
                    val idx = row + x
                    if (!mask[idx]) continue
                    rBuf[idx] = (rBuf[idx - 1] + rBuf[idx + 1] + rBuf[idx - w] + rBuf[idx + w]) * 0.25f
                    gBuf[idx] = (gBuf[idx - 1] + gBuf[idx + 1] + gBuf[idx - w] + gBuf[idx + w]) * 0.25f
                    bBuf[idx] = (bBuf[idx - 1] + bBuf[idx + 1] + bBuf[idx - w] + bBuf[idx + w]) * 0.25f
                }
            }
        }

        for (y in padY0..padY1) {
            val row = y * w
            for (x in padX0..padX1) {
                val idx = row + x
                if (!mask[idx]) continue
                val a = px[idx] and 0xFF000000.toInt()
                val ri = rBuf[idx].roundToInt().coerceIn(0, 255)
                val gi = gBuf[idx].roundToInt().coerceIn(0, 255)
                val bi = bBuf[idx].roundToInt().coerceIn(0, 255)
                px[idx] = a or (ri shl 16) or (gi shl 8) or bi
            }
        }

        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        out.setPixels(px, 0, w, 0, 0, w, h)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE && source.hasGainmap()) {
            runCatching { out.gainmap = source.gainmap }
        }
        return out
    }
}
