// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import com.droid.wayfinder.data.Conflict
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.Progress
import com.droid.wayfinder.data.SidebarModule
import com.droid.wayfinder.data.Transfer
import com.droid.wayfinder.data.Trashed
import kotlinx.coroutines.flow.update

/**
 * Undo/redo records. Performing a record's inverse yields the record that reverses it again, so the same
 * types serve both stacks: Renames <-> Renames, Moves <-> Moves, Created <-> TrashOp.
 */
internal sealed interface Undo {
    /** Items renamed from `first` to `second` (full paths). */
    data class Renames(val pairs: List<Pair<String, String>>) : Undo
    data class Moves(val items: List<Transfer>) : Undo
    data class TrashOp(val items: List<Trashed>) : Undo
    data class Created(val paths: List<String>) : Undo
    data class SidebarModuleToggle(val module: SidebarModule, val previousVisible: Boolean) : Undo
}

/** Manages undo/redo stacks and disk reversals for reversible file and UI operations. */
internal class BrowserUndoController(private val vm: BrowserViewModel) {

    private val undoStack = ArrayDeque<Undo>()
    private val redoStack = ArrayDeque<Undo>()

    private fun syncUndo() =
        vm._state.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }

    /** Records a new user operation: it becomes undoable and invalidates the redo history. */
    fun record(u: Undo) {
        undoStack.addLast(u)
        while (undoStack.size > 50) undoStack.removeFirst()
        redoStack.clear()
        syncUndo()
    }

    fun undo() = replay(undoStack, redoStack, "Undoing")
    fun redo() = replay(redoStack, undoStack, "Redoing")

    private fun replay(from: ArrayDeque<Undo>, to: ArrayDeque<Undo>, title: String) {
        val u = from.removeLastOrNull() ?: return
        if (u is Undo.SidebarModuleToggle) {
            vm.setSidebarModuleVisible(u.module, u.previousVisible, withUndoToast = false)
            to.addLast(Undo.SidebarModuleToggle(u.module, !u.previousVisible))
            syncUndo()
            return
        }
        syncUndo()
        vm.launchOp(title, { report -> reverse(u, report) }) { inverse ->
            if (inverse != null) to.addLast(inverse)
            syncUndo()
        }
    }

    /** Reverses [u] on disk and returns the record that would reverse it again (null if not reversible). */
    private suspend fun reverse(u: Undo, report: (Progress) -> Unit): Undo? = when (u) {
        is Undo.SidebarModuleToggle -> {
            vm.setSidebarModuleVisible(u.module, u.previousVisible, withUndoToast = false)
            Undo.SidebarModuleToggle(u.module, !u.previousVisible)
        }
        is Undo.Renames -> Undo.Renames(vm.fileOpsCtl.applyRenames(u.pairs.map { (from, to) -> to to from }))
        is Undo.Moves -> Undo.Moves(
            u.items.groupBy { FsPath.parent(it.source)!! }.flatMap { (dir, list) ->
                vm.ops.transfer(list.map { it.target }, dir, true, Conflict.KeepBoth, report)
            }.also { back -> vm.selectionSearchCtl.remapMarks(back.map { it.source to it.target }) },
        )
        is Undo.TrashOp -> Undo.Created(u.items.map { vm.trash.restore(it.trashed) })
        is Undo.Created -> {
            // Local items go to the Trash so the step can be redone; network items are deleted.
            val (remote, local) = u.paths.partition { FsPath.isRemote(it) }
            if (remote.isNotEmpty()) vm.ops.deletePermanently(remote, report)
            if (local.isEmpty()) null else Undo.TrashOp(vm.trash.moveToTrash(local))
        }
    }
}
