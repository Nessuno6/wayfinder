// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import com.droid.wayfinder.data.AesStrength
import com.droid.wayfinder.data.FileInfo
import com.droid.wayfinder.data.FileOperations
import com.droid.wayfinder.data.FileRepository
import com.droid.wayfinder.data.LocalFileSystem
import com.droid.wayfinder.data.WinZipAesCtrCipher
import com.droid.wayfinder.data.ZipCrypto
import com.droid.wayfinder.data.ZipCryptoEngine
import org.junit.After
import org.junit.Before
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

abstract class ZipCryptoTestBase {
    protected lateinit var sandbox: File
    protected lateinit var repo: FileRepository
    protected lateinit var ops: FileOperations

    @Before
    fun setUp() {
        sandbox = Files.createTempDirectory("wf-zip-adv").toFile().canonicalFile
        repo = FileRepository(LocalFileSystem(), LocalFileSystem(), null)
        ops = FileOperations(repo)
    }

    @After
    fun tearDown() {
        FileInfo.deleteTree(sandbox)
    }

    protected fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    protected fun fromHex(s: String): ByteArray =
        ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    protected fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    protected data class RawZipSpec(
        val name: String,
        val flags: Int,
        val method: Int,
        val crc: Long,
        val payload: ByteArray,
        val uncompSize: Long,
        val extra: ByteArray,
        val versionNeeded: Int,
        val externalAttrs: Long = 0x81A40000L,
    )

    protected fun buildMultiEntryZip(specs: List<RawZipSpec>): ByteArray {
        val out = ByteArrayOutputStream()
        val cd = ByteArrayOutputStream()
        fun u16(v: Int) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
        fun u32(v: Long) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()
        for (s in specs) {
            val offset = out.size().toLong()
            val nameBytes = s.name.toByteArray(Charsets.UTF_8)
            out.write(u32(0x04034B50)); out.write(u16(s.versionNeeded)); out.write(u16(s.flags)); out.write(u16(s.method))
            out.write(u16(0x4000)); out.write(u16(0x5A21)); out.write(u32(s.crc)); out.write(u32(s.payload.size.toLong()))
            out.write(u32(s.uncompSize)); out.write(u16(nameBytes.size)); out.write(u16(s.extra.size))
            out.write(nameBytes); out.write(s.extra); out.write(s.payload)

            cd.write(u32(0x02014B50)); cd.write(u16((3 shl 8) or s.versionNeeded)); cd.write(u16(s.versionNeeded))
            cd.write(u16(s.flags)); cd.write(u16(s.method)); cd.write(u16(0x4000)); cd.write(u16(0x5A21))
            cd.write(u32(s.crc)); cd.write(u32(s.payload.size.toLong())); cd.write(u32(s.uncompSize))
            cd.write(u16(nameBytes.size)); cd.write(u16(s.extra.size)); cd.write(u16(0))
            cd.write(u16(0)); cd.write(u16(0)); cd.write(u32(s.externalAttrs)); cd.write(u32(offset))
            cd.write(nameBytes); cd.write(s.extra)
        }
        val cdOffset = out.size().toLong()
        val cdBytes = cd.toByteArray()
        out.write(cdBytes)
        out.write(u32(0x06054B50)); out.write(u16(0)); out.write(u16(0))
        out.write(u16(specs.size)); out.write(u16(specs.size))
        out.write(u32(cdBytes.size.toLong())); out.write(u32(cdOffset)); out.write(u16(0))
        return out.toByteArray()
    }

