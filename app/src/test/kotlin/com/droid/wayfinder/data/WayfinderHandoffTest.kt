// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WayfinderHandoffTest {

    @Test
    fun toPortablePath_normalizesPrimaryStorageAndPreservesVirtualAndRemote() {
        val root = "/storage/emulated/0"
        assertEquals("storage://", WayfinderHandoff.toPortablePath(root, root))
        assertEquals("storage://Download/Specs", WayfinderHandoff.toPortablePath("$root/Download/Specs", root))
        assertEquals(FsPath.HOME_ROOT, WayfinderHandoff.toPortablePath(FsPath.HOME_ROOT, root))
        assertEquals("smb://nas.local/media", WayfinderHandoff.toPortablePath("smb://nas.local/media", root))
        assertEquals("sftp://dev@host/home/dev", WayfinderHandoff.toPortablePath("sftp://dev@host/home/dev", root))
    }

    @Test
    fun toPortablePath_rejectsTraversalAndNulBytes() {
        val root = "/storage/emulated/0"
        assertEquals(FsPath.HOME_ROOT, WayfinderHandoff.toPortablePath("$root/Download/../secret", root))
        assertEquals(FsPath.HOME_ROOT, WayfinderHandoff.toPortablePath("$root/Download/bad\u0000name", root))
    }

    @Test
    fun resolvePortablePath_walksUpToNearestExistingParent() {
        val root = "/storage/emulated/0"
        val existingDirs = setOf(root, "$root/Download")
        val resolved = WayfinderHandoff.resolvePortablePath(
            portablePath = "storage://Download/MissingSub/Deep",
            primaryStorageRoot = root,
            existsCheck = { it in existingDirs },
            isDirCheck = { it in existingDirs },
        )
        assertEquals("$root/Download", resolved)
    }

    @Test
    fun resolvePortablePath_blocksPrivateAppPaths() {
        val root = "/storage/emulated/0"
        val resolved = WayfinderHandoff.resolvePortablePath(
            portablePath = "/data/user/0/com.droid.wayfinder/shared_prefs",
            primaryStorageRoot = root,
            existsCheck = { true },
            isDirCheck = { true },
        )
        assertEquals(FsPath.HOME_ROOT, resolved)
    }

    @Test
    fun resolveExactLocalFile_returnsFileOnlyWhenPresent() {
        val root = "/storage/emulated/0"
        val present = "$root/DCIM/Camera/IMG_001.dng"
        assertEquals(
            present,
            WayfinderHandoff.resolveExactLocalFile(
                portablePath = "storage://DCIM/Camera/IMG_001.dng",
                primaryStorageRoot = root,
                isFileCheck = { it == present },
            ),
        )
        assertNull(
            WayfinderHandoff.resolveExactLocalFile(
                portablePath = "storage://DCIM/Camera/MISSING.dng",
                primaryStorageRoot = root,
                isFileCheck = { it == present },
            ),
        )
    }
}
