// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.ZipCompressOptions
import com.droid.wayfinder.data.ZipCompressionLevel
import com.droid.wayfinder.data.ZipFileSystem
import com.droid.wayfinder.data.ZipWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipFile as JdkZipFile
import java.util.zip.ZipInputStream

class ZipWriterAndArchiveFormatTest : ZipCryptoTestBase() {

    // ------------------------------------------------------------------ Compression levels (unencrypted)

    @Test
    fun compressionLevelsProduceExpectedMethodsSizesAndStandardCompatibility() = runBlocking {
        val srcDir = File(sandbox, "src").apply { mkdirs() }
        val compressible = buildString {
            repeat(2000) { i -> append("Wayfinder compression test line #$i — the quick brown fox jumps over the lazy dog.\n") }
        }.toByteArray(Charsets.UTF_8)
        val binary = ByteArray(16_384) { ((it * 31 + 17) and 0xFF).toByte() }
        File(srcDir, "text.txt").writeBytes(compressible)
        File(srcDir, "data.bin").writeBytes(binary)
        File(srcDir, "empty.txt").writeBytes(ByteArray(0))

        val sizes = mutableMapOf<ZipCompressionLevel, Long>()
        for (level in ZipCompressionLevel.entries) {
            val zipFile = File(sandbox, "out-${level.name}.zip")
            ops.compress(
                sources = listOf(srcDir.path),
                zipPath = zipFile.path,
                onProgress = {},
                options = ZipCompressOptions(level = level),
            )
            sizes[level] = zipFile.length()

            // Verify standard java.util.zip.ZipFile reads every entry cleanly.
            JdkZipFile(zipFile).use { jf ->
                val textEntry = jf.getEntry("src/text.txt")
                assertEquals(
                    if (level == ZipCompressionLevel.None) java.util.zip.ZipEntry.STORED else java.util.zip.ZipEntry.DEFLATED,
                    textEntry.method,
                )
                if (level == ZipCompressionLevel.None) {
                    assertEquals(compressible.size.toLong(), textEntry.compressedSize)
                }
                assertArrayEquals(compressible, jf.getInputStream(textEntry).readBytes())
                assertArrayEquals(binary, jf.getInputStream(jf.getEntry("src/data.bin")).readBytes())
                assertEquals(0, jf.getInputStream(jf.getEntry("src/empty.txt")).readBytes().size)
            }

            // Verify java.util.zip.ZipInputStream reads STORED & DEFLATED cleanly (catches bit-3 STORED bugs).
            val streamed = mutableMapOf<String, ByteArray>()
            ZipInputStream(zipFile.inputStream()).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    if (!e.isDirectory) streamed[e.name] = zis.readBytes()
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            assertArrayEquals(compressible, streamed["src/text.txt"])
            assertArrayEquals(binary, streamed["src/data.bin"])
            assertEquals(0, streamed["src/empty.txt"]!!.size)

            // Verify Wayfinder's own extract matches byte-for-byte.
            val outParent = File(sandbox, "ext-${level.name}").apply { mkdirs() }
            val outDir = ops.extract(zipFile.path, outParent.path, {})
            assertArrayEquals(compressible, File(outDir, "src/text.txt").readBytes())
            assertArrayEquals(binary, File(outDir, "src/data.bin").readBytes())
            assertEquals(0, File(outDir, "src/empty.txt").readBytes().size)
        }

        // Uncompressed must be noticeably larger than deflated, and Maximum <= Fast.
        assertTrue("None (${sizes[ZipCompressionLevel.None]}) > Fast (${sizes[ZipCompressionLevel.Fast]})", sizes[ZipCompressionLevel.None]!! > sizes[ZipCompressionLevel.Fast]!!)
        assertTrue("Maximum (${sizes[ZipCompressionLevel.Maximum]}) <= Fast (${sizes[ZipCompressionLevel.Fast]})", sizes[ZipCompressionLevel.Maximum]!! <= sizes[ZipCompressionLevel.Fast]!!)
    }

    // ------------------------------------------------------------------ Exclude hidden files

