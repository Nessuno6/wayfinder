// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.AppShortcutSync
import com.droid.wayfinder.R
import com.droid.wayfinder.data.ColorTag
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.GooglebookEcosystem
import com.droid.wayfinder.data.MediaInspector
import com.droid.wayfinder.data.RecentsFilter
import com.droid.wayfinder.data.SearchFilter
import com.droid.wayfinder.data.SearchScope
import com.droid.wayfinder.data.SystemDocumentsBridge
import com.droid.wayfinder.data.foldForSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Manages item selection, roving focus, Quick Look, stars/tags, palette, Miller columns, and search. */
internal class BrowserSelectionAndSearchController(private val vm: BrowserViewModel) {

    private var searchJob: Job? = null
    private var searchTabId: Long = -1L

    fun click(path: String, ctrl: Boolean, shift: Boolean) =
        vm.updateTab(vm.tab.id) { it.clicked(path, ctrl, shift, vm.hidden) }

    fun clearSelection(tabId: Long = vm.tab.id) = vm.updateTab(tabId) { it.copy(selection = emptySet()) }
    fun selectAll() = vm.updateTab(vm.tab.id) { it.selectAll(vm.hidden) }
    fun invertSelection() = vm.updateTab(vm.tab.id) { it.invertSelection(vm.hidden) }

    fun setSelection(paths: Set<String>, tabId: Long = vm.tab.id) = vm.updateTab(tabId) { t ->
        val orderedAnchor = when {
            paths.isEmpty() -> t.anchor
            t.anchor != null && t.anchor in paths -> t.anchor
            else -> t.visible(vm.hidden).firstOrNull { it.path in paths }?.path ?: paths.first()
        }
        t.copy(selection = paths, anchor = orderedAnchor)
    }

    /** Moves keyboard roving focus into the visible portion of `TabState.selection` after a marquee drag finishes. */
    fun syncFocusToSelection(tabId: Long = vm.tab.id, preferVisible: List<String> = emptyList()) = vm.updateTab(tabId) { t ->
        if (t.selection.isEmpty()) return@updateTab t
        val curFocused = t.focused
        if (curFocused != null && curFocused in t.selection && (preferVisible.isEmpty() || curFocused in preferVisible)) {
            return@updateTab t
        }
        val nextFocus = preferVisible.lastOrNull { it in t.selection }
            ?: t.anchor?.takeIf { it in t.selection }
            ?: t.visible(vm.hidden).firstOrNull { it.path in t.selection }?.path
        t.copy(focused = nextFocus)
    }

    fun setSelectionIfNotSelected(path: String) {
        if (path !in vm.tab.selection) {
            vm.updateTab(vm.tab.id) { it.copy(selection = setOf(path), anchor = path, focused = path) }
        }
    }

    fun moveFocus(delta: Int, extend: Boolean = false, keepSelection: Boolean = false) =
        vm.updateTab(vm.tab.id) { it.moveFocus(delta, extend, keepSelection, vm.hidden) }

    fun focusEdge(last: Boolean, extend: Boolean) =
        vm.updateTab(vm.tab.id) { it.moveFocus(if (last) Int.MAX_VALUE / 2 else -Int.MAX_VALUE / 2, extend, false, vm.hidden) }

    fun typeAhead(prefix: String) {
        val t = vm.tab
        val match = t.visible(vm.hidden).firstOrNull { it.name.startsWith(prefix, ignoreCase = true) } ?: return
        vm.updateTab(t.id) { it.copy(selection = setOf(match.path), anchor = match.path, focused = match.path) }
    }

    fun toggleFocusedSelection() {
        val f = vm.tab.focused ?: return
        vm.updateTab(vm.tab.id) { it.copy(selection = if (f in it.selection) it.selection - f else it.selection + f, anchor = f) }
    }

