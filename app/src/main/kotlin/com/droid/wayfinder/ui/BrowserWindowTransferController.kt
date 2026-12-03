// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.TabTransferRegistry
import com.droid.wayfinder.data.TransferredTab
import kotlinx.coroutines.flow.update

/** Manages cross-window tab tear/merge transfers and dual-pane state transitions. */
internal class BrowserWindowTransferController(private val vm: BrowserViewModel) {

    fun snapshotTabForTransfer(
        id: Long,
        willDrainWindow: Boolean = vm._state.value.tabs.size <= 1 && !(vm._state.value.dualPane && vm._state.value.secondary != null),
    ): TransferredTab? {
        val s = vm._state.value
        val t = s.tabById(id) ?: return null
        val effectiveDrain = willDrainWindow && !(s.dualPane && s.secondary != null) && s.secondary?.id != id
        return TransferredTab(
            path = t.path,
            back = t.back,
            forward = t.forward,
            entries = t.entries,
            selection = t.selection,
            anchor = t.anchor,
            focused = t.focused,
            viewMode = t.viewMode,
            sortKey = t.sortKey,
            sortAsc = t.sortAsc,
            query = t.query,
            searchResults = t.searchResults,
            wasSearching = t.searching,
            searchFilter = t.searchFilter,
            recentsFilter = t.recentsFilter,
            recentsNowMs = t.recentsNowMs,
            promoteTargetToPrimary = effectiveDrain && !vm.secondaryWindow && vm.picker == null,
        )
    }

    /** Commits removal of a tab that was merged into another window or torn into a newly spawned window. */
    fun commitDetachedTab(id: Long) {
        val s = vm._state.value
        if (s.dualPane && s.secondary?.id == id) {
            vm.loaderCtl.loadJobs.remove(id)?.cancel()
            vm.cancelSearchIfForTabs(listOf(id))
            vm._state.update {
                it.copy(
                    dualPane = false,
                    secondary = null,
                    rightActive = false,
                    detachedTabId = if (it.detachedTabId == id) null else it.detachedTabId,
                )
            }
            vm.revealInTree(vm._state.value.active.path)
            return
        }
        val idx = s.tabs.indexOfFirst { it.id == id }
        if (idx < 0) {
            if (s.detachedTabId == id) vm._state.update { it.copy(detachedTabId = null) }
            return
        }
        vm.loaderCtl.loadJobs.remove(id)?.cancel()
        vm.cancelSearchIfForTabs(listOf(id))
        val remaining = s.tabs.filter { it.id != id }
        if (remaining.isEmpty()) {
            val sec = s.secondary?.takeIf { s.dualPane }
            if (sec != null) {
                vm._state.update {
                    it.copy(
                        tabs = listOf(sec),
                        activeId = sec.id,
                        dualPane = false,
                        secondary = null,
                        rightActive = false,
                        detachedTabId = null,
                    )
                }
                vm.tabsCtl.activateStale(sec.id); vm.persist(); vm.revealInTree(sec.path)
            } else if (vm._state.value.ops.isNotEmpty()) {
                val fallback = vm.tabsCtl.newTabState(vm.roots().firstOrNull()?.path ?: vm.primary)
                vm._state.update { it.copy(tabs = listOf(fallback), activeId = fallback.id, rightActive = false, detachedTabId = null) }
                vm.load(fallback.id); vm.persist(); vm.revealInTree(fallback.path)
            } else {
                // Do not overwrite saved primary-window tabs with an empty list; the target window inherits persistence.
                if (!vm.secondaryWindow && vm.picker == null && vm.registeredWindowId != 0) {
                    TabTransferRegistry.notifyPrimaryWindowClosing(vm.registeredWindowId)
                }
                vm._state.update { it.copy(detachedTabId = null) }
                vm.emit(UiEvent.Finish)
            }
            return
        }
        val nextActive = if (s.activeId == id) remaining[idx.coerceAtMost(remaining.lastIndex)].id else s.activeId
        vm._state.update {
            it.copy(
                tabs = remaining,
                activeId = nextActive,
                rightActive = if (s.activeId == id) false else it.rightActive,
                detachedTabId = if (it.detachedTabId == id) null else it.detachedTabId,
            )
        }
        vm.tabsCtl.activateStale(nextActive); vm.persist(); vm.revealInTree(vm._state.value.active.path)
    }