    @Test
    fun excludeHiddenSkipsDotfilesAndDotFoldersAtAllDepths() = runBlocking {
        val project = File(sandbox, "proj").apply { mkdirs() }
        File(project, "README.md").writeText("hello")
        File(project, ".env").writeText("SECRET=1")
        File(project, ".git").apply { mkdirs(); File(this, "HEAD").writeText("ref: refs/heads/main") }
        File(project, "src").apply {
            mkdirs()
            File(this, "App.kt").writeText("fun main() {}")
            File(this, ".DS_Store").writeText("junk")
        }
        val topDot = File(sandbox, ".top-hidden").apply { writeText("hidden at top level") }

        val zipExcluded = File(sandbox, "no-hidden.zip")
        ops.compress(
            sources = listOf(project.path, topDot.path),
            zipPath = zipExcluded.path,
            onProgress = {},
            options = ZipCompressOptions(excludeHidden = true),
        )
        val excludedNames = JdkZipFile(zipExcluded).use { z -> z.entries().toList().map { it.name }.toSet() }
        assertTrue("proj/README.md" in excludedNames)
        assertTrue("proj/src/App.kt" in excludedNames)
        assertFalse(".top-hidden" in excludedNames)
        assertFalse("proj/.env" in excludedNames)
        assertFalse("proj/.git/" in excludedNames)
        assertFalse("proj/.git/HEAD" in excludedNames)
        assertFalse("proj/src/.DS_Store" in excludedNames)

        val zipIncluded = File(sandbox, "with-hidden.zip")
        ops.compress(
            sources = listOf(project.path, topDot.path),
            zipPath = zipIncluded.path,
            onProgress = {},
            options = ZipCompressOptions(excludeHidden = false),
        )
        val includedNames = JdkZipFile(zipIncluded).use { z -> z.entries().toList().map { it.name }.toSet() }
        assertTrue(".top-hidden" in includedNames)
        assertTrue("proj/.env" in includedNames)
        assertTrue("proj/.git/HEAD" in includedNames)
        assertTrue("proj/src/.DS_Store" in includedNames)
    }

    @Test
    fun compressSkipsFileSymlinksAndTopLevelDirectorySymlinks() = runBlocking {
        val outside = File(sandbox, "outside-secret").apply {
            mkdirs()
            File(this, "secret.txt").writeText("top secret outside")
        }
        val work = File(sandbox, "sym-work").apply { mkdirs() }
        File(work, "real.txt").writeText("real")
        val nestedFileLink = Files.createSymbolicLink(File(work, "link-file.txt").toPath(), File(outside, "secret.txt").toPath()).toFile()
        val topDirLink = Files.createSymbolicLink(File(sandbox, "top-dir-link").toPath(), outside.toPath()).toFile()
        val topFileLink = Files.createSymbolicLink(File(sandbox, "top-file-link.txt").toPath(), File(outside, "secret.txt").toPath()).toFile()

        assertTrue(FileInfo.isSymlink(nestedFileLink.path))
        val zipFile = File(sandbox, "no-symlinks.zip")
        ops.compress(listOf(work.path, topDirLink.path, topFileLink.path), zipFile.path) {}

        val names = JdkZipFile(zipFile).use { z -> z.entries().toList().map { it.name } }
        assertTrue("Real file must be included: $names", "sym-work/real.txt" in names)
        assertFalse("Nested file symlink must be skipped: $names", names.any { it.contains("link-file") })
        assertFalse("Top-level dir symlink must be skipped: $names", names.any { it.contains("top-dir-link") || it.contains("secret.txt") })
        assertFalse("Top-level file symlink must be skipped: $names", names.any { it.contains("top-file-link") })
    }

    @Test
    fun unixSymlinkAndSpecialModeZipEntriesAreIgnoredInBrowseSummaryAndExtract() = runBlocking {
        val okData = "safe content".toByteArray(Charsets.UTF_8)
        val linkTarget = "../../etc/passwd".toByteArray(Charsets.UTF_8)
        val zipBytes = buildMultiEntryZip(
            listOf(
                RawZipSpec("ok.txt", 0x0800, 0, CRC32().apply { update(okData) }.value, okData, okData.size.toLong(), ByteArray(0), 20, externalAttrs = 0x81A40000L),
                RawZipSpec("sym_escape", 0x0800, 0, CRC32().apply { update(linkTarget) }.value, linkTarget, linkTarget.size.toLong(), ByteArray(0), 20, externalAttrs = 0xA1FF0000L),
                RawZipSpec("fifo_node", 0x0800, 0, 0L, ByteArray(0), 0L, ByteArray(0), 20, externalAttrs = 0x11A40000L),
            ),
        )
        val specialZip = File(sandbox, "unix-special.zip").apply { writeBytes(zipBytes) }

        val zfs = ZipFileSystem()
        val listed = zfs.list(FsPath.zipRoot(specialZip.path)).map { it.name }
        assertEquals(listOf("ok.txt"), listed)

        val summary = ZipFileSystem.summary(specialZip)
        assertEquals(1, summary.total)
        assertEquals(listOf("ok.txt"), summary.entries.map { it.first })

        val outDir = ops.extract(specialZip.path, File(sandbox, "special-out").apply { mkdirs() }.path, {})
        assertEquals(listOf("ok.txt"), File(outDir).list()!!.toList())
        assertEquals("safe content", File(outDir, "ok.txt").readText())
    }

