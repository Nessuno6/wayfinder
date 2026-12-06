// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhotoAndVideoPluginsTest {

    @Test
    fun allAiFunctions_produceMeasurablePixelChanges() {
        val w = 32
        val h = 32
        val src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                // Realistic test scene: bright sky in top half, textured warm skin/grass tones in bottom half
                val r = if (y < h / 2) 140 else (160 + (x * 2) % 40)
                val g = if (y < h / 2) 180 else (120 + (y * 3) % 40)
                val b = if (y < h / 2) 225 else (90 + ((x + y) * 2) % 30)
                src.setPixel(x, y, Color.rgb(r, g, b))
            }
        }
        val skyMask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val aiMask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                skyMask.setPixel(x, y, Color.argb(255, if (y < h / 2) 255 else 0, 0, 0))
                aiMask.setPixel(x, y, Color.argb(255, if (y >= h / 2) 255 else 0, if (y >= h / 2) 255 else 0, if (y >= h / 2) 255 else 0))
            }
        }
        val scene = NeuralSceneAnalysis(
            maskBitmap = aiMask,
            skyMaskBitmap = skyMask,
            hasSubjectMask = true,
            hasSkyMask = true,
            skyCoveragePercent = 50,
            faceCount = 1,
            acceleratorLabel = "Test NPU",
        )

        fun avgDiff(a: Bitmap, b: Bitmap): Double {
            var sum = 0.0
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val pa = a.getPixel(x, y)
                    val pb = b.getPixel(x, y)
                    sum += kotlin.math.abs(Color.red(pa) - Color.red(pb)) +
                        kotlin.math.abs(Color.green(pa) - Color.green(pb)) +
                        kotlin.math.abs(Color.blue(pa) - Color.blue(pb))
                }
            }
            return sum / (w * h * 3.0)
        }

        val cases = listOf(
            "Relight" to PhotoAdjustments(relightStrength = 70f, relightX = 20f, relightY = -20f, relightWarmth = 40f),
            "Sky Replacement" to PhotoAdjustments(skyPreset = SkyPreset.GoldenSunset, skyStrength = 85f, skySceneMatch = 50f),
            "Skin Smooth" to PhotoAdjustments(skinSmooth = 80f),
            "Portrait Glow" to PhotoAdjustments(portraitGlow = 80f),
            "Colorize B&W" to PhotoAdjustments(colorizeBw = 80f),
            "Makeup Blush" to PhotoAdjustments(makeupBlush = 80f),
            "Style OilPaint" to PhotoAdjustments(stylePreset = NeuralStylePreset.OilPaint, styleStrength = 80f),
            "Style Cyberpunk" to PhotoAdjustments(stylePreset = NeuralStylePreset.Cyberpunk, styleStrength = 80f),
            "Style KodakFilm" to PhotoAdjustments(stylePreset = NeuralStylePreset.KodakFilm, styleStrength = 80f),
            "Style AnimeCel" to PhotoAdjustments(stylePreset = NeuralStylePreset.AnimeCel, styleStrength = 80f),
            "Style NoirComic" to PhotoAdjustments(stylePreset = NeuralStylePreset.NoirComic, styleStrength = 80f),
            "Optics LensBlur" to PhotoAdjustments(lensBlur = 80f),
            "Optics Sharpen" to PhotoAdjustments(sharpen = 80f),
            "Optics Denoise" to PhotoAdjustments(denoise = 80f),
            "Tone Curve" to PhotoAdjustments(curveShadows = 30f, curveMidtones = -20f, curveHighlights = 25f),
            "HSL Mixer" to PhotoAdjustments(hslSat = listOf(50f, 50f, 50f, 50f, 50f, 50f, 50f, 50f)),
        )

        for ((name, adj) in cases) {
            assertTrue("$name should mark hasColorEdits", adj.hasColorEdits)
            val out = PhotoEditorEngine.renderEditedBitmap(src, adj, 0f, scene)
            val diff = avgDiff(src, out)
            assertTrue("$name produced near-zero change ($diff)", diff > 0.5)
        }

        // Object Eraser inpainting
        val erased = PhotoEditStore.applyObjectEraser(
            src,
            listOf(EraserStroke(listOf(EraserPoint(0.5f, 0.5f), EraserPoint(0.55f, 0.55f)))),
        )
        assertNotEquals(src.getPixel(16, 16), erased.getPixel(16, 16))
    }

    @Test
    fun photoAdjustments_identityAndPresets() {
        val def = PhotoAdjustments()
        assertTrue(def.isIdentity)
        assertFalse(def.hasColorEdits)

        val edited = def.copy(exposureEv = 0.5f, shadows = 20f)
        assertFalse(edited.isIdentity)
        assertTrue(edited.hasColorEdits)

        val flipOnly = def.copy(flipH = true)
        assertFalse(flipOnly.isIdentity)
        assertFalse(flipOnly.hasColorEdits)

        assertTrue(PhotoEditorEngine.PRESETS.any { it.id == "raw_neutral" })
        assertTrue(PhotoEditorEngine.PRESETS.any { it.id == "bw_pro" })
    }

    @Test
    fun videoPlayerEngine_extensionsAndFormatting() {
        assertTrue(VideoPlayerEngine.isSupportedVideo("movie.mkv"))
        assertTrue(VideoPlayerEngine.isSupportedVideo("clip.MP4"))
        assertTrue(VideoPlayerEngine.isSupportedVideo("capture.webm"))
        assertTrue(VideoPlayerEngine.isSupportedVideo("camera.mov"))
        assertFalse(VideoPlayerEngine.isSupportedVideo("photo.dng"))
        assertFalse(VideoPlayerEngine.isSupportedVideo("notes.md"))

        assertEquals("00:00", VideoPlayerEngine.formatDuration(0L))
        assertEquals("01:05", VideoPlayerEngine.formatDuration(65_000L))
        assertEquals("1:02:03", VideoPlayerEngine.formatDuration(3_723_000L))
        assertEquals("1×", VideoPlayerEngine.formatSpeed(1.0f))
        assertEquals("1.5×", VideoPlayerEngine.formatSpeed(1.5f))
    }

    @Test
    fun docxEngine_roundTripPreservesHeadingsBoldAndXmlChars() {
        assertTrue(DocxEngine.isDocxFile("Report.DOCX"))
        assertTrue(NotepadEngine.isNotepadFile("notes.docx"))

        val original = """
            # Quarterly Summary
            ## Highlights & <Metrics>
            This has **bold text** and regular text.
            Line 4 with "quotes" & 'apostrophes'.
        """.trimIndent()

        val baos = java.io.ByteArrayOutputStream()
        DocxEngine.writeStream(baos, original)
        val roundTripped = DocxEngine.readStream(java.io.ByteArrayInputStream(baos.toByteArray()))
        assertEquals(original, roundTripped)
    }
}
