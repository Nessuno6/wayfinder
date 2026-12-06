// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.PickerMode
import com.droid.wayfinder.data.PrivilegedBackend
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiDimens
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.RecoilKind
import com.droid.wayfinder.ui.theme.oneUiGlass
import com.droid.wayfinder.ui.theme.recoilClickable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class LiveSnackbarVisuals(
    initialMessage: String,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Short,
    val key: String? = null,
) : SnackbarVisuals {
    var liveMessage by mutableStateOf(initialMessage)
    override val message: String get() = liveMessage
}

/**
 * Coordinates snackbar presentation without blocking the `UiEvent` collector.
 *
 * When a new toast shares a non-null [key] and [actionLabel] with the currently active snackbar,
 * its message is updated in place and its auto-dismiss timer is reset—preventing queueing and
 * crossfade flicker during rapid updates such as repeated zoom changes.
 */
internal class TransientSnackbarController(
    private val hostState: SnackbarHostState,
    private val scope: CoroutineScope,
    private val resolveTimeoutMs: (durationMs: Long, hasAction: Boolean) -> Long = { ms, _ -> ms },
) {
    private var snackbarJob: Job? = null
    private var dismissJob: Job? = null
    private var activeVisuals: LiveSnackbarVisuals? = null

    fun show(
        message: String,
        actionLabel: String? = null,
        key: String? = null,
        durationMs: Long? = null,
        onAction: (() -> Unit)? = null,
    ) {
        val current = activeVisuals
        if (key != null &&
            current != null &&
            current.key == key &&
            current.actionLabel == actionLabel &&
            snackbarJob?.isActive == true
        ) {
            current.liveMessage = message
            scheduleDismiss(current, durationMs)
            return
        }

        // Preserve active actionable snackbars (e.g. "Moved to Trash [Undo]") when a low-priority
        // ephemeral status toast (zoom / theme) fires, so the user never loses Undo affordance.
        if (current != null &&
            current.actionLabel != null &&
            snackbarJob?.isActive == true &&
            actionLabel == null &&
            durationMs != null
        ) {
            return
        }

        dismissJob?.cancel()
        snackbarJob?.cancel()
        hostState.currentSnackbarData?.dismiss()

        val visuals = LiveSnackbarVisuals(
            initialMessage = message,
            actionLabel = actionLabel,
            duration = if (durationMs != null) SnackbarDuration.Indefinite else SnackbarDuration.Short,
            key = key,
        )
        activeVisuals = visuals
        snackbarJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = hostState.showSnackbar(visuals)
                if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
            } finally {
                if (activeVisuals === visuals) {
                    activeVisuals = null
                    dismissJob?.cancel()
                    dismissJob = null
                }
            }
        }
        scheduleDismiss(visuals, durationMs)
    }

    private fun scheduleDismiss(visuals: LiveSnackbarVisuals, durationMs: Long?) {
        dismissJob?.cancel()
        dismissJob = if (durationMs != null) {
            scope.launch {
                if (hostState.currentSnackbarData?.visuals !== visuals) {
                    snapshotFlow { hostState.currentSnackbarData?.visuals }.first { it === visuals }
                }
                delay(resolveTimeoutMs(durationMs, visuals.actionLabel != null))
                if (hostState.currentSnackbarData?.visuals === visuals) {
                    hostState.currentSnackbarData?.dismiss()
                }
            }
        } else {
            null
        }
    }
}

