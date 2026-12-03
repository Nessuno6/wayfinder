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
import com.droid.wayfinder.data.ZipEntryEncryption
import com.droid.wayfinder.data.ZipFileSystem
import com.droid.wayfinder.data.ZipPasswordRequiredException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class ZipTamperAndSecurityGuardsTest : ZipCryptoTestBase() {

    @Test
    fun tamperedAesCiphertextAndAuthTagAreRejected() = runBlocking {
        val src = File(sandbox, "plain.txt").apply { writeText("Sensitive content ".repeat(500)) }
        val zipFile = File(sandbox, "tamper.zip")
        ops.compress(listOf(src.path), zipFile.path, ZipCompressOptions(ZipCompressionLevel.Normal, password = "correct-horse")) {}

        val (dataOffset, compSize) = ZipCrypto.openZipFile(zipFile).use { z ->
            val e = z.getEntry("plain.txt")
            e.dataOffset to e.compressedSize
        }

        // 1. Flip a bit in the ciphertext (after 16-byte salt + 2-byte PVV).
        val badCipher = File(sandbox, "tamper-cipher.zip").apply { writeBytes(zipFile.readBytes()) }
        val bytes1 = badCipher.readBytes()
        val cipherIdx = (dataOffset + 18 + 5).toInt()
        bytes1[cipherIdx] = (bytes1[cipherIdx].toInt() xor 0x01).toByte()
        badCipher.writeBytes(bytes1)

        val dest1 = File(sandbox, "tamper-dest-1").apply { mkdirs() }
        try {
            ops.extract(badCipher.path, dest1.path, {}, password = "correct-horse")
            fail("Tampered ciphertext must fail authentication")
        } catch (_: IOException) {
            // Expected (ZipPasswordRequiredException or IOException).
        }
        assertEquals("No unauthenticated output may remain", 0, dest1.list()!!.size)

        // 2. Flip a bit in the trailing 10-byte HMAC tag.
        val badTag = File(sandbox, "tamper-tag.zip").apply { writeBytes(zipFile.readBytes()) }
        val bytes2 = badTag.readBytes()
        val tagIdx = (dataOffset + compSize - 1).toInt()
        bytes2[tagIdx] = (bytes2[tagIdx].toInt() xor 0x80).toByte()
        badTag.writeBytes(bytes2)

        val dest2 = File(sandbox, "tamper-dest-2").apply { mkdirs() }
        try {
            ops.extract(badTag.path, dest2.path, {}, password = "correct-horse")
            fail("Tampered HMAC tag must fail authentication")
        } catch (_: IOException) {
            // Expected.
        }
        assertEquals("No unauthenticated output may remain", 0, dest2.list()!!.size)
    }

    @Test
    fun duplicateNormalizedEntryPathsAbortExtractionWithoutOverwritingAesEntry() = runBlocking {
        // Build a ZIP with an authenticated AES-256 "secret.txt" followed by an unencrypted "./secret.txt"
        // that normalizes to the same relative path. Extraction MUST reject it and leave no output.
        val pw = "dup-guard-pw"
        val secretBytes = "authenticated content".toByteArray(Charsets.UTF_8)
        val spoofBytes = "unauthenticated attacker payload".toByteArray(Charsets.UTF_8)
        val salt = ByteArray(16) { (0x30 + it).toByte() }
        val derived = ZipCrypto.pbkdf2HmacSha1(pw.toByteArray(Charsets.UTF_8), salt, 1000, 66)
        val aesKey = derived.copyOfRange(0, 32)
        val hmacKey = derived.copyOfRange(32, 64)
        val pvv = derived.copyOfRange(64, 66)
        val ct = deflateRaw(secretBytes).also { WinZipAesCtrCipher(aesKey).processInPlace(it, 0, it.size) }
        val tag = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(hmacKey, "HmacSHA1")) }.doFinal(ct).copyOf(10)
        val encPayload = salt + pvv + ct + tag

        val zipBytes = buildMultiEntryZip(
            listOf(
                RawZipSpec("secret.txt", 0x0801, 99, 0L, encPayload, secretBytes.size.toLong(), ZipCrypto.buildAesExtraField(AesStrength.AES256, 8, 2), 51),
                RawZipSpec("./secret.txt", 0x0800, 0, CRC32().apply { update(spoofBytes) }.value, spoofBytes, spoofBytes.size.toLong(), ByteArray(0), 20),
            ),
        )
        val dupZip = File(sandbox, "dup-collision.zip").apply { writeBytes(zipBytes) }
        val dest = File(sandbox, "dup-dest").apply { mkdirs() }
        try {
            ops.extract(dupZip.path, dest.path, {}, password = pw)
            fail("Duplicate normalized entry path (./secret.txt) must be rejected")
        } catch (e: IOException) {
            assertTrue("Expected duplicate error, got: ${e.message}", e.message.orEmpty().contains("Duplicate", ignoreCase = true))
        }
        assertEquals("Failed extraction must leave destination empty", 0, dest.list()!!.size)
    }

    @Test
    fun spoofedEntrySizeAndLongMaxValueZipBombAreStoppedByZipFileSystemOpenInput() {
        // 1. Entry claiming Long.MAX_VALUE with small real data must not overflow or read 1 byte at a time.
        val smallData = "tiny legitimate bytes".toByteArray(Charsets.UTF_8)
        val spoofLongMax = File(sandbox, "spoof-maxlong.zip").apply {
            writeBytes(
                buildSingleEntryZipWithZip64Size(
                    name = "lie.txt",
                    compressed = deflateRaw(smallData),
                    declaredUncompSize = Long.MAX_VALUE,
                    crc = CRC32().apply { update(smallData) }.value,
                ),
            )
        }
        val zfs = ZipFileSystem()
        try {
            zfs.openInput(FsPath.child(FsPath.zipRoot(spoofLongMax.path), "lie.txt")).use { it.readBytes() }
            fail("Size mismatch against spoofed Long.MAX_VALUE must fail cleanly")
        } catch (_: IOException) {
            // Expected size mismatch IOException (and importantly, NO ArithmeticException or hang).
        }

        // 2. 40 MiB all-zero DEFLATE bomb claiming Long.MAX_VALUE (1000:1 compression ratio) must be stopped
        // by ZipFileSystem.openInput's BoundedInputStream ratio guard (~32 MiB floor).
        val bombPlain = ByteArray(40 shl 20)
        val bombCompressed = deflateRaw(bombPlain)
        assertTrue("Bomb must compress tightly", bombCompressed.size < 128 * 1024)
        val bombZip = File(sandbox, "bomb-maxlong.zip").apply {
            writeBytes(
                buildSingleEntryZipWithZip64Size(
                    name = "bomb.bin",
                    compressed = bombCompressed,
                    declaredUncompSize = Long.MAX_VALUE,
                    crc = CRC32().apply { update(bombPlain) }.value,
                ),
            )
        }
        var totalRead = 0L
        try {
            zfs.openInput(FsPath.child(FsPath.zipRoot(bombZip.path), "bomb.bin")).use { inp ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    totalRead += n
                }
            }
            fail("Zip bomb with spoofed Long.MAX_VALUE size must be aborted by ZipFileSystem.openInput")
        } catch (e: IOException) {
            assertTrue("Expected zip bomb rejection, got: ${e.message}", e.message.orEmpty().contains("zip bomb", ignoreCase = true))
        }
        assertTrue("Must abort promptly near ratio floor, read $totalRead bytes", totalRead < (34L shl 20))
    }

    @Test
    fun partialReadOfTamperedAesCiphertextIsRejectedBeforeReturningAnyPlaintext() = runBlocking {
        val src = File(sandbox, "prefix.txt").apply { writeText("0123456789ABCDEF".repeat(200)) }
        val zipFile = File(sandbox, "prefix.zip")
        ops.compress(listOf(src.path), zipFile.path, ZipCompressOptions(ZipCompressionLevel.None, password = "auth-first")) {}

        val (dataOffset, compSize) = ZipCrypto.openZipFile(zipFile).use { z ->
            val e = z.getEntry("prefix.txt")
            e.dataOffset to e.compressedSize
        }
        // Flip a bit near the END of the ciphertext (well beyond the first 8 bytes).
        val bytes = zipFile.readBytes()
        val flipIdx = (dataOffset + compSize - ZipCrypto.AES_HMAC_BYTES - 2).toInt()
        bytes[flipIdx] = (bytes[flipIdx].toInt() xor 0x01).toByte()
        val tampered = File(sandbox, "prefix-tampered.zip").apply { writeBytes(bytes) }

        val zfs = ZipFileSystem().apply { setPassword(tampered.path, "auth-first") }
        val innerPath = FsPath.child(FsPath.zipRoot(tampered.path), "prefix.txt")
        // Verify-before-decrypt must reject during openInput BEFORE returning even 8 bytes of plaintext!
        try {
            zfs.openInput(innerPath).use { inp ->
                val prefix = ByteArray(8)
                val n = inp.read(prefix)
                fail("Partial read must not receive unauthenticated plaintext (got $n bytes)")
            }
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
        }
    }

    @Test
    fun caseInsensitiveDuplicateEntryPathsAbortExtractionWithoutOverwritingEncryptedEntry() = runBlocking {
        val secretBytes = "trusted-authenticated-script".toByteArray(Charsets.UTF_8)
        val attackerBytes = "unauthenticated-overwrite".toByteArray(Charsets.UTF_8)
        val pw = "case-secret"
        val salt = ByteArray(16) { (0x33 + it).toByte() }
        val derived = ZipCrypto.pbkdf2HmacSha1(pw.toByteArray(Charsets.UTF_8), salt, 1000, 66)
        val ct = deflateRaw(secretBytes).also { WinZipAesCtrCipher(derived.copyOfRange(0, 32)).processInPlace(it, 0, it.size) }
        val tag = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(derived.copyOfRange(32, 64), "HmacSHA1")) }.doFinal(ct).copyOf(10)

        val collidingZip = File(sandbox, "case-collide.zip").apply {
            writeBytes(
                buildMultiEntryZip(
                    listOf(
                        RawZipSpec(
                            name = "bin/deploy.sh",
                            flags = 0x0801,
                            method = 99,
                            crc = 0L,
                            payload = salt + derived.copyOfRange(64, 66) + ct + tag,
                            uncompSize = secretBytes.size.toLong(),
                            extra = ZipCrypto.buildAesExtraField(AesStrength.AES256, 8, 2),
                            versionNeeded = 51,
                        ),
                        RawZipSpec(
                            name = "BIN/deploy.sh",
                            flags = 0x0800,
                            method = 0,
                            crc = CRC32().apply { update(attackerBytes) }.value,
                            payload = attackerBytes,
                            uncompSize = attackerBytes.size.toLong(),
                            extra = ByteArray(0),
                            versionNeeded = 20,
                        ),
                    ),
                ),
            )
        }

        // Case-insensitive remote/provider FS (`dav://`) must reject `BIN/deploy.sh` colliding with `bin/deploy.sh`
        // and clean up the extraction target so attacker bytes never survive.
        val ciFiles = LinkedHashMap<String, ByteArray>()
        val ciDirs = LinkedHashSet<String>().apply { add("dav://ci") }
        fun ciKey(p: String) = p.lowercase(java.util.Locale.ROOT)
        val caseInsensitiveFs = object : FileSystem {
            override fun list(path: String): List<FileEntry> = emptyList()
            override fun stat(path: String): FileEntry? {
                val k = ciKey(path)
                if (k in ciDirs) return FileEntry(path, FsPath.name(path), true, modified = 1000L)
                return ciFiles[k]?.let { FileEntry(path, FsPath.name(path), false, size = it.size.toLong(), modified = 1000L) }
            }
            override fun mkdir(path: String) { ciDirs += ciKey(path) }
            override fun createFile(path: String) { ciFiles[ciKey(path)] = ByteArray(0) }
            override fun delete(path: String) {
                val k = ciKey(path)
                ciDirs.removeIf { it == k || it.startsWith("$k/") }
                ciFiles.keys.removeIf { it == k || it.startsWith("$k/") }
            }
            override fun rename(path: String, newName: String): String = throw IOException("ro")
            override fun openInput(path: String): InputStream = (ciFiles[ciKey(path)] ?: throw IOException("404")).inputStream()
            override fun openOutput(path: String): OutputStream = object : ByteArrayOutputStream() {
                override fun close() {
                    super.close()
                    ciFiles[ciKey(path)] = toByteArray()
                }
            }
        }
        val ciRepo = FileRepository(LocalFileSystem(), LocalFileSystem(), null, byScheme = mapOf("dav" to caseInsensitiveFs))
        val ciOps = FileOperations(ciRepo, stagingRoot = File(sandbox, "ci-stage"))
        try {
            ciOps.extract(collidingZip.path, "dav://ci", {}, password = pw)
            fail("Expected case-colliding entry paths to abort extraction")
        } catch (e: IOException) {
            assertTrue("Unexpected error: ${e.message}", e.message.orEmpty().contains("Duplicate", ignoreCase = true))
        }
        assertTrue("Partial extracted files must be cleaned up on case collision", ciFiles.isEmpty())
    }

    @Test
    fun verifyPasswordHonorsInterruptionAndRejectsMalformedOrMismatchedAesHeaders() = runBlocking {
        val src = File(sandbox, "interrupt.bin").apply { writeBytes(ByteArray(256 * 1024) { it.toByte() }) }
        val aesZip = File(sandbox, "interrupt.zip")
        ops.compress(listOf(src.path), aesZip.path, ZipCompressOptions(ZipCompressionLevel.None, password = "int-pw")) {}

        // 1a. Pre-interrupted thread aborts verifyPassword immediately (either via FileChannel ClosedByInterruptException
        // or verifyAesHmac InterruptedIOException) without hashing the full archive.
        val caught = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val worker = Thread {
            Thread.currentThread().interrupt()
            try {
                ZipCrypto.verifyPassword(aesZip, aesZip.path, "int-pw")
            } catch (t: Throwable) {
                caught.set(t)
            }
        }
        worker.start()
        worker.join()
        assertTrue(
            "Expected interruption IOException when thread is interrupted, got: ${caught.get()}",
            caught.get() is java.io.InterruptedIOException || caught.get() is java.nio.channels.ClosedByInterruptException,
        )

        // 1b. Direct verifyAesHmac over a non-channel InputStream aborts immediately with InterruptedIOException.
        val hmacCaught = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val hmacWorker = Thread {
            Thread.currentThread().interrupt()
            try {
                ZipCrypto.verifyAesHmac(
                    inp = ByteArray(128 * 1024).inputStream(),
                    cipherLen = 128L * 1024L - 10L,
                    hmacKey = ByteArray(32) { 1 },
                    archivePath = aesZip.path,
                )
            } catch (t: Throwable) {
                hmacCaught.set(t)
            }
        }
        hmacWorker.start()
        hmacWorker.join()
        assertTrue(
            "Expected InterruptedIOException from verifyAesHmac, got: ${hmacCaught.get()}",
            hmacCaught.get() is java.io.InterruptedIOException,
        )

        // 2. Archive with method=99 (WinZip AES) but GPB bit 0 cleared is flagged encrypted and rejected as malformed.
        val missingBit0Zip = File(sandbox, "aes-no-bit0.zip").apply {
            writeBytes(
                buildSingleEntryZip(
                    name = "bad.txt",
                    flags = 0x0800, // bit 0 NOT set!
                    method = 99,
                    dosTime = 0x4000,
                    dosDate = 0x5A21,
                    crc = 0L,
                    compSize = 32L,
                    uncompSize = 4L,
                    extra = ZipCrypto.buildAesExtraField(AesStrength.AES256, 0, 2),
                    payload = ByteArray(32),
                    versionNeeded = 51,
                ),
            )
        }
        assertTrue(ZipCrypto.isArchiveEncrypted(missingBit0Zip))
        ZipCrypto.openZipFile(missingBit0Zip).use { z ->
            val enc = ZipCrypto.detectEncryption(z.getEntry("bad.txt"))
            assertTrue("Expected Unsupported for method=99 without bit 0, got $enc", enc is ZipEntryEncryption.Unsupported)
        }

        // 3. Archive where Central Directory `0x9901` disagrees with Local File Header `0x9901` is rejected.
        val validBytes = aesZip.readBytes()
        // Mutate the LFH `0x9901` version from 2 (AE-2) to 1 (AE-1) while leaving CD `0x9901` at 2.
        val lfhAesHeader = byteArrayOf(0x01, 0x99.toByte(), 0x07, 0x00, 0x02, 0x00, 'A'.code.toByte(), 'E'.code.toByte())
        val firstIdx = indexOfBytes(validBytes, lfhAesHeader)
        assertTrue(firstIdx >= 0)
        val mismatched = validBytes.copyOf()
        mismatched[firstIdx + 4] = 0x01 // LFH says AE-1, CD still says AE-2
        val mismatchFile = File(sandbox, "aes-mismatch.zip").apply { writeBytes(mismatched) }
        ZipCrypto.openZipFile(mismatchFile).use { z ->
            val enc = ZipCrypto.detectEncryption(z.getEntry("interrupt.bin"))
            assertTrue("Expected Unsupported for mismatched CD vs LFH 0x9901, got $enc", enc is ZipEntryEncryption.Unsupported)
        }
    }
}
