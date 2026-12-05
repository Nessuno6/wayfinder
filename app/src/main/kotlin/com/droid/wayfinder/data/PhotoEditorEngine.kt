// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Non-destructive RAW & Photo adjustment parameters inspired by open-source RAW developers
 * (Lightcraft / Darktable scene-referred exposure + tone recovery + white balance + vibrance).
 */
data class PhotoAdjustments(
    /** Exposure compensation in photographic EV stops (-3.0 to +3.0). */
    val exposureEv: Float = 0f,
    /** Contrast (-100 to +100). */
    val contrast: Float = 0f,
    /** Highlight recovery / boost (-100 to +100). */
    val highlights: Float = 0f,
    /** Shadow lift / deepen (-100 to +100). */
    val shadows: Float = 0f,
    /** White point (-100 to +100). */
    val whites: Float = 0f,
    /** Black point (-100 to +100). */
    val blacks: Float = 0f,
    /** Color temperature: cool (-100) to warm (+100). */
    val temperature: Float = 0f,
    /** Color tint: green (-100) to magenta (+100). */
    val tint: Float = 0f,
    /** Smart vibrance protecting skin tones & saturated hues (-100 to +100). */
    val vibrance: Float = 0f,
    /** Global saturation (-100 to +100). */
    val saturation: Float = 0f,
    /** Vignette (-100 darken edges to +100 brighten edges). */
    val vignette: Float = 0f,
    /** Horizontal mirror flip. */
    val flipH: Boolean = false,
    /** Vertical mirror flip. */
    val flipV: Boolean = false,
) {
    val isIdentity: Boolean
        get() = exposureEv == 0f && contrast == 0f && highlights == 0f && shadows == 0f &&
            whites == 0f && blacks == 0f && temperature == 0f && tint == 0f &&
            vibrance == 0f && saturation == 0f && vignette == 0f && !flipH && !flipV

    val hasColorEdits: Boolean
        get() = exposureEv != 0f || contrast != 0f || highlights != 0f || shadows != 0f ||
            whites != 0f || blacks != 0f || temperature != 0f || tint != 0f ||
            vibrance != 0f || saturation != 0f || vignette != 0f
}

data class PhotoPreset(
    val id: String,
    val label: String,
    val adjustments: PhotoAdjustments,
)

data class RgbHistogram(
    val red: FloatArray,
    val green: FloatArray,
    val blue: FloatArray,
    val luma: FloatArray,
)

/**
 * Pure-Kotlin + Android 13+ AGSL GPU RuntimeShader engine for non-destructive RAW/photo editing.
 * - Real-time 60fps GPU preview on Android 13+ via [createAgslRenderEffect].
 * - Exact pixel-accurate CPU rendering on all API levels for full-resolution non-destructive export.
 */
object PhotoEditorEngine {
    val PRESETS: List<PhotoPreset> = listOf(
        PhotoPreset("original", "Original", PhotoAdjustments()),
        PhotoPreset(
            "raw_neutral",
            "RAW Neutral",
            PhotoAdjustments(exposureEv = 0.2f, contrast = 12f, highlights = -24f, shadows = 22f, vibrance = 12f),
        ),
        PhotoPreset(
            "vivid",
            "Vivid",
            PhotoAdjustments(contrast = 18f, highlights = -12f, shadows = 14f, vibrance = 34f, saturation = 14f),
        ),
        PhotoPreset(
            "warm_film",
            "Warm Film",
            PhotoAdjustments(exposureEv = 0.15f, contrast = 10f, highlights = -20f, shadows = 18f, blacks = 8f, temperature = 26f, tint = 6f, vibrance = 14f, vignette = -18f),
        ),
        PhotoPreset(
            "cool_cine",
            "Cool Cine",
            PhotoAdjustments(contrast = 20f, highlights = -18f, shadows = 10f, temperature = -22f, tint = -6f, vibrance = 16f, saturation = -8f, vignette = -22f),
        ),
        PhotoPreset(
            "bw_pro",
            "B&W Pro",
            PhotoAdjustments(contrast = 32f, highlights = -16f, shadows = 14f, blacks = -12f, saturation = -100f, vignette = -24f),
        ),
        PhotoPreset(
            "soft_matte",
            "Soft Matte",
            PhotoAdjustments(contrast = -14f, highlights = -26f, shadows = 28f, blacks = 18f, temperature = 8f, saturation = -12f),
        ),
    )

