// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import com.droid.wayfinder.data.AesStrength
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.ZipCompressOptions
import com.droid.wayfinder.data.ZipCompressionLevel
import com.droid.wayfinder.data.ZipCrypto
import com.droid.wayfinder.data.ZipCryptoEngine
import com.droid.wayfinder.data.ZipEntryEncryption
import com.droid.wayfinder.data.ZipFileSystem
import com.droid.wayfinder.data.ZipPasswordRequiredException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.zip.CRC32

class ZipCryptoPrimitivesAndVectorsTest : ZipCryptoTestBase() {

    // ------------------------------------------------------------------ PBKDF2 RFC 6070 vectors

    @Test
    fun pbkdf2HmacSha1MatchesRfc6070Vectors() {
        assertEquals(
            "0c60c80f961f0e71f3a9b524af6012062fe037a6",
            hex(ZipCrypto.pbkdf2HmacSha1("password".toByteArray(), "salt".toByteArray(), 1, 20)),
        )
        assertEquals(
            "ea6c014dc72d6f8ccd1ed92ace1d41f0d8de8957",
            hex(ZipCrypto.pbkdf2HmacSha1("password".toByteArray(), "salt".toByteArray(), 2, 20)),
        )
        assertEquals(
            "4b007901b765489abead49d926f721d065a429c1",
            hex(ZipCrypto.pbkdf2HmacSha1("password".toByteArray(), "salt".toByteArray(), 4096, 20)),
        )
        assertEquals(
            "3d2eec4fe41c849b80c8d83662c0e44a8b291a964cf2f07038",
            hex(
                ZipCrypto.pbkdf2HmacSha1(
                    "passwordPASSWORDpassword".toByteArray(),
                    "saltSALTsaltSALTsaltSALTsaltSALTsalt".toByteArray(),
                    4096,
                    25,
                ),
            ),
        )
        // Long password (> 64-byte SHA-1 block size) & multi-block output (66 bytes for AES-256).
        val derived = ZipCrypto.pbkdf2HmacSha1(("long-🔑-" + "a".repeat(80)).toByteArray(Charsets.UTF_8), ByteArray(16) { it.toByte() }, 1000, 66)
        assertEquals(66, derived.size)
    }

    // ------------------------------------------------------------------ WinZip AES-256 creation & extraction