@Composable
internal fun AppSnackbarHost(snackbar: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(
        hostState = snackbar,
        modifier = modifier
            .windowInsetsPadding(
                WindowInsets.systemBars
                    .union(WindowInsets.ime)
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .padding(start = 16.dp, end = 16.dp, bottom = 44.dp),
    ) { data ->
        val hasAction = data.visuals.actionLabel != null
        Surface(
            shape = OneUiShapes.Capsule,
            color = OneUi.colors.toast,
            contentColor = OneUi.colors.onToast,
            shadowElevation = OneUiDimens.ElevationMd,
            modifier = Modifier.widthIn(max = 420.dp),
        ) {
            Row(
                modifier = Modifier.padding(
                    start = 16.dp,
                    end = if (hasAction) 8.dp else 16.dp,
                    top = if (hasAction) 4.dp else 12.dp,
                    bottom = if (hasAction) 4.dp else 12.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = data.visuals.message,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(vertical = if (hasAction) 8.dp else 0.dp),
                )
                data.visuals.actionLabel?.let { label ->
                    TextButton(
                        onClick = { data.performAction() },
                        colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
                    ) {
                        Text(label)
                    }
                }
            }
        }
    }
}

@Composable
internal fun OneUiFloatingActionPill(vm: BrowserViewModel, s: AppState, modifier: Modifier = Modifier) {
    // One UI 9 floating frosted-glass action pill (lightweight translucent glass, zero full-screen blur overhead)
    if (s.showFloatingPill && !s.terminal.open && s.picker == null) {
        Row(
            modifier = modifier
                .padding(end = 22.dp, bottom = 46.dp)
                .oneUiGlass(hazeState = null, shape = OneUiShapes.Capsule)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OneUiPillAction(Icons.Outlined.Terminal, "Terminal (Ctrl+`)") { vm.toggleTerminal() }
            OneUiPillAction(Icons.Outlined.PieChart, "Storage Analyzer (Ctrl+Shift+U)") { vm.openStorageAnalyzer() }
            OneUiPillAction(Icons.Outlined.Sync, "Folder Sync & Backup") { vm.openFolderSync() }
            OneUiPillAction(Icons.Outlined.Dns, "Connect Server / SFTP (Ctrl+Shift+K)") { vm.showConnectDialog() }
            OneUiPillAction(
                Icons.Outlined.Shield,
                "Privileged Access (${s.privilegedBackend.label})",
                active = s.privilegedBackend != PrivilegedBackend.None,
            ) { vm.requestShizukuOrRoot() }
        }
    }
}

@Composable
private fun OneUiPillAction(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val c = OneUi.colors
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(OneUiDimens.ActionSlot)
            .background(if (active) cs.secondaryContainer else Color.Transparent, OneUiShapes.Capsule)
            .recoilClickable(kind = RecoilKind.Button, shape = OneUiShapes.Capsule, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
            tint = if (active) c.accent else c.onSurface,
        )
    }
}

@Composable
internal fun CompactSidebarDrawer(vm: BrowserViewModel, s: AppState) {
    val cs = MaterialTheme.colorScheme
    val focusCoord = LocalFocusCoordinator.current
    val drawerHeaderFirstRequester = remember { FocusRequester() }
    val dismissInteraction = remember { MutableInteractionSource() }
    val drawerA11yLabel = stringResource(R.string.nav_drawer_label)
    val closeDrawerDesc = stringResource(R.string.nav_close_sidebar)
    DisposableEffect(drawerHeaderFirstRequester) {
        focusCoord.activeDrawerFirstRequester = drawerHeaderFirstRequester
        onDispose {
            if (focusCoord.activeDrawerFirstRequester === drawerHeaderFirstRequester) {
                focusCoord.activeDrawerFirstRequester = null
            }
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (!focusCoord.requestDrawerFirst()) focusCoord.requestSidebarFirst()
    }
    BackHandler(enabled = true) { vm.setCompactSidebarOpen(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val drawerWidth = minOf(304.dp, maxWidth * 0.86f)
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.38f))
                .focusProperties { canFocus = false }
                .clickable(interactionSource = dismissInteraction, indication = null) {
                    vm.setCompactSidebarOpen(false)
                },
        )
        Surface(
            modifier = Modifier.width(drawerWidth).fillMaxHeight().semantics { contentDescription = drawerA11yLabel },
            shape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp),
            color = cs.surfaceContainerLow,
            tonalElevation = 2.dp,
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.drawer_app_title),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    val settingsDesc = stringResource(R.string.settings_title)
                    ActionTooltip(settingsDesc) {
                        IconButton(
                            {
                                vm.setCompactSidebarOpen(false)
                                vm.showSettings()
                            },
                            Modifier.size(48.dp).focusRequester(drawerHeaderFirstRequester).focusRing(CircleShape),
                        ) {
                            Icon(Icons.Outlined.Settings, settingsDesc)
                        }
                    }
                    ActionTooltip(closeDrawerDesc) {
                        IconButton(
                            { vm.setCompactSidebarOpen(false) },
                            Modifier.size(48.dp).focusRing(CircleShape),
                        ) {
                            Icon(Icons.Outlined.Close, closeDrawerDesc)
                        }
                    }
                }
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                Sidebar(vm, s, Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp))
            }
        }
    }
}

