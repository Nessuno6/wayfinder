// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.GitHubReleaseInfo
import com.droid.wayfinder.data.GitHubUpdater
import com.droid.wayfinder.data.KeyCombo
import com.droid.wayfinder.data.PrivilegedBackend
import com.droid.wayfinder.data.ShortcutAction
import com.droid.wayfinder.data.ShortcutBindings
import com.droid.wayfinder.data.TerminalEngine
import com.droid.wayfinder.data.TerminalLine
import com.droid.wayfinder.data.TerminalLineKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Manages embedded terminal, built-in text editor, storage analyzer, Shizuku/Root, settings toggles, and GitHub updates. */
internal class BrowserToolsController(private val vm: BrowserViewModel) {

    private var terminalJob: Job? = null
    private var terminalLineSeq = 0L

    fun openExternalUrl(url: String) {
        if (url.isNotBlank()) vm.emit(UiEvent.OpenExternalUrl(url))
    }

    private fun resolveTerminalCwd(): String {
        val activePath = vm._state.value.active.path
        return when {
            FsPath.isLocalFile(activePath) && File(activePath).isDirectory -> activePath
            activePath.startsWith("sftp://") -> activePath
            else -> vm.primary
        }
    }

    fun toggleTerminal() {
        val currentlyOpen = vm._state.value.terminal.open
        if (!currentlyOpen) {
            refreshPrivilegedAccess(probeRoot = false)
            val cwd = resolveTerminalCwd()
            vm._state.update { it.copy(terminal = it.terminal.copy(open = true, cwd = cwd)) }
        } else {
            vm._state.update { it.copy(terminal = it.terminal.copy(open = false)) }
        }
    }

    fun closeTerminal() {
        vm._state.update { it.copy(terminal = it.terminal.copy(open = false)) }
    }

    fun toggleTerminalExpand() {
        vm._state.update { it.copy(terminal = it.terminal.copy(expanded = !it.terminal.expanded)) }
    }

    fun toggleTerminalPrivileged() {
        vm._state.update { it.copy(terminal = it.terminal.copy(usePrivileged = !it.terminal.usePrivileged)) }
    }

    fun clearTerminal() {
        vm._state.update { it.copy(terminal = it.terminal.copy(lines = emptyList())) }
    }

    fun cancelTerminalCommand() {
        terminalJob?.cancel()
        terminalJob = null
        vm._state.update { s ->
            s.copy(
                terminal = s.terminal.copy(
                    running = false,
                    lines = (s.terminal.lines + TerminalLine(++terminalLineSeq, "^C", TerminalLineKind.Info))
                        .takeLast(TerminalEngine.MAX_LINES),
                ),
            )
        }
    }

