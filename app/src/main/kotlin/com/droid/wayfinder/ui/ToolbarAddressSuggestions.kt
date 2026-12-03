// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.automirrored.outlined.KeyboardTab
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.AddressSuggestion
import com.droid.wayfinder.data.DirectorySource
import com.droid.wayfinder.data.FsPath

@Composable
internal fun AddressSuggestionsDropdown(
    suggestions: List<AddressSuggestion>,
    selectedIndex: Int,
    typedText: String,
    s: AppState,
    widthDp: Dp,
    onFill: (AddressSuggestion) -> Unit,
    onSelect: (AddressSuggestion) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val screenMaxWidthDp = (config.screenWidthDp.dp - 32.dp).coerceAtLeast(220.dp)
    val popupWidthDp = maxOf(widthDp, 440.dp).coerceAtMost(screenMaxWidthDp)
    val imeBottomDp = with(density) { WindowInsets.ime.getBottom(this).toDp() }
    val maxPopupHeightDp = (config.screenHeightDp.dp - imeBottomDp - 96.dp).coerceIn(112.dp, 340.dp)
    val scrollState = rememberScrollState()
    val approxRowPx = with(density) { 50.dp.roundToPx() }
    val normalizedTyped = remember(typedText) { typedText.trim().replace('\\', '/').trimEnd('/') }
    LaunchedEffect(selectedIndex, suggestions.size) {
        if (suggestions.isNotEmpty() && approxRowPx > 0) {
            val targetTop = selectedIndex * approxRowPx
            val targetBottom = targetTop + approxRowPx
            val viewport = scrollState.viewportSize
            if (viewport > 0) {
                if (targetTop < scrollState.value) {
                    scrollState.animateScrollTo(targetTop)
                } else if (targetBottom > scrollState.value + viewport) {
                    scrollState.animateScrollTo((targetBottom - viewport).coerceAtLeast(0))
                }
            }
        }
    }
    Surface(
        modifier = Modifier.width(popupWidthDp),
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceContainerHigh,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, cs.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxPopupHeightDp).verticalScroll(scrollState).padding(vertical = 4.dp)) {
            suggestions.forEachIndexed { i, item ->
                val sel = i == selectedIndex
                val canFillItem = !normalizedTyped.equals(item.completionText.trimEnd('/'), ignoreCase = true)
                val showFillButton = canFillItem && popupWidthDp >= 240.dp
                val fillLabel = stringResource(R.string.action_fill_address_suggestion, item.displayPath)
                val hover = remember { MutableInteractionSource() }
                val hovered by hover.collectIsHoveredAsState()
                val bg = when {
                    sel -> cs.secondaryContainer
                    hovered -> cs.onSurface.copy(alpha = 0.08f)
                    else -> Color.Transparent
                }
                val tag = FsPath.tagOf(item.path)
                val primaryTextColor = if (sel) cs.onSecondaryContainer else cs.onSurface
                val secondaryTextColor = if (sel) cs.onSecondaryContainer.copy(alpha = 0.80f) else cs.onSurfaceVariant
                val styledPath = remember(item.displayPath, primaryTextColor, secondaryTextColor) {
                    val lastSlash = item.displayPath.lastIndexOf('/')
                    buildAnnotatedString {
                        if (lastSlash in 0 until item.displayPath.lastIndex) {
                            withStyle(SpanStyle(color = secondaryTextColor)) {
                                append(item.displayPath.substring(0, lastSlash + 1))
                            }
                            withStyle(SpanStyle(color = primaryTextColor, fontWeight = FontWeight.Medium)) {
                                append(item.displayPath.substring(lastSlash + 1))
                            }
                        } else {
                            withStyle(SpanStyle(color = primaryTextColor, fontWeight = FontWeight.Medium)) {
                                append(item.displayPath)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg)
                        .hoverable(hover),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, onClickLabel = item.displayPath) { onSelect(item) }
                            .semantics {
                                selected = sel
                                if (canFillItem) {
                                    customActions = listOf(
                                        CustomAccessibilityAction(fillLabel) {
                                            onFill(item)
                                            true
                                        },
                                    )
                                }
                            }
                            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = if (showFillButton) 4.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (FsPath.isOneDrive(item.path)) {
                            OneDriveIcon(Modifier.size(20.dp))
                        } else {
                            val icon = when {
                                item.path == FsPath.RECENTS_ROOT -> Icons.Outlined.History
                                item.path == FsPath.STARRED_ROOT -> Icons.Outlined.StarOutline
                                item.path == FsPath.TRASH_ROOT -> Icons.Outlined.Delete
                                item.path == FsPath.SMB_ROOT -> Icons.Outlined.Dns
                                com.droid.wayfinder.data.SystemDocumentsBridge.isPhonePath(item.path) -> Icons.Outlined.Smartphone
                                tag != null -> Icons.Filled.Circle
                                item.source == DirectorySource.PINNED -> Icons.Outlined.PushPin
                                item.source == DirectorySource.ROOT ->
                                    if (FsPath.isRemote(item.path)) Icons.Outlined.Cloud
                                    else rootIcon(s.roots.firstOrNull { FsPath.normalize(it.path) == item.path }?.removable == true)
                                else -> Icons.Outlined.Folder
                            }
                            val tint = tag?.let { Color(it.argb) }
                                ?: if (sel) cs.onSecondaryContainer else cs.onSurfaceVariant
                            Icon(icon, null, Modifier.size(20.dp), tint = tint)
                        }
                        Text(
                            text = styledPath,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (sel && popupWidthDp >= 340.dp) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (canFillItem) {
                                        SuggestionKeycap(
                                            modifier = Modifier
                                                .sizeIn(minWidth = 60.dp, minHeight = 30.dp)
                                                .clearAndSetSemantics { testTag = "address_hint_tab" },
                                        ) {
                                            Text(
                                                text = "Tab",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = cs.onSecondaryContainer,
                                                maxLines = 1,
                                            )
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.KeyboardTab,
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp),
                                                tint = cs.onSecondaryContainer,
                                            )
                                        }
                                    }
                                    if (!canFillItem || popupWidthDp >= 400.dp) {
                                        SuggestionKeycap(
                                            modifier = Modifier
                                                .sizeIn(minWidth = 34.dp, minHeight = 30.dp)
                                                .clearAndSetSemantics { testTag = "address_hint_enter" },
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.KeyboardReturn,
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp),
                                                tint = cs.onSecondaryContainer,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (showFillButton) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            ActionTooltip(fillLabel) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .focusRing(RoundedCornerShape(12.dp))
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(role = Role.Button, onClickLabel = fillLabel) { onFill(item) }
                                        .let { m -> if (sel) m.testTag("address_hint_right") else m }
                                        .semantics { contentDescription = fillLabel },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    SuggestionKeycap(
                                        modifier = Modifier.sizeIn(minWidth = 34.dp, minHeight = 30.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = if (sel) cs.onSecondaryContainer else cs.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionKeycap(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = cs.surface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, cs.onSecondaryContainer.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        ) {
            content()
        }
    }
}
