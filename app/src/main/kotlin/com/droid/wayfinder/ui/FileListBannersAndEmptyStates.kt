// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.RecentsFilter
import com.droid.wayfinder.data.SearchScope
import com.droid.wayfinder.data.formatSize

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrashActionBanner(count: Int, onEmptyTrash: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = com.droid.wayfinder.ui.theme.OneUiShapes.TileSmall,
        color = cs.secondaryContainer.copy(alpha = 0.7f),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.Delete, null, Modifier.size(20.dp), tint = cs.onSecondaryContainer)
            Column(Modifier.weight(1f)) {
                Text("Trash", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                Text(
                    if (count == 0) "Trash is empty" else "$count item${if (count == 1) "" else "s"} in Trash",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onEmptyTrash,
                enabled = count > 0,
                shape = com.droid.wayfinder.ui.theme.OneUiShapes.Capsule,
            ) {
                Text("Empty Trash")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhoneQuickAccessBanner(
    vm: BrowserViewModel,
    phone: com.droid.wayfinder.data.PairedPhone?,
    quickAccessAvailable: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val phoneName = phone?.name ?: "Phone"
    val subtitle = phone?.subtitle ?: if (quickAccessAvailable) "Cross-Device Services" else "Internal Storage"
    val btnMod = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(RoundedCornerShape(20.dp))
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceContainerHigh,
        tonalElevation = 1.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 620.dp
            val actions: @Composable () -> Unit = {
                if (quickAccessAvailable) {
                    Button(onClick = { vm.openCrossDevicePhoneInSystemFiles() }, modifier = btnMod, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        Icon(Icons.Outlined.Smartphone, null, Modifier.size(16.dp))
                        Text("Browse in Files", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = { vm.openQuickShareFolder() }, modifier = btnMod, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp))
                        Text("Quick Share", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                } else {
                    Button(onClick = { vm.openQuickShareFolder() }, modifier = btnMod, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp))
                        Text("Quick Share", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
                OutlinedButton(onClick = { vm.openPhoneHubSettings() }, modifier = btnMod, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Icon(Icons.Outlined.Settings, null, Modifier.size(16.dp))
                    Text("Phone Hub", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
            }
            if (compact) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Smartphone, null, Modifier.size(24.dp), tint = cs.primary)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text("$phoneName · $subtitle", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                            Text("Paired with laptop via Cross-Device Services / Phone Hub", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            Text(stringResource(R.string.phone_privilege_note), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { actions() }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Smartphone, null, Modifier.size(24.dp), tint = cs.primary)
                        Column(Modifier.padding(start = 12.dp, end = 12.dp)) {
                            Text("$phoneName · $subtitle", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                            Text("Paired with laptop via Cross-Device Services / Phone Hub", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            Text(stringResource(R.string.phone_privilege_note), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { actions() }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CenterMessage(icon: ImageVector, title: String, body: String?, actions: @Composable () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(56.dp), tint = cs.onSurfaceVariant.copy(alpha = 0.6f))
        Text(title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (body != null) Text(body, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        FlowRow(
            Modifier.padding(top = 16.dp).trackContentAuxFocus("center_msg_actions"),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { actions() }
    }
}

private fun emptyBtnMod(): Modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(RoundedCornerShape(20.dp))

@Composable
internal fun ErrorView(vm: BrowserViewModel, tab: TabState) {
    val e = tab.error!!
    val btnMod = emptyBtnMod()
    CenterMessage(Icons.Outlined.ErrorOutline, "Can't open this location", e.message) {
        if (FsPath.isGdrive(tab.path)) {
            val email = tab.path.removePrefix("gdrive://").substringBefore('/')
            Button({ vm.requestMountSaf(email) }, modifier = btnMod) { Text("Mount via File Picker (SAF)") }
        }
        if (e.authHost != null) {
            if (FsPath.isOneDrive(e.authHost)) {
                val accId = e.authHost.removePrefix("onedrive://").substringBefore('/').takeIf { it.isNotBlank() }
                Button({ vm.showConnectOneDriveDialog(accId) }, modifier = btnMod) { Text("Sign in") }
            } else if (FsPath.isDropbox(e.authHost)) {
                val accId = e.authHost.removePrefix("dropbox://").substringBefore('/').takeIf { it.isNotBlank() }
                Button({ vm.showConnectDropboxDialog(accId) }, modifier = btnMod) { Text("Sign in") }
            } else {
                Button({ vm.showDialog(Dialog.SmbAuth(e.authHost)) }, modifier = btnMod) { Text("Sign in") }
            }
        }
        OutlinedButton({ vm.refresh() }, modifier = btnMod) { Text("Retry") }
        if (tab.canGoBack) OutlinedButton({ vm.back() }, modifier = btnMod) { Text("Go back") }
    }
}

@Composable
internal fun EmptyView(vm: BrowserViewModel, s: AppState, tab: TabState) {
    val menu = LocalMenu.current
    val vc = LocalViewConfiguration.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                if (currentEvent.buttons.isSecondaryPressed) {
                    down.consume()
                    menu.show(origin + down.position, backgroundMenu(vm, vm.state.value))
                    waitForUpOrCancellation()?.consume()
                    return@awaitEachGesture
                }
                if (!down.isPrecise()) {
                    val deadline = down.uptimeMillis + vc.longPressTimeoutMillis
                    while (true) {
                        val now = currentEvent.changes.firstOrNull { it.id == down.id }?.uptimeMillis ?: down.uptimeMillis
                        val rem = deadline - now
                        if (rem <= 0L) {
                            try {
                                menu.openingGestureActive = true
                                menu.show(origin + down.position, backgroundMenu(vm, vm.state.value))
                                waitForUpOrCancellation()?.consume()
                            } finally {
                                menu.openingGestureActive = false
                            }
                            break
                        }
                        val ev = withTimeoutOrNull(rem) { awaitPointerEvent(PointerEventPass.Main) }
                        if (ev == null) {
                            try {
                                menu.openingGestureActive = true
                                menu.show(origin + down.position, backgroundMenu(vm, vm.state.value))
                                waitForUpOrCancellation()?.consume()
                            } finally {
                                menu.openingGestureActive = false
                            }
                            break
                        }
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (ch.isConsumed || (ch.position - down.position).getDistance() > vc.touchSlop) break
                        if (ch.uptimeMillis >= deadline) {
                            val stillDown = ch.pressed
                            if (!stillDown) {
                                ch.consume()
                                menu.show(origin + ch.position, backgroundMenu(vm, vm.state.value))
                            } else {
                                try {
                                    menu.openingGestureActive = true
                                    menu.show(origin + ch.position, backgroundMenu(vm, vm.state.value))
                                    waitForUpOrCancellation()?.consume()
                                } finally {
                                    menu.openingGestureActive = false
                                }
                            }
                            break
                        }
                        if (!ch.pressed) break
                    }
                }
            }
        },
    ) {
        when {
            tab.query.isNotBlank() -> if (tab.searching) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            else CenterMessage(
                Icons.Outlined.SearchOff, stringResource(R.string.empty_search_title),
                "Nothing matches “${tab.query}” " + (if (tab.searchFilter.scope == SearchScope.Everywhere) "on this device" else "in this folder or its subfolders") +
                    (if (tab.searchFilter.category.ordinal != 0 || tab.searchFilter.modified.ordinal != 0) " with the current filters." else "."),
            )
            tab.path == FsPath.RECENTS_ROOT && !tab.recentsFilter.isDefault -> CenterMessage(
                Icons.Outlined.SearchOff,
                stringResource(R.string.empty_recents_filtered_title),
                stringResource(R.string.empty_recents_filtered_body),
            ) {
                OutlinedButton({ vm.setRecentsFilter(RecentsFilter(), tab.id) }, modifier = emptyBtnMod()) {
                    Text(stringResource(R.string.action_clear_filters))
                }
            }
            tab.path == FsPath.RECENTS_ROOT -> CenterMessage(Icons.Outlined.History, stringResource(R.string.empty_recents_title), "Files changed in the last 30 days appear here.")
            tab.path == FsPath.STARRED_ROOT -> CenterMessage(Icons.Outlined.StarOutline, stringResource(R.string.empty_starred_title), "Right-click a file or folder and choose “Add to Starred”.")
            tab.path == FsPath.PHONE_ROOT -> {
                val isUsbMtp = s.pairedPhone?.transport == com.droid.wayfinder.data.PhoneTransport.USB_MTP
                val note = stringResource(R.string.phone_privilege_note)
                val btnMod = emptyBtnMod()
                CenterMessage(
                    Icons.Outlined.Smartphone,
                    s.pairedPhone?.name ?: if (s.quickAccessAvailable) "Cross-Device Phone" else "Connect Phone Storage",
                    when {
                        s.pairedPhone != null && !s.pairedPhone.isMounted && isUsbMtp ->
                            "Select ${s.pairedPhone.name} in the system folder picker once to browse all folders over USB File Transfer (MTP)."
                        s.quickAccessAvailable ->
                            "Open your Cross-Device phone in a side-by-side Files window (and drag files straight into Wayfinder), import files wirelessly, or connect over USB File Transfer (MTP) to mount phone folders."
                        s.pairedPhone != null && !s.pairedPhone.isMounted ->
                            "Import files wirelessly from ${s.pairedPhone.name} via Cross-Device Services, or connect over USB File Transfer (MTP) to mount full phone folders."
                        else ->
                            "Import files wirelessly from a phone linked in Cross-Device Services (Phone Hub), or connect via USB File Transfer (MTP) to mount phone folders."
                    } + "\n\n$note",
                ) {
                    if (isUsbMtp) {
                        Button({ vm.requestMountPhoneStorage(s.pairedPhone) }, modifier = btnMod) {
                            Icon(Icons.Outlined.Smartphone, null, Modifier.size(18.dp))
                            Text("Mount USB phone folders…", Modifier.padding(start = 6.dp))
                        }
                        if (s.quickAccessAvailable) {
                            OutlinedButton({ vm.openCrossDevicePhoneInSystemFiles() }, modifier = btnMod) { Text("Browse phone in Files window") }
                        }
                        OutlinedButton({ vm.requestImportFromPhone() }, modifier = btnMod) { Text("Import files…") }
                    } else if (s.quickAccessAvailable) {
                        Button({ vm.openCrossDevicePhoneInSystemFiles() }, modifier = btnMod) {
                            Icon(Icons.Outlined.Smartphone, null, Modifier.size(18.dp))
                            Text("Browse phone in Files window", Modifier.padding(start = 6.dp))
                        }
                        OutlinedButton({ vm.requestImportFromPhone() }, modifier = btnMod) { Text("Import files from phone…") }
                        OutlinedButton({ vm.requestMountPhoneStorage(s.pairedPhone) }, modifier = btnMod) { Text("Mount USB phone (MTP)…") }
                    } else {
                        Button({ vm.requestImportFromPhone() }, modifier = btnMod) {
                            Icon(Icons.Outlined.Smartphone, null, Modifier.size(18.dp))
                            Text("Import files from phone…", Modifier.padding(start = 6.dp))
                        }
                        OutlinedButton({ vm.requestMountPhoneStorage(s.pairedPhone) }, modifier = btnMod) { Text("Mount USB phone (MTP)…") }
                    }
                    if (!s.bluetoothPermissionGranted) {
                        OutlinedButton({ vm.requestBluetoothPermission() }, modifier = btnMod) { Text("Allow Bluetooth detection") }
                    }
                    OutlinedButton({ vm.openPhoneHubSettings() }, modifier = btnMod) { Text("Phone Hub settings") }
                    OutlinedButton({ vm.openQuickShareFolder() }, modifier = btnMod) { Text("Quick Share folder") }
                }
            }
            FsPath.tagOf(tab.path) != null -> CenterMessage(Icons.AutoMirrored.Outlined.Label, "Nothing tagged “${FsPath.name(tab.path)}”", "Right-click items and choose Color tags to label them.")
            FsPath.isZip(tab.path) -> CenterMessage(Icons.Outlined.FolderOpen, "This folder in the archive is empty", null)
            tab.path == FsPath.SMB_ROOT -> CenterMessage(
                Icons.Outlined.WifiFind, if (s.scanning) "Looking for servers…" else "No servers found",
                "Connect to a server by address, e.g. smb://nas/media, davs://cloud/dav or ftp://host",
            ) { Button({ vm.showConnectDialog() }, modifier = emptyBtnMod()) { Text("Connect to server") }; OutlinedButton({ vm.refresh() }, modifier = emptyBtnMod()) { Text("Rescan") } }
            tab.path == FsPath.TRASH_ROOT -> CenterMessage(Icons.Outlined.FolderOpen, stringResource(R.string.empty_trash_title), "Deleted files appear here until you empty the Trash.")
            !s.showHidden && tab.entries.any { it.isHidden } -> CenterMessage(
                Icons.Outlined.FolderOpen,
                stringResource(R.string.empty_only_hidden_title),
                icuStringResource(R.string.empty_only_hidden_body_plural, tab.entries.count { it.isHidden }),
            ) { Button({ vm.toggleHidden() }, modifier = emptyBtnMod()) { Text(stringResource(R.string.action_show_hidden_files)) } }
            else -> CenterMessage(Icons.Outlined.FolderOpen, stringResource(R.string.empty_folder_title), "Right-click or press Ctrl+Shift+N to create a new folder.")
        }
    }
}

@Composable
internal fun StatusBar(vm: BrowserViewModel, s: AppState) {
    val cs = MaterialTheme.colorScheme
    val tab = s.active
    val visible = remember(tab.entries, tab.searchResults, tab.recentsFilter, tab.recentsNowMs, s.showHidden) { tab.visible(s.showHidden) }
    val sel = remember(visible, tab.selection) { visible.filter { it.path in tab.selection } }
    val itemCountLabel = icuStringResource(R.string.item_count_plural, visible.size)
    val selectedCountLabel = if (sel.isNotEmpty()) icuStringResource(R.string.selected_count_plural, sel.size) else ""
    val searchingLabel = stringResource(R.string.status_searching)
    val text = buildString {
        append(itemCountLabel)
        if (sel.isNotEmpty()) {
            append("  •  $selectedCountLabel")
            val bytes = sel.filter { !it.isDir }.sumOf { it.size }
            if (sel.any { !it.isDir }) append(" (${formatSize(bytes)})")
        }
        if (tab.searching) append("  •  $searchingLabel")
    }
    val cancelDesc = stringResource(R.string.tooltip_cancel_operation)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val roomForHint = maxWidth > 720.dp && LocalDensity.current.fontScale <= 1.3f
        val compactOp = maxWidth < 520.dp
        val op = s.ops.firstOrNull()
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (op == null && sel.isEmpty() && roomForHint) {
                    Text(
                        "Space: Quick Look • F3: Split view • Ctrl+K: Commands • F1: Shortcuts",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (op != null && !compactOp) {
                    val f = op.progress.fraction
                    Text(
                        buildString {
                            append(op.progress.title)
                            if (op.progress.current.isNotEmpty()) append(" ${op.progress.current}")
                            if (s.ops.size > 1) append("  (+${s.ops.size - 1})")
                        },
                        Modifier.widthIn(max = 280.dp).padding(end = 10.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (f != null) LinearProgressIndicator({ f }, Modifier.width(120.dp)) else LinearProgressIndicator(Modifier.width(120.dp))
                    Text(if (f != null) "  ${(f * 100).toInt()}%" else "", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(44.dp))
                    ActionTooltip(cancelDesc) {
                        IconButton({ vm.cancelOp(op.id) }, Modifier.size(48.dp).focusRing(CircleShape)) { Icon(Icons.Outlined.Close, cancelDesc, Modifier.size(18.dp)) }
                    }
                }
            }
            if (op != null && compactOp) {
                val f = op.progress.fraction
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        buildString {
                            append(op.progress.title)
                            if (op.progress.current.isNotEmpty()) append(" ${op.progress.current}")
                            if (s.ops.size > 1) append("  (+${s.ops.size - 1})")
                        },
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (f != null) LinearProgressIndicator({ f }, Modifier.width(84.dp)) else LinearProgressIndicator(Modifier.width(84.dp))
                    if (f != null) Text("${(f * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    ActionTooltip(cancelDesc) {
                        IconButton({ vm.cancelOp(op.id) }, Modifier.size(48.dp).focusRing(CircleShape)) { Icon(Icons.Outlined.Close, cancelDesc, Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
}
