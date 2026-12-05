// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoFormatEngineTest {

    @Test
    fun recognizesStandardAndRawPhotoFormats() {
        listOf(
            "photo.png", "IMG_001.jpg", "pic.JPEG", "apple.heic", "samsung.heif",
            "web.avif", "sticker.webp", "anim.gif", "scan.tiff", "legacy.bmp",
            "20260403_220416.dng", "canon.cr2", "canon.cr3", "nikon.nef", "sony.arw", "fuji.raf",
        ).forEach { name ->
            assertTrue("Expected supported photo: $name", PhotoFormatEngine.isSupportedPhoto(name))
        }
        assertFalse(PhotoFormatEngine.isSupportedPhoto("notes.txt"))
        assertFalse(PhotoFormatEngine.isSupportedPhoto("video.mp4"))
        assertFalse(PhotoFormatEngine.isSupportedPhoto("archive.zip"))
    }

    @Test
    fun distinguishesRawFormatsAndBadges() {
        assertTrue(PhotoFormatEngine.isRawPhoto("20260403_220416.dng"))
        assertTrue(PhotoFormatEngine.isRawPhoto("shot.ARW"))
        assertFalse(PhotoFormatEngine.isRawPhoto("pic.heic"))
        assertFalse(PhotoFormatEngine.isRawPhoto("pic.png"))

        assertEquals("DNG RAW", PhotoFormatEngine.formatBadgeForName("20260403_220416.dng"))
        assertEquals("HEIF", PhotoFormatEngine.formatBadgeForName("IMG.heic"))
        assertEquals("PNG", PhotoFormatEngine.formatBadgeForName("shot.png"))
        assertEquals("AVIF", PhotoFormatEngine.formatBadgeForName("modern.avif"))
    }
}