    private const val AGSL_SHADER = """
        uniform shader image;
        uniform float2 resolution;
        uniform float exposureMul;
        uniform float contrast;
        uniform float highlights;
        uniform float shadows;
        uniform float whites;
        uniform float blacks;
        uniform float temp;
        uniform float tint;
        uniform float vibrance;
        uniform float saturation;
        uniform float vignette;
        uniform float maxRange;

        half4 main(float2 fragCoord) {
            half4 src = image.eval(fragCoord);
            float3 c = float3(src.rgb);

            // 1. Photographic exposure in EV stops (2^EV)
            c *= exposureMul;

            // 2. White balance (Temperature & Tint)
            c.r *= (1.0 + temp * 0.22 + tint * 0.10);
            c.g *= (1.0 - tint * 0.14);
            c.b *= (1.0 - temp * 0.22 + tint * 0.10);

            // 3. Tone recovery (Shadows, Highlights, Whites, Blacks)
            float luma = dot(c, float3(0.2126, 0.7152, 0.0722));
            float shadowMask = pow(clamp(1.0 - luma, 0.0, 1.0), 2.0);
            float highMask = pow(clamp(luma, 0.0, 1.0), 2.0);
            c += c * (shadows * 0.65 * shadowMask) + (shadows * 0.08 * shadowMask);
            c += c * (highlights * 0.50 * highMask);
            c = c + blacks * 0.12 * (1.0 - clamp(luma, 0.0, 1.0));
            c = c + whites * 0.18 * clamp(luma, 0.0, 1.0);

            // 4. S-curve style contrast around mid-gray (0.5)
            float cf = 1.0 + contrast * 0.75;
            c = (c - 0.5) * cf + 0.5;

            // 5. Vibrance (protects already-saturated colors) + Saturation
            float l2 = dot(c, float3(0.2126, 0.7152, 0.0722));
            float mx = max(c.r, max(c.g, c.b));
            float mn = min(c.r, min(c.g, c.b));
            float satNow = mx - mn;
            float vibAmount = vibrance * (1.0 - clamp(satNow, 0.0, 1.0));
            float totalSat = clamp(1.0 + saturation + vibAmount, 0.0, 2.5);
            c = mix(float3(l2), c, totalSat);

            // 6. Radial vignette
            if (abs(vignette) > 0.001 && resolution.x > 1.0 && resolution.y > 1.0) {
                float2 uv = (fragCoord / resolution) - 0.5;
                float dist = dot(uv, uv) * 2.2;
                float vFactor = clamp(1.0 + vignette * 0.85 * dist, 0.15, 1.6);
                c *= vFactor;
            }

            // Preserve extended HDR headroom (> 1.0) when editing HDR photos
            c = clamp(c, 0.0, maxRange);
            return half4(half3(c), src.a);
        }
    """

    /**
     * Creates a GPU-accelerated [RenderEffect] using Android 13+ AGSL [RuntimeShader].
     * When [isHdr] is true, preserves extended-range HDR highlights above 1.0.
     * Returns null on Android 12 and below or when [adj] has no color edits.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createAgslRenderEffect(
        adj: PhotoAdjustments,
        widthPx: Float,
        heightPx: Float,
        isHdr: Boolean = false,
    ): RenderEffect? {
        if (!adj.hasColorEdits) return null
        return runCatching {
            val shader = RuntimeShader(AGSL_SHADER)
            shader.setFloatUniform("resolution", max(widthPx, 1f), max(heightPx, 1f))
            shader.setFloatUniform("exposureMul", 2f.pow(adj.exposureEv))
            shader.setFloatUniform("contrast", adj.contrast / 100f)
            shader.setFloatUniform("highlights", adj.highlights / 100f)
            shader.setFloatUniform("shadows", adj.shadows / 100f)
            shader.setFloatUniform("whites", adj.whites / 100f)
            shader.setFloatUniform("blacks", adj.blacks / 100f)
            shader.setFloatUniform("temp", adj.temperature / 100f)
            shader.setFloatUniform("tint", adj.tint / 100f)
            shader.setFloatUniform("vibrance", adj.vibrance / 100f)
            shader.setFloatUniform("saturation", adj.saturation / 100f)
            shader.setFloatUniform("vignette", adj.vignette / 100f)
            shader.setFloatUniform("maxRange", if (isHdr) 8.0f else 1.0f)
            RenderEffect.createRuntimeShaderEffect(shader, "image")
        }.getOrNull()
    }

    /**
     * Computes a 64-bin normalized RGB + Luminance histogram by subsampling [bitmap] quickly.
     */
    fun computeHistogram(bitmap: Bitmap, bins: Int = 64): RgbHistogram {
        val rHist = IntArray(bins)
        val gHist = IntArray(bins)
        val bHist = IntArray(bins)
        val lHist = IntArray(bins)

        val w = bitmap.width
        val h = bitmap.height
        val stepX = max(1, w / 160)
        val stepY = max(1, h / 160)
        val row = IntArray(w)

        var y = 0
        while (y < h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val px = row[x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val l = (0.2126f * r + 0.7152f * g + 0.0722f * b).toInt().coerceIn(0, 255)
                rHist[(r * bins) / 256]++
                gHist[(g * bins) / 256]++
                bHist[(b * bins) / 256]++
                lHist[(l * bins) / 256]++
                x += stepX
            }
            y += stepY
        }

        val maxVal = max(1, max(max(rHist.maxOrNull() ?: 1, gHist.maxOrNull() ?: 1), max(bHist.maxOrNull() ?: 1, lHist.maxOrNull() ?: 1))).toFloat()
        return RgbHistogram(
            red = FloatArray(bins) { rHist[it] / maxVal },
            green = FloatArray(bins) { gHist[it] / maxVal },
            blue = FloatArray(bins) { bHist[it] / maxVal },
            luma = FloatArray(bins) { lHist[it] / maxVal },
        )
    }

