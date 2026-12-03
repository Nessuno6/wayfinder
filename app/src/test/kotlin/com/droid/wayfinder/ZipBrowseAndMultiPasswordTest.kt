// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import com.droid.wayfinder.data.AesStrength
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileOperations
import com.droid.wayfinder.data.FileRepository
import com.droid.wayfinder.data.FileSystem
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.LocalFileSystem
import com.droid.wayfinder.data.WinZipAesCtrCipher
import com.droid.wayfinder.data.ZipCompressOptions
import com.droid.wayfinder.data.ZipCompressionLevel
import com.droid.wayfinder.data.ZipCrypto
import com.droid.wayfinder.data.ZipFileSystem
import com.droid.wayfinder.data.ZipPasswordRequiredException
import com.droid.wayfinder.data.ZipWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class ZipBrowseAndMultiPasswordTest : ZipCryptoTestBase() {

    // ------------------------------------------------------------------ ZipFileSystem lazy password behavior

    @Test
    fun zipFileSystemBrowsesWithoutPasswordAndRequiresPasswordOnlyForEncryptedContent() = runBlocking {
        // Build a mixed archive: public.txt (unencrypted) + sub/secret.txt (AES-256 encrypted).
        val zipFile = File(sandbox, "mixed.zip")
        val pw = "open-sesame"
        zipFile.outputStream().use { fos ->
            ZipWriter(fos, level = ZipCompressionLevel.Normal, password = null).use { _ -> }
        }
        // Create a real mixed zip by combining an unencrypted entry and an AES entry via a pure test builder.
        val encDir = File(sandbox, "enc-dir").apply { mkdirs() }
        File(encDir, "secret.txt").writeText("top secret")
        val lockedZip = File(sandbox, "locked.zip")
        ops.compress(listOf(encDir.path), lockedZip.path, ZipCompressOptions(password = pw)) {}

        val zfs = repo.zip
        val root = FsPath.zipRoot(lockedZip.path)

        // 1. Browsing & Quick Look summary succeed without any password!
        val topEntries = zfs.list(root)
        assertEquals(listOf("enc-dir"), topEntries.map { it.name })
        val innerEntries = zfs.list(FsPath.child(root, "enc-dir"))
        assertEquals(1, innerEntries.size)
        assertEquals("secret.txt", innerEntries[0].name)
        assertTrue("Encrypted file must be flagged isEncrypted", innerEntries[0].isEncrypted)

        val summary = ZipFileSystem.summary(lockedZip)
        assertTrue(summary.encrypted)
        assertTrue(summary.total >= 1)

        // 2. needsPassword reports true for archive, folder containing encrypted file, and encrypted file.
        val secretPath = innerEntries[0].path
        assertTrue(zfs.needsPassword(lockedZip.path))
        assertTrue(zfs.needsPassword(FsPath.child(root, "enc-dir")))
        assertTrue(zfs.needsPassword(secretPath))

        // 3. Reading without password throws ZipPasswordRequiredException(wrongPassword = false).
        try {
            zfs.openInput(secretPath).use { it.readBytes() }
            fail("Expected ZipPasswordRequiredException")
        } catch (e: ZipPasswordRequiredException) {
            assertFalse(e.wrongPassword)
        }

        // 4. Setting wrong password throws ZipPasswordRequiredException(wrongPassword = true) and evicts it.
        zfs.setPassword(lockedZip.path, "wrong")
        try {
            zfs.openInput(secretPath).use { it.readBytes() }
            fail("Expected ZipPasswordRequiredException for wrong password")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
        }
        assertTrue("Bad password must be evicted from cache", zfs.needsPassword(secretPath))

        // 5. Setting correct password unlocks reads without re-prompting.
        zfs.setPassword(lockedZip.path, pw)
        assertFalse(zfs.needsPassword(secretPath))
        assertEquals("top secret", zfs.openInput(secretPath).use { it.readBytes().decodeToString() })

        // 6. Replacing the archive on disk invalidates the cached password (stamp check).
        File(encDir, "extra.txt").writeText("more content to change file length")
        ops.compress(listOf(encDir.path), lockedZip.path, ZipCompressOptions(password = "new-password")) {}
        assertTrue("Replaced archive must invalidate old cached password", zfs.needsPassword(lockedZip.path))
    }

    // ------------------------------------------------------------------ Remote encrypted ZIP extraction

    @Test
    fun remoteEncryptedZipPromptsAndExtractsCleanly() = runBlocking {
        val src = File(sandbox, "remote-doc.txt").apply { writeText("Remote encrypted document") }
        val backingZip = File(sandbox, "remote-backing.zip")
        val pw = "cloud-secret"
        ops.compress(listOf(src.path), backingZip.path, ZipCompressOptions(password = pw)) {}

        val fakeRemoteFs = object : FileSystem {
            override fun list(path: String) = emptyList<FileEntry>()
            override fun stat(path: String): FileEntry? =
                if (path == "dav://nas/remote-backing.zip") FileEntry(path, "remote-backing.zip", false, backingZip.length()) else null
            override fun mkdir(path: String) = throw IOException("ro")
            override fun createFile(path: String) = throw IOException("ro")
            override fun delete(path: String) = throw IOException("ro")
            override fun rename(path: String, newName: String) = throw IOException("ro")
            override fun openInput(path: String): InputStream = backingZip.inputStream()
            override fun openOutput(path: String): OutputStream = throw IOException("ro")
        }
        val remoteRepo = FileRepository(LocalFileSystem(), LocalFileSystem(), null, byScheme = mapOf("dav" to fakeRemoteFs))
        val remoteOps = FileOperations(remoteRepo)

        // Missing password -> immediate ZipPasswordRequiredException(wrongPassword = false).
        val outFail = File(sandbox, "remote-out-fail").apply { mkdirs() }
        try {
            remoteOps.extract("dav://nas/remote-backing.zip", outFail.path, {})
            fail("Expected ZipPasswordRequiredException")
        } catch (e: ZipPasswordRequiredException) {
            assertFalse(e.wrongPassword)
            assertEquals("dav://nas/remote-backing.zip", e.archivePath)
        }
        assertEquals(0, outFail.list()!!.size)

        // Wrong password -> ZipPasswordRequiredException(wrongPassword = true).
        try {
            remoteOps.extract("dav://nas/remote-backing.zip", outFail.path, {}, password = "bad")
            fail("Expected ZipPasswordRequiredException")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
        }
        assertEquals(0, outFail.list()!!.size)

        // Correct password -> succeeds.
        val outOk = File(sandbox, "remote-out-ok").apply { mkdirs() }
        val extracted = remoteOps.extract("dav://nas/remote-backing.zip", outOk.path, {}, password = pw)
        assertEquals("Remote encrypted document", File(extracted, "remote-doc.txt").readText())
    }

    @Test
    fun mixedArchiveOnlyRequiresPasswordForEncryptedEntries() {
        val plainBytes = "public readme".toByteArray(Charsets.UTF_8)
        val secretBytes = "classified payload".toByteArray(Charsets.UTF_8)
        val pw = "mix-pass"
        val mixedZip = File(sandbox, "mixed-real.zip").apply {
            writeBytes(buildMixedZip(plainBytes, secretBytes, pw))
        }

        val zfs = repo.zip
        val root = FsPath.zipRoot(mixedZip.path)
        val pubPath = FsPath.child(root, "public.txt")
        val secPath = FsPath.child(root, "vault/secret.txt")

        assertFalse("Unencrypted entry must not require password", zfs.needsPassword(pubPath))
        assertTrue("Encrypted entry must require password", zfs.needsPassword(secPath))
        assertTrue("Folder containing encrypted entry must require password", zfs.needsPassword(FsPath.child(root, "vault")))
        assertEquals("public readme", zfs.openInput(pubPath).use { it.readBytes().decodeToString() })

        try {
            zfs.openInput(secPath).use { it.readBytes() }
            fail("Encrypted entry must require password")
        } catch (e: ZipPasswordRequiredException) {
            assertFalse(e.wrongPassword)
        }

        zfs.setPassword(mixedZip.path, pw)
        assertEquals("classified payload", zfs.openInput(secPath).use { it.readBytes().decodeToString() })
    }

    @Test
    fun multiPasswordZipUnlocksAndExtractsEntriesWithDistinctPasswords() = runBlocking {
        val p1 = "alpha content".toByteArray(Charsets.UTF_8)
        val p2 = "beta content".toByteArray(Charsets.UTF_8)
        val pw1 = "first-secret"
        val pw2 = "second-secret"

        fun makeAesSpec(name: String, plain: ByteArray, pw: String, saltSeed: Int): RawZipSpec {
            val salt = ByteArray(16) { (saltSeed + it).toByte() }
            val d = ZipCrypto.pbkdf2HmacSha1(pw.toByteArray(Charsets.UTF_8), salt, 1000, 66)
            val ct = deflateRaw(plain).also { WinZipAesCtrCipher(d.copyOfRange(0, 32)).processInPlace(it, 0, it.size) }
            val tag = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(d.copyOfRange(32, 64), "HmacSHA1")) }.doFinal(ct).copyOf(10)
            return RawZipSpec(name, 0x0801, 99, 0L, salt + d.copyOfRange(64, 66) + ct + tag, plain.size.toLong(), ZipCrypto.buildAesExtraField(AesStrength.AES256, 8, 2), 51)
        }

        val multiZip = File(sandbox, "multi-pw.zip").apply {
            writeBytes(buildMultiEntryZip(listOf(makeAesSpec("one.txt", p1, pw1, 0x10), makeAesSpec("two.txt", p2, pw2, 0x60))))
        }

        // Per-entry password verification targets the requested entry.
        ZipCrypto.verifyPassword(multiZip, multiZip.path, pw1, targetInnerPath = "one.txt")
        ZipCrypto.verifyPassword(multiZip, multiZip.path, pw2, targetInnerPath = "two.txt")
        try {
            ZipCrypto.verifyPassword(multiZip, multiZip.path, pw1, targetInnerPath = "two.txt")
            fail("pw1 must not validate two.txt")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
            assertEquals("two.txt", e.targetInnerPath)
        }

        // Open one.txt with pw1, then hit wrong password on two.txt (must preserve one.txt's per-entry password),
        // then set pw2 for two.txt and verify BOTH entries open and full archive extracts cleanly!
        val zfs = repo.zip
        val root = FsPath.zipRoot(multiZip.path)
        zfs.setPassword(multiZip.path, pw1, innerPath = "one.txt")
        assertArrayEquals(p1, zfs.openInput(FsPath.child(root, "one.txt")).use { it.readBytes() })

        try {
            zfs.openInput(FsPath.child(root, "two.txt")).use { it.readBytes() }
            fail("two.txt must reject pw1")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
            assertEquals("two.txt", e.targetInnerPath)
        }

        zfs.setPassword(multiZip.path, pw2, innerPath = "two.txt")
        assertArrayEquals(p2, zfs.openInput(FsPath.child(root, "two.txt")).use { it.readBytes() })
        assertArrayEquals(p1, zfs.openInput(FsPath.child(root, "one.txt")).use { it.readBytes() })

        val outDir = ops.extract(multiZip.path, File(sandbox, "multi-out").apply { mkdirs() }.path, {})
        assertArrayEquals(p1, File(outDir, "one.txt").readBytes())
        assertArrayEquals(p2, File(outDir, "two.txt").readBytes())
    }

    @Test
    fun cachedPasswordConcurrentLookupAndWipeNeverReturnsZeroedNulString() {
        val zfs = ZipFileSystem()
        val zipFile = File(sandbox, "race.zip").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x05, 0x06) + ByteArray(18)) }
        val validPasswords = setOf("alpha-secret-1234", "bravo-secret-5678", "charlie-secret-9012")
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)

        val writers = (0 until 3).map { idx ->
            Thread {
                val pws = validPasswords.toList()
                var i = 0
                while (!stop.get() && failure.get() == null) {
                    val pw = pws[(i + idx) % pws.size]
                    zfs.setPassword(zipFile.path, pw, innerPath = "a.txt")
                    if (i % 4 == 0) zfs.clearPassword(zipFile.path, innerPath = "a.txt")
                    if (i % 11 == 0) zfs.clearAllPasswords()
                    i++
                }
            }.apply { start() }
        }
        val readers = (0 until 6).map {
            Thread {
                repeat(4_000) {
                    if (failure.get() != null) return@Thread
                    val got = zfs.passwordFor(zipFile.path, innerPath = "a.txt")
                    if (got != null && (got.contains('\u0000') || got !in validPasswords)) {
                        failure.compareAndSet(null, AssertionError("Corrupted concurrent password read: '$got'"))
                        return@Thread
                    }
                }
            }.apply { start() }
        }
        readers.forEach { it.join() }
        stop.set(true)
        writers.forEach { it.join() }
        failure.get()?.let { throw it }
    }

    @Test
    fun multiPasswordFallbackFlagsFallbackFailureAndRemoteFirstEncryptedInnerPathFollowsPhysicalOrder() = runBlocking {
        val largePlain = ByteArray(1024) { (0x41 + (it % 26)).toByte() }
        val tinyPlain = "tiny".toByteArray(Charsets.UTF_8)
        val pw1 = "entry-one-pw"
        val pw2 = "entry-two-pw"

        fun makeAesSpec(name: String, plain: ByteArray, pw: String, saltSeed: Int): RawZipSpec {
            val salt = ByteArray(16) { (saltSeed + it).toByte() }
            val d = ZipCrypto.pbkdf2HmacSha1(pw.toByteArray(Charsets.UTF_8), salt, 1000, 66)
            val ct = deflateRaw(plain).also { WinZipAesCtrCipher(d.copyOfRange(0, 32)).processInPlace(it, 0, it.size) }
            val tag = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(d.copyOfRange(32, 64), "HmacSHA1")) }.doFinal(ct).copyOf(10)
            return RawZipSpec(name, 0x0801, 99, 0L, salt + d.copyOfRange(64, 66) + ct + tag, plain.size.toLong(), ZipCrypto.buildAesExtraField(AesStrength.AES256, 8, 2), 51)
        }

        // Physical order: `first-large.bin` (larger!) comes BEFORE `second-tiny.txt` (smaller!).
        val multiZip = File(sandbox, "ordered-multi.zip").apply {
            writeBytes(
                buildMultiEntryZip(
                    listOf(
                        makeAesSpec("first-large.bin", largePlain, pw1, 0x20),
                        makeAesSpec("second-tiny.txt", tinyPlain, pw2, 0x70),
                    ),
                ),
            )
        }

        val zfs = ZipFileSystem()
        // 1. firstEncryptedInnerPath picks `first-large.bin` first despite `second-tiny.txt` being smaller.
        val firstInner = ZipCrypto.firstEncryptedInnerPath(multiZip) { inner -> zfs.passwordFor(multiZip.path, innerPath = inner) == null }
        assertEquals("first-large.bin", firstInner)
        ZipCrypto.verifyPassword(multiZip, multiZip.path, pw1, targetInnerPath = firstInner)
        zfs.setPassword(multiZip.path, pw1, innerPath = firstInner)

        // 2. Opening `second-tiny.txt` tries the archive-wide fallback `pw1`, fails, and marks `fromArchiveFallback = true`
        // so the UI prompts cleanly for `second-tiny.txt` without showing a false "Incorrect password" error.
        try {
            zfs.openInput(FsPath.child(FsPath.zipRoot(multiZip.path), "second-tiny.txt")).use { it.readBytes() }
            fail("Expected password prompt for second-tiny.txt")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
            assertTrue("Expected fromArchiveFallback=true on untouched second entry", e.fromArchiveFallback)
            assertEquals("second-tiny.txt", e.targetInnerPath)
        }

        // 3. Now `firstEncryptedInnerPath` advances to `second-tiny.txt` while `first-large.bin` stays unlocked.
        val secondInner = ZipCrypto.firstEncryptedInnerPath(multiZip) { inner -> zfs.passwordFor(multiZip.path, innerPath = inner) == null }
        assertEquals("second-tiny.txt", secondInner)
    }
}