    /** Adopts a [TransferredTab] merged from another Wayfinder window. */
    fun adoptTransferredTab(transferred: TransferredTab, insertIndex: Int? = null): Boolean {
        if (vm.picker != null) return false
        if (transferred.promoteTargetToPrimary) {
            if (vm.registeredWindowId != 0) {
                TabTransferRegistry.promoteWindowToPrimary(vm.registeredWindowId)
            }
            vm.promoteToPrimaryWindow()
        }
        val adopted = vm.tabsCtl.tabStateFromTransfer(transferred)
        vm.navCtl.revealHiddenFor(adopted.path, adopted.selection.firstOrNull())
        vm.cancelAddressAutocomplete()
        vm._state.update { s ->
            val list = s.tabs.toMutableList()
            val targetIdx = (insertIndex ?: list.size).coerceIn(0, list.size)
            list.add(targetIdx, adopted)
            s.copy(
                tabs = list,
                activeId = adopted.id,
                rightActive = false,
                secondaryWindow = vm.secondaryWindow,
                addressEditing = false,
                addressTabCompletable = false,
            )
        }
        vm.load(adopted.id, keepSelection = true)
        if (transferred.wasSearching && adopted.query.isNotBlank()) {
            vm.setQuery(transferred.query)
        }
        vm.persist()
        vm.revealInTree(adopted.path)
        return true
    }

    /**
     * Detaches tab [id] into its own window (optionally on [targetDisplayId] or at `[dropX, dropY]`).
     * Single-tab windows without a dual-pane secondary only allow moving to a different connected display.
     */
    fun moveTabToNewWindow(
        id: Long = vm._state.value.active.id,
        targetDisplayId: Int? = null,
        dropX: Int? = null,
        dropY: Int? = null,
    ): Boolean {
        if (vm.picker != null) return false
        val s = vm._state.value
        val isSecondaryPane = s.dualPane && s.secondary?.id == id
        val inStrip = s.tabs.any { it.id == id }
        if (!inStrip && !isSecondaryPane) return false

        val hasDualPanePartner = s.dualPane && s.secondary != null
        val willDrainWindow = !isSecondaryPane && s.tabs.size <= 1 && !hasDualPanePartner
        if (willDrainWindow && s.ops.isNotEmpty()) {
            vm.toast(vm.str(R.string.toast_wait_file_ops_before_moving_tab))
            return false
        }
        if (willDrainWindow && targetDisplayId == null) return false
        val snap = snapshotTabForTransfer(id, willDrainWindow = willDrainWindow) ?: return false
        if (inStrip) vm.setDetachedTab(id)
        val session = TabTransferRegistry.createDirectNewWindowSession(
            snapshot = snap,
            sourceWindowId = vm.registeredWindowId,
            sourceOwnerId = vm.vmOwnerId,
            sourceTabId = id,
            onCommitSource = { commitDetachedTab(id) },
            onRestoreSource = { if (inStrip) vm.setDetachedTab(null) },
        )
        vm.emit(
            UiEvent.LaunchTransferredTabWindow(
                sessionId = session.sessionId,
                launchSecret = session.launchSecret,
                promoteToPrimary = snap.promoteTargetToPrimary,
                targetDisplayId = targetDisplayId,
                dropX = dropX,
                dropY = dropY,
                onLaunchFailed = { TabTransferRegistry.cancelSession(session.sessionId) },
            ),
        )
        return true
    }

