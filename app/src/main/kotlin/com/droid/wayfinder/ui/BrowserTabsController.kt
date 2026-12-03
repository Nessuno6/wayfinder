// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.TransferredTab
import com.droid.wayfinder.data.ViewMode
import kotlinx.coroutines.flow.update

/** Manages tab strip CRUD, ordering, selection, closed-tab history, and drag-reinsertion slots. */
internal class BrowserTabsController(private val vm: BrowserViewModel) {

    private var nextTabId = 1L

    fun newTabState(path: String) = TabState(
        id = nextTabId++,
        path = FsPath.normalize(path),
        viewMode = vm.settings.viewMode,
        sortKey = vm.settings.sortKey,
        sortAsc = vm.settings.sortAsc,
        recentsNowMs = System.currentTimeMillis(),
    )

    fun tabStateFromTransfer(transferred: TransferredTab): TabState {
        val safeSortKey = if (!vm.settings.isColumnVisible(transferred.sortKey) && transferred.viewMode == ViewMode.Details) {
            SortKey.Name
        } else {
            transferred.sortKey
        }
        return TabState(
            id = nextTabId++,
            path = FsPath.normalize(transferred.path),
            back = transferred.back,
            forward = transferred.forward,
            entries = transferred.entries,
            loading = false,
            error = null,
            selection = transferred.selection,
            anchor = transferred.anchor,
            focused = transferred.focused,
            viewMode = transferred.viewMode,
            sortKey = safeSortKey,
            sortAsc = if (safeSortKey != transferred.sortKey) true else transferred.sortAsc,
            query = transferred.query,
            searchResults = transferred.searchResults,
            searching = false,
            searchFilter = transferred.searchFilter,
            recentsFilter = transferred.recentsFilter,
            recentsNowMs = transferred.recentsNowMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
    }

    fun activateStale(id: Long) {
        if (id in vm.loaderCtl.stale) vm.load(id, keepSelection = true)
    }

    fun newTab(path: String? = null, activate: Boolean = true) {
        val t = newTabState(path ?: vm.roots().first().path)
        if (activate) vm.cancelAddressAutocomplete()
        vm._state.update { s ->
            val idx = (s.tabs.indexOfFirst { it.id == s.activeId } + 1).coerceIn(0, s.tabs.size)
            s.copy(
                tabs = s.tabs.toMutableList().also { it.add(if (activate) idx else s.tabs.size, t) },
                activeId = if (activate) t.id else s.activeId,
                addressEditing = if (activate) false else s.addressEditing,
                addressTabCompletable = if (activate) false else s.addressTabCompletable,
            )
        }
        vm.load(t.id); vm.persist()
        if (activate) vm.revealInTree(t.path)
    }

    fun newTabAfter(anchorTabId: Long, path: String? = null, activate: Boolean = true) {
        val t = newTabState(path ?: vm.roots().first().path)
        if (activate) vm.cancelAddressAutocomplete()
        vm._state.update { s ->
            val anchorIdx = s.tabs.indexOfFirst { it.id == anchorTabId }
            val insertAt = if (anchorIdx >= 0) anchorIdx + 1 else (s.tabs.indexOfFirst { it.id == s.activeId } + 1).coerceIn(0, s.tabs.size)
            s.copy(
                tabs = s.tabs.toMutableList().also { it.add(insertAt.coerceIn(0, s.tabs.size), t) },
                activeId = if (activate) t.id else s.activeId,
                rightActive = if (activate) false else s.rightActive,
                addressEditing = if (activate) false else s.addressEditing,
                addressTabCompletable = if (activate) false else s.addressTabCompletable,
            )
        }
        vm.load(t.id); vm.persist()
        if (activate) vm.revealInTree(t.path)
    }

    fun duplicateTab(id: Long) {
        val s = vm._state.value
        val srcIdx = s.tabs.indexOfFirst { it.id == id }
        if (srcIdx < 0) return
        val src = s.tabs[srcIdx]
        val dup = newTabState(src.path).copy(
            back = src.back,
            forward = src.forward,
            viewMode = src.viewMode,
            sortKey = src.sortKey,
            sortAsc = src.sortAsc,
            recentsFilter = src.recentsFilter,
            recentsNowMs = src.recentsNowMs,
        )
        vm.cancelAddressAutocomplete()
        vm._state.update { st ->
            val curIdx = st.tabs.indexOfFirst { it.id == id }
            val insertAt = if (curIdx >= 0) curIdx + 1 else st.tabs.size
            st.copy(
                tabs = st.tabs.toMutableList().also { it.add(insertAt.coerceIn(0, st.tabs.size), dup) },
                activeId = dup.id,
                rightActive = false,
                addressEditing = false,
                addressTabCompletable = false,
            )
        }
        vm.load(dup.id); vm.persist()
        vm.revealInTree(dup.path)
    }

    fun closeTab(id: Long) {
        val s = vm._state.value
        if (s.dualPane && s.secondary?.id == id) {
            val sec = s.secondary
            vm.loaderCtl.loadJobs.remove(sec.id)?.cancel()
            vm.cancelSearchIfForTabs(listOf(sec.id))
            vm._state.update {
                it.copy(
                    dualPane = false,
                    secondary = null,
                    rightActive = false,
                    closedTabs = (it.closedTabs + sec.path).takeLast(20),
                )
            }
            vm.revealInTree(vm._state.value.active.path)
            return
        }
        if (s.tabs.size <= 1) {
            val sec = s.secondary?.takeIf { s.dualPane }
            if (sec != null) {
                val closing = s.tabs.firstOrNull()
                closing?.let {
                    vm.loaderCtl.loadJobs.remove(it.id)?.cancel()
                    vm.cancelSearchIfForTabs(listOf(it.id))
                }
                vm._state.update {
                    it.copy(
                        tabs = listOf(sec),
                        activeId = sec.id,
                        dualPane = false,
                        secondary = null,
                        rightActive = false,
                        closedTabs = if (closing != null) (it.closedTabs + closing.path).takeLast(20) else it.closedTabs,
                        detachedTabId = null,
                    )
                }
                activateStale(sec.id); vm.persist(); vm.revealInTree(sec.path)
                return
            }
            if (!vm.secondaryWindow && vm.picker == null && vm.registeredWindowId != 0) {
                com.droid.wayfinder.data.TabTransferRegistry.notifyPrimaryWindowClosing(vm.registeredWindowId)
            }
            vm.emit(UiEvent.Finish)
            return
        }
        val idx = s.tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        val closing = s.tabs[idx]
        vm.loaderCtl.loadJobs.remove(id)?.cancel()
        vm.cancelSearchIfForTabs(listOf(id))
        val wasActive = s.activeId == id && !s.rightActive
        if (wasActive) vm.cancelAddressAutocomplete()
        val remaining = s.tabs.filter { it.id != id }
        vm._state.update {
            it.copy(
                tabs = remaining,
                activeId = if (it.activeId == id) remaining[idx.coerceAtMost(remaining.lastIndex)].id else it.activeId,
                closedTabs = (it.closedTabs + closing.path).takeLast(20),
                detachedTabId = if (it.detachedTabId == id) null else it.detachedTabId,
                addressEditing = if (wasActive) false else it.addressEditing,
                addressTabCompletable = if (wasActive) false else it.addressTabCompletable,
            )
        }
        activateStale(vm._state.value.activeId); vm.persist()
    }

    fun closeOtherTabs(id: Long) {
        val s = vm._state.value
        val keep = s.tabs.firstOrNull { it.id == id } ?: return
        val others = s.tabs.filter { it.id != id }
        if (others.isEmpty()) return
        val closedIds = others.map { it.id }
        closedIds.forEach { vm.loaderCtl.loadJobs.remove(it)?.cancel() }
        vm.cancelSearchIfForTabs(closedIds)
        val switched = s.activeId != id
        if (switched) vm.cancelAddressAutocomplete()
        vm._state.update {
            it.copy(
                tabs = listOf(keep),
                activeId = id,
                rightActive = false,
                closedTabs = (it.closedTabs + others.map { t -> t.path }).takeLast(20),
                detachedTabId = if (it.detachedTabId != id) null else it.detachedTabId,
                addressEditing = if (switched) false else it.addressEditing,
                addressTabCompletable = if (switched) false else it.addressTabCompletable,
            )
        }
        activateStale(id); vm.persist(); vm.revealInTree(keep.path)
    }

    fun closeTabsToRight(id: Long) {
        val s = vm._state.value
        val idx = s.tabs.indexOfFirst { it.id == id }
        if (idx < 0 || idx >= s.tabs.lastIndex) return
        val closing = s.tabs.subList(idx + 1, s.tabs.size)
        val closedIds = closing.map { it.id }
        closedIds.forEach { vm.loaderCtl.loadJobs.remove(it)?.cancel() }
        vm.cancelSearchIfForTabs(closedIds)
        val remaining = s.tabs.subList(0, idx + 1)
        val nextActive = if (remaining.any { it.id == s.activeId }) s.activeId else id
        if (nextActive != s.activeId) vm.cancelAddressAutocomplete()
        vm._state.update {
            it.copy(
                tabs = remaining,
                activeId = nextActive,
                rightActive = if (nextActive != s.activeId) false else it.rightActive,
                closedTabs = (it.closedTabs + closing.map { t -> t.path }).takeLast(20),
                detachedTabId = it.detachedTabId?.takeIf { d -> remaining.any { r -> r.id == d } },
                addressEditing = if (nextActive != s.activeId) false else it.addressEditing,
                addressTabCompletable = if (nextActive != s.activeId) false else it.addressTabCompletable,
            )
        }
        activateStale(nextActive); vm.persist(); vm.revealInTree(vm._state.value.active.path)
    }

    fun reopenClosedTab() {
        val p = vm._state.value.closedTabs.lastOrNull() ?: return
        vm._state.update { it.copy(closedTabs = it.closedTabs.dropLast(1)) }
        newTab(p)
    }

    fun selectTab(id: Long) {
        val s = vm._state.value
        if (s.tabs.none { it.id == id }) return
        val changed = s.activeId != id || s.rightActive
        if (changed) vm.cancelAddressAutocomplete()
        vm._state.update {
            it.copy(
                activeId = id,
                rightActive = false,
                addressEditing = if (changed) false else it.addressEditing,
                addressTabCompletable = if (changed) false else it.addressTabCompletable,
            )
        }
        activateStale(id); vm.persist(); vm.revealInTree(vm.tab.path)
    }

    fun cycleTab(delta: Int) {
        val s = vm._state.value
        if (s.tabs.isEmpty()) return
        val i = s.tabs.indexOfFirst { it.id == s.activeId }.coerceAtLeast(0)
        selectTab(s.tabs[(i + delta).mod(s.tabs.size)].id)
    }

    fun selectTabIndex(i: Int) {
        val s = vm._state.value
        selectTab(if (i == 8) s.tabs.last().id else s.tabs.getOrNull(i)?.id ?: return)
    }

    fun moveTabBy(id: Long, delta: Int) {
        val i = vm._state.value.tabs.indexOfFirst { it.id == id }
        if (i >= 0) moveTab(i, i + delta)
    }

    fun moveTabToEdge(id: Long, toEnd: Boolean) {
        val s = vm._state.value
        val i = s.tabs.indexOfFirst { it.id == id }
        if (i >= 0) moveTab(i, if (toEnd) s.tabs.lastIndex else 0)
    }

    fun moveTab(from: Int, to: Int) {
        vm._state.update { s ->
            if (from !in s.tabs.indices || to !in s.tabs.indices || from == to) s
            else s.copy(tabs = s.tabs.toMutableList().also { it.add(to, it.removeAt(from)) })
        }
        vm.persist()
    }

    /** Re-attaches [id] at [slotInRemaining] (`0..remainingCount`) inside this window's tab strip. */
    fun moveTabToInsertionSlot(id: Long, slotInRemaining: Int) {
        vm._state.update { s ->
            val curIdx = s.tabs.indexOfFirst { it.id == id }
            if (curIdx < 0) return@update s.copy(detachedTabId = null)
            val list = s.tabs.toMutableList()
            val item = list.removeAt(curIdx)
            list.add(slotInRemaining.coerceIn(0, list.size), item)
            s.copy(tabs = list, activeId = id, rightActive = false, detachedTabId = null)
        }
        vm.persist(); vm.revealInTree(vm.tab.path)
    }

    fun setDetachedTab(id: Long?) {
        vm._state.update { s ->
            if (id != null && s.tabs.none { it.id == id }) s else s.copy(detachedTabId = id)
        }
    }
}