    /**
     * Analyzes [bitmap] luminance distribution and computes balanced Auto-Enhance adjustments
     * (exposure centering, highlight protection, shadow lift, subtle contrast & vibrance).
     */
    fun autoEnhance(bitmap: Bitmap): PhotoAdjustments {
        val w = bitmap.width
        val h = bitmap.height
        val stepX = max(1, w / 120)
        val stepY = max(1, h / 120)
        val row = IntArray(w)

        var sumLuma = 0.0
        var sumSq = 0.0
        var highCount = 0
        var lowCount = 0
        var total = 0

        var y = 0
        while (y < h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val px = row[x]
                val r = ((px ushr 16) and 0xFF) / 255f
                val g = ((px ushr 8) and 0xFF) / 255f
                val b = (px and 0xFF) / 255f
                val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                sumLuma += l
                sumSq += l * l
                if (l > 0.85f) highCount++
                if (l < 0.15f) lowCount++
                total++
                x += stepX
            }
            y += stepY
        }
        if (total == 0) return PhotoAdjustments()

        val mean = (sumLuma / total).toFloat()
        val std = sqrt(max(0.0, sumSq / total - mean * mean)).toFloat()
        val highFrac = highCount.toFloat() / total
        val lowFrac = lowCount.toFloat() / total

        val targetMean = 0.46f
        val exposureEv = ((targetMean - mean) * 1.4f).coerceIn(-0.85f, 0.95f)
        val highlights = if (highFrac > 0.08f) (-28f * min(1f, highFrac * 4f)) else -10f
        val shadows = if (lowFrac > 0.18f) (30f * min(1f, lowFrac * 2.5f)) else 14f
        val contrast = if (std < 0.20f) 18f else 8f