    @Test
    fun aes256RoundTripAllLevelsBoundarySizesAndUnicode() = runBlocking {
        val srcDir = File(sandbox, "secret-src").apply { mkdirs() }
        val payloads = linkedMapOf(
            "empty.bin" to ByteArray(0),
            "one.bin" to byteArrayOf(0x42),
            "block-15.bin" to ByteArray(15) { (it + 1).toByte() },
            "block-16.bin" to ByteArray(16) { (it + 10).toByte() },
            "block-17.bin" to ByteArray(17) { (it + 20).toByte() },
            "nested/日本語/résumé.txt" to ("Secret résumé content! 🔐\n".repeat(300)).toByteArray(Charsets.UTF_8),
            "large.bin" to ByteArray(120_000) { ((it * 73 + 5) and 0xFF).toByte() },
            "dup1.txt" to "identical-plaintext".toByteArray(),
            "dup2.txt" to "identical-plaintext".toByteArray(),
        )
        for ((rel, data) in payloads) {
            File(srcDir, rel).apply { parentFile!!.mkdirs(); writeBytes(data) }
        }

        val password = "pässwörd-🔐-" + "Z".repeat(70)

        for (level in ZipCompressionLevel.entries) {
            val zipFile = File(sandbox, "aes-${level.name}.zip")
            ops.compress(
                sources = listOf(srcDir.path),
                zipPath = zipFile.path,
                onProgress = {},
                options = ZipCompressOptions(level = level, password = password),
            )

            // Inspect ZIP headers: must be WinZip AES-256 AE-2 with fresh random salts per entry.
            ZipCrypto.openZipFile(zipFile).use { z ->
                val e1 = z.getEntry("secret-src/dup1.txt")
                val e2 = z.getEntry("secret-src/dup2.txt")
                val enc1 = ZipCrypto.detectEncryption(e1) as ZipEntryEncryption.WinZipAes
                assertEquals(2, enc1.version)
                assertEquals(AesStrength.AES256, enc1.strength)
                assertEquals(if (level == ZipCompressionLevel.None) 0 else 8, enc1.actualMethod)
                assertEquals(0L, e1.crc)

                val raw1 = z.getRawInputStream(e1).readBytes()
                val raw2 = z.getRawInputStream(e2).readBytes()
                assertFalse("Identical files must use unique random salts", raw1.copyOf(16).contentEquals(raw2.copyOf(16)))
                assertFalse("Identical files must produce different ciphertexts", raw1.contentEquals(raw2))
            }

            // Missing password -> ZipPasswordRequiredException(wrongPassword = false), no output left behind.
            val destMissing = File(sandbox, "ext-missing-${level.name}").apply { mkdirs() }
            try {
                ops.extract(zipFile.path, destMissing.path, {})
                fail("Expected ZipPasswordRequiredException")
            } catch (e: ZipPasswordRequiredException) {
                assertFalse(e.wrongPassword)
                assertEquals(zipFile.path, e.archivePath)
            }
            assertEquals(0, destMissing.list()!!.size)

            // Wrong password -> ZipPasswordRequiredException(wrongPassword = true), no output left behind.
            val destWrong = File(sandbox, "ext-wrong-${level.name}").apply { mkdirs() }
            try {
                ops.extract(zipFile.path, destWrong.path, {}, password = "wrong-password")
                fail("Expected ZipPasswordRequiredException")
            } catch (e: ZipPasswordRequiredException) {
                assertTrue(e.wrongPassword)
            }
            assertEquals(0, destWrong.list()!!.size)

            // verifyPassword accepts right password and rejects wrong password.
            ZipCrypto.verifyPassword(zipFile, zipFile.path, password)
            try {
                ZipCrypto.verifyPassword(zipFile, zipFile.path, "wrong-password")
                fail("Expected verifyPassword to reject wrong password")
            } catch (e: ZipPasswordRequiredException) {
                assertTrue(e.wrongPassword)
            }

            // Correct password extracts every single file identically.
            val destOk = File(sandbox, "ext-ok-${level.name}").apply { mkdirs() }
            val outDir = ops.extract(zipFile.path, destOk.path, {}, password = password)
            for ((rel, expected) in payloads) {
                assertArrayEquals("Mismatch for $rel at level $level", expected, File(outDir, "secret-src/$rel").readBytes())
            }
        }
    }

    // ------------------------------------------------------------------ AES-128/192 & AE-1 decryption

    @Test
    fun winZipAes128Ae1AndAes192Ae2DecryptCorrectly() = runBlocking {
        val plain = "Hello from AES-128 AE-1 and AES-192 AE-2!\n".repeat(40).toByteArray(Charsets.UTF_8)
        val pw = "s3cr3t!"
        val zip128 = File(sandbox, "aes128-ae1.zip").apply {
            writeBytes(buildHandcraftedWinZipAes("a.txt", plain, pw, AesStrength.AES128, version = 1, deflate = true))
        }
        val zip192 = File(sandbox, "aes192-ae2.zip").apply {
            writeBytes(buildHandcraftedWinZipAes("b.txt", plain, pw, AesStrength.AES192, version = 2, deflate = false))
        }

        val out128 = ops.extract(zip128.path, File(sandbox, "o128").apply { mkdirs() }.path, {}, password = pw)
        assertArrayEquals(plain, File(out128, "a.txt").readBytes())

        val out192 = ops.extract(zip192.path, File(sandbox, "o192").apply { mkdirs() }.path, {}, password = pw)
        assertArrayEquals(plain, File(out192, "b.txt").readBytes())

        // Corrupt CRC in AE-1 (which validates CRC-32 in addition to HMAC) must fail.
        val badCrcAe1 = File(sandbox, "aes128-ae1-badcrc.zip").apply {
            writeBytes(buildHandcraftedWinZipAes("a.txt", plain, pw, AesStrength.AES128, version = 1, deflate = true, corruptCrc = true))
        }
        try {
            ops.extract(badCrcAe1.path, File(sandbox, "obadcrc").apply { mkdirs() }.path, {}, password = pw)
            fail("AE-1 entry with bad CRC must fail")
        } catch (_: IOException) {
        }
    }

    // ------------------------------------------------------------------ Legacy PKWARE ZipCrypto decryption

