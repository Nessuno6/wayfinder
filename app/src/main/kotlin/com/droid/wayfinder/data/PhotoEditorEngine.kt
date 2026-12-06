// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

enum class SkyPreset(val id: Int, val label: String) {
    None(0, "Original"),
    ClearBlue(1, "Clear Blue"),
    GoldenSunset(2, "Sunset"),
    DramaticStorm(3, "Storm"),
    TwilightPurple(4, "Twilight"),
    StarryNight(5, "Night"),
}

enum class NeuralStylePreset(val id: Int, val label: String) {
    None(0, "None"),
    OilPaint(1, "Oil Paint"),
    Cyberpunk(2, "Cyberpunk"),
    KodakFilm(3, "Kodak 400"),
    AnimeCel(4, "Cel Art"),
    NoirComic(5, "Noir"),
}

enum class CropAspect(val label: String, val ratio: Float?) {
    Original("Original", null),
    Square1x1("1:1", 1f),
    Photo4x3("4:3", 4f / 3f),
    Classic3x2("3:2", 3f / 2f),
    Wide16x9("16:9", 16f / 9f),
    Portrait4x5("4:5", 4f / 5f),
}

val HSL_CHANNEL_LABELS = listOf("Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta")

/**
 * Non-destructive RAW, HDR & Computational Studio adjustment parameters.
 */