    fun moveTabToDisplay(id: Long, targetDisplayId: Int): Boolean =
        moveTabToNewWindow(id = id, targetDisplayId = targetDisplayId)

    /** Merges tab [id] into an already-running Wayfinder window [targetWindowId]. */
    fun moveTabToWindow(id: Long, targetWindowId: Int): Boolean {
        if (vm.picker != null) return false
        val s = vm._state.value
        if (s.tabById(id) == null) return false
        val hasDualPanePartner = s.dualPane && s.secondary != null
        val willDrain = s.secondary?.id != id && s.tabs.size <= 1 && !hasDualPanePartner
        if (willDrain && s.ops.isNotEmpty()) {
            vm.toast(vm.str(R.string.toast_wait_file_ops_before_moving_tab))
            return false
        }
        val snap = snapshotTabForTransfer(id, willDrainWindow = willDrain) ?: return false
        if (!TabTransferRegistry.mergeIntoRegisteredWindow(targetWindowId, snap, insertIndex = null, bringToFront = true)) {
            return false
        }
        commitDetachedTab(id)
        return true
    }

    /** Emits a window launch for an active drag session that was dropped into tear-off space. */
    fun launchDetachedSessionWindow(
        sessionId: String,
        launchSecret: String,
        promoteToPrimary: Boolean,
        targetDisplayId: Int? = null,
        dropX: Int? = null,
        dropY: Int? = null,
        onLaunchFailed: (() -> Unit)? = null,
    ) {
        vm.emit(
            UiEvent.LaunchTransferredTabWindow(
                sessionId = sessionId,
                launchSecret = launchSecret,
                promoteToPrimary = promoteToPrimary,
                targetDisplayId = targetDisplayId,
                dropX = dropX,
                dropY = dropY,
                onLaunchFailed = onLaunchFailed,
            ),
        )
    }

    fun toggleDualPane() {
        val s = vm._state.value
        if (s.dualPane) {
            if (s.rightActive) vm.cancelAddressAutocomplete()
            vm._state.update {
                it.copy(
                    dualPane = false,
                    rightActive = false,
                    addressEditing = if (s.rightActive) false else it.addressEditing,
                    addressTabCompletable = if (s.rightActive) false else it.addressTabCompletable,
                )
            }
            vm.revealInTree(vm.tab.path)
            return
        }
        val sec = s.secondary ?: vm.tabsCtl.newTabState(s.mainTab.path).also { vm._state.update { st -> st.copy(secondary = it) } }
        vm._state.update { it.copy(dualPane = true) }
        vm.load(sec.id, keepSelection = true)
    }

    /** Focuses the left (false) or right (true) pane. */
    fun activatePane(right: Boolean) {
        val s = vm._state.value
        if (!s.dualPane || s.rightActive == right) return
        vm.cancelAddressAutocomplete()
        vm._state.update { it.copy(rightActive = right, quickLook = null, addressEditing = false, addressTabCompletable = false) }
        vm.revealInTree(vm.tab.path)
    }

    fun switchPane() = activatePane(!vm._state.value.rightActive)

    /** F5 / F6 in dual-pane mode: copy or move the selection to the other pane's folder. */
    fun transferToOtherPane(move: Boolean) {
        val other = vm._state.value.otherPane ?: return
        val dest = other.path
        val sources = vm.selectionPaths().filter { !FsPath.isVirtual(it) }
        if (sources.isEmpty()) { vm.toast("Select items to ${if (move) "move" else "copy"}"); return }
        if (FsPath.isReadOnly(dest) || vm.trash.isInTrash(dest) || dest == vm.tab.path) { vm.toast("Can't ${if (move) "move" else "copy"} there"); return }
        if (move && sources.any { vm.trash.isInTrash(it) }) { vm.toast("Can't move items out of Trash"); return }
        vm.transferWithPrompt(sources, dest, move && sources.none { FsPath.isZip(it) })
    }
}
