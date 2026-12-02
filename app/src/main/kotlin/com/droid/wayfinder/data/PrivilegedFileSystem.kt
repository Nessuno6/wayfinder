// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

enum class PrivilegedBackend(val label: String) {
    None("None"),
    Shizuku("Shizuku"),
    Root("Root"),
}

/**
 * Pure parser for `ls -la` / toybox `ls -lA` output used by [PrivilegedLocalFileSystem].
 * Unit-tested independently of Android / Shizuku / su.
 */
object PrivilegedLsParser {
    // Matches standard POSIX/toybox `ls -lA` lines:
    // drwxrwx--x 4 u0_a123 ext_data_rw 4096 2026-10-15 14:22 com.example.app
    // lrwxrwxrwx 1 root root 21 2026-01-01 00:00 sdcard -> /storage/self/primary
    private val LINE_REGEX = Regex(
        """^([\-dlcbps])([rwxstST\-]{9})[.+@]?\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:\s+[+-]\d{4})?)\s+(.+)$""",
    )

    fun parseListing(dir: String, output: String): List<FileEntry> {
        val normDir = FsPath.normalize(dir)
        val out = ArrayList<FileEntry>()
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            if (line.isBlank() || line.startsWith("total ")) continue
            val m = LINE_REGEX.matchEntire(line) ?: continue
            val typeChar = m.groupValues[1][0]
            val perms = m.groupValues[2]
            val size = m.groupValues[3].toLongOrNull() ?: 0L
            val dateStr = m.groupValues[4]
            var name = m.groupValues[5]
            val isLink = typeChar == 'l'
            if (isLink && name.contains(" -> ")) {
                name = name.substringBefore(" -> ")
            }
            if (!FsPath.isSafeName(name)) continue
            val isDir = typeChar == 'd'
            val mode = parseMode(typeChar, perms)
            val modified = parseDate(dateStr)
            out += FileEntry(
                path = FsPath.child(normDir, name),
                name = name,
                isDir = isDir,
                size = if (isDir) 0L else size,
                modified = modified,
                isHidden = name.startsWith("."),
                mode = mode,
                isLink = isLink,
            )
        }
        return out
    }

    internal fun parseMode(typeChar: Char, perms: String): Int {
        var mode = when (typeChar) {
            'd' -> 0x4000
            'l' -> 0xA000
            '-' -> 0x8000
            'c' -> 0x2000
            'b' -> 0x6000
            'p' -> 0x1000
            's' -> 0xC000
            else -> 0
        }
        if (perms.length == 9) {
            if (perms[0] == 'r') mode = mode or 0x100
            if (perms[1] == 'w') mode = mode or 0x80
            if (perms[2] in "xs") mode = mode or 0x40
            if (perms[2] in "sS") mode = mode or 0x800
            if (perms[3] == 'r') mode = mode or 0x20
            if (perms[4] == 'w') mode = mode or 0x10
            if (perms[5] in "xs") mode = mode or 0x8
            if (perms[5] in "sS") mode = mode or 0x400
            if (perms[6] == 'r') mode = mode or 0x4
            if (perms[7] == 'w') mode = mode or 0x2
            if (perms[8] in "xt") mode = mode or 0x1
            if (perms[8] in "tT") mode = mode or 0x200
        }
        return mode
    }

    private fun parseDate(s: String): Long {
        val clean = s.substringBefore('.').trim()
        val formats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm")
        for (pattern in formats) {
            runCatching {
                val fmt = SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getDefault() }
                fmt.parse(clean)?.time
            }.getOrNull()?.let { return it }
        }
        return 0L
    }

    fun shellQuote(path: String): String = "'" + path.replace("'", "'\"'\"'") + "'"
}

/**
 * Manages Shizuku (ADB/wireless debugging elevated shell) and Root (`su`) detection & execution.
 * Safe to instantiate on devices without Shizuku or Root (all Binder/process calls are guarded).
 */
class PrivilegedAccessManager {
    companion object {
        const val SHIZUKU_REQUEST_CODE = 0x5746
    }

    @Volatile private var cachedRootAvailable: Boolean? = null
    @Volatile var enabled: Boolean = true