    fun runTerminalCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        terminalJob?.cancel()
        val startCwd = vm._state.value.terminal.cwd
        val usePriv = vm._state.value.terminal.usePrivileged && vm.privilegedAccess.activeBackend() != PrivilegedBackend.None
        val promptPrefix = if (usePriv && !startCwd.startsWith("sftp://")) "# " else "$ "
        vm._state.update { s ->
            val newHistory = (s.terminal.history.filterNot { it == trimmed } + trimmed).takeLast(100)
            val newLines = (s.terminal.lines + TerminalLine(++terminalLineSeq, "$promptPrefix$trimmed", TerminalLineKind.Command))
                .takeLast(TerminalEngine.MAX_LINES)
            s.copy(terminal = s.terminal.copy(running = true, history = newHistory, lines = newLines))
        }
        terminalJob = vm.viewModelScope.launch(Dispatchers.IO) {
            val privRunner: ((String) -> Pair<Int, String>)? = if (usePriv) { cmd -> vm.privilegedAccess.runShell(cmd) } else null
            val result = TerminalEngine.execute(startCwd, trimmed, sftp = vm.sftp, privilegedRunner = privRunner)
            val outLines = result.output.trimEnd('\n').takeIf { it.isNotEmpty() }?.split('\n')?.map { line ->
                TerminalLine(
                    ++terminalLineSeq,
                    line,
                    if (result.exitCode != 0) TerminalLineKind.Error else TerminalLineKind.Output,
                )
            }.orEmpty()
            vm._state.update { s ->
                s.copy(
                    terminal = s.terminal.copy(
                        running = false,
                        cwd = result.newCwd ?: s.terminal.cwd,
                        lines = (s.terminal.lines + outLines).takeLast(TerminalEngine.MAX_LINES),
                    ),
                )
            }
            if (result.newCwd != null && FsPath.isLocalFile(result.newCwd)) {
                vm.navigate(result.newCwd)
            } else {
                val cmdWord = trimmed.substringBefore(' ').lowercase()
                val readOnlyCmd = cmdWord in setOf("ls", "pwd", "df", "du", "uname", "id", "whoami", "cat", "head", "tail", "echo", "date", "ps", "env", "printenv", "which")
                if (!readOnlyCmd) vm.refresh()
            }
        }
    }

    fun setNotepadPluginEnabled(enabled: Boolean) {
        vm.settings.notepadPluginEnabled = enabled
        vm._state.update { it.copy(notepadPluginEnabled = enabled) }
        com.droid.wayfinder.NotepadPluginAlias.sync(vm.app, enabled)
    }

    fun setPhotoViewerPluginEnabled(enabled: Boolean) {
        vm.settings.photoViewerPluginEnabled = enabled
        vm._state.update { it.copy(photoViewerPluginEnabled = enabled) }
        com.droid.wayfinder.PhotoPluginAlias.sync(vm.app, enabled)
    }

    fun setVideoPlayerPluginEnabled(enabled: Boolean) {
        vm.settings.videoPlayerPluginEnabled = enabled
        vm._state.update { it.copy(videoPlayerPluginEnabled = enabled) }
        com.droid.wayfinder.VideoPluginAlias.sync(vm.app, enabled)
    }

    fun openVideoPlayer(path: String) {
        val useFreeform = vm._state.value.freeformQuickLookByDefault
        com.droid.wayfinder.VideoPlayerActivity.launch(vm.app, path = path, freeform = useFreeform)
    }

    fun setHandoffEnabled(enabled: Boolean) {
        vm.settings.handoffEnabled = enabled
        vm._state.update { it.copy(handoffEnabled = enabled) }
    }

    fun setDeveloperMode(enabled: Boolean) {
        vm.settings.developerMode = enabled
        vm._state.update { it.copy(developerMode = enabled) }
    }

    fun openPhotoViewer(path: String) {
        val useFreeform = vm._state.value.freeformQuickLookByDefault
        com.droid.wayfinder.PhotoViewerActivity.launch(vm.app, path = path, freeform = useFreeform)
    }

    fun launchNotepad(path: String? = null) {
        if (path != null && !FsPath.isLocalFile(path)) {
            vm.showDialog(Dialog.TextEditor(path, readOnly = FsPath.isReadOnly(path)))
            return
        }
        com.droid.wayfinder.NotepadActivity.launch(vm.app, path = path, freeform = true)
    }

    fun openTextEditor(path: String? = null) {
        val target = path ?: vm._state.value.active.selectedEntries(vm._state.value.showHidden).firstOrNull { !it.isDir }?.path
        if (target == null) {
            if (vm._state.value.notepadPluginEnabled) {
                launchNotepad(null)
            } else {
                vm.toast("Select a file to edit")
            }
            return
        }
        if (vm._state.value.notepadPluginEnabled && FsPath.isLocalFile(target)) {
            com.droid.wayfinder.NotepadActivity.launch(vm.app, path = target, freeform = true)
        } else {
            vm.showDialog(Dialog.TextEditor(target, readOnly = FsPath.isReadOnly(target)))
        }
    }

    suspend fun loadFileText(path: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val maxBytes = 2 * 1024 * 1024
            vm.repo.fs(path).openInput(path).use { input ->
                val buf = ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IOException("File is larger than 2 MB (too large for built-in editor)")
                    buf.write(chunk, 0, n)
                }
                buf.toString(Charsets.UTF_8.name())
            }
        }
    }

    suspend fun saveFileText(path: String, text: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = text.toByteArray(Charsets.UTF_8)
            vm.repo.fs(path).openOutput(path).use { out ->
                out.write(bytes)
                out.flush()
            }
        }.onSuccess {
            vm.refresh()
        }
    }

    fun openStorageAnalyzer(path: String? = null) {
        val candidate = path ?: vm._state.value.active.path
        val target = if (FsPath.isLocalFile(candidate) && File(candidate).isDirectory) candidate else vm.primary
        vm.showDialog(Dialog.StorageAnalyzer(target))
    }

    fun openFolderSync(path: String? = null) {
        val candidate = path ?: vm._state.value.active.path
        val target = if (FsPath.isLocalFile(candidate) && File(candidate).isDirectory) candidate else vm.primary
        vm.showDialog(Dialog.FolderSync(target))
    }

    fun refreshPrivilegedAccess(probeRoot: Boolean = false) {
        vm.viewModelScope.launch(Dispatchers.IO) {
            val backend = vm.privilegedAccess.detectBackend(probeRoot = probeRoot)
            vm._state.update { it.copy(privilegedBackend = backend) }
            if (probeRoot) {
                val msg = when (backend) {
                    PrivilegedBackend.Shizuku -> "Shizuku privileged access active"
                    PrivilegedBackend.Root -> "Root (su) privileged access active"
                    PrivilegedBackend.None -> "No Shizuku or Root access detected"
                }
                vm.toast(msg)
            }
        }
    }

    fun requestShizukuOrRoot() {
        vm.viewModelScope.launch(Dispatchers.IO) {
            if (vm.privilegedAccess.isShizukuAlive()) {
                if (vm.privilegedAccess.isShizukuGranted()) {
                    vm._state.update { it.copy(privilegedBackend = PrivilegedBackend.Shizuku) }
                    vm.toast("Shizuku access is already granted")
                } else {
                    vm.privilegedAccess.requestShizukuPermission()
                    vm.toast("Requested Shizuku permission")
                }
            } else {
                refreshPrivilegedAccess(probeRoot = true)
            }
        }
    }

    fun setShortcutBinding(action: ShortcutAction, combo: KeyCombo?) {
        val next = vm._state.value.shortcutBindings.withBinding(action, combo)
        vm.settings.customShortcuts = next.serialize()
        vm._state.update { it.copy(shortcutBindings = next) }
    }

    fun resetAllShortcuts() {
        val empty = ShortcutBindings()
        vm.settings.customShortcuts = ""
        vm._state.update { it.copy(shortcutBindings = empty) }
        vm.toast("Keyboard shortcuts reset to defaults")
    }

    fun setShowFloatingPill(show: Boolean) {
        vm.settings.showFloatingPill = show
        vm._state.update { it.copy(showFloatingPill = show) }
    }

    fun setFreeformQuickLookByDefault(enabled: Boolean) {
        vm.settings.freeformQuickLookByDefault = enabled
        vm._state.update { it.copy(freeformQuickLookByDefault = enabled) }
    }

    fun setPrivilegedEnabled(enabled: Boolean) {
        vm.settings.privilegedEnabled = enabled
        vm.privilegedAccess.enabled = enabled
        vm._state.update { it.copy(privilegedEnabled = enabled) }
        refreshPrivilegedAccess(probeRoot = false)
    }

    fun setTerminalDefaultPrivileged(enabled: Boolean) {
        vm.settings.terminalDefaultPrivileged = enabled
        vm._state.update { it.copy(terminalDefaultPrivileged = enabled, terminal = it.terminal.copy(usePrivileged = enabled)) }
    }

    fun clearAllCachesNow() {
        vm.viewModelScope.launch(Dispatchers.IO) {
            vm.startupCtl.cleanCaches()
            vm.toast("Thumbnail and archive caches cleared")
        }
    }

    fun newFloatingWindow(path: String? = null) {
        vm.emit(UiEvent.NewFloatingWindow(path ?: vm.tab.path))
    }

    fun setImageTapOpensQuickLook(enabled: Boolean) {
        vm.settings.imageTapOpensQuickLook = enabled
        vm._state.update { it.copy(imageTapOpensQuickLook = enabled) }
    }

    fun setMillerLeafGrid(grid: Boolean) {
        vm.settings.millerLeafGrid = grid
        vm._state.update { it.copy(millerLeafGrid = grid) }
    }

    fun checkAllUpdates() {
        if (vm._state.value.checkingUpdates) return
        vm._state.update { it.copy(checkingUpdates = true, updateError = null) }
        vm.viewModelScope.launch(Dispatchers.IO) {
            val plugins = com.droid.wayfinder.data.WayfinderPluginRegistry.listPlugins(vm.app)
            GitHubUpdater.checkAllUpdates(vm.app, plugins).fold(
                onSuccess = { report ->
                    vm._state.update { it.copy(checkingUpdates = false, updateReport = report, updateError = null) }
                    if (report.totalUpdatesAvailable > 0) {
                        vm.toast("${report.totalUpdatesAvailable} update(s) available (v${report.appLatestVersion})")
                    } else {
                        vm.toast("Wayfinder and all plugins are up to date")
                    }
                },
                onFailure = { e ->
                    val msg = e.message ?: "network error"
                    vm._state.update { it.copy(checkingUpdates = false, updateError = msg) }
                    vm.toast("Update check failed: $msg")
                },
            )
        }
    }

    fun checkForGitHubUpdates(silent: Boolean = false) {
        if (!silent) vm.toast("Checking GitHub for updates…")
        vm.viewModelScope.launch(Dispatchers.IO) {
            GitHubUpdater.checkLatest(vm.app).fold(
                onSuccess = { rel ->
                    if (rel.isNewer || !silent) {
                        vm.showDialog(Dialog.GitHubUpdate(release = rel))
                    }
                },
                onFailure = { e ->
                    if (!silent) vm.toast("Update check failed: ${e.message ?: "network error"}")
                },
            )
        }
    }

    fun downloadAndInstallUpdate(release: GitHubReleaseInfo) {
        vm.showDialog(Dialog.GitHubUpdate(release = release, downloading = true, progress = 0f))
        vm.viewModelScope.launch(Dispatchers.IO) {
            GitHubUpdater.downloadApk(vm.app, release) { done, total ->
                val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                vm._state.update { s ->
                    val d = s.dialog as? Dialog.GitHubUpdate ?: return@update s
                    s.copy(dialog = d.copy(downloading = true, progress = frac))
                }
            }.fold(
                onSuccess = { apkFile ->
                    vm.showDialog(null)
                    vm.emit(UiEvent.OpenFile(apkFile.path, chooser = false))
                },
                onFailure = { e ->
                    vm.showDialog(Dialog.GitHubUpdate(release = release, downloading = false, error = e.message ?: "Download failed"))
                },
            )
        }
    }
}
