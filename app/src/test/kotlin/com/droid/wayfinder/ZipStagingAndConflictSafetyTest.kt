// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import com.droid.wayfinder.data.CacheJanitor
import com.droid.wayfinder.data.Conflict
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileOperations
import com.droid.wayfinder.data.FileRepository
import com.droid.wayfinder.data.FileSystem
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.LocalFileSystem
import com.droid.wayfinder.data.ZipCompressOptions
import com.droid.wayfinder.data.ZipCompressionLevel
import com.droid.wayfinder.data.ZipCrypto
import com.droid.wayfinder.data.ZipPasswordRequiredException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class ZipStagingAndConflictSafetyTest : ZipCryptoTestBase() {

    @Test
    fun conflictReplacePreservesExistingFileOnWrongPasswordAndTamperedHmac() = runBlocking {
        val src = File(sandbox, "replace-src.txt").apply { writeText("new decrypted contents") }
        val zipFile = File(sandbox, "replace.zip")
        ops.compress(listOf(src.path), zipFile.path, ZipCompressOptions(ZipCompressionLevel.Normal, password = "good-pw")) {}

        val destDir = File(sandbox, "replace-dest").apply { mkdirs() }
        val existing = File(destDir, "replace-src.txt").apply { writeText("precious existing file") }

        val entryPath = FsPath.child(FsPath.zipRoot(zipFile.path), "replace-src.txt")

        // 1. Wrong password with Conflict.Replace must preserve existing destination file.
        repo.zip.setPassword(zipFile.path, "wrong-pw")
        try {
            ops.transfer(listOf(entryPath), destDir.path, move = false, conflict = Conflict.Replace) {}
            fail("Expected ZipPasswordRequiredException")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
        }
        assertEquals("Existing file must remain intact on wrong password", "precious existing file", existing.readText())
        assertEquals("No temp staging files may linger", listOf("replace-src.txt"), destDir.list()!!.toList())

        // 2. Tampered HMAC with Conflict.Replace must also preserve existing destination file.
        val tampered = File(sandbox, "replace-tampered.zip").apply { writeBytes(zipFile.readBytes()) }
        val (dataOffset, compSize) = ZipCrypto.openZipFile(tampered).use { z ->
            val e = z.getEntry("replace-src.txt")
            e.dataOffset to e.compressedSize
        }
        val rawBytes = tampered.readBytes()
        rawBytes[(dataOffset + compSize - 1).toInt()] = (rawBytes[(dataOffset + compSize - 1).toInt()].toInt() xor 0xFF).toByte()
        tampered.writeBytes(rawBytes)
        repo.zip.setPassword(tampered.path, "good-pw")
        try {
            ops.transfer(
                listOf(FsPath.child(FsPath.zipRoot(tampered.path), "replace-src.txt")),
                destDir.path,
                move = false,
                conflict = Conflict.Replace,
            ) {}
            fail("Expected authentication failure for tampered HMAC")
        } catch (_: IOException) {
        }
        assertEquals("Existing file must remain intact on tampered HMAC", "precious existing file", existing.readText())
        assertEquals("No temp staging files may linger", listOf("replace-src.txt"), destDir.list()!!.toList())

        // 3. Correct password atomically replaces the existing file.
        repo.zip.setPassword(zipFile.path, "good-pw")
        ops.transfer(listOf(entryPath), destDir.path, move = false, conflict = Conflict.Replace) {}
        assertEquals("new decrypted contents", existing.readText())
    }

    @Test
    fun remoteArchiveStagingRespectsSizeCapAndCacheJanitorWipesEncryptedStaging() = runBlocking {
        // 1. stageRemoteArchive caps both declared oversized archives and lying-size streams, and stages inside stagingRoot.
        val stagingRoot = File(sandbox, "cache/zip-stage")
        val bigBytes = ByteArray(4096) { it.toByte() }
        var remoteModified = 1000L
        var reportDeclaredSize = 4096L
        val fakeRemote = object : FileSystem {
            override fun list(path: String) = emptyList<FileEntry>()
            override fun stat(path: String) = FileEntry(path, "big.zip", false, size = reportDeclaredSize, modified = remoteModified)
            override fun mkdir(path: String) = throw IOException("ro")
            override fun createFile(path: String) = throw IOException("ro")
            override fun delete(path: String) = throw IOException("ro")
            override fun rename(path: String, newName: String) = throw IOException("ro")
            override fun openInput(path: String): InputStream = bigBytes.inputStream()
            override fun openOutput(path: String): OutputStream = throw IOException("ro")
        }
        val remoteRepo = FileRepository(LocalFileSystem(), LocalFileSystem(), null, byScheme = mapOf("dav" to fakeRemote))
        val remoteOps = FileOperations(remoteRepo, stagingRoot = stagingRoot)

        // Declared size > maxBytes -> rejected before writing.
        try {
            remoteOps.stageRemoteArchive("dav://nas/big.zip", maxBytes = 1024L)
            fail("Oversized declared remote archive must be rejected")
        } catch (_: IOException) {
        }
        assertEquals(0, stagingRoot.listFiles()?.size ?: 0)

        // Lying declared size (100 bytes) with 4096-byte stream -> rejected and partial file deleted.
        reportDeclaredSize = 100L
        try {
            remoteOps.stageRemoteArchive("dav://nas/big.zip", maxBytes = 1024L)
            fail("Lying oversized remote stream must be rejected")
        } catch (_: IOException) {
        }
        assertEquals(0, stagingRoot.listFiles()?.size ?: 0)

        // Remote password stamp invalidates when remote modified/size changes.
        remoteRepo.zip.setPassword("dav://nas/big.zip", "pw-v1", remoteStamp = 1000L * 31 + 4096L)
        assertEquals("pw-v1", remoteRepo.zip.passwordFor("dav://nas/big.zip", remoteStamp = 1000L * 31 + 4096L))
        assertEquals(null, remoteRepo.zip.passwordFor("dav://nas/big.zip", remoteStamp = 2000L * 31 + 4096L))

        // 2. CacheJanitor.wipeEncryptedStaging wipes zip-open/enc, zip-stage, and (optionally) picker/enc,
        // without touching regular zip-open entries or unrelated caches.
        val cacheDir = File(sandbox, "cache-janitor-test").apply { mkdirs() }
        val encOpen = File(cacheDir, "zip-open/enc/h1/secret.txt").apply { parentFile!!.mkdirs(); writeText("s1") }
        val plainOpen = File(cacheDir, "zip-open/h2/public.txt").apply { parentFile!!.mkdirs(); writeText("p1") }
        val encPicker = File(cacheDir, "picker/enc/123/picked.txt").apply { parentFile!!.mkdirs(); writeText("s2") }
        val zipStage = File(cacheDir, "zip-stage/wf-extract-1.zip").apply { parentFile!!.mkdirs(); writeText("s3") }

        CacheJanitor.wipeEncryptedStaging(cacheDir, includePicker = false)
        assertFalse(encOpen.exists())
        assertFalse(zipStage.exists())
        assertTrue("picker/enc preserved when includePicker=false", encPicker.exists())
        assertTrue("Unencrypted zip-open preserved", plainOpen.exists())

        CacheJanitor.wipeEncryptedStaging(cacheDir, includePicker = true)
        assertFalse(encPicker.exists())
        assertTrue(plainOpen.exists())
    }

    @Test
    fun conflictReplacePreservesTargetAndMimeOnSafAndProvidersWithoutRename() = runBlocking {
        val srcPlain = File(sandbox, "report.pdf").apply { writeText("updated-pdf-payload") }
        val zipFile = File(sandbox, "report-enc.zip")
        ops.compress(
            sources = listOf(srcPlain.path),
            zipPath = zipFile.path,
            options = ZipCompressOptions(ZipCompressionLevel.Normal, password = "pdf-pw"),
        ) {}
        val zipEntryPath = FsPath.child(FsPath.zipRoot(zipFile.path), "report.pdf")

        // 1. SAF-like provider where `rename` throws UnsupportedOperationException and MIME is stamped on creation.
        val safFiles = LinkedHashMap<String, ByteArray>().apply {
            put("saf://tree1/report.pdf", "original-pdf".toByteArray(Charsets.UTF_8))
        }
        val safDirs = LinkedHashSet<String>().apply {
            add("saf://tree1")
        }
        val safMimes = LinkedHashMap<String, String>().apply {
            put("saf://tree1/report.pdf", "application/pdf")
        }
        var safDeletes = 0
        val fakeSaf = object : FileSystem {
            override fun list(path: String): List<FileEntry> {
                val fileKids = safFiles.keys
                    .filter { FsPath.parent(it) == path }
                    .map { FileEntry(it, FsPath.name(it), false, size = safFiles[it]!!.size.toLong(), modified = 1000L) }
                val dirKids = safDirs
                    .filter { it != path && FsPath.parent(it) == path }
                    .map { FileEntry(it, FsPath.name(it), true, modified = 1000L) }
                return dirKids + fileKids
            }
            override fun stat(path: String): FileEntry? = when {
                path in safDirs -> FileEntry(path, FsPath.name(path), true, modified = 1000L)
                safFiles.containsKey(path) -> FileEntry(path, FsPath.name(path), false, size = safFiles[path]!!.size.toLong(), modified = 1000L)
                else -> null
            }
            override fun mkdir(path: String) { safDirs += path }
            override fun createFile(path: String) {
                safFiles[path] = ByteArray(0)
                safMimes.putIfAbsent(path, if (path.endsWith(".pdf")) "application/pdf" else "application/octet-stream")
            }
            override fun delete(path: String) {
                safDeletes++
                safDirs.removeIf { it == path || it.startsWith("$path/") }
                safFiles.keys.filter { it == path || it.startsWith("$path/") }.forEach {
                    safFiles.remove(it)
                    safMimes.remove(it)
                }
            }
            override fun rename(path: String, newName: String): String =
                throw UnsupportedOperationException("DocumentsProvider does not support renameDocument")
            override fun openInput(path: String): InputStream =
                (safFiles[path] ?: throw IOException("404")).inputStream()
            override fun openOutput(path: String): OutputStream {
                if (path in safDirs) throw IOException("Is a directory: $path")
                safMimes.putIfAbsent(path, if (path.endsWith(".pdf")) "application/pdf" else "application/octet-stream")
                return object : ByteArrayOutputStream() {
                    override fun close() {
                        super.close()
                        safFiles[path] = toByteArray()
                    }
                }
            }
        }

        // 2. Path-addressed WebDAV-like provider where `rename` throws UnsupportedOperationException on one share
        // and succeeds on another, recording created staging filenames so we verify extension preservation.
        val davFiles = LinkedHashMap<String, ByteArray>().apply {
            put("dav://nas/no-rename/report.pdf", "dav-original".toByteArray(Charsets.UTF_8))
            put("dav://nas/with-rename/report.pdf", "dav-rename-orig".toByteArray(Charsets.UTF_8))
        }
        val davCreatedNames = ArrayList<String>()
        val fakeDav = object : FileSystem {
            override fun list(path: String): List<FileEntry> = emptyList()
            override fun stat(path: String): FileEntry? = when {
                path in setOf("dav://nas", "dav://nas/no-rename", "dav://nas/with-rename") ->
                    FileEntry(path, FsPath.name(path), true, modified = 1000L)
                davFiles.containsKey(path) ->
                    FileEntry(path, FsPath.name(path), false, size = davFiles[path]!!.size.toLong(), modified = 1000L)
                else -> null
            }
            override fun mkdir(path: String) {}
            override fun createFile(path: String) { davFiles[path] = ByteArray(0) }
            override fun delete(path: String) { davFiles.remove(path) }
            override fun rename(path: String, newName: String): String {
                if (path.startsWith("dav://nas/no-rename/")) {
                    throw UnsupportedOperationException("rename disabled")
                }
                val bytes = davFiles.remove(path) ?: throw IOException("missing $path")
                val dst = FsPath.child(FsPath.parent(path)!!, newName)
                if (davFiles.containsKey(dst)) throw IOException("exists $dst")
                davFiles[dst] = bytes
                return dst
            }
            override fun openInput(path: String): InputStream =
                (davFiles[path] ?: throw IOException("404 $path")).inputStream()
            override fun openOutput(path: String): OutputStream {
                if (!davFiles.containsKey(path)) davCreatedNames += FsPath.name(path)
                return object : ByteArrayOutputStream() {
                    override fun close() {
                        super.close()
                        davFiles[path] = toByteArray()
                    }
                }
            }
        }

        val customRepo = FileRepository(
            LocalFileSystem(),
            LocalFileSystem(),
            null,
            byScheme = mapOf("saf" to fakeSaf, "dav" to fakeDav),
        )
        val customOps = FileOperations(customRepo, stagingRoot = File(sandbox, "replace-stage"))
        val entryOnCustom = FsPath.child(FsPath.zipRoot(zipFile.path), "report.pdf")

        // Wrong password on SAF Replace must NOT delete or corrupt the existing SAF document.
        customRepo.zip.setPassword(zipFile.path, "wrong-pw")
        try {
            customOps.transfer(listOf(entryOnCustom), "saf://tree1", move = false, conflict = Conflict.Replace) {}
            fail("Expected wrong password failure")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
        }
        assertEquals("original-pdf", String(safFiles["saf://tree1/report.pdf"]!!, Charsets.UTF_8))
        assertEquals("application/pdf", safMimes["saf://tree1/report.pdf"])
        assertEquals("SAF target must never be deleted on Replace", 0, safDeletes)

        // Valid password on SAF Replace overwrites in place, preserving MIME and never calling rename/delete.
        customRepo.zip.setPassword(zipFile.path, "pdf-pw")
        customOps.transfer(listOf(entryOnCustom), "saf://tree1", move = false, conflict = Conflict.Replace) {}
        assertEquals("updated-pdf-payload", String(safFiles["saf://tree1/report.pdf"]!!, Charsets.UTF_8))
        assertEquals("application/pdf", safMimes["saf://tree1/report.pdf"])
        assertEquals(0, safDeletes)

        // Replacing an existing SAF *directory* with a regular file (`!srcStat.isDir && dstStat.isDir`):
        // wrong password leaves the directory intact; valid password stages as a file (not `mkdirs()`), deletes the
        // directory, and writes the replacement regular file without `FileNotFoundException: Is a directory`.
        safFiles.remove("saf://tree1/report.pdf")
        safMimes.remove("saf://tree1/report.pdf")
        safDirs += "saf://tree1/report.pdf"
        safFiles["saf://tree1/report.pdf/inside.txt"] = "nested".toByteArray(Charsets.UTF_8)

        customRepo.zip.setPassword(zipFile.path, "wrong-pw")
        try {
            customOps.transfer(listOf(entryOnCustom), "saf://tree1", move = false, conflict = Conflict.Replace) {}
            fail("Expected wrong password failure when replacing SAF directory with file")
        } catch (_: ZipPasswordRequiredException) {
        }
        assertTrue("Existing SAF directory must remain intact on wrong password", "saf://tree1/report.pdf" in safDirs)
        assertEquals("nested", String(safFiles["saf://tree1/report.pdf/inside.txt"]!!, Charsets.UTF_8))

        customRepo.zip.setPassword(zipFile.path, "pdf-pw")
        customOps.transfer(listOf(entryOnCustom), "saf://tree1", move = false, conflict = Conflict.Replace) {}
        assertFalse("Replaced SAF directory must be removed", "saf://tree1/report.pdf" in safDirs)
        assertEquals("updated-pdf-payload", String(safFiles["saf://tree1/report.pdf"]!!, Charsets.UTF_8))
        assertEquals(0, File(sandbox, "replace-stage").listFiles()?.size ?: 0)

        // Path-addressed provider WITHOUT rename: wrong password leaves target intact; valid password replaces without data loss.
        customRepo.zip.setPassword(zipFile.path, "wrong-pw")
        try {
            customOps.transfer(listOf(entryOnCustom), "dav://nas/no-rename", move = false, conflict = Conflict.Replace) {}
            fail("Expected wrong password failure")
        } catch (_: ZipPasswordRequiredException) {
        }
        assertEquals("dav-original", String(davFiles["dav://nas/no-rename/report.pdf"]!!, Charsets.UTF_8))

        customRepo.zip.setPassword(zipFile.path, "pdf-pw")
        customOps.transfer(listOf(entryOnCustom), "dav://nas/no-rename", move = false, conflict = Conflict.Replace) {}
        assertEquals("updated-pdf-payload", String(davFiles["dav://nas/no-rename/report.pdf"]!!, Charsets.UTF_8))
        assertEquals(setOf("dav://nas/no-rename/report.pdf"), davFiles.keys.filter { it.startsWith("dav://nas/no-rename/") }.toSet())

        // Path-addressed provider WITH rename: staged sibling name preserves `.pdf` extension and swaps cleanly.
        customOps.transfer(listOf(entryOnCustom), "dav://nas/with-rename", move = false, conflict = Conflict.Replace) {}
        assertEquals("updated-pdf-payload", String(davFiles["dav://nas/with-rename/report.pdf"]!!, Charsets.UTF_8))
        assertTrue("Staged sibling names must preserve .pdf extension: $davCreatedNames", davCreatedNames.all { it.endsWith(".pdf") })

        // Long Unicode filename clamping preserves extension and stays <= 255 UTF-8 bytes.
        val longName = "𐐷".repeat(90) + ".tar.gz"
        val clamped = FileOperations.buildTempSiblingName("wf-stage", longName)
        assertTrue(clamped.endsWith(".tar.gz"))
        assertTrue(clamped.toByteArray(Charsets.UTF_8).size <= FsPath.MAX_NAME_BYTES)
    }

    @Test
    fun sessionScopedCacheJanitorProtectsActiveSiblingWindowsAndExpiresPickerEnc() {
        val cacheDir = File(sandbox, "multi-win-cache").apply { mkdirs() }
        val now = 1_800_000_000_000L
        CacheJanitor.registerSession("win-active-1")
        CacheJanitor.registerSession("win-active-2")
        try {
            val activeOpen1 = File(cacheDir, "zip-open/enc/win-active-1/h1/secret1.txt").apply { parentFile!!.mkdirs(); writeText("w1") }
            val activeStage1 = File(cacheDir, "zip-stage/win-active-1/remote1.zip").apply { parentFile!!.mkdirs(); writeText("s1") }
            val activeOpen2 = File(cacheDir, "zip-open/enc/win-active-2/h2/secret2.txt").apply { parentFile!!.mkdirs(); writeText("w2") }
            val orphanOpen = File(cacheDir, "zip-open/enc/crashed-session/h3/old.txt").apply { parentFile!!.mkdirs(); writeText("old") }
            val freshPicker = File(cacheDir, "picker/enc/fresh/picked.txt").apply {
                parentFile!!.mkdirs()
                writeText("fresh")
                setLastModified(now - 2 * 60_000L)
                parentFile!!.setLastModified(now - 2 * 60_000L)
            }
            val stalePicker = File(cacheDir, "picker/enc/stale/picked.txt").apply {
                parentFile!!.mkdirs()
                writeText("stale")
                setLastModified(now - CacheJanitor.PICKER_ENC_TTL_MS - 60_000L)
                parentFile!!.setLastModified(now - CacheJanitor.PICKER_ENC_TTL_MS - 60_000L)
            }

            // Simulates a new window starting up (`sweepOrphanedEncryptedStaging`): orphans & expired picker/enc are
            // deleted, while active sibling windows and fresh picker/enc remain untouched.
            CacheJanitor.sweepOrphanedEncryptedStaging(cacheDir, nowMillis = now)
            assertTrue(activeOpen1.exists())
            assertTrue(activeStage1.exists())
            assertTrue(activeOpen2.exists())
            assertFalse("Orphaned session dir must be swept", orphanOpen.exists())
            assertTrue("Fresh picker/enc must survive", freshPicker.exists())
            assertFalse("Expired picker/enc (>15 min) must be evicted", stalePicker.exists())

            // Closing window 2 (`unregisterSession`) deletes ONLY window 2's staging, keeping window 1 intact.
            CacheJanitor.unregisterSession(cacheDir, "win-active-2")
            assertFalse(activeOpen2.exists())
            assertTrue("Sibling window 1 decrypted open must survive window 2 closing", activeOpen1.exists())
            assertTrue("Sibling window 1 stage dir must survive window 2 closing", activeStage1.exists())
            assertTrue(freshPicker.exists())
        } finally {
            CacheJanitor.unregisterSession(cacheDir, "win-active-1")
            CacheJanitor.unregisterSession(cacheDir, "win-active-2")
        }
    }
}
