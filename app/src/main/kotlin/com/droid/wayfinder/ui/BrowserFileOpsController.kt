// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.CacheJanitor
import com.droid.wayfinder.data.Conflict
import com.droid.wayfinder.data.DirectoryIndex
import com.droid.wayfinder.data.DirectorySource
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.IndexedDirectory
import com.droid.wayfinder.data.Progress
import com.droid.wayfinder.data.RenamePlan
import com.droid.wayfinder.data.ZipPasswordRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Manages background file operations, clipboard/drop transfers, Trash, rename/batch-rename, duplicate, and create. */
internal class BrowserFileOpsController(private val vm: BrowserViewModel) {

    private var opSeq = 0L
    private val opJobs = HashMap<Long, Job>()

    fun <T> launchOp(
        title: String,
        work: suspend (report: (Progress) -> Unit) -> T,
        onPasswordRequired: ((ZipPasswordRequiredException) -> Unit)? = null,
        after: (T) -> Unit = {},
    ) {
        val id = ++opSeq
        vm._state.update { it.copy(ops = it.ops + OpStatus(id, Progress(title))) }
        opJobs[id] = vm.viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    CacheJanitor.pruneIfDue(vm.app.cacheDir)
                    work { p -> vm._state.update { s -> s.copy(ops = s.ops.map { if (it.id == id) it.copy(progress = p) else it }) } }
                }
                after(result)
            } catch (_: CancellationException) {
                vm.toast("Cancelled")
            } catch (e: ZipPasswordRequiredException) {
                if (e.wrongPassword) vm.repo.zip.clearPassword(e.archivePath, e.targetInnerPath)
                if (onPasswordRequired != null) onPasswordRequired(e)
                else vm.toast(e.message ?: "$title failed")
            } catch (e: Throwable) {
                vm.toast(e.message ?: "$title failed")
            } finally {
                opJobs.remove(id)
                vm._state.update { s -> s.copy(ops = s.ops.filter { it.id != id }) }
                vm.refreshAll()
            }
        }
    }

    fun cancelOp(id: Long) {
        opJobs[id]?.cancel()
    }

    fun selectionPaths(): List<String> = vm.tab.selectedEntries(vm.hidden).map { it.path }

    fun copy() = clip(false)
    fun cut() = clip(true)

    private fun clip(cut: Boolean) {
        val p = selectionPaths().filter { !FsPath.isVirtual(it) }
        if (p.isEmpty()) return
        if (cut && p.any { FsPath.isZip(it) }) { vm.toast(vm.str(R.string.toast_archive_copy_only)); return }
        if (cut && p.any { vm.trash.isInTrash(it) }) return
        vm._state.update { it.copy(clipboard = Clipboard(p, cut)) }
        vm.toast(if (cut) vm.icuStr(R.string.toast_clipboard_cut_plural, p.size) else vm.icuStr(R.string.toast_clipboard_copy_plural, p.size))
    }

    fun paste() {
        val c = vm._state.value.clipboard ?: return
        val dest = if (vm.tab.path == FsPath.PHONE_ROOT) {
            vm.loaderCtl.quickShareDir().absolutePath
        } else vm.tab.path
        if (FsPath.isReadOnly(dest) || vm.trash.isInTrash(dest)) {
            vm.toast(if (FsPath.isZip(dest)) vm.str(R.string.toast_archives_read_only) else vm.str(R.string.toast_cannot_paste_here))
            return
        }
        transferWithPrompt(c.paths, dest, move = c.cut)
    }

    fun dropOn(targetDir: String, paths: List<String>, copy: Boolean) {
        // Dropping onto Starred or a color tag marks the items instead of moving them.
        if (targetDir == FsPath.STARRED_ROOT) {
            val markable = paths.filter { !FsPath.isVirtual(it) && !vm.trash.isInTrash(it) }
            if (markable.isEmpty()) return
            SharedUi.updateMarks { m -> m.copy(starred = m.starred + markable) }
            vm.toast(vm.str(R.string.toast_added_to_starred)); return
        }
        FsPath.tagOf(targetDir)?.let { t ->
            val markable = paths.filter { !FsPath.isVirtual(it) && !vm.trash.isInTrash(it) }
            if (markable.isEmpty()) return
            SharedUi.updateMarks { m -> m.copy(tags = m.tags + markable.associateWith { p -> m.tagsOf(p) + t }) }
            vm.toast(vm.str(R.string.toast_tagged_color, t.label)); return
        }
        if (targetDir == FsPath.TRASH_ROOT) {
            val local = paths.filter { !FsPath.isRemote(it) && !vm.trash.isInTrash(it) }
            if (local.isNotEmpty()) moveToTrash(local)
            return
        }
        val dest = if (targetDir == FsPath.PHONE_ROOT) {
            vm.loaderCtl.quickShareDir().absolutePath
        } else targetDir
        val real = paths.filter { p -> FsPath.parent(p) != dest && !FsPath.isWithin(p, dest) }
        if (FsPath.isZip(dest)) { vm.toast(vm.str(R.string.toast_archives_read_only)); return }
        if (real.isEmpty() || FsPath.isVirtual(dest) || vm.trash.isInTrash(dest)) return
        // Items dragged out of an archive or Trash are always copied so slots/archives stay intact.
        transferWithPrompt(real, dest, move = !copy && real.none { FsPath.isZip(it) || vm.trash.isInTrash(it) })
    }

    fun transferWithPrompt(sources: List<String>, dest: String, move: Boolean) {
        vm.viewModelScope.launch {
            val names = withContext(Dispatchers.IO) {
                try { vm.ops.conflicts(sources.filter { FsPath.parent(it) != dest }, dest) } catch (_: Exception) { emptyList() }
            }
            if (names.isEmpty()) runTransfer(sources, dest, move, Conflict.KeepBoth)
            else vm.showDialog(Dialog.ConflictPrompt(sources, dest, move, names))
        }
    }

    fun resolveConflict(d: Dialog.ConflictPrompt, how: Conflict) {
        vm.dismissDialog()
        runTransfer(d.sources, d.dest, d.move, how)
    }

    private fun runTransfer(sources: List<String>, dest: String, move: Boolean, how: Conflict) {
        launchOp(
            title = if (move) vm.str(R.string.op_moving) else vm.str(R.string.op_copying),
            work = { report ->
                for (src in sources) {
                    if (FsPath.isZip(src) && vm.repo.zip.needsPassword(src)) {
                        val split = FsPath.zipSplit(src)
                        throw ZipPasswordRequiredException(
                            archivePath = split?.first ?: src,
                            wrongPassword = false,
                            targetInnerPath = vm.repo.zip.firstLockedInnerPath(src) ?: split?.second?.ifEmpty { null },
                        )
                    }
                }
                vm.ops.transfer(sources, dest, move, how, report)
            },
            onPasswordRequired = { e ->
                vm.promptZipPassword(
                    archivePath = e.archivePath,
                    targetInnerPath = e.targetInnerPath,
                    error = vm.zipPasswordErrorMessage(e),
                ) { runTransfer(sources, dest, move, how) }
            },
        ) { res ->
            if (res.isNotEmpty()) {
                vm.record(if (move) Undo.Moves(res) else Undo.Created(res.map { it.target }))
                if (move) vm.selectionSearchCtl.remapMarks(res.map { it.source to it.target })
                if (move) vm._state.update { s ->
                    val rootsNow = vm.allKnownRootPaths(s)
                    s.copy(
                        clipboard = null,
                        directoryIndex = res.fold(s.directoryIndex) { idx, r -> idx.renamed(r.source, r.target, rootsNow) },
                    )
                }
                // Select the results in whichever visible pane shows the destination (e.g. the other pane after F5/F6).
                val s = vm._state.value
                val target = listOfNotNull(s.active, s.otherPane).firstOrNull { it.path == dest } ?: s.active
                vm.updateTab(target.id) { it.copy(selection = res.map { r -> r.target }.toSet()) }
            }
        }
    }

    fun requestDelete(permanent: Boolean = false) {
        val paths = selectionPaths()
        if (paths.isEmpty()) return
        if (paths.any { FsPath.isZip(it) }) { vm.toast(vm.str(R.string.toast_archives_read_only)); return }
        val p = vm.tab.path
        // Network and provider items can't go to the local Trash.
        val mustBePermanent = permanent || FsPath.isRemote(p) || paths.any { FsPath.isRemote(it) } || vm.trash.isInTrash(p) || paths.any { vm.trash.isInTrash(it) }
        if (mustBePermanent) vm.showDialog(Dialog.Delete(paths)) else moveToTrash(paths)
    }

    private fun moveToTrash(paths: List<String>) {
        launchOp(vm.str(R.string.op_moving_to_trash), { _ -> vm.trash.moveToTrash(paths) }) { res ->
            vm.record(Undo.TrashOp(res))
            vm._state.update { s ->
                s.copy(directoryIndex = paths.fold(s.directoryIndex) { idx, p -> idx.removedWithin(p) })
            }
            vm.toast(
                if (res.size == 1) vm.str(R.string.toast_moved_single_to_trash, FsPath.name(res[0].original))
                else vm.icuStr(R.string.toast_moved_many_to_trash_plural, res.size),
                undo = true,
            )
        }
    }

    fun confirmDelete(paths: List<String>) {
        vm.dismissDialog()
        val originals = paths.mapNotNull { vm.trash.originalOf(it) }
        launchOp(vm.str(R.string.op_deleting), { report ->
            paths.forEach { p -> if (vm.trash.isInTrash(p)) vm.trash.deletePermanently(p) else vm.ops.deletePermanently(listOf(p), report) }
        }) {
            vm.treePinsCtl.pruneDeletedPins(paths + originals)
            vm._state.update { s ->
                s.copy(directoryIndex = paths.fold(s.directoryIndex) { idx, p -> idx.removedWithin(p) })
            }
        }
    }

    fun isInTrash(path: String): Boolean = vm.trash.isInTrash(path)
    fun canRestoreFromTrash(path: String): Boolean = vm.trash.originalOf(path) != null
    fun trashBreadcrumbs(path: String): List<Pair<String, String>>? =
        vm.trash.breadcrumbsOf(path, vm.str(R.string.nav_trash))

    fun restoreFromTrash() {
        val paths = selectionPaths().filter { vm.trash.originalOf(it) != null }
        if (paths.isEmpty()) return
        launchOp(vm.str(R.string.op_restoring), { _ -> paths.map { vm.trash.restore(it) } }) {
            vm.toast(vm.icuStr(R.string.toast_restored_plural, it.size))
        }
    }

    fun emptyTrash() {
        launchOp(vm.str(R.string.op_emptying_trash), { _ -> vm.trash.empty() }) {
            vm.toast(vm.str(R.string.toast_trash_emptied))
        }
    }

    fun requestRename() {
        val e = vm.tab.selectedEntries(vm.hidden).singleOrNull()
            ?: vm.tab.focused?.let { f -> vm.tab.visible(vm.hidden).firstOrNull { it.path == f } }
            ?: return
        if (e.isServer || e.isShare || vm.trash.isInTrash(e.path) || FsPath.isZip(e.path)) return
        vm.showDialog(Dialog.Rename(e.path, e.name))
    }

    fun rename(path: String, newName: String) {
        vm.dismissDialog()
        if (vm.trash.isInTrash(path) || FsPath.isReadOnly(path)) return
        val name = newName.trim()
        if (name.isEmpty() || name == FsPath.name(path)) return
        FsPath.nameError(name)?.let { vm.toast(it); return }
        launchOp(vm.str(R.string.op_renaming), { _ -> vm.repo.fs(path).rename(path, name) }) { to ->
            vm.record(Undo.Renames(listOf(path to to)))
            vm.selectionSearchCtl.remapMarks(listOf(path to to))
            vm.updateTab(vm.tab.id) { it.copy(selection = setOf(to), focused = to, anchor = to) }
        }
    }

    /** Ctrl+Shift+R: batch rename the selection (all visible items when nothing is selected). */
    fun requestBatchRename() {
        val t = vm.tab
        if (FsPath.isReadOnly(t.path) || vm.trash.isInTrash(t.path)) return
        val items = t.selectedEntries(vm.hidden).ifEmpty { t.visible(vm.hidden) }.filter { !it.isServer && !it.isShare }
        if (items.isEmpty()) return
        vm.showDialog(Dialog.BatchRename(t.path, items, t.entries.map { it.name }))
    }

    /** Applies a batch rename plan (old name -> new name within [dir]) as one undoable step. */
    fun batchRename(dir: String, plan: List<RenamePlan>) {
        vm.dismissDialog()
        if (FsPath.isReadOnly(dir) || vm.trash.isInTrash(dir)) return
        if (plan.any { it.changed && (it.conflict != null || FsPath.nameError(it.new) != null || !FsPath.isSafeName(it.old)) }) {
            vm.toast(vm.str(R.string.toast_invalid_batch_names)); return
        }
        val pairs = plan.filter { it.changed }.map { FsPath.child(dir, it.old) to FsPath.child(dir, it.new) }
        if (pairs.isEmpty()) return
        launchOp(vm.str(R.string.op_renaming), { _ -> applyRenames(pairs) }) { done ->
            vm.record(Undo.Renames(done))
            val targets = done.map { it.second }.toSet()
            vm.updateTab(vm.tab.id) { it.copy(selection = targets) }
            vm.toast(vm.icuStr(R.string.toast_renamed_plural, done.size))
        }
    }

    /**
     * Renames each `first` to the file name of `second` (same folder). Goes through temporary names so that
     * swaps and case-only changes work; returns the pairs actually applied.
     */
    fun applyRenames(pairs: List<Pair<String, String>>): List<Pair<String, String>> {
        val tmp = pairs.mapIndexed { i, (from, _) ->
            val fs = vm.repo.fs(from)
            from to fs.rename(from, ".wf-rename-${System.nanoTime()}-$i")
        }
        val out = ArrayList<Pair<String, String>>()
        var error: Exception? = null
        tmp.forEachIndexed { i, (from, t) ->
            val wanted = FsPath.name(pairs[i].second)
            try {
                out += from to vm.repo.fs(t).rename(t, wanted)
            } catch (e: Exception) {
                // Put it back under its original name so nothing is left with a temporary name.
                runCatching { vm.repo.fs(t).rename(t, FsPath.name(from)) }
                error = error ?: e
            }
        }
        val err = error
        if (err != null && out.isEmpty()) throw err
        error?.let { vm.toast(it.message ?: vm.str(R.string.toast_rename_partial_error)) }
        vm.selectionSearchCtl.remapMarks(out)
        return out
    }

    /** Ctrl+D: duplicate the selection next to the originals ("name copy.ext"). */
    fun duplicate() {
        val paths = selectionPaths().filter { !FsPath.isReadOnly(it) && !vm.trash.isInTrash(it) }
        val t = vm.tab
        if (paths.isEmpty() || FsPath.isReadOnly(t.path) || vm.trash.isInTrash(t.path)) return
        launchOp("Duplicating", { report -> vm.ops.duplicate(paths, report) }) { out ->
            vm.record(Undo.Created(out))
            vm.updateTab(t.id) { it.copy(selection = out.toSet(), focused = out.lastOrNull(), anchor = out.firstOrNull()) }
        }
    }

    fun requestNewItem(folder: Boolean) {
        if (FsPath.isReadOnly(vm.tab.path) || vm.trash.isInTrash(vm.tab.path)) {
            if (FsPath.isZip(vm.tab.path)) vm.toast("Archives are read-only")
            return
        }
        vm.showDialog(Dialog.NewItem(folder))
    }

    fun createItem(name: String, folder: Boolean) {
        vm.dismissDialog()
        val n = name.trim()
        if (n.isEmpty()) return
        // Typed names must stay inside the current folder ("../x", "a/b", NUL, ...).
        FsPath.nameError(n)?.let { vm.toast(it); return }
        val dir = vm.tab.path
        if (FsPath.isReadOnly(dir) || vm.trash.isInTrash(dir)) return
        launchOp("Creating", { _ ->
            val target = FsPath.child(dir, n)
            if (vm.repo.fs(dir).exists(target)) throw IOException("\"$n\" already exists")
            if (folder) vm.repo.fs(dir).mkdir(target) else vm.repo.fs(dir).createFile(target)
            target
        }) { target ->
            vm.record(Undo.Created(listOf(target)))
            if (folder) {
                vm._state.update { s ->
                    val norm = FsPath.normalize(target)
                    val entry = IndexedDirectory(
                        path = norm,
                        name = FsPath.name(norm),
                        isHidden = FsPath.name(norm).startsWith(".") || vm.hasHiddenSegment(norm),
                        depth = DirectoryIndex.depthRelativeToRoots(norm, vm.allKnownRootPaths(s)),
                        source = DirectorySource.VISITED,
                    )
                    s.copy(directoryIndex = s.directoryIndex.withEntries(listOf(entry)))
                }
            }
            vm.updateTab(vm.tab.id) { it.copy(selection = setOf(target), focused = target, anchor = target) }
        }
    }
}
