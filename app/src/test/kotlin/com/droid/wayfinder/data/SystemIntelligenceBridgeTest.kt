// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemIntelligenceBridgeTest {

    @Test
    fun resolveAbsolutePath_joinsRelativePathWithPrimaryRoot() {
        val resolved = SystemIntelligenceBridge.resolveAbsolutePath(
            rawPath = "Documents/Taxes/2026_return.pdf",
            primaryRoot = "/storage/emulated/0",
        )
        assertEquals("/storage/emulated/0/Documents/Taxes/2026_return.pdf", resolved)
    }

    @Test
    fun resolveAbsolutePath_rejectsBlankAndNullBytes() {
        assertNull(SystemIntelligenceBridge.resolveAbsolutePath("", "/storage/emulated/0"))
        assertNull(SystemIntelligenceBridge.resolveAbsolutePath("bad\u0000path.txt", "/storage/emulated/0"))
    }

    @Test
    fun parsePeople_extractsCommaSeparatedNamesFromTags() {
        val people = SystemIntelligenceBridge.parsePeople(
            "photo Camera SM-S938B 2026-12-21 | people: Alice, Bob, Charlie",
        )
        assertEquals(listOf("Alice", "Bob", "Charlie"), people)
    }

    @Test
    fun formatDescription_photoWithPeopleAndOcr() {
        val desc = SystemIntelligenceBridge.formatDescription(
            itemType = "PHOTO",
            title = "IMG_20261221.jpg",
            rawSubtitle = "Camera • 2026-12-21 • SM-S938B",
            bodyText = "Boarding Pass\nFlight LH1234",
            tags = "photo Camera SM-S938B | people: Alice, Bob",
        )
        assertEquals("Alice, Bob · \"Boarding Pass Flight LH1234\"", desc)
    }

    @Test
    fun formatDescription_screenshotWithOcr() {
        val desc = SystemIntelligenceBridge.formatDescription(
            itemType = "PHOTO",
            title = "Screenshot_2026.png",
            rawSubtitle = "Screenshots • 2026-12-21",
            bodyText = "Order confirmed #98213",
            tags = "photo Screenshots screenshot 2026-12-21",
        )
        assertEquals("Screenshot · \"Order confirmed #98213\"", desc)
    }

    @Test
    fun formatDescription_photoWithCameraAndLocationNoOcr() {
        val desc = SystemIntelligenceBridge.formatDescription(
            itemType = "PHOTO",
            title = "IMG_001.jpg",
            rawSubtitle = "Camera • 2026-12-21 • Galaxy S25 Ultra",
            bodyText = "",
            tags = "photo Camera geotagged 2026-12-21",
        )
        assertEquals("Galaxy S25 Ultra · Location tagged", desc)
    }

    @Test
    fun formatDescription_documentTruncatesCleanlyAtWordBoundary() {
        val longBody = "Quarterly financial summary covering revenue growth, operating expenses, " +
            "capital allocations, and projected milestones for the upcoming fiscal year across all divisions."
        val desc = SystemIntelligenceBridge.formatDescription(
            itemType = "FILE",
            title = "Q4_Report.docx",
            rawSubtitle = "Documents • 240 KB • DOCX",
            bodyText = longBody,
            tags = "file docx Documents",
        )
        assertTrue(desc.endsWith("…"))
        assertTrue(desc.length <= 110)
        assertTrue(desc.startsWith("Quarterly financial summary"))
    }

    @Test
    fun formatDescription_videoOmitsIsoDate() {
        val desc = SystemIntelligenceBridge.formatDescription(
            itemType = "VIDEO",
            title = "clip.mp4",
            rawSubtitle = "Movies • 2026-12-21 • 01:42",
            bodyText = "",
            tags = "video Movies",
        )
        assertEquals("Movies · 01:42", desc)
    }

    @Test
    fun toRelativePath_stripsPrimaryRootForDescribeEndpoint() {
        val rel = SystemIntelligenceBridge.toRelativePath(
            absolutePath = "/storage/emulated/0/Documents/Taxes/2026_return.pdf",
            primaryRoot = "/storage/emulated/0",
        )
        assertEquals("Documents/Taxes/2026_return.pdf", rel)
        assertNull(SystemIntelligenceBridge.toRelativePath("/storage/emulated/0", "/storage/emulated/0"))
        assertNull(SystemIntelligenceBridge.toRelativePath("/other/volume/file.pdf", "/storage/emulated/0"))
    }
}