    fun toggleQuickLook() {
        if (vm._state.value.quickLook != null) { closeQuickLook(); return }
        val t = vm.tab
        val target = t.focused?.takeIf { it in t.selection }
            ?: t.selectedEntries(vm.hidden).firstOrNull()?.path
            ?: t.focused
            ?: t.visible(vm.hidden).firstOrNull()?.path
            ?: return
        if (target !in t.selection) vm.updateTab(t.id) { it.copy(selection = setOf(target), anchor = target, focused = target) }
        vm._state.update { it.copy(quickLook = target) }
    }

    fun closeQuickLook() {
        if (vm._state.value.quickLook != null) vm._state.update { it.copy(quickLook = null) }
    }

    /** Moves to the previous/next item while Quick Look stays open. */
    fun quickLookMove(delta: Int) {
        val t = vm.tab
        val cur = vm._state.value.quickLook ?: return
        if (t.focused != cur) vm.updateTab(t.id) { it.copy(focused = cur, anchor = cur, selection = setOf(cur)) }
        moveFocus(delta)
        vm.tab.focused?.let { f -> vm._state.update { it.copy(quickLook = f) } }
    }

    /**
     * Resolves a direct seekable [Uri] suitable for in-place Quick Look media playback or native
     * ImageDecoder decoding. Returns only `file://` or local-storage-backed `content://` URIs.
     */
    suspend fun resolvePreviewUri(entry: FileEntry): Uri? = withContext(Dispatchers.IO) {
        when {
            FsPath.isLocalFile(entry.path) -> if (vm.isSafeLocalRegularFile(entry)) Uri.fromFile(File(entry.path)) else null
            FsPath.isSaf(entry.path) -> vm.saf.documentUriOf(entry.path)
                ?.takeIf { MediaInspector.isLocalSeekableContentUri(it) }
            FsPath.isDoc(entry.path) -> SystemDocumentsBridge.toDocumentsContractUri(entry.path, tree = false)
                ?.takeIf { MediaInspector.isLocalSeekableContentUri(it) }
            else -> null
        }
    }

    fun markTargets(): List<String> = vm.selectionPaths().filter { !FsPath.isVirtual(it) && !vm.trash.isInTrash(it) }.ifEmpty {
        listOf(vm.tab.path).filter { !FsPath.isVirtual(it) && !vm.trash.isInTrash(it) }
    }

    /** Stars (or unstars, if all are starred) the selection — the current folder when nothing is selected. */
    fun toggleStar(paths: List<String> = markTargets()) {
        val valid = paths.filter { !FsPath.isVirtual(it) && !vm.trash.isInTrash(it) }
        if (valid.isEmpty()) return
        val starring = !valid.all { vm._state.value.marks.isStarred(it) }
        SharedUi.updateMarks { it.toggleStar(valid) }
        vm.toast(if (starring) vm.str(R.string.toast_added_to_starred) else vm.str(R.string.toast_removed_from_starred))
    }

    fun toggleTag(tag: ColorTag, paths: List<String> = markTargets()) {
        val valid = paths.filter { !FsPath.isVirtual(it) && !vm.trash.isInTrash(it) }
        if (valid.isNotEmpty()) SharedUi.updateMarks { it.toggleTag(valid, tag) }
    }

    fun remapMarks(pairs: List<Pair<String, String>>) {
        if (pairs.isEmpty()) return
        SharedUi.updateMarks { m -> pairs.fold(m) { acc, (a, b) -> acc.renamed(a, b) } }
        vm._state.update { s ->
            val rootsNow = vm.allKnownRootPaths(s)
            s.copy(directoryIndex = pairs.fold(s.directoryIndex) { idx, (from, to) -> idx.renamed(from, to, rootsNow) })
        }
        val curPins = vm.treePinsCtl.currentPins()
        if (curPins.isNotEmpty()) {
            val updatedPins = pairs.fold(curPins) { pins, (from, to) ->
                if (from == to) pins
                else pins.map { p ->
                    when {
                        p == from -> to
                        p.startsWith("$from/") -> to + p.substring(from.length)
                        else -> p
                    }
                }.distinct()
            }
            if (updatedPins != curPins) vm.treePinsCtl.setPins(updatedPins)
        }
        val oldPaths = pairs.filter { it.first != it.second }.map { it.first }
        if (oldPaths.isNotEmpty()) {
            vm.viewModelScope.launch(Dispatchers.IO) {
                AppShortcutSync.disablePinnedShortcutsForPaths(vm.app, oldPaths)
            }
        }
    }

