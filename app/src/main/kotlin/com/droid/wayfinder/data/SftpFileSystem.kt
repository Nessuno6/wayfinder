// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

/** Pure helpers mapping SFTP entries and paths to Wayfinder models. */
object SftpMapping {
    fun entry(dir: String, name: String, attrs: SftpATTRS): FileEntry? {
        val safeName = name.substringAfterLast('/').takeIf { FsPath.isSafeName(it) && !hasControl(it) } ?: return null
        val isDir = attrs.isDir
        val isLink = attrs.isLink
        return FileEntry(
            path = FsPath.child(FsPath.normalize(dir), safeName),
            name = safeName,
            isDir = isDir,
            size = if (isDir) 0L else attrs.size.coerceAtLeast(0L),
            modified = attrs.mTime.toLong() * 1000L,
            isHidden = safeName.startsWith("."),
            mode = attrs.permissions,
            isLink = isLink,
        )
    }

    fun hasControl(s: String): Boolean = s.any { it == '\r' || it == '\n' || it == '\u0000' }

    fun serverPath(path: String): String {
        val rel = RemoteUri.relOf(path)
        val p = if (rel.isEmpty()) "/" else "/$rel"
        if (hasControl(p)) throw IOException("Invalid characters in SFTP path")
        return p
    }
}

/**
 * SFTP / SSH file system backed by modern JSch (`com.github.mwiede:jsch`).
 * Maintains a small per-server pool of connected SSH sessions + SFTP channels,
 * and exposes [execCommand] so the embedded terminal drawer can run remote SSH commands
 * directly against any mounted SFTP server.
 */
class SftpFileSystem(private val creds: CredentialProvider) : RemoteFileSystem {
    private data class Conn(val session: Session, val sftp: ChannelSftp)

    private val idle = HashMap<String, ArrayDeque<Conn>>()

    private fun key(path: String): String =
        RemoteUri.credKeyOf(path) ?: throw IOException("Not an SFTP path: $path")

    private fun openSession(path: String): Session {
        val k = key(path)
        val authority = path.substringAfter("://").substringBefore('/')
        val (host, port) = RemoteUri.splitAuthority(authority, Protocol.SFTP.defaultPort)
        val cred = creds.get(k)
        val user = cred?.user?.takeIf { it.isNotBlank() } ?: throw RemoteAuthException(k)
        val jsch = JSch()
        val cleanHost = host.removePrefix("[").removeSuffix("]")
        val session = jsch.getSession(user, cleanHost, port)
        if (cred.password.isNotEmpty()) {
            session.setPassword(cred.password)
        }
        val config = Properties().apply {
            put("StrictHostKeyChecking", "no")
            put("PreferredAuthentications", "publickey,keyboard-interactive,password")
        }
        session.setConfig(config)
        session.timeout = 15_000
        try {
            session.connect(15_000)
        } catch (e: JSchException) {
            runCatching { session.disconnect() }
            val msg = e.message.orEmpty()
            if (msg.contains("Auth fail", ignoreCase = true) || msg.contains("Auth cancel", ignoreCase = true)) {
                throw RemoteAuthException(k)
            }
            throw IOException("Can't connect to SFTP $host:$port: ${msg.ifEmpty { "connection failed" }}", e)
        }
        return session
    }

    private fun connect(path: String): Conn {
        val session = openSession(path)
        return try {
            val channel = session.openChannel("sftp") as ChannelSftp
            channel.connect(15_000)
            Conn(session, channel)
        } catch (e: Exception) {
            runCatching { session.disconnect() }
            throw IOException("Couldn't open SFTP channel: ${e.message ?: "error"}", e)
        }
    }

    private fun borrow(path: String): Conn {
        val k = key(path)
        while (true) {
            val c = synchronized(this) { idle[k]?.removeFirstOrNull() } ?: return connect(path)
            if (c.session.isConnected && c.sftp.isConnected) return c
            runCatching { c.sftp.disconnect() }
            runCatching { c.session.disconnect() }
        }
    }

    private fun release(path: String, c: Conn, broken: Boolean = false) {
        if (broken || !c.session.isConnected || !c.sftp.isConnected) {
            runCatching { c.sftp.disconnect() }
            runCatching { c.session.disconnect() }
            return
        }
        val k = key(path)
        val keep = synchronized(this) {
            val q = idle.getOrPut(k) { ArrayDeque() }
            if (q.size < 2) {
                q.addLast(c)
                true
            } else {
                false
            }
        }
        if (!keep) {
            runCatching { c.sftp.disconnect() }
            runCatching { c.session.disconnect() }
        }
    }

