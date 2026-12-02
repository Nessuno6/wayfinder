// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import java.io.File
import java.io.IOException

enum class TerminalLineKind { Command, Output, Error, Info }

data class TerminalLine(
    val id: Long,
    val text: String,
    val kind: TerminalLineKind = TerminalLineKind.Output,
)

data class TerminalState(
    val open: Boolean = false,
    val expanded: Boolean = false,
    val cwd: String = "/storage/emulated/0",
    val lines: List<TerminalLine> = emptyList(),
    val history: List<String> = emptyList(),
    val running: Boolean = false,
    val usePrivileged: Boolean = false,
)

/**
 * Pure command runner for the embedded desktop terminal drawer.
 * Executes commands against the local Android shell (`/system/bin/sh`), privileged shell (Shizuku / `su`),
 * or remote SSH via [SftpFileSystem.execCommand] when the active directory is an `sftp://` path.
 */
object TerminalEngine {
    private val ANSI_REGEX = Regex("\u001B\\[[;\\d?]*[ -/]*[@-~]")
    const val MAX_LINES = 600

    fun stripAnsi(raw: String): String = ANSI_REGEX.replace(raw, "").replace("\r\n", "\n").replace("\r", "\n")

    data class RunResult(
        val exitCode: Int,
        val output: String,
        val newCwd: String? = null,
    )

    /**
     * Runs [command] in [cwd]. Supports built-in `cd` for local paths so the terminal tracks directory state.
     */
    fun execute(
        cwd: String,
        command: String,
        sftp: SftpFileSystem? = null,
        privilegedRunner: ((String) -> Pair<Int, String>)? = null,
    ): RunResult {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return RunResult(0, "")

        // Handle local `cd` built-in
        if (FsPath.isLocalFile(cwd) && (trimmed == "cd" || trimmed.startsWith("cd "))) {
            val targetArg = trimmed.removePrefix("cd").trim().removeSurrounding("\"").removeSurrounding("'")
            val target = when {
                targetArg.isEmpty() || targetArg == "~" -> "/storage/emulated/0"
                targetArg.startsWith("/") -> targetArg
                else -> File(cwd, targetArg).canonicalPath
            }
            val f = File(target)
            return if (f.isDirectory) {
                RunResult(0, "", newCwd = f.canonicalPath)
            } else {
                RunResult(1, "cd: no such directory: $targetArg")
            }
        }

        // Remote SSH execution when browsing an sftp:// path
        if (cwd.startsWith("sftp://") && sftp != null) {
            return try {
                val (code, out) = sftp.execCommand(cwd, trimmed)
                RunResult(code, stripAnsi(out))
            } catch (e: Exception) {
                RunResult(1, "ssh: ${e.message ?: "command failed"}")
            }
        }

        // Privileged shell (Shizuku / Root) if requested
        if (privilegedRunner != null) {
            val safeDir = if (FsPath.isLocalFile(cwd)) cwd else "/"
            val escaped = "'" + safeDir.replace("'", "'\"'\"'") + "'"
            return try {
                val (code, out) = privilegedRunner("cd $escaped 2>/dev/null; $trimmed")
                RunResult(code, stripAnsi(out))
            } catch (e: Exception) {
                RunResult(1, "privileged sh: ${e.message ?: "command failed"}")
            }
        }

        // Standard local /system/bin/sh
        val workDir = if (FsPath.isLocalFile(cwd) && File(cwd).isDirectory) File(cwd) else File("/")
        return try {
            val pb = ProcessBuilder("/system/bin/sh", "-c", trimmed)
                .directory(workDir)
                .redirectErrorStream(true)
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = proc.waitFor()
            RunResult(code, stripAnsi(out))
        } catch (e: IOException) {
            RunResult(1, "sh: ${e.message ?: "couldn't run command"}")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            RunResult(130, "^C (cancelled)")
        }
    }
}