    @Test
    fun legacyZipCryptoDecryptsWithCrcAndDataDescriptorChecks() = runBlocking {
        val plain = "Legacy ZipCrypto compatibility test payload!\n".repeat(30).toByteArray(Charsets.UTF_8)
        val pw = "classic-pass"

        // Case A: standard CRC check byte (no data descriptor), both STORED and DEFLATED.
        for (deflate in listOf(false, true)) {
            val zf = File(sandbox, "zipcrypto-crc-$deflate.zip").apply {
                writeBytes(buildHandcraftedZipCrypto("legacy.txt", plain, pw, deflate = deflate, useDataDescriptor = false))
            }
            ZipCrypto.verifyPassword(zf, zf.path, pw)
            try {
                ZipCrypto.verifyPassword(zf, zf.path, "nope")
                fail("Wrong ZipCrypto password must fail")
            } catch (e: ZipPasswordRequiredException) {
                assertTrue(e.wrongPassword)
            }
            val out = ops.extract(zf.path, File(sandbox, "zc-out-$deflate").apply { mkdirs() }.path, {}, password = pw)
            assertArrayEquals(plain, File(out, "legacy.txt").readBytes())
        }

        // Case B: bit 3 data descriptor set, check byte = raw DOS time high byte, WITH conflicting X5455 UTC timestamp!
        val zfDesc = File(sandbox, "zipcrypto-desc.zip").apply {
            writeBytes(buildHandcraftedZipCrypto("desc.txt", plain, pw, deflate = true, useDataDescriptor = true, addConflictingX5455 = true))
        }
        ZipCrypto.verifyPassword(zfDesc, zfDesc.path, pw)
        val outDesc = ops.extract(zfDesc.path, File(sandbox, "zc-desc-out").apply { mkdirs() }.path, {}, password = pw)
        assertArrayEquals(plain, File(outDesc, "desc.txt").readBytes())
    }