    fun openPalette() {
        vm.cancelAddressAutocomplete()
        vm._state.update { it.copy(paletteOpen = true, quickLook = null, addressEditing = false, addressTabCompletable = false) }
    }

    fun closePalette() = vm._state.update { it.copy(paletteOpen = false, textFocus = false) }

    /** Listing of an ancestor column (current folder uses the tab's own entries). Errors yield an empty list. */
    suspend fun listForColumn(path: String): List<FileEntry> = withContext(Dispatchers.IO) {
        try { vm.loaderCtl.listAny(path) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }

    /** Click in an ancestor column: folders become the current folder, files are revealed in their folder. */
    fun columnClick(entry: FileEntry) {
        if (entry.isDir) vm.navigate(entry.path)
        else FsPath.parent(entry.path)?.let { vm.navigate(it, select = entry.path) }
    }

    /** `->` in columns view: enter the focused/selected folder. */
    fun columnEnter() {
        val t = vm.tab
        val e = t.focused?.let { f -> t.visible(vm.hidden).firstOrNull { it.path == f } } ?: t.selectedEntries(vm.hidden).singleOrNull() ?: return
        if (e.isDir) vm.navigate(e.path)
    }

    fun cancelSearchIfForTabs(ids: Collection<Long>) {
        if (searchTabId in ids) {
            searchJob?.cancel()
            searchJob = null
            searchTabId = -1L
        }
    }

    fun pruneTabToVisible(cur: TabState, showHidden: Boolean, nowMs: Long): TabState {
        val visiblePaths = cur.visible(showHidden, nowMs).mapTo(HashSet()) { it.path }
        return cur.copy(
            selection = cur.selection.filterTo(HashSet()) { it in visiblePaths },
            focused = cur.focused?.takeIf { it in visiblePaths },
            anchor = cur.anchor?.takeIf { it in visiblePaths },
        )
    }

    private fun updateTabPruningVisible(tabId: Long, transform: (TabState, Long) -> TabState) {
        val now = System.currentTimeMillis()
        vm._state.update { s ->
            var nextQuickLook = s.quickLook
            fun applyTo(cur: TabState): TabState {
                val updated = transform(cur, now)
                val effNow = if (updated.recentsNowMs != 0L) updated.recentsNowMs else now
                val pruned = pruneTabToVisible(updated, s.showHidden, effNow)
                if (cur.id == s.active.id && nextQuickLook != null) {
                    val visiblePaths = pruned.visible(s.showHidden, effNow).mapTo(HashSet()) { it.path }
                    if (nextQuickLook !in visiblePaths) nextQuickLook = null
                }
                return pruned
            }
            s.copy(
                tabs = s.tabs.map { if (it.id == tabId) applyTo(it) else it },
                secondary = s.secondary?.let { if (it.id == tabId) applyTo(it) else it },
                quickLook = nextQuickLook,
            )
        }
    }

    /** Changes the search scope/category/date filters and re-runs the current search. */
    fun setSearchFilter(f: SearchFilter) {
        vm.updateTab(vm.tab.id) { it.copy(searchFilter = f) }
        setQuery(vm.tab.query)
    }

    /** Updates the category / date filter in the Recents view, pruning selection and Quick Look to items that remain visible. */
    fun setRecentsFilter(f: RecentsFilter, tabId: Long = vm.tab.id) {
        updateTabPruningVisible(tabId) { cur, now ->
            cur.copy(recentsFilter = f, recentsNowMs = now)
        }
    }

    fun setQuery(q: String) {
        searchJob?.cancel()
        val id = vm.tab.id
        searchTabId = id
        val root = vm.tab.path
        val filter = vm.tab.searchFilter
        // "Everywhere" walks every storage volume; "This folder" walks the current folder (not virtual views).
        val starts = when {
            filter.scope == SearchScope.Everywhere -> vm.roots().map { it.path }
            FsPath.isVirtual(root) -> emptyList()
            else -> listOf(root)
        }
        if (q.isBlank() || starts.isEmpty()) {
            searchTabId = -1L
            updateTabPruningVisible(id) { cur, now ->
                cur.copy(
                    query = q,
                    searching = false,
                    searchResults = if (q.isBlank()) null else emptyList(),
                    recentsNowMs = if (cur.path == FsPath.RECENTS_ROOT) now else cur.recentsNowMs,
                )
            }
            return
        }
        vm.updateTab(id) { it.copy(query = q, searchResults = it.searchResults ?: emptyList(), searching = true) }
        val needle = foldForSearch(q.trim())
        val now = System.currentTimeMillis()
        val siDescriptions = vm._state.value.systemIntelligenceDescriptions
        searchJob = vm.viewModelScope.launch(Dispatchers.IO) {
            val found = ArrayList<FileEntry>()
            val foundPaths = HashSet<String>()
            val queue = ArrayDeque<String>().apply { addAll(starts) }
            val seen = HashSet<String>().apply { addAll(starts) }
            var dirs = 0
            var lastPush = 0L
            try {
                // First query System Intelligence's semantic/OCR/content index for instant rich hits.
                if (vm._state.value.systemIntelligencePermissionGranted) {
                    val siHits = com.droid.wayfinder.data.SystemIntelligenceBridge.searchIndexedFiles(
                        context = vm.app,
                        query = q,
                        primaryRoot = vm.primary,
                        limit = 60,
                    )
                    for (hit in siHits) {
                        if (!isActive) break
                        val inScope = filter.scope == SearchScope.Everywhere ||
                            starts.any { FsPath.isWithin(it, hit.path) }
                        if (!inScope || !foundPaths.add(hit.path)) continue
                        val stat = runCatching { vm.repo.fs(hit.path).stat(hit.path) }.getOrNull() ?: continue
                        if (!vm.hidden && stat.isHidden) continue
                        val enriched = if (stat.subtitle.isNullOrBlank()) stat.copy(subtitle = hit.summary) else stat
                        if (filter.matches(enriched, now)) found += enriched
                    }
                    if (found.isNotEmpty()) {
                        val snapshot = found.toList()
                        vm.updateTab(id) { if (it.query == q) it.copy(searchResults = snapshot) else it }
                        lastPush = System.currentTimeMillis()
                    }
                }
                while (queue.isNotEmpty() && found.size < 5000 && dirs < 200_000 && isActive) {
                    val dir = queue.removeFirst()
                    dirs++
                    val list = try { vm.repo.fs(dir).list(dir) } catch (_: Exception) { continue }
                    for (raw in list) {
                        // Linked folders are not followed (symlink loops would make the walk endless).
                        if (raw.isDir && !raw.isLink && (vm.hidden || !raw.isHidden) && seen.add(raw.path)) queue.add(raw.path)
                        if (raw.path in foundPaths) continue
                        val siSummary = siDescriptions[raw.path]?.summary
                        val e = if (raw.subtitle.isNullOrBlank() && !siSummary.isNullOrBlank()) raw.copy(subtitle = siSummary) else raw
                        if (GooglebookEcosystem.matchesSearchQuery(e, needle) && filter.matches(e, now)) {
                            foundPaths += e.path
                            found += e
                        }
                    }
                    val tick = System.currentTimeMillis()
                    if (tick - lastPush > 150) {
                        lastPush = tick
                        val snapshot = found.toList()
                        vm.updateTab(id) { if (it.query == q) it.copy(searchResults = snapshot) else it }
                    }
                }
            } finally {
                val snapshot = found.toList()
                updateTabPruningVisible(id) { cur, _ ->
                    if (cur.query == q) cur.copy(searchResults = snapshot, searching = false) else cur
                }
            }
        }
    }
}