    @Test
    fun zipWriterForceZip64ProducesCompliantArchivesReadableByJdkAndCommonsCompress() = runBlocking {
        val payload = "ZIP64 compliance test payload!\n".repeat(120).toByteArray(Charsets.UTF_8)
        val rawBytes = ByteArray(1024) { (it * 13).toByte() }

        // 1. Unencrypted STORED & DEFLATED with forceZip64 = true.
        for (level in listOf(ZipCompressionLevel.None, ZipCompressionLevel.Normal)) {
            val zf = File(sandbox, "z64-${level.name}.zip")
            zf.outputStream().use { fos ->
                ZipWriter(fos, level = level, password = null, forceZip64 = true).use { zw ->
                    zw.addDirectory("sub/", 1_700_000_000_000L)
                    zw.addFile("sub/text.txt", 1_700_000_000_000L, payload.size.toLong(), { payload.inputStream() })
                    zw.addFile("sub/raw.bin", 1_700_000_000_000L, rawBytes.size.toLong(), { rawBytes.inputStream() })
                    zw.finish()
                }
            }

            // Readable by java.util.zip.ZipInputStream (validates LFH + DD).
            val streamed = HashMap<String, ByteArray>()
            ZipInputStream(zf.inputStream()).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    if (!e.isDirectory) streamed[e.name] = zis.readBytes()
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            assertArrayEquals("ZipInputStream text ($level)", payload, streamed["sub/text.txt"])
            assertArrayEquals("ZipInputStream raw ($level)", rawBytes, streamed["sub/raw.bin"])

            // Readable by java.util.zip.ZipFile (validates ZIP64 EOCD + Locator + CDH).
            JdkZipFile(zf).use { jf ->
                assertArrayEquals("JdkZipFile text ($level)", payload, jf.getInputStream(jf.getEntry("sub/text.txt")).readBytes())
                assertArrayEquals("JdkZipFile raw ($level)", rawBytes, jf.getInputStream(jf.getEntry("sub/raw.bin")).readBytes())
            }

            // Readable by commons-compress ZipFile + FileOperations.extract.
            val outDir = ops.extract(zf.path, File(sandbox, "ext-z64-${level.name}").apply { mkdirs() }.path, {})
            assertArrayEquals(payload, File(outDir, "sub/text.txt").readBytes())
            assertArrayEquals(rawBytes, File(outDir, "sub/raw.bin").readBytes())
        }

        // 2. AES-256 encrypted with forceZip64 = true.
        val aesZ64 = File(sandbox, "z64-aes.zip")
        aesZ64.outputStream().use { fos ->
            ZipWriter(fos, level = ZipCompressionLevel.Normal, password = "z64-secret", forceZip64 = true).use { zw ->
                zw.addFile("vault.txt", 1_700_000_000_000L, payload.size.toLong(), { payload.inputStream() })
                zw.finish()
            }
        }
        val outAes = ops.extract(aesZ64.path, File(sandbox, "ext-z64-aes").apply { mkdirs() }.path, {}, password = "z64-secret")
        assertArrayEquals(payload, File(outAes, "vault.txt").readBytes())

        // 3. Exact 0xFFFFFFFFL (4 GiB - 1) Data Descriptor boundary matches OpenJDK 21 / Android ZipInputStream.readEnd (`> 0xFFFFFFFFL`),
        // and encodeDataDescriptor emits exact 16-byte (32-bit) vs 24-byte (64-bit) little-endian descriptors.
        assertFalse(ZipWriter.shouldWriteZip64DataDescriptor(0xFFFFFFFFL, 0xFFFFFFFFL))
        assertTrue(ZipWriter.shouldWriteZip64DataDescriptor(0x1_0000_0000L, 10L))
        assertTrue(ZipWriter.shouldWriteZip64DataDescriptor(10L, 0x1_0000_0000L))

        val dd32 = ZipWriter.encodeDataDescriptor(0x89ABCDEF, 0xFFFFFFFFL, 0xFFFFFFFFL, zip64 = false)
        assertEquals(16, dd32.size)
        val bb32 = ByteBuffer.wrap(dd32).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x08074B50, bb32.int)
        assertEquals(0x89ABCDEF.toInt(), bb32.int)
        assertEquals(0xFFFFFFFFL, bb32.int.toLong() and 0xFFFFFFFFL)
        assertEquals(0xFFFFFFFFL, bb32.int.toLong() and 0xFFFFFFFFL)

        val dd64 = ZipWriter.encodeDataDescriptor(0x12345678L, 0x1_0000_0005L, 0x2_0000_0009L, zip64 = true)
        assertEquals(24, dd64.size)
        val bb64 = ByteBuffer.wrap(dd64).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x08074B50, bb64.int)
        assertEquals(0x12345678, bb64.int)
        assertEquals(0x1_0000_0005L, bb64.long)
        assertEquals(0x2_0000_0009L, bb64.long)
    }

    @Test
    fun zipWriterRejectsEntryNamesExceeding65535Bytes() = runBlocking {
        val tooLong = "a".repeat(65_536)
        val out = ByteArrayOutputStream()
        ZipWriter(out).use { zw ->
            try {
                zw.addDirectory(tooLong, 0L)
                fail("addDirectory must reject > 65,535-byte names")
            } catch (_: IOException) {
            }
            try {
                zw.addFile(tooLong, 0L, 1L, { byteArrayOf(1).inputStream() })
                fail("addFile must reject > 65,535-byte names")
            } catch (_: IOException) {
            }
        }
    }
}