        return PhotoAdjustments(
            exposureEv = (exposureEv * 20f).toInt() / 20f,
            contrast = contrast,
            highlights = highlights.toInt().toFloat(),
            shadows = shadows.toInt().toFloat(),
            vibrance = 16f,
        )
    }

    /**
     * Pixel-accurate CPU renderer matching the exact AGSL shader pipeline, plus rotation and flips.
     * Used for full-resolution non-destructive export (and fallback preview on Android < 13).
     */
    fun renderEditedBitmap(
        source: Bitmap,
        adj: PhotoAdjustments,
        rotationDeg: Float = 0f,
    ): Bitmap {
        val transformMatrix = if (rotationDeg % 360f != 0f || adj.flipH || adj.flipV) {
            Matrix().apply {
                if (adj.flipH || adj.flipV) {
                    postScale(if (adj.flipH) -1f else 1f, if (adj.flipV) -1f else 1f)
                }
                if (rotationDeg % 360f != 0f) {
                    postRotate(rotationDeg)
                }
            }
        } else null

        val working = if (transformMatrix != null) {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, transformMatrix, true)
        } else {
            source
        }

        if (!adj.hasColorEdits) {
            val copy = if (working === source) source.copy(source.config ?: Bitmap.Config.ARGB_8888, false) else working
            attachPreservedGainmap(source, copy, transformMatrix)
            return copy
        }

        val w = working.width
        val h = working.height
        val targetColorSpace = source.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, true, targetColorSpace)
        val row = IntArray(w)

        val exposureMul = 2f.pow(adj.exposureEv)
        val contrast = adj.contrast / 100f
        val highlights = adj.highlights / 100f
        val shadows = adj.shadows / 100f
        val whites = adj.whites / 100f
        val blacks = adj.blacks / 100f
        val temp = adj.temperature / 100f
        val tint = adj.tint / 100f
        val vibrance = adj.vibrance / 100f
        val saturation = adj.saturation / 100f
        val vignette = adj.vignette / 100f

        val rWb = 1f + temp * 0.22f + tint * 0.10f
        val gWb = 1f - tint * 0.14f
        val bWb = 1f - temp * 0.22f + tint * 0.10f
        val cf = 1f + contrast * 0.75f
        val doVignette = abs(vignette) > 0.001f && w > 1 && h > 1
        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()

        for (y in 0 until h) {
            working.getPixels(row, 0, w, 0, y, w, 1)
            val vy = y * invH - 0.5f
            val vy2 = vy * vy
            for (x in 0 until w) {
                val px = row[x]
                val a = px and 0xFF000000.toInt()
                var r = ((px ushr 16) and 0xFF) / 255f
                var g = ((px ushr 8) and 0xFF) / 255f
                var b = (px and 0xFF) / 255f

                // 1. Exposure
                r *= exposureMul; g *= exposureMul; b *= exposureMul

                // 2. White balance
                r *= rWb; g *= gWb; b *= bWb

                // 3. Tone recovery
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sBase = (1f - luma).coerceIn(0f, 1f)
                val hBase = luma.coerceIn(0f, 1f)
                val shadowMask = sBase * sBase
                val highMask = hBase * hBase

                val sMul = shadows * 0.65f * shadowMask
                val sAdd = shadows * 0.08f * shadowMask
                val hMul = highlights * 0.50f * highMask
                val blkAdd = blacks * 0.12f * (1f - hBase)
                val whtAdd = whites * 0.18f * hBase

                r = r + r * sMul + sAdd + r * hMul + blkAdd + whtAdd
                g = g + g * sMul + sAdd + g * hMul + blkAdd + whtAdd
                b = b + b * sMul + sAdd + b * hMul + blkAdd + whtAdd

                // 4. Contrast
                r = (r - 0.5f) * cf + 0.5f
                g = (g - 0.5f) * cf + 0.5f
                b = (b - 0.5f) * cf + 0.5f

                // 5. Vibrance + Saturation
                val l2 = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                val satNow = (mx - mn).coerceIn(0f, 1f)
                val totalSat = (1f + saturation + vibrance * (1f - satNow)).coerceIn(0f, 2.5f)
                r = l2 + (r - l2) * totalSat
                g = l2 + (g - l2) * totalSat
                b = l2 + (b - l2) * totalSat

                // 6. Vignette
                if (doVignette) {
                    val vx = x * invW - 0.5f
                    val dist = (vx * vx + vy2) * 2.2f
                    val vf = (1f + vignette * 0.85f * dist).coerceIn(0.15f, 1.6f)
                    r *= vf; g *= vf; b *= vf
                }

                val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                row[x] = a or (ri shl 16) or (gi shl 8) or bi
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        if (working !== source) working.recycle()
        attachPreservedGainmap(source, out, transformMatrix)
        return out
    }

    /**
     * Preserves Android 14+ Ultra HDR Gainmap (including rotation/flip transforms) onto [target]
     * so exporting an edited HDR photo as JPEG outputs a genuine Ultra HDR JPEG.
     */
    private fun attachPreservedGainmap(source: Bitmap, target: Bitmap, transformMatrix: Matrix?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        if (!source.hasGainmap()) return
        runCatching {
            val srcGm = source.gainmap ?: return
            val srcContents = srcGm.gainmapContents
            val dstContents = if (transformMatrix != null) {
                Bitmap.createBitmap(srcContents, 0, 0, srcContents.width, srcContents.height, transformMatrix, true)
            } else {
                srcContents.copy(srcContents.config ?: Bitmap.Config.ALPHA_8, false)
            }
            val dstGm = Gainmap(srcGm, dstContents)
            target.gainmap = dstGm
        }
    }
}