    protected fun buildSingleEntryZipWithZip64Size(
        name: String,
        compressed: ByteArray,
        declaredUncompSize: Long,
        crc: Long,
    ): ByteArray {
        val z64Extra = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0x0001)
            .putShort(16)
            .putLong(declaredUncompSize)
            .putLong(compressed.size.toLong())
            .array()
        return buildSingleEntryZip(
            name = name,
            flags = 0x0800,
            method = 8,
            dosTime = 0x4000,
            dosDate = 0x5A21,
            crc = crc,
            compSize = 0xFFFFFFFFL,
            uncompSize = 0xFFFFFFFFL,
            extra = z64Extra,
            payload = compressed,
            versionNeeded = 45,
        )
    }

    protected fun buildMixedZip(publicData: ByteArray, secretData: ByteArray, password: String): ByteArray {
        val out = ByteArrayOutputStream()
        val cd = ByteArrayOutputStream()
        fun u16(v: Int) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
        fun u32(v: Long) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()

        fun addEntry(name: String, flags: Int, method: Int, crc: Long, payload: ByteArray, uncomp: Long, extra: ByteArray, ver: Int) {
            val offset = out.size().toLong()
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            out.write(u32(0x04034B50)); out.write(u16(ver)); out.write(u16(flags)); out.write(u16(method))
            out.write(u16(0x4000)); out.write(u16(0x5A21)); out.write(u32(crc)); out.write(u32(payload.size.toLong()))
            out.write(u32(uncomp)); out.write(u16(nameBytes.size)); out.write(u16(extra.size)); out.write(nameBytes); out.write(extra); out.write(payload)

            cd.write(u32(0x02014B50)); cd.write(u16(ver)); cd.write(u16(ver)); cd.write(u16(flags)); cd.write(u16(method))
            cd.write(u16(0x4000)); cd.write(u16(0x5A21)); cd.write(u32(crc)); cd.write(u32(payload.size.toLong()))
            cd.write(u32(uncomp)); cd.write(u16(nameBytes.size)); cd.write(u16(extra.size)); cd.write(u16(0))
            cd.write(u16(0)); cd.write(u16(0)); cd.write(u32(0)); cd.write(u32(offset)); cd.write(nameBytes); cd.write(extra)
        }

        // 1. Unencrypted entry
        val pubCrc = CRC32().apply { update(publicData) }.value
        addEntry("public.txt", 0x0800, 0, pubCrc, publicData, publicData.size.toLong(), ByteArray(0), 20)

        // 2. AES-256 encrypted entry
        val salt = ByteArray(16) { (0x50 + it).toByte() }
        val derived = ZipCrypto.pbkdf2HmacSha1(password.toByteArray(Charsets.UTF_8), salt, 1000, 66)
        val aesKey = derived.copyOfRange(0, 32)
        val hmacKey = derived.copyOfRange(32, 64)
        val pvv = derived.copyOfRange(64, 66)
        val comp = deflateRaw(secretData)
        WinZipAesCtrCipher(aesKey).processInPlace(comp, 0, comp.size)
        val tag = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(hmacKey, "HmacSHA1")) }.doFinal(comp).copyOf(10)
        val encPayload = salt + pvv + comp + tag
        addEntry(
            "vault/secret.txt", 0x0801, 99, 0L, encPayload, secretData.size.toLong(),
            ZipCrypto.buildAesExtraField(AesStrength.AES256, 8, 2), 51,
        )

        val cdOffset = out.size().toLong()
        val cdBytes = cd.toByteArray()
        out.write(cdBytes)
        out.write(u32(0x06054B50)); out.write(u16(0)); out.write(u16(0)); out.write(u16(2)); out.write(u16(2))
        out.write(u32(cdBytes.size.toLong())); out.write(u32(cdOffset)); out.write(u16(0))
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ Hand-crafted test archive helpers

    protected fun deflateRaw(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        d.setInput(data)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (!d.finished()) {
            val n = d.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        d.end()
        return out.toByteArray()
    }

    protected fun buildHandcraftedWinZipAes(
        name: String,
        plain: ByteArray,
        password: String,
        strength: AesStrength,
        version: Int,
        deflate: Boolean,
        corruptCrc: Boolean = false,
    ): ByteArray {
        val actualMethod = if (deflate) 8 else 0
        val compressed = if (deflate) deflateRaw(plain) else plain.copyOf()
        val salt = ByteArray(strength.saltBytes) { (0xA0 + it).toByte() }
        val derived = ZipCrypto.pbkdf2HmacSha1(password.toByteArray(Charsets.UTF_8), salt, 1000, strength.keyBytes * 2 + 2)
        val aesKey = derived.copyOfRange(0, strength.keyBytes)
        val hmacKey = derived.copyOfRange(strength.keyBytes, strength.keyBytes * 2)
        val pvv = derived.copyOfRange(strength.keyBytes * 2, strength.keyBytes * 2 + 2)

        val cipherText = compressed.copyOf()
        WinZipAesCtrCipher(aesKey).processInPlace(cipherText, 0, cipherText.size)
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(hmacKey, "HmacSHA1")) }
        val tag = mac.doFinal(cipherText).copyOf(10)
        val payload = salt + pvv + cipherText + tag
        val crc = if (version == 1) {
            CRC32().apply { update(plain) }.value.let { if (corruptCrc) it xor 0xFF else it }
        } else 0L
        val extra = ZipCrypto.buildAesExtraField(strength, actualMethod, version)
        return buildSingleEntryZip(
            name = name,
            flags = 0x0801,
            method = 99,
            dosTime = 0x5234,
            dosDate = 0x5A21,
            crc = crc,
            compSize = payload.size.toLong(),
            uncompSize = plain.size.toLong(),
            extra = extra,
            payload = payload,
            versionNeeded = 51,
        )
    }

    protected fun buildHandcraftedZipCrypto(
        name: String,
        plain: ByteArray,
        password: String,
        deflate: Boolean,
        useDataDescriptor: Boolean,
        addConflictingX5455: Boolean = false,
    ): ByteArray {
        val crc = CRC32().apply { update(plain) }.value
        val dosTime = 0x7A42 // high byte = 0x7A
        val dosDate = 0x5A21
        val checkByte = if (useDataDescriptor) (dosTime ushr 8) and 0xFF else ((crc ushr 24) and 0xFF).toInt()

        val header = ByteArray(12) { i -> if (i == 11) checkByte.toByte() else (0x11 + i).toByte() }
        val compressed = if (deflate) deflateRaw(plain) else plain.copyOf()
        val engine = ZipCryptoEngine(password.toByteArray(Charsets.UTF_8))
        engine.encryptInPlace(header, 0, header.size)
        engine.encryptInPlace(compressed, 0, compressed.size)
        val payload = header + compressed

        // Optional X5455 Extended Timestamp with a completely different UTC epoch so entry.time != dosTime.
        val x5455 = if (addConflictingX5455) {
            ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(0x5455)
                .putShort(5)
                .put(1) // mtime present
                .putInt(1_700_000_123)
                .array()
        } else ByteArray(0)

        val flags = 0x0801 or (if (useDataDescriptor) 0x0008 else 0)
        return buildSingleEntryZip(
            name = name,
            flags = flags,
            method = if (deflate) 8 else 0,
            dosTime = dosTime,
            dosDate = dosDate,
            crc = crc,
            compSize = payload.size.toLong(),
            uncompSize = plain.size.toLong(),
            extra = x5455,
            payload = payload,
            versionNeeded = 20,
            lfhZeroSizes = useDataDescriptor,
        )
    }

    protected fun buildSingleEntryZip(
        name: String,
        flags: Int,
        method: Int,
        dosTime: Int,
        dosDate: Int,
        crc: Long,
        compSize: Long,
        uncompSize: Long,
        extra: ByteArray,
        payload: ByteArray,
        versionNeeded: Int,
        lfhZeroSizes: Boolean = false,
    ): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        fun u16(v: Int) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
        fun u32(v: Long) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()

        // Local File Header
        out.write(u32(0x04034B50))
        out.write(u16(versionNeeded))
        out.write(u16(flags))
        out.write(u16(method))
        out.write(u16(dosTime))
        out.write(u16(dosDate))
        out.write(u32(if (lfhZeroSizes) 0L else crc))
        out.write(u32(if (lfhZeroSizes) 0L else compSize))
        out.write(u32(if (lfhZeroSizes) 0L else uncompSize))
        out.write(u16(nameBytes.size))
        out.write(u16(extra.size))
        out.write(nameBytes)
        out.write(extra)
        out.write(payload)
        if (lfhZeroSizes) {
            out.write(u32(0x08074B50))
            out.write(u32(crc))
            out.write(u32(compSize))
            out.write(u32(uncompSize))
        }
        val cdOffset = out.size().toLong()
        val cd = ByteArrayOutputStream()
        cd.write(u32(0x02014B50))
        cd.write(u16(versionNeeded))
        cd.write(u16(versionNeeded))
        cd.write(u16(flags))
        cd.write(u16(method))
        cd.write(u16(dosTime))
        cd.write(u16(dosDate))
        cd.write(u32(crc))
        cd.write(u32(compSize))
        cd.write(u32(uncompSize))
        cd.write(u16(nameBytes.size))
        cd.write(u16(extra.size))
        cd.write(u16(0)) // comment
        cd.write(u16(0)) // disk
        cd.write(u16(0)) // internal attrs
        cd.write(u32(0)) // external attrs
        cd.write(u32(0)) // local header offset
        cd.write(nameBytes)
        cd.write(extra)
        val cdBytes = cd.toByteArray()
        out.write(cdBytes)
        out.write(u32(0x06054B50))
        out.write(u16(0))
        out.write(u16(0))
        out.write(u16(1))
        out.write(u16(1))
        out.write(u32(cdBytes.size.toLong()))
        out.write(u32(cdOffset))
        out.write(u16(0))
        return out.toByteArray()
    }
}