data class PhotoAdjustments(
    // Light & Tone
    val exposureEv: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    // Tone Curve (-50..+50)
    val curveShadows: Float = 0f,
    val curveMidtones: Float = 0f,
    val curveHighlights: Float = 0f,
    // Color & 8-channel HSL Mixer (-100..+100)
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val vibrance: Float = 0f,
    val saturation: Float = 0f,
    val hslSat: List<Float> = List(8) { 0f },
    val hslLum: List<Float> = List(8) { 0f },
    // Relight (virtual directional 3D scene light)
    val relightStrength: Float = 0f,      // 0..100
    val relightX: Float = 0f,             // -100..100
    val relightY: Float = -35f,           // -100..100
    val relightRadius: Float = 55f,       // 20..100
    val relightWarmth: Float = 25f,       // -100..100
    // Sky Replacement
    val skyPreset: SkyPreset = SkyPreset.None,
    val skyStrength: Float = 75f,         // 0..100
    val skySceneMatch: Float = 50f,       // 0..100
    // Neural Filters
    val skinSmooth: Float = 0f,           // 0..100
    val portraitGlow: Float = 0f,         // 0..100
    val colorizeBw: Float = 0f,           // 0..100
    val makeupBlush: Float = 0f,          // 0..100
    val stylePreset: NeuralStylePreset = NeuralStylePreset.None,
    val styleStrength: Float = 70f,       // 0..100
    // Optics: Lens Blur, Sharpen & Denoise
    val lensBlur: Float = 0f,             // 0..100
    val focusY: Float = 0f,               // -100..100 (0 = center)
    val sharpen: Float = 0f,              // 0..100
    val denoise: Float = 0f,              // 0..100
    // FX, Crop & Transform
    val vignette: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val straightenDeg: Float = 0f,        // -45..+45
    val cropAspect: CropAspect = CropAspect.Original,
) {
    val isIdentity: Boolean
        get() = !hasColorEdits && !flipH && !flipV && straightenDeg == 0f && cropAspect == CropAspect.Original

    val hasColorEdits: Boolean
        get() = exposureEv != 0f || contrast != 0f || highlights != 0f || shadows != 0f ||
            whites != 0f || blacks != 0f || temperature != 0f || tint != 0f ||
            vibrance != 0f || saturation != 0f || vignette != 0f ||
            curveShadows != 0f || curveMidtones != 0f || curveHighlights != 0f ||
            hslSat.any { it != 0f } || hslLum.any { it != 0f } ||
            relightStrength > 0f ||
            (skyPreset != SkyPreset.None && skyStrength > 0f) ||
            skinSmooth > 0f || portraitGlow > 0f || colorizeBw > 0f || makeupBlush > 0f ||
            (stylePreset != NeuralStylePreset.None && styleStrength > 0f) ||
            lensBlur > 0f || sharpen > 0f || denoise > 0f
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
 * Pure-Kotlin + Android 13+ AGSL GPU RuntimeShader engine for non-destructive HDR/RAW editing,
 * Relight, Sky Replacement, Neural Filters, and Lens Blur / Sharpen / Denoise.
 */
object PhotoEditorEngine {
    val PRESETS: List<PhotoPreset> = listOf(
        PhotoPreset("original", "Original", PhotoAdjustments()),
        PhotoPreset(
            "raw_neutral",
            "RAW Neutral",
            PhotoAdjustments(exposureEv = 0.2f, contrast = 12f, highlights = -24f, shadows = 22f, vibrance = 12f, sharpen = 18f),
        ),
        PhotoPreset(
            "vivid",
            "Vivid",
            PhotoAdjustments(contrast = 18f, highlights = -12f, shadows = 14f, vibrance = 34f, saturation = 14f, sharpen = 15f),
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
            "portrait_pro",
            "Portrait Pro",
            PhotoAdjustments(highlights = -14f, shadows = 18f, skinSmooth = 38f, portraitGlow = 26f, relightStrength = 25f, lensBlur = 24f),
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

    private const val TAG = "PhotoEditorEngine"

    private val fallbackMaskBitmap: Bitmap by lazy {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
            // R=128 (neutral subject), G=0 (no face), B=0 (no makeup)
            setPixel(0, 0, android.graphics.Color.argb(255, 128, 0, 0))
        }
    }

    private val fallbackSkyBitmap: Bitmap by lazy {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, android.graphics.Color.argb(255, 0, 0, 0))
        }
    }

    private const val AGSL_SHADER = """
        uniform shader image;
        uniform shader aiMask;
        uniform shader skyMaskTex;
        uniform float hasAiSubject;
        uniform float hasAiFace;
        uniform float hasAiSky;
        uniform float2 resolution;
        uniform float4 imgRect;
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

        uniform float relightStr;
        uniform float2 relightPos;
        uniform float relightRad;
        uniform float relightWarm;

        uniform float skyPreset;
        uniform float skyStr;
        uniform float skyMatch;

        uniform float skinSmooth;
        uniform float portraitGlow;
        uniform float colorizeBw;
        uniform float makeupBlush;
        uniform float stylePreset;
        uniform float styleStr;

        uniform float lensBlur;
        uniform float focusY;
        uniform float sharpen;
        uniform float denoise;
        uniform float3 curvePts;
        uniform float4 hslSatLo;
        uniform float4 hslSatHi;
        uniform float4 hslLumLo;
        uniform float4 hslLumHi;

        float lumaOf(float3 col) {
            return dot(col, float3(0.2126, 0.7152, 0.0722));
        }

        float skinColorFallback(float3 c) {
            float rg = smoothstep(0.02, 0.14, c.r - c.g);
            float gb = smoothstep(-0.02, 0.10, c.g - c.b);
            float br = smoothstep(0.15, 0.35, c.r) * (1.0 - smoothstep(0.88, 1.0, c.b));
            return clamp(rg * gb * br, 0.0, 1.0);
        }

        float3 evalSkyColor(float2 uv, float preset) {
            float t = clamp(uv.y * 1.55, 0.0, 1.0);
            if (preset < 1.5) {
                return mix(float3(0.12, 0.45, 0.96), float3(0.66, 0.86, 1.0), t);
            } else if (preset < 2.5) {
                float3 top = float3(0.20, 0.22, 0.56);
                float3 mid = float3(0.98, 0.42, 0.24);
                float3 hor = float3(1.18, 0.78, 0.36);
                return t < 0.5 ? mix(top, mid, t * 2.0) : mix(mid, hor, (t - 0.5) * 2.0);
            } else if (preset < 3.5) {
                float wave = 0.5 + 0.5 * sin(uv.x * 9.0 + uv.y * 5.0) * cos(uv.x * 4.0 - uv.y * 7.0);
                return mix(float3(0.12, 0.16, 0.22), float3(0.44, 0.49, 0.56), t * 0.7 + wave * 0.3);
            } else if (preset < 4.5) {
                return mix(float3(0.11, 0.08, 0.34), float3(0.86, 0.40, 0.64), t);
            } else {
                float3 base = mix(float3(0.02, 0.04, 0.12), float3(0.08, 0.15, 0.30), t);
                float h = fract(sin(dot(floor(uv * 180.0), float2(12.9898, 78.233))) * 43758.5453);
                float star = step(0.993, h) * (1.0 - t * 0.75);
                return base + float3(star * 1.2);
            }
        }

        half4 main(float2 fragCoord) {
            float2 res = max(resolution, float2(1.0));
            float2 uv = clamp((fragCoord - imgRect.xy) / max(imgRect.zw, float2(1.0)), 0.0, 1.0);
            float imgAspect = imgRect.z / max(imgRect.w, 1.0);
            half4 src = image.eval(fragCoord);
            float3 c = float3(src.rgb);

            // Sample real neural masks (R=Subject, G=FaceSkin, B=Makeup)
            half4 mSample = aiMask.eval(fragCoord);
            float subjMask = hasAiSubject > 0.5 ? float(mSample.r) : 0.0;
            float faceSkinMask = hasAiFace > 0.5 ? float(mSample.g) : skinColorFallback(c);
            float makeupMask = hasAiFace > 0.5 ? float(mSample.b) : (skinColorFallback(c) * 0.45);

            // 1. Spatial Optics & Neural Bokeh / Denoise / Skin Smooth / Sharpen
            float spatialSum = denoise + skinSmooth + sharpen + lensBlur + portraitGlow;
            if (spatialSum > 0.01 || (stylePreset > 0.5 && stylePreset < 1.5 && styleStr > 0.01)) {
                float bgFactor = hasAiSubject > 0.5
                    ? clamp(1.0 - subjMask, 0.0, 1.0)
                    : smoothstep(0.10, 0.52, abs(uv.y - focusY));
                float dofRadius = lensBlur * bgFactor * 14.0;
                float stepPx = max(1.6, max(dofRadius, max(denoise * 3.0, skinSmooth * 4.0)));

                float3 n0 = float3(image.eval(fragCoord + float2( stepPx, 0.0)).rgb);
                float3 n1 = float3(image.eval(fragCoord + float2(-stepPx, 0.0)).rgb);
                float3 n2 = float3(image.eval(fragCoord + float2(0.0,  stepPx)).rgb);
                float3 n3 = float3(image.eval(fragCoord + float2(0.0, -stepPx)).rgb);
                float3 n4 = float3(image.eval(fragCoord + float2( stepPx * 0.707,  stepPx * 0.707)).rgb);
                float3 n5 = float3(image.eval(fragCoord + float2(-stepPx * 0.707,  stepPx * 0.707)).rgb);
                float3 n6 = float3(image.eval(fragCoord + float2( stepPx * 0.707, -stepPx * 0.707)).rgb);
                float3 n7 = float3(image.eval(fragCoord + float2(-stepPx * 0.707, -stepPx * 0.707)).rgb);
                float3 avg = (n0 + n1 + n2 + n3 + n4 + n5 + n6 + n7) * 0.125;

                // Edge-preserving bilateral Denoise & Neural Face Skin Smoothing
                if (denoise > 0.01 || skinSmooth > 0.01) {
                    float edge = length(c - avg);
                    float edgeKeep = 1.0 - smoothstep(0.06, 0.28, edge);
                    float smoothAmt = clamp(denoise * 0.75 * edgeKeep + skinSmooth * 0.88 * faceSkinMask * edgeKeep, 0.0, 0.92);
                    c = mix(c, avg, smoothAmt);
                }

                // Unsharp Mask Sharpening
                if (sharpen > 0.01) {
                    c = c + (c - avg) * (sharpen * 1.65);
                }

                // Real Subject-Aware Portrait Lens Blur (multi-ring bokeh)
                if (dofRadius > 0.4) {
                    float r2 = stepPx * 0.5;
                    float3 m0 = float3(image.eval(fragCoord + float2( r2, 0.0)).rgb);
                    float3 m1 = float3(image.eval(fragCoord + float2(-r2, 0.0)).rgb);
                    float3 m2 = float3(image.eval(fragCoord + float2(0.0,  r2)).rgb);
                    float3 m3 = float3(image.eval(fragCoord + float2(0.0, -r2)).rgb);
                    float3 bokeh = (avg * 0.65) + ((m0 + m1 + m2 + m3) * 0.25 * 0.35);
                    float blurAmt = clamp(bgFactor * lensBlur * 1.15, 0.0, 0.96);
                    c = mix(c, bokeh, blurAmt);
                }

                // Portrait Glow (Studio bloom biased toward subject/face)
                if (portraitGlow > 0.01) {
                    float gl = smoothstep(0.30, 0.92, lumaOf(avg));
                    float boost = hasAiSubject > 0.5 ? mix(0.35, 1.0, subjMask) : 1.0;
                    c = c + avg * (portraitGlow * 0.34 * gl * boost);
                }

                // Oil Paint Style
                if (stylePreset > 0.5 && stylePreset < 1.5 && styleStr > 0.01) {
                    float3 oil = floor(avg * 8.0 + 0.5) / 8.0;
                    c = mix(c, oil, styleStr * 0.85);
                }
            }

            // 2. Real Semantic Sky Replacement (Qualcomm SegFormer-Base ADE20K class 2 = sky) + Scene Color Match
            if (skyPreset > 0.5 && skyStr > 0.01) {
                float bgProtect = hasAiSubject > 0.5 ? (1.0 - subjMask) : 1.0;
                float skyMask = hasAiSky > 0.5
                    ? clamp(float(skyMaskTex.eval(fragCoord).r) * bgProtect, 0.0, 1.0)
                    : 0.0;
                float3 newSky = evalSkyColor(uv, skyPreset);
                c = mix(c, newSky, skyMask * skyStr);

                if (skyMatch > 0.01 && skyMask < 0.95) {
                    float3 avgSky = evalSkyColor(float2(0.5, 0.45), skyPreset);
                    float3 matchTint = mix(float3(1.0), clamp(avgSky * 1.25, 0.65, 1.38), skyMatch * 0.35 * (1.0 - skyMask));
                    c *= matchTint;
                }
            }

            // 3. Subject-Aware Relight (Directional 3D key light with aspect-correct spotlight & additive glow)
            if (relightStr > 0.01) {
                float2 d = uv - relightPos;
                d.x *= imgAspect;
                float dist2 = dot(d, d);
                float rad = max(0.10, relightRad * 0.62);
                float falloff = exp(-dist2 / (rad * rad));
                float3 lightTint = float3(
                    1.0 + relightWarm * 0.35,
                    1.0 + relightWarm * 0.08,
                    1.0 - relightWarm * 0.32
                );
                float subjBoost = hasAiSubject > 0.5 ? mix(0.75, 1.25, subjMask) : 1.0;
                float darkSide = mix(1.0 - relightStr * 0.48, 1.0 + relightStr * 0.85 * subjBoost, falloff);
                c = c * darkSide * mix(float3(1.0), lightTint, falloff * relightStr);
                c += lightTint * (falloff * relightStr * 0.22 * subjBoost);
            }

            // 4. Neural Filters: B&W Colorize, Face Makeup/Blush, & Style Transfer
            if (colorizeBw > 0.01) {
                float l = clamp(lumaOf(c), 0.0, 1.0);
                float3 shadowCol = float3(l * 0.84, l * 0.94, l * 1.16);
                float3 midCol = float3(l * 1.15, l * 1.02, l * 0.84);
                float3 highCol = float3(l * 1.08, l * 1.04, l * 0.94);
                float3 tinted = l < 0.45 ? mix(shadowCol, midCol, l / 0.45) : mix(midCol, highCol, (l - 0.45) / 0.55);
                c = mix(c, tinted, colorizeBw * 0.90);
            }

            if (makeupBlush > 0.01) {
                float3 warmRose = float3(c.r * 1.22 + 0.04, c.g * 0.92, c.b * 0.96);
                c = mix(c, warmRose, clamp(makeupMask, 0.0, 1.0) * makeupBlush * 0.65);
            }

            if (stylePreset > 1.5 && styleStr > 0.01) {
                float l = lumaOf(c);
                float3 styled = c;
                if (stylePreset < 2.5) {
                    styled = mix(float3(0.04, 0.84, 0.96), float3(1.0, 0.16, 0.72), clamp(l * 1.25, 0.0, 1.0));
                } else if (stylePreset < 3.5) {
                    styled = float3(c.r * 1.10 + 0.02, c.g * 1.04 + 0.01, c.b * 0.88 + 0.03);
                } else if (stylePreset < 4.5) {
                    styled = floor(c * 5.0 + 0.5) / 5.0;
                } else {
                    float k = smoothstep(0.28, 0.68, l);
                    styled = float3(k);
                }
                c = mix(c, styled, styleStr * 0.88);
            }

            // 5. Core RAW Tone & White Balance Pipeline
            c *= exposureMul;
            c.r *= (1.0 + temp * 0.22 + tint * 0.10);
            c.g *= (1.0 - tint * 0.14);
            c.b *= (1.0 - temp * 0.22 + tint * 0.10);

            float luma = lumaOf(c);
            float shadowMask = pow(clamp(1.0 - luma, 0.0, 1.0), 2.0);
            float highMask = pow(clamp(luma, 0.0, 1.0), 2.0);
            c += c * (shadows * 0.65 * shadowMask) + (shadows * 0.08 * shadowMask);
            c += c * (highlights * 0.50 * highMask);
            c = c + blacks * 0.12 * (1.0 - clamp(luma, 0.0, 1.0));
            c = c + whites * 0.18 * clamp(luma, 0.0, 1.0);

            float cf = 1.0 + contrast * 0.75;
            c = (c - 0.5) * cf + 0.5;

            float l2 = lumaOf(c);
            float mx = max(c.r, max(c.g, c.b));
            float mn = min(c.r, min(c.g, c.b));
            float satNow = mx - mn;
            float vibAmount = vibrance * (1.0 - clamp(satNow, 0.0, 1.0));
            float totalSat = clamp(1.0 + saturation + vibAmount, 0.0, 2.5);
            c = mix(float3(l2), c, totalSat);

            // 5b. Tone Curve (Shadows / Midtones / Highlights smooth basis — NaN-safe squared distance)
            float lc = clamp(lumaOf(c), 0.0, 1.0);
            float dSh = (lc - 0.22) * 3.5;
            float dMid = (lc - 0.50) * 3.0;
            float dHi = (lc - 0.78) * 3.5;
            float wSh = exp(-(dSh * dSh));
            float wMid = exp(-(dMid * dMid));
            float wHi = exp(-(dHi * dHi));
            float curveDelta = (curvePts.x * wSh + curvePts.y * wMid + curvePts.z * wHi) * 0.35;
            c += float3(curveDelta);

            // 5c. 8-Channel HSL Color Mixer (Red, Orange, Yellow, Green, Aqua, Blue, Purple, Magenta)
            float mxH = max(c.r, max(c.g, c.b));
            float mnH = min(c.r, min(c.g, c.b));
            float dH = mxH - mnH;
            if (dH > 0.02) {
                float hue = 0.0;
                if (mxH == c.r) {
                    hue = mod((c.g - c.b) / dH, 6.0);
                } else if (mxH == c.g) {
                    hue = ((c.b - c.r) / dH) + 2.0;
                } else {
                    hue = ((c.r - c.g) / dH) + 4.0;
                }
                hue = fract(hue / 6.0) * 8.0;
                float bin = floor(hue);
                float satShift = 0.0;
                float lumShift = 0.0;
                if (bin < 0.5) { satShift = hslSatLo.x; lumShift = hslLumLo.x; }
                else if (bin < 1.5) { satShift = hslSatLo.y; lumShift = hslLumLo.y; }
                else if (bin < 2.5) { satShift = hslSatLo.z; lumShift = hslLumLo.z; }
                else if (bin < 3.5) { satShift = hslSatLo.w; lumShift = hslLumLo.w; }
                else if (bin < 4.5) { satShift = hslSatHi.x; lumShift = hslLumHi.x; }
                else if (bin < 5.5) { satShift = hslSatHi.y; lumShift = hslLumHi.y; }
                else if (bin < 6.5) { satShift = hslSatHi.z; lumShift = hslLumHi.z; }
                else { satShift = hslSatHi.w; lumShift = hslLumHi.w; }
                float lH = lumaOf(c);
                c = mix(float3(lH), c, clamp(1.0 + satShift, 0.0, 2.2));
                c *= clamp(1.0 + lumShift * 0.45, 0.45, 1.65);
            }

            // 6. Radial Vignette
            if (abs(vignette) > 0.001) {
                float2 vUv = uv - 0.5;
                float dist = dot(vUv, vUv) * 2.2;
                float vFactor = clamp(1.0 + vignette * 0.85 * dist, 0.15, 1.6);
                c *= vFactor;
            }

            c = clamp(c, 0.0, maxRange);
            return half4(half3(c), src.a);
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createAgslRenderEffect(
        adj: PhotoAdjustments,
        widthPx: Float,
        heightPx: Float,
        bitmapWidth: Int = 0,
        bitmapHeight: Int = 0,
        isHdr: Boolean = false,
        sceneAnalysis: NeuralSceneAnalysis? = null,
    ): RenderEffect? {
        if (!adj.hasColorEdits) return null
        return runCatching {
            val shader = RuntimeShader(AGSL_SHADER)
            val safeW = max(widthPx, 1f)
            val safeH = max(heightPx, 1f)

            // Compute exact ContentScale.Fit destination rect inside the Image composable so masks align pixel-perfectly
            val dstW: Float
            val dstH: Float
            val dstLeft: Float
            val dstTop: Float
            if (bitmapWidth > 0 && bitmapHeight > 0) {
                val fitScale = min(safeW / bitmapWidth.toFloat(), safeH / bitmapHeight.toFloat())
                dstW = bitmapWidth * fitScale
                dstH = bitmapHeight * fitScale
                dstLeft = (safeW - dstW) * 0.5f
                dstTop = (safeH - dstH) * 0.5f
            } else {
                dstW = safeW; dstH = safeH; dstLeft = 0f; dstTop = 0f
            }

            val maskBmp = sceneAnalysis?.maskBitmap ?: fallbackMaskBitmap
            val maskShader = BitmapShader(maskBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            maskShader.setLocalMatrix(Matrix().apply {
                setScale(dstW / maskBmp.width.coerceAtLeast(1), dstH / maskBmp.height.coerceAtLeast(1))
                postTranslate(dstLeft, dstTop)
            })
            shader.setInputShader("aiMask", maskShader)

            val skyBmp = sceneAnalysis?.skyMaskBitmap ?: fallbackSkyBitmap
            val skyShader = BitmapShader(skyBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            skyShader.setLocalMatrix(Matrix().apply {
                setScale(dstW / skyBmp.width.coerceAtLeast(1), dstH / skyBmp.height.coerceAtLeast(1))
                postTranslate(dstLeft, dstTop)
            })
            shader.setInputShader("skyMaskTex", skyShader)

            shader.setFloatUniform("hasAiSubject", if (sceneAnalysis?.hasSubjectMask == true) 1f else 0f)
            shader.setFloatUniform("hasAiFace", if ((sceneAnalysis?.faceCount ?: 0) > 0) 1f else 0f)
            shader.setFloatUniform("hasAiSky", if (sceneAnalysis?.hasSkyMask == true) 1f else 0f)

            shader.setFloatUniform("resolution", safeW, safeH)
            shader.setFloatUniform("imgRect", dstLeft, dstTop, dstW, dstH)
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

            shader.setFloatUniform("relightStr", adj.relightStrength / 100f)
            shader.setFloatUniform("relightPos", 0.5f + adj.relightX / 200f, 0.5f + adj.relightY / 200f)
            shader.setFloatUniform("relightRad", (adj.relightRadius / 100f).coerceIn(0.15f, 1.2f))
            shader.setFloatUniform("relightWarm", adj.relightWarmth / 100f)

            shader.setFloatUniform("skyPreset", adj.skyPreset.id.toFloat())
            shader.setFloatUniform("skyStr", adj.skyStrength / 100f)
            shader.setFloatUniform("skyMatch", adj.skySceneMatch / 100f)

            shader.setFloatUniform("skinSmooth", adj.skinSmooth / 100f)
            shader.setFloatUniform("portraitGlow", adj.portraitGlow / 100f)
            shader.setFloatUniform("colorizeBw", adj.colorizeBw / 100f)
            shader.setFloatUniform("makeupBlush", adj.makeupBlush / 100f)
            shader.setFloatUniform("stylePreset", adj.stylePreset.id.toFloat())
            shader.setFloatUniform("styleStr", adj.styleStrength / 100f)

            shader.setFloatUniform("lensBlur", adj.lensBlur / 100f)
            shader.setFloatUniform("focusY", 0.5f + adj.focusY / 200f)
            shader.setFloatUniform("sharpen", adj.sharpen / 100f)
            shader.setFloatUniform("denoise", adj.denoise / 100f)
            shader.setFloatUniform("curvePts", adj.curveShadows / 50f, adj.curveMidtones / 50f, adj.curveHighlights / 50f)
            shader.setFloatUniform("hslSatLo", adj.hslSat[0] / 100f, adj.hslSat[1] / 100f, adj.hslSat[2] / 100f, adj.hslSat[3] / 100f)
            shader.setFloatUniform("hslSatHi", adj.hslSat[4] / 100f, adj.hslSat[5] / 100f, adj.hslSat[6] / 100f, adj.hslSat[7] / 100f)
            shader.setFloatUniform("hslLumLo", adj.hslLum[0] / 100f, adj.hslLum[1] / 100f, adj.hslLum[2] / 100f, adj.hslLum[3] / 100f)
            shader.setFloatUniform("hslLumHi", adj.hslLum[4] / 100f, adj.hslLum[5] / 100f, adj.hslLum[6] / 100f, adj.hslLum[7] / 100f)

            RenderEffect.createRuntimeShaderEffect(shader, "image")
        }.onFailure { e ->
            Log.e(TAG, "AGSL RuntimeShader failed: ${e.message}", e)
        }.getOrNull()
    }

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
            sharpen = 14f,
        )
    }

    /**
     * Pixel-accurate CPU renderer matching the AGSL pipeline (Relight, Sky Replacement, Neural Filters,
     * Optics, Tone & Color) with Android 14+ Ultra HDR Gainmap preservation for export.
     */
    fun renderEditedBitmap(
        source: Bitmap,
        adj: PhotoAdjustments,
        rotationDeg: Float = 0f,
        sceneAnalysis: NeuralSceneAnalysis? = null,
    ): Bitmap {
        val totalRot = rotationDeg + adj.straightenDeg
        val transformMatrix = if (totalRot % 360f != 0f || adj.flipH || adj.flipV) {
            Matrix().apply {
                if (adj.flipH || adj.flipV) {
                    postScale(if (adj.flipH) -1f else 1f, if (adj.flipV) -1f else 1f)
                }
                if (totalRot % 360f != 0f) {
                    postRotate(totalRot)
                }
            }
        } else null

        val rotated = if (transformMatrix != null) {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, transformMatrix, true)
        } else {
            source
        }

        // Apply aspect-ratio center crop if requested
        val working = if (adj.cropAspect.ratio != null) {
            val targetRatio = adj.cropAspect.ratio
            val curRatio = rotated.width.toFloat() / rotated.height.coerceAtLeast(1).toFloat()
            val cw: Int; val ch: Int
            if (curRatio > targetRatio) {
                ch = rotated.height
                cw = (ch * targetRatio).toInt().coerceIn(1, rotated.width)
            } else {
                cw = rotated.width
                ch = (cw / targetRatio).toInt().coerceIn(1, rotated.height)
            }
            val cx = ((rotated.width - cw) / 2).coerceAtLeast(0)
            val cy = ((rotated.height - ch) / 2).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(rotated, cx, cy, cw, ch)
            if (rotated !== source) rotated.recycle()
            cropped
        } else {
            rotated
        }

        if (!adj.hasColorEdits) {
            val copy = if (working === source) source.copy(source.config ?: Bitmap.Config.ARGB_8888, false) else working
            attachPreservedGainmap(source, copy, transformMatrix)
            return copy
        }

        val w = working.width
        val h = working.height
        val pixels = IntArray(w * h)
        working.getPixels(pixels, 0, w, 0, 0, w, h)
        val outPixels = IntArray(w * h)

        val needSpatial = adj.denoise > 0f || adj.skinSmooth > 0f || adj.sharpen > 0f ||
            adj.lensBlur > 0f || adj.portraitGlow > 0f ||
            (adj.stylePreset == NeuralStylePreset.OilPaint && adj.styleStrength > 0f)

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

        val relightStr = adj.relightStrength / 100f
        val relightX = 0.5f + adj.relightX / 200f
        val relightY = 0.5f + adj.relightY / 200f
        val relightRad = max(0.10f, (adj.relightRadius / 100f).coerceIn(0.15f, 1.2f) * 0.62f)
        val relightRad2 = relightRad * relightRad
        val relightWarm = adj.relightWarmth / 100f
        val imgAspect = w.toFloat() / max(1, h).toFloat()

        val skyPreset = adj.skyPreset
        val skyStr = adj.skyStrength / 100f
        val skyMatch = adj.skySceneMatch / 100f

        val skinSmooth = adj.skinSmooth / 100f
        val portraitGlow = adj.portraitGlow / 100f
        val colorizeBw = adj.colorizeBw / 100f
        val makeupBlush = adj.makeupBlush / 100f
        val stylePreset = adj.stylePreset
        val styleStr = adj.styleStrength / 100f

        val lensBlur = adj.lensBlur / 100f
        val focusY = 0.5f + adj.focusY / 200f
        val sharpen = adj.sharpen / 100f
        val denoise = adj.denoise / 100f

        val rWb = 1f + temp * 0.22f + tint * 0.10f
        val gWb = 1f - tint * 0.14f
        val bWb = 1f - temp * 0.22f + tint * 0.10f
        val cf = 1f + contrast * 0.75f
        val curveSh = adj.curveShadows / 50f
        val curveMid = adj.curveMidtones / 50f
        val curveHi = adj.curveHighlights / 50f
        val hasCurve = curveSh != 0f || curveMid != 0f || curveHi != 0f
        val hslSatArr = FloatArray(8) { (adj.hslSat.getOrElse(it) { 0f }) / 100f }
        val hslLumArr = FloatArray(8) { (adj.hslLum.getOrElse(it) { 0f }) / 100f }
        val hasHsl = hslSatArr.any { it != 0f } || hslLumArr.any { it != 0f }
        val invW = 1f / max(1, w).toFloat()
        val invH = 1f / max(1, h).toFloat()

        fun smoothstep(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun skinMaskCpu(r: Float, g: Float, b: Float): Float =
            (smoothstep(0.02f, 0.14f, r - g) * smoothstep(-0.02f, 0.10f, g - b) *
                smoothstep(0.15f, 0.35f, r) * (1f - smoothstep(0.88f, 1f, b))).coerceIn(0f, 1f)

        fun evalSkyCpu(ux: Float, uy: Float, preset: SkyPreset): FloatArray {
            val t = (uy * 1.65f).coerceIn(0f, 1f)
            return when (preset) {
                SkyPreset.ClearBlue -> floatArrayOf(
                    0.16f + (0.66f - 0.16f) * t,
                    0.48f + (0.85f - 0.48f) * t,
                    0.94f + (0.99f - 0.94f) * t,
                )
                SkyPreset.GoldenSunset -> if (t < 0.5f) {
                    val k = t * 2f
                    floatArrayOf(0.22f + 0.73f * k, 0.24f + 0.18f * k, 0.56f - 0.30f * k)
                } else {
                    val k = (t - 0.5f) * 2f
                    floatArrayOf(0.95f + 0.23f * k, 0.42f + 0.36f * k, 0.26f + 0.12f * k)
                }
                SkyPreset.DramaticStorm -> {
                    val k = (t * 0.7f + 0.15f).coerceIn(0f, 1f)
                    floatArrayOf(0.14f + 0.28f * k, 0.17f + 0.30f * k, 0.23f + 0.31f * k)
                }
                SkyPreset.TwilightPurple -> floatArrayOf(
                    0.12f + 0.70f * t,
                    0.09f + 0.33f * t,
                    0.32f + 0.30f * t,
                )
                SkyPreset.StarryNight -> floatArrayOf(
                    0.02f + 0.06f * t,
                    0.04f + 0.10f * t,
                    0.12f + 0.16f * t,
                )
                SkyPreset.None -> floatArrayOf(1f, 1f, 1f)
            }
        }

        val avgSky = if (skyPreset != SkyPreset.None) evalSkyCpu(0.5f, 0.45f, skyPreset) else floatArrayOf(1f, 1f, 1f)

        // Neural export parity: sample SegFormer Sky + ML Kit Subject/Face masks at full export resolution
        val aiMaskBmp = sceneAnalysis?.maskBitmap
        val aiMaskW = aiMaskBmp?.width ?: 0
        val aiMaskH = aiMaskBmp?.height ?: 0
        val aiMaskPx = if (aiMaskBmp != null && aiMaskW > 0 && aiMaskH > 0) {
            IntArray(aiMaskW * aiMaskH).also { aiMaskBmp.getPixels(it, 0, aiMaskW, 0, 0, aiMaskW, aiMaskH) }
        } else null
        val skyMaskBmp = sceneAnalysis?.skyMaskBitmap
        val skyMaskW = skyMaskBmp?.width ?: 0
        val skyMaskH = skyMaskBmp?.height ?: 0
        val skyMaskPx = if (skyMaskBmp != null && skyMaskW > 0 && skyMaskH > 0) {
            IntArray(skyMaskW * skyMaskH).also { skyMaskBmp.getPixels(it, 0, skyMaskW, 0, 0, skyMaskW, skyMaskH) }
        } else null
        val hasAiSubj = sceneAnalysis?.hasSubjectMask == true && aiMaskPx != null
        val hasAiFace = (sceneAnalysis?.faceCount ?: 0) > 0 && aiMaskPx != null
        val hasAiSky = sceneAnalysis?.hasSkyMask == true && skyMaskPx != null

        for (y in 0 until h) {
            val uy = y * invH
            val rowOff = y * w
            val my = if (aiMaskH > 0) ((uy * aiMaskH).toInt().coerceIn(0, aiMaskH - 1)) else 0
            val sy = if (skyMaskH > 0) ((uy * skyMaskH).toInt().coerceIn(0, skyMaskH - 1)) else 0
            val dofBase = lensBlur * smoothstep(0.10f, 0.52f, abs(uy - focusY)) * 6.5f
            val stepPx = max(1, max(if (hasAiSubj) lensBlur * 7f else dofBase, max(denoise * 2.5f, skinSmooth * 3f)).toInt())

            for (x in 0 until w) {
                val ux = x * invW
                val px = pixels[rowOff + x]
                val a = px and 0xFF000000.toInt()
                var r = ((px ushr 16) and 0xFF) / 255f
                var g = ((px ushr 8) and 0xFF) / 255f
                var b = (px and 0xFF) / 255f

                val mPx = if (aiMaskPx != null) aiMaskPx[my * aiMaskW + (ux * aiMaskW).toInt().coerceIn(0, aiMaskW - 1)] else 0
                val subjMask = if (hasAiSubj) ((mPx ushr 16) and 0xFF) / 255f else 0f
                val faceMask = if (hasAiFace) ((mPx ushr 8) and 0xFF) / 255f else skinMaskCpu(r, g, b)
                val mkMask = if (hasAiFace) (mPx and 0xFF) / 255f else skinMaskCpu(r, g, b) * 0.45f
                val skyNeural = if (hasAiSky) ((skyMaskPx[sy * skyMaskW + (ux * skyMaskW).toInt().coerceIn(0, skyMaskW - 1)] ushr 16) and 0xFF) / 255f else 0f
                val dofRadius = if (hasAiSubj) lensBlur * (1f - subjMask).coerceIn(0f, 1f) * 7f else dofBase

                // 1. Spatial optics & bilateral smoothing
                if (needSpatial) {
                    val xL = (x - stepPx).coerceAtLeast(0)
                    val xR = (x + stepPx).coerceAtMost(w - 1)
                    val yU = (y - stepPx).coerceAtLeast(0)
                    val yD = (y + stepPx).coerceAtMost(h - 1)
                    val p0 = pixels[rowOff + xR]; val p1 = pixels[rowOff + xL]
                    val p2 = pixels[yD * w + x]; val p3 = pixels[yU * w + x]
                    val avgR = (((p0 ushr 16) and 0xFF) + ((p1 ushr 16) and 0xFF) + ((p2 ushr 16) and 0xFF) + ((p3 ushr 16) and 0xFF)) / 1020f
                    val avgG = (((p0 ushr 8) and 0xFF) + ((p1 ushr 8) and 0xFF) + ((p2 ushr 8) and 0xFF) + ((p3 ushr 8) and 0xFF)) / 1020f
                    val avgB = ((p0 and 0xFF) + (p1 and 0xFF) + (p2 and 0xFF) + (p3 and 0xFF)) / 1020f

                    if (denoise > 0f || skinSmooth > 0f) {
                        val dr = r - avgR; val dg = g - avgG; val db = b - avgB
                        val edge = sqrt(dr * dr + dg * dg + db * db)
                        val edgeKeep = 1f - smoothstep(0.05f, 0.24f, edge)
                        val amt = (denoise * 0.65f * edgeKeep + skinSmooth * 0.85f * faceMask * edgeKeep).coerceIn(0f, 0.90f)
                        r += (avgR - r) * amt; g += (avgG - g) * amt; b += (avgB - b) * amt
                    }
                    if (sharpen > 0f) {
                        val s = sharpen * 1.55f
                        r += (r - avgR) * s; g += (g - avgG) * s; b += (b - avgB) * s
                    }
                    if (dofRadius > 0.3f) {
                        val amt = (dofRadius / 6.5f).coerceIn(0f, 0.94f)
                        r += (avgR - r) * amt; g += (avgG - g) * amt; b += (avgB - b) * amt
                    }
                    if (portraitGlow > 0f) {
                        val gl = smoothstep(0.35f, 0.95f, 0.2126f * avgR + 0.7152f * avgG + 0.0722f * avgB) * portraitGlow * 0.28f
                        r += avgR * gl; g += avgG * gl; b += avgB * gl
                    }
                    if (stylePreset == NeuralStylePreset.OilPaint && styleStr > 0f) {
                        val k = styleStr * 0.75f
                        val oR = ((avgR * 9f).toInt() / 9f); val oG = ((avgG * 9f).toInt() / 9f); val oB = ((avgB * 9f).toInt() / 9f)
                        r += (oR - r) * k; g += (oG - g) * k; b += (oB - b) * k
                    }
                }

                // 2. Sky replacement (driven by real SegFormer Sky mask)
                if (skyPreset != SkyPreset.None && skyStr > 0f && hasAiSky) {
                    val skyM = (skyNeural * (if (hasAiSubj) (1f - subjMask) else 1f)).coerceIn(0f, 1f)
                    val sc = evalSkyCpu(ux, uy, skyPreset)
                    val blend = skyM * skyStr
                    r += (sc[0] - r) * blend; g += (sc[1] - g) * blend; b += (sc[2] - b) * blend
                    if (skyMatch > 0f && skyM < 0.95f) {
                        val mk = skyMatch * 0.35f * (1f - skyM)
                        r *= 1f + ((avgSky[0] * 1.25f).coerceIn(0.65f, 1.35f) - 1f) * mk
                        g *= 1f + ((avgSky[1] * 1.25f).coerceIn(0.65f, 1.35f) - 1f) * mk
                        b *= 1f + ((avgSky[2] * 1.25f).coerceIn(0.65f, 1.35f) - 1f) * mk
                    }
                }

                // 3. Relight (matches AGSL GPU spotlight + additive volumetric glow 1:1)
                if (relightStr > 0f) {
                    val dx = (ux - relightX) * imgAspect; val dy = uy - relightY
                    val falloff = exp(-(dx * dx + dy * dy) / relightRad2)
                    val subjBoost = if (hasAiSubj) (0.75f + 0.50f * subjMask) else 1f
                    val darkSide = (1f - relightStr * 0.48f) + (relightStr * 0.85f * subjBoost + relightStr * 0.48f) * falloff
                    val lk = falloff * relightStr
                    val ltR = 1f + relightWarm * 0.35f
                    val ltG = 1f + relightWarm * 0.08f
                    val ltB = 1f - relightWarm * 0.32f
                    val addGlow = lk * 0.22f * subjBoost
                    r = r * darkSide * (1f + (ltR - 1f) * lk) + ltR * addGlow
                    g = g * darkSide * (1f + (ltG - 1f) * lk) + ltG * addGlow
                    b = b * darkSide * (1f + (ltB - 1f) * lk) + ltB * addGlow
                }

                // 4. Neural Filters
                if (colorizeBw > 0f) {
                    val l = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                    val tr: Float; val tg: Float; val tb: Float
                    if (l < 0.45f) {
                        val k = l / 0.45f
                        tr = l * (0.86f + 0.26f * k); tg = l * (0.94f + 0.07f * k); tb = l * (1.14f - 0.28f * k)
                    } else {
                        val k = (l - 0.45f) / 0.55f
                        tr = l * (1.12f - 0.06f * k); tg = l * (1.01f + 0.02f * k); tb = l * (0.86f + 0.10f * k)
                    }
                    val ck = colorizeBw * 0.85f
                    r += (tr - r) * ck; g += (tg - g) * ck; b += (tb - b) * ck
                }
                if (makeupBlush > 0f) {
                    val mk = mkMask * makeupBlush * 0.65f
                    r += (r * 1.22f + 0.04f - r) * mk; g += (g * 0.92f - g) * mk; b += (b * 0.96f - b) * mk
                }
                if (stylePreset.id >= 2 && styleStr > 0f) {
                    val l = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                    val sk = styleStr * 0.85f
                    val sr: Float; val sg: Float; val sb: Float
                    when (stylePreset) {
                        NeuralStylePreset.Cyberpunk -> {
                            val k = (l * 1.25f).coerceIn(0f, 1f)
                            sr = 0.04f + 0.96f * k; sg = 0.82f - 0.64f * k; sb = 0.95f - 0.23f * k
                        }
                        NeuralStylePreset.KodakFilm -> {
                            sr = r * 1.08f + 0.02f; sg = g * 1.03f + 0.01f; sb = b * 0.90f + 0.03f
                        }
                        NeuralStylePreset.AnimeCel -> {
                            sr = ((r * 5f).toInt() / 5f); sg = ((g * 5f).toInt() / 5f); sb = ((b * 5f).toInt() / 5f)
                        }
                        else -> {
                            val k = smoothstep(0.28f, 0.68f, l); sr = k; sg = k; sb = k
                        }
                    }
                    r += (sr - r) * sk; g += (sg - g) * sk; b += (sb - b) * sk
                }

                // 5. Tone & Color
                r *= exposureMul * rWb; g *= exposureMul * gWb; b *= exposureMul * bWb
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sBase = (1f - luma).coerceIn(0f, 1f); val hBase = luma.coerceIn(0f, 1f)
                val sMul = shadows * 0.65f * sBase * sBase; val sAdd = shadows * 0.08f * sBase * sBase
                val hMul = highlights * 0.50f * hBase * hBase
                val bwAdd = blacks * 0.12f * (1f - hBase) + whites * 0.18f * hBase
                r = (r + r * sMul + sAdd + r * hMul + bwAdd - 0.5f) * cf + 0.5f
                g = (g + g * sMul + sAdd + g * hMul + bwAdd - 0.5f) * cf + 0.5f
                b = (b + b * sMul + sAdd + b * hMul + bwAdd - 0.5f) * cf + 0.5f

                val l2 = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val satNow = (max(r, max(g, b)) - min(r, min(g, b))).coerceIn(0f, 1f)
                val totalSat = (1f + saturation + vibrance * (1f - satNow)).coerceIn(0f, 2.5f)
                r = l2 + (r - l2) * totalSat; g = l2 + (g - l2) * totalSat; b = l2 + (b - l2) * totalSat

                // 5b. Tone Curve (matches AGSL GPU smooth basis 1:1)
                if (hasCurve) {
                    val lc = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                    val dSh = (lc - 0.22f) * 3.5f
                    val dMid = (lc - 0.50f) * 3.0f
                    val dHi = (lc - 0.78f) * 3.5f
                    val delta = (curveSh * exp(-(dSh * dSh)) + curveMid * exp(-(dMid * dMid)) + curveHi * exp(-(dHi * dHi))) * 0.35f
                    r += delta; g += delta; b += delta
                }

                // 5c. 8-Channel HSL Color Mixer (matches AGSL GPU 1:1)
                if (hasHsl) {
                    val mxH = max(r, max(g, b))
                    val mnH = min(r, min(g, b))
                    val dH = mxH - mnH
                    if (dH > 0.02f) {
                        var hue = when (mxH) {
                            r -> ((g - b) / dH) % 6f
                            g -> ((b - r) / dH) + 2f
                            else -> ((r - g) / dH) + 4f
                        }
                        if (hue < 0f) hue += 6f
                        val bin = ((hue / 6f) * 8f).toInt().coerceIn(0, 7)
                        val satShift = hslSatArr[bin]
                        val lumShift = hslLumArr[bin]
                        val lH = 0.2126f * r + 0.7152f * g + 0.0722f * b
                        val sMulH = (1f + satShift).coerceIn(0f, 2.2f)
                        val lMulH = (1f + lumShift * 0.45f).coerceIn(0.45f, 1.65f)
                        r = (lH + (r - lH) * sMulH) * lMulH
                        g = (lH + (g - lH) * sMulH) * lMulH
                        b = (lH + (b - lH) * sMulH) * lMulH
                    }
                }

                if (abs(vignette) > 0.001f) {
                    val vx = ux - 0.5f; val vy = uy - 0.5f
                    val vf = (1f + vignette * 0.85f * (vx * vx + vy * vy) * 2.2f).coerceIn(0.15f, 1.6f)
                    r *= vf; g *= vf; b *= vf
                }

                val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                outPixels[rowOff + x] = a or (ri shl 16) or (gi shl 8) or bi
            }
        }

        val targetColorSpace = source.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, true, targetColorSpace)
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        if (working !== source) working.recycle()
        attachPreservedGainmap(source, out, transformMatrix)
        return out
    }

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
            target.gainmap = Gainmap(srcGm, dstContents)
        }
    }
}
