// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import com.droid.wayfinder.data.DEFAULT_COLUMN_WIDTHS
import com.droid.wayfinder.data.DEFAULT_METADATA_COLUMNS
import com.droid.wayfinder.data.MAX_COLUMN_WIDTH_DP
import com.droid.wayfinder.data.MIN_COLUMN_WIDTH_DP
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.defaultColumnWidth
import com.droid.wayfinder.data.normalizeColumnOrder
import kotlinx.coroutines.flow.update
import kotlin.math.abs

/** Manages Details view metadata column visibility, widths, order, and responsive viewport tracking. */
internal class BrowserColumnPrefsController(private val vm: BrowserViewModel) {

    private fun AppState.resetSortForHiddenColumns(): AppState = copy(
        tabs = tabs.map { t -> if (!isColumnVisible(t.sortKey)) t.copy(sortKey = SortKey.Name, sortAsc = true) else t },
        secondary = secondary?.let { t -> if (!isColumnVisible(t.sortKey)) t.copy(sortKey = SortKey.Name, sortAsc = true) else t },
    )

    fun setColumnVisible(key: SortKey, visible: Boolean) {
        if (key == SortKey.Name) return
        vm.settings.setColumnVisible(key, visible)
        if (!visible && vm.settings.sortKey == key) {
            vm.settings.sortKey = SortKey.Name
            vm.settings.sortAsc = true
        }
        vm._state.update { s ->
            val updated = when (key) {
                SortKey.Name -> s
                SortKey.Modified -> s.copy(modifiedColumn = visible)
                SortKey.Type -> s.copy(typeColumn = visible)
                SortKey.Size -> s.copy(sizeColumn = visible)
                SortKey.Tags -> s.copy(tagsColumn = visible)
                SortKey.Permissions -> s.copy(permsColumn = visible)
            }
            if (visible) updated else updated.resetSortForHiddenColumns()
        }
    }

    fun toggleColumn(key: SortKey) {
        if (key == SortKey.Name) return
        setColumnVisible(key, !vm._state.value.isColumnVisible(key))
    }

    fun setColumnWidth(key: SortKey, widthDp: Float) {
        if (key == SortKey.Name) return
        setColumnWidths(mapOf(key to widthDp))
    }

    fun setColumnWidths(updates: Map<SortKey, Float>) {
        val clamped = updates.filterKeys { it != SortKey.Name }.mapValues { (_, w) ->
            w.coerceIn(MIN_COLUMN_WIDTH_DP, MAX_COLUMN_WIDTH_DP)
        }
        if (clamped.isEmpty()) return
        val next = vm._state.value.columnWidths + clamped
        vm.settings.columnWidths = next
        vm._state.update { s -> s.copy(columnWidths = s.columnWidths + clamped) }
    }

    fun resetColumnWidth(key: SortKey) {
        if (key == SortKey.Name) return
        setColumnWidth(key, defaultColumnWidth(key))
    }

    fun resetColumnWidths(vararg keys: SortKey) {
        val updates = keys.filter { it != SortKey.Name }
            .associateWith { defaultColumnWidth(it) }
        setColumnWidths(updates)
    }

    fun setActiveDetailsViewport(widthDp: Float?, fontScale: Float = 1f) {
        val cur = vm._state.value
        val sameWidth = when {
            cur.activeDetailsWidthDp == null && widthDp == null -> true
            cur.activeDetailsWidthDp != null && widthDp != null -> abs(cur.activeDetailsWidthDp - widthDp) < 0.5f
            else -> false
        }
        if (sameWidth && abs(cur.activeFontScale - fontScale) < 0.01f) return
        vm._state.update { it.copy(activeDetailsWidthDp = widthDp, activeFontScale = fontScale) }
    }

    fun moveColumn(key: SortKey, delta: Int, scope: List<SortKey>? = null) {
        if (key == SortKey.Name || delta == 0) return
        val s = vm._state.value
        val order = normalizeColumnOrder(s.columnOrder).toMutableList()
        val visible = scope ?: s.displayedMetadataColumns
        val visIdx = visible.indexOf(key)
        val fromIdx = order.indexOf(key)
        if (fromIdx < 0 || visIdx < 0) return
        val targetVisIdx = visIdx + delta
        if (targetVisIdx !in visible.indices) return
        val targetIdx = order.indexOf(visible[targetVisIdx])
        if (targetIdx < 0 || targetIdx == fromIdx) return
        order.add(targetIdx, order.removeAt(fromIdx))
        vm.settings.columnOrder = order
        vm._state.update { it.copy(columnOrder = order) }
    }

    fun setColumnOrder(order: List<SortKey>) {
        val normalized = normalizeColumnOrder(order)
        vm.settings.columnOrder = normalized
        vm._state.update { it.copy(columnOrder = normalized) }
    }

    fun resetColumns() {
        vm.settings.resetColumns()
        if (!vm.settings.isColumnVisible(vm.settings.sortKey)) {
            vm.settings.sortKey = SortKey.Name
            vm.settings.sortAsc = true
        }
        vm._state.update { s ->
            s.copy(
                modifiedColumn = true,
                typeColumn = true,
                sizeColumn = true,
                tagsColumn = false,
                permsColumn = false,
                columnOrder = DEFAULT_METADATA_COLUMNS,
                columnWidths = DEFAULT_COLUMN_WIDTHS,
            ).resetSortForHiddenColumns()
        }
    }
}
