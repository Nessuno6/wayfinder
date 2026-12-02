// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopPowerFeaturesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun sftpUriParsingAndPaths() {
        val addr = RemoteUri.parse("sftp://alice:secret@devbox:2222/home/alice/code")
        assertNotNull(addr)
        assertEquals(Protocol.SFTP, addr!!.protocol)
        assertEquals("devbox", addr.host)
        assertEquals(2222, addr.port)
        assertEquals("home/alice/code", addr.path)
        assertEquals("alice", addr.user)
        assertEquals("secret", addr.password)
        assertEquals("/home/alice/code", SftpMapping.serverPath(addr.rootPath))
    }

    @Test
    fun expandedArchivePathsRecognized() {
        assertEquals("/tmp/pack.7z" to "sub/file.txt", FsPath.zipSplit("/tmp/pack.7z!/sub/file.txt"))
        assertEquals("/tmp/pack.rar" to "", FsPath.zipSplit("/tmp/pack.rar!"))
        assertTrue(FsPath.isArchive("/tmp/pack.7z!/a.bin"))
        assertTrue(FsPath.isArchive("/tmp/pack.rar!/b.bin"))
    }

    @Test
    fun privilegedLsParserParsesToyboxOutput() {
        val sample = """
            total 16
            drwxrwx--x 4 u0_a123 ext_data_rw 4096 2026-10-15 14:22 com.example.app
            -rw-r--r-- 1 root root 1024 2026-11-01 09:05:12 notes.txt
            lrwxrwxrwx 1 root root 21 2026-01-01 00:00 link -> /target/path
            -rw-r--r-- 1 root root 5 2026-01-01 00:00 ../escape
        """.trimIndent()
        val entries = PrivilegedLsParser.parseListing("/storage/emulated/0/Android/data", sample)
        assertEquals(3, entries.size)
        assertTrue(entries[0].isDir)
        assertEquals("com.example.app", entries[0].name)
        assertFalse(entries[1].isDir)
        assertEquals(1024L, entries[1].size)
        assertTrue(entries[2].isLink)
        assertEquals("link", entries[2].name)
    }

    @Test
    fun terminalAnsiStripping() {
        val raw = "\u001B[32mhello\u001B[0m\r\nworld"
        assertEquals("hello\nworld", TerminalEngine.stripAnsi(raw))
    }

    @Test
    fun storageAnalyzerComputesCategoriesAndLargestFiles() = runTest {
        val root = tmp.newFolder("scan")
        val sub = File(root, "movies").apply { mkdirs() }
        File(sub, "clip.mp4").writeBytes(ByteArray(5000))
        File(root, "main.kt").writeBytes(ByteArray(300))
        File(root, "app.apk").writeBytes(ByteArray(1200))

        val report = StorageAnalyzer.analyzeLocal(root.path)
        assertFalse(report.scanning)
        assertEquals(6500L, report.totalBytes)
        assertEquals(3, report.fileCount)
        assertEquals(5000L, report.byCategory[StorageCategory.Video])
        assertEquals(300L, report.byCategory[StorageCategory.Code])
        assertEquals(1200L, report.byCategory[StorageCategory.Apk])
        assertEquals("clip.mp4", report.largestFiles.first().name)
    }

    @Test
    fun contentQueryRowParserParsesQuickAccessRows() {
        val sample = """
            Row: 0 root_id=dev-1, title=Galaxy S25 Ultra, document_id=dev-1, flags=7, summary=NULL
            Row: 1 document_id=dev-1//Documents, _display_name=Documents, mime_type=vnd.android.document/directory, _size=0, last_modified=1700000000000
        """.trimIndent()
        val rows = SystemDocumentsBridge.parseContentQueryRows(sample)
        assertEquals(2, rows.size)
        assertEquals("Galaxy S25 Ultra", rows[0]["title"])
        assertEquals("", rows[0]["summary"])
        assertEquals("Documents", rows[1]["_display_name"])
    }

    @Test
    fun customShortcutBindingsRoundTripAndDisable() {
        val custom = KeyCombo(android.view.KeyEvent.KEYCODE_J, ctrl = true, shift = true)
        val bindings = ShortcutBindings()
            .withBinding(ShortcutAction.ToggleTerminal, custom)
            .withBinding(ShortcutAction.QuickLook, null)
        val parsed = ShortcutBindings.parse(bindings.serialize())
        assertEquals(custom, parsed.comboOf(ShortcutAction.ToggleTerminal))
        assertEquals("Ctrl + Shift + J", parsed.comboOf(ShortcutAction.ToggleTerminal)?.format())
        assertTrue(parsed.isExplicitlyDisabled(ShortcutAction.QuickLook))
        assertEquals(null, parsed.comboOf(ShortcutAction.QuickLook))
    }
}