    private fun <T> withClient(path: String, block: (ChannelSftp) -> T): T {
        val c = borrow(path)
        var broken = false
        try {
            return block(c.sftp)
        } catch (e: SftpException) {
            if (e.id == ChannelSftp.SSH_FX_PERMISSION_DENIED) {
                throw IOException("Permission denied: ${FsPath.name(path)}", e)
            }
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                throw IOException("Not found: ${FsPath.name(path)}", e)
            }
            broken = !c.sftp.isConnected
            throw IOException(e.message ?: "SFTP error (${e.id})", e)
        } catch (e: IOException) {
            broken = true
            throw e
        } catch (e: Exception) {
            broken = true
            throw IOException(e.message ?: "SFTP operation failed", e)
        } finally {
            release(path, c, broken)
        }
    }

    @Synchronized
    override fun disconnect(key: String) {
        idle.remove(key)?.forEach { c ->
            runCatching { c.sftp.disconnect() }
            runCatching { c.session.disconnect() }
        }
    }

    override fun list(path: String): List<FileEntry> = withClient(path) { sftp ->
        val sp = SftpMapping.serverPath(path)
        @Suppress("UNCHECKED_CAST")
        val raw = sftp.ls(sp) as? java.util.Vector<ChannelSftp.LsEntry> ?: return@withClient emptyList()
        raw.mapNotNull { item ->
            val attrs = if (item.attrs.isLink) {
                runCatching { sftp.stat(if (sp == "/") "/${item.filename}" else "$sp/${item.filename}") }
                    .getOrDefault(item.attrs)
            } else {
                item.attrs
            }
            SftpMapping.entry(path, item.filename, attrs)?.copy(isLink = item.attrs.isLink)
        }
    }

    override fun stat(path: String): FileEntry? {
        val p = FsPath.normalize(path)
        if (RemoteUri.relOf(p).isEmpty()) {
            withClient(p) { } // verifies connectivity & auth
            return FileEntry(p, FsPath.name(p), true, isServer = true)
        }
        return try {
            withClient(p) { sftp ->
                val attrs = sftp.lstat(SftpMapping.serverPath(p))
                val resolved = if (attrs.isLink) runCatching { sftp.stat(SftpMapping.serverPath(p)) }.getOrDefault(attrs) else attrs
                SftpMapping.entry(FsPath.parent(p) ?: p, FsPath.name(p), resolved)?.copy(isLink = attrs.isLink)
            }
        } catch (e: IOException) {
            val cause = e.cause
            if (cause is SftpException && cause.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) null else throw e
        }
    }

    override fun mkdir(path: String) {
        withClient(path) { sftp ->
            sftp.mkdir(SftpMapping.serverPath(path))
        }
    }

    override fun createFile(path: String) {
        withClient(path) { sftp ->
            sftp.put(ByteArray(0).inputStream(), SftpMapping.serverPath(path))
        }
    }

    private fun deleteRecursive(sftp: ChannelSftp, sp: String, depth: Int = 0) {
        if (depth > FsPath.MAX_DEPTH) throw IOException("Folder nesting too deep")
        val attrs = sftp.lstat(sp)
        if (attrs.isDir && !attrs.isLink) {
            @Suppress("UNCHECKED_CAST")
            val children = sftp.ls(sp) as? java.util.Vector<ChannelSftp.LsEntry>
            children?.forEach { child ->
                val n = child.filename
                if (n != "." && n != "..") {
                    val childPath = if (sp == "/") "/$n" else "$sp/$n"
                    deleteRecursive(sftp, childPath, depth + 1)
                }
            }
            sftp.rmdir(sp)
        } else {
            sftp.rm(sp)
        }
    }

    override fun delete(path: String) {
        withClient(path) { sftp ->
            deleteRecursive(sftp, SftpMapping.serverPath(path))
        }
    }

    override fun rename(path: String, newName: String): String {
        if (!FsPath.isSafeName(newName)) throw IOException("Invalid name")
        val parent = FsPath.parent(path) ?: throw IOException("Can't rename root")
        val dst = FsPath.child(parent, newName)
        withClient(path) { sftp ->
            sftp.rename(SftpMapping.serverPath(path), SftpMapping.serverPath(dst))
        }
        return dst
    }

    override fun move(src: String, dstPath: String): Boolean {
        if (key(src) != key(dstPath)) return false
        return try {
            withClient(src) { sftp ->
                sftp.rename(SftpMapping.serverPath(src), SftpMapping.serverPath(dstPath))
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun openInput(path: String): InputStream {
        val c = borrow(path)
        return try {
            val stream = c.sftp.get(SftpMapping.serverPath(path))
            object : FilterInputStream(stream) {
                private var closed = false
                override fun close() {
                    if (closed) return
                    closed = true
                    var broken = false
                    try {
                        super.close()
                    } catch (e: IOException) {
                        broken = true
                        throw e
                    } finally {
                        release(path, c, broken)
                    }
                }
            }
        } catch (e: Exception) {
            release(path, c, broken = true)
            throw IOException("Couldn't open SFTP file: ${e.message ?: "error"}", e)
        }
    }

    override fun openOutput(path: String): OutputStream {
        val c = borrow(path)
        return try {
            val stream = c.sftp.put(SftpMapping.serverPath(path))
            object : FilterOutputStream(stream) {
                private var closed = false
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                }
                override fun close() {
                    if (closed) return
                    closed = true
                    var broken = false
                    try {
                        super.close()
                    } catch (e: IOException) {
                        broken = true
                        throw e
                    } finally {
                        release(path, c, broken)
                    }
                }
            }
        } catch (e: Exception) {
            release(path, c, broken = true)
            throw IOException("Couldn't write SFTP file: ${e.message ?: "error"}", e)
        }
    }

    /**
     * Executes a single shell command over SSH on the server backing [sftpPath] (working inside its directory).
     * Returns `(exitCode, combinedOutput)`. Used by the embedded terminal drawer when browsing SFTP mounts.
     */
    fun execCommand(sftpPath: String, command: String, timeoutMs: Int = 30_000): Pair<Int, String> {
        val session = openSession(sftpPath)
        try {
            val channel = session.openChannel("exec") as ChannelExec
            val dir = SftpMapping.serverPath(sftpPath)
            val escapedDir = "'" + dir.replace("'", "'\"'\"'") + "'"
            channel.setCommand("cd $escapedDir 2>/dev/null; $command")
            val outBuf = ByteArrayOutputStream()
            channel.outputStream = outBuf
            channel.setErrStream(outBuf)
            channel.connect(15_000)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!channel.isClosed && System.currentTimeMillis() < deadline) {
                Thread.sleep(40)
            }
            val exitCode = if (channel.isClosed) channel.exitStatus else -1
            channel.disconnect()
            return exitCode to outBuf.toString(Charsets.UTF_8.name())
        } finally {
            runCatching { session.disconnect() }
        }
    }
}