    fun isShizukuAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun isShizukuGranted(): Boolean =
        isShizukuAlive() && runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    fun requestShizukuPermission(): Boolean {
        if (!isShizukuAlive()) return false
        return runCatching {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            }
            true
        }.getOrDefault(false)
    }

    fun isRootAvailable(forceRecheck: Boolean = false): Boolean {
        if (!forceRecheck) cachedRootAvailable?.let { return it }
        val ok = runCatching {
            val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().use { it.readText() }
            val finished = p.waitFor(2_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                runCatching { p.destroyForcibly() }
                false
            } else {
                p.exitValue() == 0 && out.contains("uid=0")
            }
        }.getOrDefault(false)
        cachedRootAvailable = ok
        return ok
    }

    fun activeBackend(): PrivilegedBackend {
        if (!enabled) return PrivilegedBackend.None
        if (isShizukuGranted()) return PrivilegedBackend.Shizuku
        if (cachedRootAvailable == true) return PrivilegedBackend.Root
        return PrivilegedBackend.None
    }

    fun detectBackend(probeRoot: Boolean = false): PrivilegedBackend {
        if (!enabled) return PrivilegedBackend.None
        if (isShizukuGranted()) return PrivilegedBackend.Shizuku
        if (probeRoot && isRootAvailable(forceRecheck = true)) return PrivilegedBackend.Root
        if (cachedRootAvailable == true) return PrivilegedBackend.Root
        return PrivilegedBackend.None
    }

    fun startPrivilegedProcess(command: String): Process {
        val backend = activeBackend()
        return when (backend) {
            PrivilegedBackend.Shizuku -> startShizukuProcess(arrayOf("sh", "-c", command))
            PrivilegedBackend.Root -> ProcessBuilder("su", "-c", command).start()
            PrivilegedBackend.None -> throw IOException("No privileged backend (Shizuku or Root) active")
        }
    }

    fun runShell(command: String, timeoutMs: Long = 15_000L): Pair<Int, String> {
        val proc = startPrivilegedProcess(command)
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val tOut = Thread { runCatching { proc.inputStream.copyTo(out) } }.apply { start() }
        val tErr = Thread { runCatching { proc.errorStream.copyTo(err) } }.apply { start() }
        val finished = proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (!finished) {
            runCatching { proc.destroyForcibly() }
            tOut.join(500)
            tErr.join(500)
            return 124 to "Command timed out after ${timeoutMs}ms"
        }
        val code = proc.exitValue()
        tOut.join(2_000)
        tErr.join(2_000)
        val combined = buildString {
            val o = out.toString(Charsets.UTF_8.name())
            val e = err.toString(Charsets.UTF_8.name())
            append(o)
            if (e.isNotEmpty()) {
                if (o.isNotEmpty() && !o.endsWith('\n')) append('\n')
                append(e)
            }
        }
        return code to combined
    }

    private fun startShizukuProcess(cmd: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        return method.invoke(null, cmd, null, null) as Process
    }
}

/**
 * Drop-in wrapper around [LocalFileSystem] that transparently escalates to Shizuku or Root
 * when standard `java.io.File` access is denied (e.g., `/Android/data`, `/Android/obb`, `/data`, `/system`).
 */