    @Test
    fun pythonZipfileInteropVerifiesUnencryptedLevelsAndZipCryptoStandard() = runBlocking {
        val pyCheck = runCatching { ProcessBuilder("python3", "--version").start().waitFor() }.getOrNull()
        if (pyCheck != 0) return@runBlocking

        // 1. All 4 compression levels created by ZipWriter pass independent python3 zipfile.testzip().
        val src = File(sandbox, "py-src.txt").apply { writeText("Interoperability check line\n".repeat(200)) }
        for (level in ZipCompressionLevel.entries) {
            val zf = File(sandbox, "py-${level.name}.zip")
            ops.compress(listOf(src.path), zf.path, ZipCompressOptions(level = level)) {}
            val proc = ProcessBuilder(
                "python3", "-c",
                "import sys, zipfile; z=zipfile.ZipFile(sys.argv[1]); assert z.testzip() is None; assert len(z.read('py-src.txt')) == int(sys.argv[2])",
                zf.path, src.length().toString(),
            ).redirectErrorStream(true).start()
            val out = proc.inputStream.readBytes().decodeToString()
            assertEquals("python3 zipfile check failed for $level: $out", 0, proc.waitFor())
        }

        // 2. Our ZipCrypto test archive is independently decrypted by Python's standard zipfile implementation.
        val payload = "Verified by Python stdlib ZipCrypto!\n".repeat(20).toByteArray(Charsets.UTF_8)
        val zcFile = File(sandbox, "py-zipcrypto.zip").apply {
            writeBytes(buildHandcraftedZipCrypto("check.txt", payload, "py-pass", deflate = true, useDataDescriptor = false))
        }
        val proc = ProcessBuilder(
            "python3", "-c",
            "import sys, zipfile; z=zipfile.ZipFile(sys.argv[1]); data=z.read('check.txt', pwd=b'py-pass'); assert data == sys.argv[2].encode('utf-8')",
            zcFile.path, payload.decodeToString(),
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.readBytes().decodeToString()
        assertEquals("python3 ZipCrypto interop failed: $out", 0, proc.waitFor())
    }

    // ------------------------------------------------------------------ Independent reference vectors

    @Test
    fun committedOpenSslWinZipAe1AndAe2ReferenceVectorsDecryptAndReverseVerify() = runBlocking {
        // Independent WinZip AE-2 (AES-256, DEFLATED) & AE-1 (AES-128, STORED) reference vectors
        // generated outside Wayfinder via OpenSSL (`openssl enc -aes-*-ecb`) + Python stdlib PBKDF2/HMAC/zlib.
        val ae2Hex =
            "504b03043300010863000040215a00000000550000003a0000000e000b00766563746f722d6165322e7478740199070002004145030800" +
                "00112233445566778899aabbccddeeffaed94b6d90c7ea199aa0722b5318ad95513bae648a83889188912144588985aefd0adb11a847474fd741a157a5e02f3619aacff46414229f35389e210a2ab3634f0f91a6f9" +
                "504b010233033300010863000040215a00000000550000003a0000000e000b000000000000000000a48100000000766563746f722d6165322e7478740199070002004145030800" +
                "504b05060000000001000100470000008c0000000000"
        val ae1Hex =
            "504b03043300010863000040215a082fd662400000002c0000000e000b00766563746f722d6165312e7478740199070001004145010000" +
                "fedcba987654321000ddc4321f8a6f1988e7e27f9499e58b33011f71ef876c7801d4c6c0845a573c061c825730ac9c693738e0a38c93fa654769f66c4bb08000" +
                "504b010233033300010863000040215a082fd662400000002c0000000e000b000000000000000000a48100000000766563746f722d6165312e7478740199070001004145010000" +
                "504b0506000000000100010047000000770000000000"

        val ae2File = File(sandbox, "ref-ae2.zip").apply { writeBytes(fromHex(ae2Hex)) }
        val ae1File = File(sandbox, "ref-ae1.zip").apply { writeBytes(fromHex(ae1Hex)) }

        val outAe2 = ops.extract(ae2File.path, File(sandbox, "ext-ref-ae2").apply { mkdirs() }.path, {}, password = "RefVector#256")
        assertEquals("WinZip AES-256 AE-2 reference vector verified via OpenSSL!", File(outAe2, "vector-ae2.txt").readText())

        val outAe1 = ops.extract(ae1File.path, File(sandbox, "ext-ref-ae1").apply { mkdirs() }.path, {}, password = "RefVector#128")
        assertEquals("WinZip AES-128 AE-1 stored reference vector!", File(outAe1, "vector-ae1.txt").readText())

        // Reverse check: verify ZipWriter AES-256 output independently using python3 + openssl CLI when available.
        val hasPy = runCatching { ProcessBuilder("python3", "--version").start().waitFor() }.getOrNull() == 0
        val hasSsl = runCatching { ProcessBuilder("openssl", "version").start().waitFor() }.getOrNull() == 0
        if (hasPy && hasSsl) {
            val plain = "Independent OpenSSL decryption of ZipWriter AES-256 output!\n".repeat(40)
            val src = File(sandbox, "ssl-check.txt").apply { writeText(plain) }
            val zipOut = File(sandbox, "ssl-check.zip")
            ops.compress(listOf(src.path), zipOut.path, ZipCompressOptions(ZipCompressionLevel.Normal, password = "SslVerify!99")) {}

            val pyScript = """
                import hashlib, hmac, struct, subprocess, sys, zipfile, zlib
                zpath, pw, expected = sys.argv[1], sys.argv[2], sys.argv[3].encode('utf-8')
                with zipfile.ZipFile(zpath) as zf:
                    info = zf.getinfo('ssl-check.txt')
                    assert info.compress_type == 99
                    with open(zpath, 'rb') as f:
                        f.seek(info.header_offset)
                        sig, _, _, _, _, _, _, _, _, nlen, elen = struct.unpack('<IHHHHHIIIHH', f.read(30))
                        assert sig == 0x04034B50
                        f.seek(nlen + elen, 1)
                        raw = f.read(info.compress_size)
                salt, pvv, ct, tag = raw[:16], raw[16:18], raw[18:-10], raw[-10:]
                d = hashlib.pbkdf2_hmac('sha1', pw.encode('utf-8'), salt, 1000, 66)
                aes_k, hmac_k, exp_pvv = d[:32], d[32:64], d[64:66]
                assert pvv == exp_pvv, 'PVV mismatch'
                assert hmac.new(hmac_k, ct, 'sha1').digest()[:10] == tag, 'HMAC mismatch'
                nblocks = (len(ct) + 15) // 16
                counters = b''.join(struct.pack('<QQ', i + 1, 0) for i in range(nblocks))
                ks = subprocess.run(['openssl', 'enc', '-aes-256-ecb', '-K', aes_k.hex(), '-nopad'], input=counters, capture_output=True, check=True).stdout[:len(ct)]
                comp = bytes(a ^ b for a, b in zip(ct, ks))
                dec = zlib.decompress(comp, -15)
                assert dec == expected, 'Plaintext mismatch'
            """.trimIndent()
            val p = ProcessBuilder("python3", "-c", pyScript, zipOut.path, "SslVerify!99", plain).redirectErrorStream(true).start()
            val out = p.inputStream.readBytes().decodeToString()
            assertEquals("Independent OpenSSL/Python verification of ZipWriter AES-256 failed: $out", 0, p.waitFor())
        }

        // Bidirectional 7-Zip CLI interop test whenever `7z` is installed (e.g. GitHub Actions ubuntu-latest).
        val has7z = runCatching { ProcessBuilder("7z").start().waitFor() }.getOrNull() != null
        if (has7z) {
            val src = File(sandbox, "sevenz-src.txt").apply { writeText("Roundtrip with 7-Zip CLI!\n".repeat(30)) }
            val wfZip = File(sandbox, "from-wayfinder.zip")
            ops.compress(listOf(src.path), wfZip.path, ZipCompressOptions(ZipCompressionLevel.Normal, password = "7z-Interop!")) {}
            val out7z = File(sandbox, "7z-extracted").apply { mkdirs() }
            val extProc = ProcessBuilder("7z", "x", "-y", "-p7z-Interop!", "-o${out7z.path}", wfZip.path).redirectErrorStream(true).start()
            val extLog = extProc.inputStream.readBytes().decodeToString()
            assertEquals("7z failed to extract Wayfinder AES-256 ZIP: $extLog", 0, extProc.waitFor())
            assertEquals(src.readText(), File(out7z, "sevenz-src.txt").readText())

            val sevenZipFile = File(sandbox, "from-7z.zip")
            val createProc = ProcessBuilder("7z", "a", "-tzip", "-mem=AES256", "-p7z-Interop!", sevenZipFile.path, src.path).redirectErrorStream(true).start()
            val createLog = createProc.inputStream.readBytes().decodeToString()
            assertEquals("7z failed to create AES-256 ZIP: $createLog", 0, createProc.waitFor())
            val wfOut = ops.extract(sevenZipFile.path, File(sandbox, "wf-from-7z").apply { mkdirs() }.path, {}, password = "7z-Interop!")
            assertEquals(src.readText(), File(wfOut, "sevenz-src.txt").readText())
        }
    }

    @Test
    fun wrongZipCryptoPasswordExpansionThrowsZipPasswordRequiredException() {
        // Synthesize an encrypted ZipCrypto entry whose declared uncompressed size is smaller than the
        // actual inflated stream (mirroring a wrong password that collides on the 1-in-256 check byte
        // and expands past declared size): VerifyingInputStream must raise ZipPasswordRequiredException(wrongPassword = true).
        val realPlain = ByteArray(4096) { 0x41 }
        val pw = "zc-expand"
        val crc = CRC32().apply { update(realPlain) }.value
        val checkByte = ((crc ushr 24) and 0xFF).toInt()
        val header = ByteArray(12) { i -> if (i == 11) checkByte.toByte() else (0x10 + i).toByte() }
        val compressed = deflateRaw(realPlain)
        val engine = ZipCryptoEngine(pw.toByteArray(Charsets.UTF_8))
        engine.encryptInPlace(header, 0, header.size)
        engine.encryptInPlace(compressed, 0, compressed.size)
        val payload = header + compressed
        val zcFile = File(sandbox, "zc-expand.zip").apply {
            writeBytes(
                buildSingleEntryZip(
                    name = "expand.txt",
                    flags = 0x0801,
                    method = 8,
                    dosTime = 0x4000,
                    dosDate = 0x5A21,
                    crc = crc,
                    compSize = payload.size.toLong(),
                    uncompSize = 10L, // smaller than inflated length
                    extra = ByteArray(0),
                    payload = payload,
                    versionNeeded = 20,
                ),
            )
        }
        val zfs = ZipFileSystem().apply { setPassword(zcFile.path, pw) }
        try {
            zfs.openInput(FsPath.child(FsPath.zipRoot(zcFile.path), "expand.txt")).use { it.readBytes() }
            fail("Expected ZipPasswordRequiredException on encrypted entry expansion")
        } catch (e: ZipPasswordRequiredException) {
            assertTrue(e.wrongPassword)
        }
    }
}
