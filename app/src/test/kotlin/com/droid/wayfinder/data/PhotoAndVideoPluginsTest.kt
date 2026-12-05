// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoAndVideoPluginsTest {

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
}
