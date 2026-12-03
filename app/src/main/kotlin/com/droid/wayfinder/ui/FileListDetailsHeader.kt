// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.view.PointerIcon as AndroidPointerIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ViewHeadline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.MAX_COLUMN_WIDTH_DP
import com.droid.wayfinder.data.MIN_COLUMN_WIDTH_DP
import com.droid.wayfinder.data.MIN_NAME_COLUMN_WIDTH_DP
import com.droid.wayfinder.data.SortKey
import com.droid.wayfinder.data.headerLabel
import kotlin.math.abs
import kotlin.math.roundToInt

private const val ROW_FIXED_OVERHEAD_DP = 82f // 48dp row horizontal padding + 34dp leading icon/gap
internal val COLUMN_DIVIDER_GUTTER = 10.dp
internal val COLUMN_END_PAD = 4.dp

/** Returns the visible metadata columns in order that fit within [widthDp] while keeping `Name >= 140.dp`. */
internal fun visibleColumnsForWidthDp(s: AppState, widthDp: Float, fontScale: Float = 1f): List<SortKey> {
    val scale = fontScale.coerceIn(1f, 1.35f)
    val availableForMetadataDp = (widthDp - ROW_FIXED_OVERHEAD_DP - MIN_NAME_COLUMN_WIDTH_DP).coerceAtLeast(0f)
    val out = ArrayList<SortKey>(s.columnOrder.size)
    var usedDp = 0f
    for (col in s.columnOrder) {
        if (col == SortKey.Name || !s.isColumnVisible(col)) continue
        val colWidthDp = s.columnWidth(col) * scale
        if (usedDp + colWidthDp <= availableForMetadataDp + 0.5f) {
            out += col
            usedDp += colWidthDp
        } else {
            break
        }
    }
    return out
}

/** Returns the visible metadata columns in order that fit within [width] while keeping `Name >= 140.dp`. */
internal fun visibleColumnsForWidth(s: AppState, width: Dp, fontScale: Float = 1f): List<SortKey> =
    visibleColumnsForWidthDp(s, width.value, fontScale)

/** Right-click menu of the Details header: toggles all metadata columns and offers Reset columns. */
fun columnsMenu(vm: BrowserViewModel, s: AppState): List<MenuEntry> = listOf(
    MenuEntry.Item(vm.str(R.string.menu_modified_column), Icons.Outlined.History, checked = s.modifiedColumn) { vm.toggleModifiedColumn() },
    MenuEntry.Item(vm.str(R.string.menu_type_column), Icons.Outlined.ViewColumn, checked = s.typeColumn) { vm.toggleTypeColumn() },
    MenuEntry.Item(vm.str(R.string.menu_size_column), Icons.Outlined.ViewHeadline, checked = s.sizeColumn) { vm.toggleSizeColumn() },
    MenuEntry.Item(vm.str(R.string.menu_tags_column), Icons.AutoMirrored.Outlined.Label, checked = s.tagsColumn) { vm.toggleTagsColumn() },
    MenuEntry.Item(vm.str(R.string.menu_perms_column), Icons.Outlined.Lock, checked = s.permsColumn) { vm.togglePermsColumn() },
    MenuEntry.Divider,
    MenuEntry.Item(vm.str(R.string.action_reset_columns), Icons.Outlined.Refresh) { vm.resetColumns() },
)

/** Builds a crisp column-resize pointer icon (`←|→`: vertical line with left/right arrows). */
private fun createColumnResizePointerIcon(ctx: android.content.Context): PointerIcon {
    return try {
        val d = ctx.resources.displayMetrics.density.coerceIn(1f, 4f)
        val sizePx = (24f * d).roundToInt().coerceIn(24, 96)
        val bmp = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.density = ctx.resources.displayMetrics.densityDpi
        val canvas = android.graphics.Canvas(bmp)
        fun u(dp: Float): Float = dp * (sizePx / 24f)
        val path = android.graphics.Path().apply {
            // Center vertical divider bar
            moveTo(u(12f), u(4.5f))
            lineTo(u(12f), u(19.5f))
            // Left arrow (shaft + chevron)
            moveTo(u(9.5f), u(12f))
            lineTo(u(3.8f), u(12f))
            moveTo(u(6.8f), u(8.8f))
            lineTo(u(3.5f), u(12f))
            lineTo(u(6.8f), u(15.2f))
            // Right arrow (shaft + chevron)
            moveTo(u(14.5f), u(12f))
            lineTo(u(20.2f), u(12f))
            moveTo(u(17.2f), u(8.8f))
            lineTo(u(20.5f), u(12f))
            lineTo(u(17.2f), u(15.2f))
        }
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        paint.color = android.graphics.Color.WHITE
        paint.strokeWidth = u(3.4f)
        canvas.drawPath(path, paint)
        paint.color = android.graphics.Color.BLACK
        paint.strokeWidth = u(1.6f)
        canvas.drawPath(path, paint)
        val center = sizePx / 2f
        PointerIcon(AndroidPointerIcon.create(bmp, center, center))
    } catch (_: Throwable) {
        PointerIcon(AndroidPointerIcon.getSystemIcon(ctx, AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW))
    }
}