class PrivilegedLocalFileSystem(
    private val delegate: LocalFileSystem = LocalFileSystem(),
    private val access: PrivilegedAccessManager,
) : FileSystem {

    private fun canEscalate(): Boolean = access.activeBackend() != PrivilegedBackend.None

    private fun isRestrictedAndroidDir(path: String): Boolean {
        val n = FsPath.normalize(path)
        return n.contains("/Android/data") || n.contains("/Android/obb")
    }

    override fun list(path: String): List<FileEntry> {
        // On Android 11+, File.listFiles() on /Android/data often returns an empty array instead of null.
        val normal = runCatching { delegate.list(path) }.getOrNull()
        if (normal != null && (normal.isNotEmpty() || !isRestrictedAndroidDir(path) || !canEscalate())) {
            return normal
        }
        if (!canEscalate()) {
            return normal ?: delegate.list(path)
        }
        val q = PrivilegedLsParser.shellQuote(FsPath.normalize(path))
        val (code, out) = access.runShell("ls -lA $q")
        if (code != 0 && normal != null) return normal
        if (code != 0) throw IOException(out.trim().ifEmpty { "Can't read folder (privileged)" })
        return PrivilegedLsParser.parseListing(path, out)
    }

    override fun stat(path: String): FileEntry? {
        delegate.stat(path)?.let { return it }
        if (!canEscalate()) return null
        val n = FsPath.normalize(path)
        val q = PrivilegedLsParser.shellQuote(n)
        val (code, out) = access.runShell("ls -ld $q")
        if (code != 0) return null
        val parent = FsPath.parent(n) ?: "/"
        val parsed = PrivilegedLsParser.parseListing(parent, out).firstOrNull()
        return parsed?.copy(path = n, name = FsPath.name(n))
    }

    override fun exists(path: String): Boolean = delegate.exists(path) || (canEscalate() && stat(path) != null)

    override fun mkdir(path: String) {
        try {
            delegate.mkdir(path)
        } catch (e: IOException) {
            if (!canEscalate()) throw e
            val (code, out) = access.runShell("mkdir -p ${PrivilegedLsParser.shellQuote(path)}")
            if (code != 0) throw IOException(out.trim().ifEmpty { "Couldn't create folder" })
        }
    }

    override fun createFile(path: String) {
        try {
            delegate.createFile(path)
        } catch (e: IOException) {
            if (!canEscalate()) throw e
            val (code, out) = access.runShell("touch ${PrivilegedLsParser.shellQuote(path)}")
            if (code != 0) throw IOException(out.trim().ifEmpty { "Couldn't create file" })
        }
    }

    override fun delete(path: String) {
        try {
            delegate.delete(path)
        } catch (e: IOException) {
            if (!canEscalate()) throw e
            val (code, out) = access.runShell("rm -rf ${PrivilegedLsParser.shellQuote(path)}")
            if (code != 0) throw IOException(out.trim().ifEmpty { "Couldn't delete item" })
        }
    }

    override fun rename(path: String, newName: String): String {
        return try {
            delegate.rename(path, newName)
        } catch (e: IOException) {
            if (!canEscalate()) throw e
            if (!FsPath.isSafeName(newName)) throw IOException("Invalid name")
            val dst = FsPath.child(FsPath.parent(path) ?: "/", newName)
            val (code, out) = access.runShell("mv ${PrivilegedLsParser.shellQuote(path)} ${PrivilegedLsParser.shellQuote(dst)}")
            if (code != 0) throw IOException(out.trim().ifEmpty { "Couldn't rename item" })
            dst
        }
    }

    override fun move(src: String, dstPath: String): Boolean {
        if (delegate.move(src, dstPath)) return true
        if (!canEscalate()) return false
        val (code, _) = access.runShell("mv ${PrivilegedLsParser.shellQuote(src)} ${PrivilegedLsParser.shellQuote(dstPath)}")
        return code == 0
    }

    override fun openInput(path: String): InputStream {
        return try {
            delegate.openInput(path)
        } catch (e: IOException) {
            if (!canEscalate()) throw e
            val proc = access.startPrivilegedProcess("cat ${PrivilegedLsParser.shellQuote(path)}")
            object : FilterInputStream(proc.inputStream.buffered(64 * 1024)) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        runCatching { proc.destroy() }
                    }
                }
            }
        }
    }

    override fun openOutput(path: String): OutputStream {
        return try {
            delegate.openOutput(path)
        } catch (e: IOException) {
            if (!canEscalate()) throw e
            val proc = access.startPrivilegedProcess("cat > ${PrivilegedLsParser.shellQuote(path)}")
            val rawOut = proc.outputStream.buffered(64 * 1024)
            object : OutputStream(), AbortableOutputStream {
                private var aborted = false
                private var closed = false
                override fun write(b: Int) = rawOut.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = rawOut.write(b, off, len)
                override fun flush() = rawOut.flush()
                override fun abort() {
                    aborted = true
                    runCatching { proc.destroy() }
                }
                override fun close() {
                    if (closed) return
                    closed = true
                    try {
                        rawOut.flush()
                        rawOut.close()
                        if (!aborted) {
                            val code = proc.waitFor()
                            if (code != 0) throw IOException("Privileged write failed (exit $code)")
                        }
                    } finally {
                        runCatching { proc.destroy() }
                    }
                }
            }
        }
    }
}