@Composable
internal fun DragGhost(drag: DragController) {
    val cs = MaterialTheme.colorScheme
    val target = drag.hover
    Surface(
        Modifier.offset { IntOffset(drag.pointer.x.toInt() + 16, drag.pointer.y.toInt() + 16) },
        shape = RoundedCornerShape(20.dp), color = cs.inverseSurface, contentColor = cs.inverseOnSurface, shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (drag.copyMode) Icons.Outlined.ContentCopy else Icons.AutoMirrored.Outlined.DriveFileMove, null, Modifier.size(18.dp))
            val n = drag.paths.size
            val what = if (n == 1) FsPath.name(drag.paths[0]) else "$n items"
            val verb = if (target == FsPath.TRASH_ROOT) "Move to Trash" else if (drag.copyMode) "Copy" else "Move"
            Text(if (target != null) "$verb $what to ${FsPath.name(target)}" else what, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Picker mode banner: supports OpenFile, OpenTree (ACTION_OPEN_DOCUMENT_TREE), and CreateDocument (ACTION_CREATE_DOCUMENT). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PickerBanner(vm: BrowserViewModel, s: AppState) {
    val cs = MaterialTheme.colorScheme
    val req = s.picker ?: return
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), shape = RoundedCornerShape(16.dp),
        color = cs.primaryContainer, contentColor = cs.onPrimaryContainer,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 560.dp
            val btnMod = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(RoundedCornerShape(20.dp))
            val buttons: @Composable () -> Unit = {
                when (req.mode) {
                    PickerMode.OpenFile -> {
                        val pickable = remember(
                            s.active.selection,
                            s.active.entries,
                            s.active.searchResults,
                            s.active.recentsFilter,
                            s.active.recentsNowMs,
                            s.showHidden,
                        ) { vm.pickableSelection() }
                        OutlinedButton({ vm.cancelPick() }, modifier = btnMod) { Text("Cancel", maxLines = 1, softWrap = false) }
                        Button({ vm.pickSelection() }, modifier = btnMod, enabled = pickable.isNotEmpty()) {
                            Text(if (pickable.size > 1) "Select ${pickable.size} Files" else "Select File", maxLines = 1, softWrap = false)
                        }
                    }
                    PickerMode.OpenTree -> {
                        val folderTarget = remember(s.active.path, s.active.selection, s.active.entries) { vm.targetTreeFolder() }
                        val canGrant = remember(folderTarget) { vm.canPickFolder(folderTarget) }
                        OutlinedButton({ vm.cancelPick() }, modifier = btnMod) { Text("Cancel", maxLines = 1, softWrap = false) }
                        Button({ vm.pickCurrentFolder() }, modifier = btnMod, enabled = canGrant) {
                            Text("Use this folder", maxLines = 1, softWrap = false)
                        }
                    }
                    PickerMode.CreateDocument -> {
                        val validName = remember(s.createFileName) { FsPath.nameError(s.createFileName.trim()) == null }
                        OutlinedButton({ vm.cancelPick() }, modifier = btnMod) { Text("Cancel", maxLines = 1, softWrap = false) }
                        Button({ vm.confirmCreateDocument() }, modifier = btnMod, enabled = validName) {
                            Text("Save", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            val body: @Composable (Modifier) -> Unit = { mod ->
                when (req.mode) {
                    PickerMode.OpenFile -> Column(mod) {
                        Text(if (req.allowMultiple) "Select files to open in the requesting app" else "Select a file to open in the requesting app", style = MaterialTheme.typography.titleSmall)
                        val hint = listOfNotNull(req.description?.let { "Accepts $it" }, if (req.allowMultiple) "Ctrl+click to select several" else null, "Double-click a file to choose it")
                        Text(hint.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
                    }
                    PickerMode.OpenTree -> {
                        val folderTarget = remember(s.active.path, s.active.selection, s.active.entries) { vm.targetTreeFolder() }
                        Column(mod) {
                            Text("Grant access to folder", style = MaterialTheme.typography.titleSmall)
                            Text("Allow the requesting app to access ${FsPath.name(folderTarget)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    PickerMode.CreateDocument -> Column(mod) {
                        Text("Save file in ${FsPath.name(s.active.path)}", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = s.createFileName,
                            onValueChange = vm::setCreateFileName,
                            singleLine = true,
                            label = { Text("File name") },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                }
            }
            if (compact) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.FileOpen, null, Modifier.size(20.dp))
                        body(Modifier.weight(1f))
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { buttons() }
                }
            } else {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.FileOpen, null, Modifier.size(20.dp))
                    body(Modifier.weight(1f))
                    buttons()
                }
            }
        }
    }
}