@Composable
internal fun DetailsHeader(vm: BrowserViewModel, s: AppState, tab: TabState, width: Dp) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val menu = LocalMenu.current
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceIn(1f, 1.35f)
    val resizeCursor = remember(ctx, density.density) { createColumnResizePointerIcon(ctx) }
    val visibleCols = visibleColumnsForWidth(s, width, fontScale)
    var origin by remember { mutableStateOf(Offset.Zero) }
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp)
                .onGloballyPositioned { origin = it.positionInRoot() }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (currentEvent.buttons.isSecondaryPressed) {
                            down.consume(); menu.show(origin + down.position, columnsMenu(vm, vm.state.value))
                        }
                    }
                }
                .padding(horizontal = 24.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            @Composable
            fun headerLabel(label: String, key: SortKey, mod: Modifier, reorderable: Boolean = false) {
                val coordsHolder = remember { arrayOfNulls<LayoutCoordinates>(1) }
                val dragMod = if (!reorderable) {
                    Modifier
                } else {
                    Modifier
                        .onGloballyPositioned { coordsHolder[0] = it }
                        .pointerInput(key, fontScale, width) {
                            val minTriggerPx = 40.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                                val touchSlopPx = viewConfiguration.touchSlop
                                val startRootX = (coordsHolder[0]?.positionInRoot()?.x ?: 0f) + down.position.x
                                var anchorRootX = startRootX
                                var dragged = false
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        if (dragged) change.consume()
                                        break
                                    }
                                    val curRootX = (coordsHolder[0]?.positionInRoot()?.x ?: 0f) + change.position.x
                                    if (!dragged && abs(curRootX - startRootX) > touchSlopPx) {
                                        dragged = true
                                    }
                                    if (dragged) {
                                        // Consume once horizontal movement passes touchSlop so aborted (< 40.dp)
                                        // or edge-bound drags cancel .clickable instead of triggering sort on release.
                                        change.consume()
                                        val dxPx = curRootX - anchorRootX
                                        val curState = vm.state.value
                                        val curVisible = visibleColumnsForWidth(curState, width, fontScale)
                                        val idx = curVisible.indexOf(key)
                                        if (idx >= 0) {
                                            if (dxPx >= minTriggerPx && idx < curVisible.lastIndex) {
                                                val neighbor = curVisible[idx + 1]
                                                val neighborWidthPx = (curState.columnWidth(neighbor) * fontScale).dp.toPx()
                                                vm.moveColumn(key, 1, scope = curVisible)
                                                anchorRootX += neighborWidthPx.coerceAtLeast(minTriggerPx)
                                            } else if (dxPx <= -minTriggerPx && idx > 0) {
                                                val neighbor = curVisible[idx - 1]
                                                val neighborWidthPx = (curState.columnWidth(neighbor) * fontScale).dp.toPx()
                                                vm.moveColumn(key, -1, scope = curVisible)
                                                anchorRootX -= neighborWidthPx.coerceAtLeast(minTriggerPx)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                }
                Row(
                    mod.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .trackContentAuxFocus("details_header_${key.name}")
                        .focusRing(RoundedCornerShape(10.dp))
                        .then(dragMod)
                        .clickable(role = Role.Button, onClickLabel = "Sort by $label") { vm.setSort(key) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start,
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (tab.sortKey == key) Icon(
                        if (tab.sortAsc) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward,
                        if (tab.sortAsc) "Sorted ascending" else "Sorted descending", Modifier.padding(start = 4.dp).size(14.dp), tint = cs.onSurfaceVariant,
                    )
                }
            }
            Box(Modifier.width(34.dp))
            headerLabel("Name", SortKey.Name, Modifier.weight(1f).widthIn(min = MIN_NAME_COLUMN_WIDTH_DP.dp).padding(end = COLUMN_END_PAD))
            for (col in visibleCols) {
                key(col) {
                    val colW = (s.columnWidth(col) * fontScale).dp
                    val label = col.headerLabel
                    Row(
                        Modifier.width(colW).fillMaxHeightCompat(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ColumnDividerHandle(
                            vm = vm,
                            col = col,
                            label = label,
                            fontScale = fontScale,
                            containerWidth = width,
                            resizeCursor = resizeCursor,
                        )
                        headerLabel(label, col, Modifier.weight(1f).padding(end = COLUMN_END_PAD), reorderable = true)
                    }
                }
            }
        }
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
    }
}

@Composable
private fun ColumnDividerHandle(
    vm: BrowserViewModel,
    col: SortKey,
    label: String,
    fontScale: Float,
    containerWidth: Dp,
    resizeCursor: PointerIcon,
) {
    val cs = MaterialTheme.colorScheme
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val handleDesc = stringResource(R.string.column_resize_handle_desc, label)
    val coordsHolder = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier.width(COLUMN_DIVIDER_GUTTER).fillMaxHeightCompat()
            .hoverable(hover)
            .pointerHoverIcon(resizeCursor)
            .onGloballyPositioned { coordsHolder[0] = it }
            .semantics { contentDescription = handleDesc }
            .pointerInput(col, fontScale, containerWidth) {
                var lastTapUpUptimeMs = -10_000L
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                    val downTime = down.uptimeMillis
                    val startRootX = (coordsHolder[0]?.positionInRoot()?.x ?: 0f) + down.position.x
                    val initState = vm.state.value
                    val curVisible = visibleColumnsForWidth(initState, containerWidth, fontScale)
                    val colIdx = curVisible.indexOf(col)
                    val leftCol = if (colIdx > 0) curVisible[colIdx - 1] else SortKey.Name
                    val startRightW = initState.columnWidth(col)
                    val startLeftW = if (leftCol != SortKey.Name) initState.columnWidth(leftCol) else 0f
                    val maxFirstColW = if (leftCol == SortKey.Name) {
                        val otherColsLogicalDp = curVisible.filter { it != col }
                            .sumOf { initState.columnWidth(it).toDouble() }.toFloat()
                        val availableLogicalDp = ((containerWidth.value - ROW_FIXED_OVERHEAD_DP - MIN_NAME_COLUMN_WIDTH_DP)
                            .coerceAtLeast(0f)) / fontScale
                        val maxFromAvailable = (availableLogicalDp - otherColsLogicalDp)
                            .coerceIn(MIN_COLUMN_WIDTH_DP, MAX_COLUMN_WIDTH_DP)
                        maxOf(startRightW, maxFromAvailable).coerceAtMost(MAX_COLUMN_WIDTH_DP)
                    } else {
                        MAX_COLUMN_WIDTH_DP
                    }
                    var dragged = false
                    var upTime = downTime
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        upTime = change.uptimeMillis
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        val curRootX = (coordsHolder[0]?.positionInRoot()?.x ?: 0f) + change.position.x
                        val dxPx = curRootX - startRootX
                        if (!dragged && abs(dxPx) > 2f) {
                            dragged = true
                        }
                        if (dragged) {
                            change.consume()
                            val deltaDp = (dxPx / density) / fontScale
                            if (leftCol == SortKey.Name) {
                                // Divider between Name (flex) and first metadata column: trades width with Name.
                                val nextRightW = (startRightW - deltaDp).coerceIn(MIN_COLUMN_WIDTH_DP, maxFirstColW)
                                vm.setColumnWidth(col, nextRightW)
                            } else {
                                // Interior divider between leftCol and col: trades width 1-for-1 between the two columns.
                                val minDelta = maxOf(MIN_COLUMN_WIDTH_DP - startLeftW, startRightW - MAX_COLUMN_WIDTH_DP)
                                val maxDelta = minOf(MAX_COLUMN_WIDTH_DP - startLeftW, startRightW - MIN_COLUMN_WIDTH_DP)
                                val effectiveDelta = if (minDelta <= maxDelta) deltaDp.coerceIn(minDelta, maxDelta) else 0f
                                vm.setColumnWidths(
                                    mapOf(
                                        leftCol to (startLeftW + effectiveDelta),
                                        col to (startRightW - effectiveDelta),
                                    ),
                                )
                            }
                        }
                    }
                    if (!dragged) {
                        if (downTime - lastTapUpUptimeMs <= viewConfiguration.doubleTapTimeoutMillis) {
                            if (leftCol == SortKey.Name) {
                                vm.resetColumnWidth(col)
                            } else {
                                vm.resetColumnWidths(leftCol, col)
                            }
                            lastTapUpUptimeMs = -10_000L
                        } else {
                            lastTapUpUptimeMs = upTime
                        }
                    } else {
                        lastTapUpUptimeMs = -10_000L
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.width(if (hovered) 2.dp else 1.dp).height(16.dp)
                .background(if (hovered) cs.primary else cs.outlineVariant.copy(alpha = 0.6f)),
        )
    }
}

private fun Modifier.fillMaxHeightCompat(): Modifier = this.heightIn(min = 48.dp)
