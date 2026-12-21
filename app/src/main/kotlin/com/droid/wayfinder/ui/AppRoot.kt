// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droid.wayfinder.ui.theme.LocalOneUiHazeState
import com.droid.wayfinder.ui.theme.OneUiDimens

private class HostedViewFocusTracker {
    val mountedIds = LinkedHashSet<Int>()
    var activeWindowId by mutableIntStateOf(0)
}

private val hostedViewFocusTrackers = java.util.WeakHashMap<android.view.View, HostedViewFocusTracker>()

private fun focusTrackerForView(view: android.view.View): HostedViewFocusTracker =
    synchronized(hostedViewFocusTrackers) {
        hostedViewFocusTrackers.getOrPut(view) { HostedViewFocusTracker() }
    }

private fun Modifier.reclaimFocus(vm: BrowserViewModel, fm: FocusManager, focusCoord: FocusCoordinator, root: FocusRequester): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (vm.state.value.textFocus) {
                fm.clearFocus()
                if (!focusCoord.focusFileList()) runCatching { root.requestFocus() }
            }
        }
    }

@Composable
fun AppRoot(vm: BrowserViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val menu = remember { MenuController() }
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onBluetoothPermissionResult(granted)
    }
    val systemIntelligencePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onSystemIntelligencePermissionResult(granted)
    }
    val drag = remember { DragController() }
    val windowDragId = remember(drag) { System.identityHashCode(drag) }
    val view = LocalView.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val viewFocusTracker = remember(view) { focusTrackerForView(view) }
    DisposableEffect(viewFocusTracker, windowDragId) {
        viewFocusTracker.mountedIds.add(windowDragId)
        if (viewFocusTracker.activeWindowId == 0 || viewFocusTracker.activeWindowId !in viewFocusTracker.mountedIds) {
            viewFocusTracker.activeWindowId = windowDragId
        }
        onDispose {
            viewFocusTracker.mountedIds.remove(windowDragId)
            if (viewFocusTracker.activeWindowId == windowDragId) {
                viewFocusTracker.activeWindowId = viewFocusTracker.mountedIds.firstOrNull() ?: 0
            }
        }
    }
    val (currentDisplayId, connectedDisplays) = rememberConnectedDisplays(view)
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(isWindowFocused, windowDragId) {
        if (isWindowFocused) com.droid.wayfinder.data.TabTransferRegistry.markWindowFocused(windowDragId)
    }
    val tabStripDropController = remember { TabStripDropController() }
    CompositionLocalProvider(
        LocalWindowDragId provides windowDragId,
        LocalTabStripDropController provides tabStripDropController,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .sameWindowDragBridge(drag, windowDragId)
                .tabDragSessionHost(vm, s, windowDragId, currentDisplayId, tabStripDropController),
        ) {
            val snackbar = remember { SnackbarHostState() }
            val accessibilityManager = LocalAccessibilityManager.current
            val rootFocus = remember { FocusRequester() }
            val fm = LocalFocusManager.current
            val focusState = remember { AppRootFocusState() }
            val providedFocusCoord = LocalFocusCoordinator.current
            val focusCoord = remember(providedFocusCoord) {
                if (providedFocusCoord !== DefaultFocusCoordinator) providedFocusCoord else FocusCoordinator()
            }
            val inputModeManager = LocalInputModeManager.current

            val nonListFocused = focusState.nonListFocused(focusCoord)
            val anyChildFocused = nonListFocused || focusState.contentZoneFocused
            SideEffect { focusCoord.nonListZoneFocused = nonListFocused }
            var wasQuickLookOpen by remember { mutableStateOf(s.quickLook != null) }
            LaunchedEffect(s.quickLook != null) {
                val open = s.quickLook != null
                if (wasQuickLookOpen && !open) {
                    focusState.quickLookZoneFocused = false
                    focusCoord.focusFileList()
                }
                wasQuickLookOpen = open
            }
            var wasAddressEditing by remember { mutableStateOf(s.addressEditing) }
            LaunchedEffect(s.addressEditing) {
                val editing = s.addressEditing
                if (wasAddressEditing && !editing) {
                    if (!focusState.tabExitedAddressBar && s.dialog == null && !s.paletteOpen) {
                        focusState.toolbarZoneFocused = false
                        if (!focusCoord.focusFileList()) runCatching { rootFocus.requestFocus() }
                    }
                    focusState.tabExitedAddressBar = false
                }
                wasAddressEditing = editing
            }

            // "Mount Cloud / SAF…": the system document-tree picker; access is persisted by the view model.
            val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::mountSaf) }
            val systemTreeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
                if (res.resultCode == Activity.RESULT_OK) {
                    res.data?.data?.let(vm::mountSaf)
                }
            }
            val accountLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
                if (res.resultCode == Activity.RESULT_OK) {
                    vm.onGoogleAccountPicked(res.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME))
                }
            }
            val phoneImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
                if (res.resultCode == Activity.RESULT_OK) {
                    val data = res.data
                    val uris = buildList {
                        data?.data?.let { add(it) }
                        data?.clipData?.let { clip ->
                            for (i in 0 until clip.itemCount) {
                                clip.getItemAt(i)?.uri?.let { add(it) }
                            }
                        }
                    }.distinct()
                    if (uris.isNotEmpty()) vm.importExternalUrisToDownloads(uris)
                }
            }
            SideEffect {
                drag.onDrop = { t, p, copy -> vm.dropOn(t, p, copy) }
                if (anyChildFocused && viewFocusTracker.activeWindowId != windowDragId) {
                    viewFocusTracker.activeWindowId = windowDragId
                }
            }
            val ownsViewFocus = viewFocusTracker.mountedIds.size <= 1 || viewFocusTracker.activeWindowId == windowDragId
            LaunchedEffect(anyChildFocused, ownsViewFocus, s.dialog == null, s.addressEditing, s.paletteOpen, s.active.path, s.active.loading) {
                val isOwnerNow = viewFocusTracker.mountedIds.size <= 1 || viewFocusTracker.activeWindowId == windowDragId
                if (isOwnerNow && !anyChildFocused && s.dialog == null && !s.addressEditing && !s.paletteOpen && !s.active.loading) {
                    if (!focusCoord.focusFileList()) runCatching { rootFocus.requestFocus() }
                }
            }
            BackHandler(enabled = true) {
                when {
                    s.active.canGoBack -> vm.back()
                    s.active.path != com.droid.wayfinder.data.FsPath.HOME_ROOT -> vm.navigate(com.droid.wayfinder.data.FsPath.HOME_ROOT)
                }
            }

            val currentAccessibilityManager by rememberUpdatedState(accessibilityManager)

            LaunchedEffect(Unit) {
                val toasts = TransientSnackbarController(snackbar, this) { durationMs, hasAction ->
                    currentAccessibilityManager?.calculateRecommendedTimeoutMillis(
                        originalTimeoutMillis = durationMs,
                        containsIcons = false,
                        containsText = true,
                        containsControls = hasAction,
                    ) ?: durationMs
                }

                vm.events.collect { e ->
                    handleUiEvent(
                        e = e,
                        ctx = ctx,
                        vm = vm,
                        toasts = toasts,
                        bluetoothPermissionLauncher = bluetoothPermissionLauncher,
                        systemIntelligencePermissionLauncher = systemIntelligencePermissionLauncher,
                        treeLauncher = treeLauncher,
                        systemTreeLauncher = systemTreeLauncher,
                        accountLauncher = accountLauncher,
                        phoneImportLauncher = phoneImportLauncher,
                    )
                }
            }

            // Interface zoom (Ctrl+= / Ctrl+- / Ctrl+0) scales everything by overriding the density.
            val baseDensity = LocalDensity.current
            val zoomed = remember(baseDensity, s.zoom) { Density(baseDensity.density * s.zoom, baseDensity.fontScale) }
            CompositionLocalProvider(LocalMenu provides menu, LocalDrag provides drag, LocalFocusCoordinator provides focusCoord, LocalDensity provides zoomed) {
                Box(
                    Modifier.fillMaxSize().background(cs.surfaceContainerLow)
                        .onPreviewKeyEvent { ev ->
                            handleAppRootKeyEvent(
                                e = ev,
                                vm = vm,
                                ctx = ctx,
                                fm = fm,
                                focusCoord = focusCoord,
                                focusState = focusState,
                                inputModeManager = inputModeManager,
                                menu = menu,
                                isRtl = isRtl,
                            )
                        }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    ev.changes.firstOrNull()?.let { ch ->
                                        focusState.lastPointer = ch.position
                                        if (ch.pressed) {
                                            if (viewFocusTracker.activeWindowId != windowDragId) {
                                                viewFocusTracker.activeWindowId = windowDragId
                                            }
                                            if (focusCoord.keyboardFocusVisible) {
                                                focusCoord.keyboardFocusVisible = false
                                            }
                                        }
                                    }
                                }
                            }
                        },
                ) {
                    // Leaf fallback focus target active only before a child zone mounts, never visited during Tab traversal.
                    Box(
                        Modifier.size(0.dp)
                            .focusRequester(rootFocus)
                            .focusProperties { canFocus = !anyChildFocused }
                            .focusable(),
                    )
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isPhoneLayout = maxWidth < 600.dp &&
                            WindowInsets.captionBar.getTop(LocalDensity.current) == 0 &&
                            s.picker == null
                        if (isPhoneLayout) {
                            SideEffect {
                                focusState.isCompactViewport = true
                                focusState.isPreviewViewport = false
                            }
                            CompositionLocalProvider(
                                LocalTouchLongPressSelectsOnly provides true,
                                LocalOneUiHazeState provides null,
                            ) {
                                PhoneShell(vm = vm, s = s, modifier = Modifier.fillMaxSize())
                            }
                        } else {
                    Column(
                        Modifier.fillMaxSize().windowInsetsPadding(
                            WindowInsets.systemBars.union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        ),
                    ) {
                        Box(Modifier.onFocusChanged { focusState.titleZoneFocused = it.hasFocus }.reclaimFocus(vm, fm, focusCoord, rootFocus)) {
                            TitleBar(vm, s) { off, items -> menu.show(off, items) }
                        }
                        s.picker?.let {
                            Box(Modifier.onFocusChanged { focusState.pickerZoneFocused = it.hasFocus }) {
                                PickerBanner(vm, s)
                            }
                        }
                        Box(Modifier.onFocusChanged { focusState.toolbarZoneFocused = it.hasFocus }) {
                            Toolbar(vm, s)
                        }
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().reclaimFocus(vm, fm, focusCoord, rootFocus)) {
                            val compact = maxWidth < 600.dp
                            val previewFits = maxWidth >= 900.dp
                            SideEffect {
                                focusState.isCompactViewport = compact
                                focusState.isPreviewViewport = previewFits
                            }
                            LaunchedEffect(compact) {
                                if (!compact && s.compactSidebarOpen) vm.setCompactSidebarOpen(false)
                            }
                            val showSidebar = s.sidebarVisible && !compact
                            val showPreview = s.previewVisible && previewFits
                            val hasDesktopCaption = WindowInsets.captionBar.getTop(LocalDensity.current) > 0
                            val touchLongPressSelectsOnly = compact && !hasDesktopCaption
                            LaunchedEffect(showSidebar) { if (!showSidebar) focusState.sidebarZoneFocused = false }
                            LaunchedEffect(showPreview) { if (!showPreview) focusState.previewZoneFocused = false }
                            CompositionLocalProvider(
                                LocalTouchLongPressSelectsOnly provides touchLongPressSelectsOnly,
                                LocalOneUiHazeState provides null,
                            ) {
                                Box(Modifier.fillMaxSize()) {
                                    Row(
                                        Modifier
                                            .fillMaxSize()
                                            .padding(end = OneUiDimens.PageMargin, bottom = OneUiDimens.PageMargin),
                                    ) {
                                        if (showSidebar) {
                                            Box(Modifier.onFocusChanged { focusState.sidebarZoneFocused = it.hasFocus }) {
                                                Sidebar(vm, s, Modifier.width(s.sidebarWidth.dp).fillMaxSize())
                                            }
                                            SidebarHandle(s.sidebarWidth) { vm.setSidebarWidth(it) }
                                        } else Box(Modifier.width(OneUiDimens.PageMargin))
                                        Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ContentCard(vm, s, Modifier.weight(1f).fillMaxWidth().onFocusChanged { focusState.contentZoneFocused = it.hasFocus })
                                            if (s.terminal.open) {
                                                TerminalDrawer(
                                                    state = s.terminal,
                                                    privilegedAvailable = s.privilegedBackend != com.droid.wayfinder.data.PrivilegedBackend.None,
                                                    privilegedLabel = s.privilegedBackend.label,
                                                    onRun = vm::runTerminalCommand,
                                                    onCancel = vm::cancelTerminalCommand,
                                                    onClear = vm::clearTerminal,
                                                    onToggleExpand = vm::toggleTerminalExpand,
                                                    onTogglePrivileged = vm::toggleTerminalPrivileged,
                                                    onClose = vm::closeTerminal,
                                                    onFocusChange = vm::setTextFocus,
                                                )
                                            }
                                        }
                                        if (showPreview) {
                                            Box(Modifier.width(OneUiDimens.PageMargin))
                                            Box(Modifier.onFocusChanged { focusState.previewZoneFocused = it.hasFocus }) {
                                                PreviewPane(vm, s, Modifier.width(300.dp).fillMaxSize())
                                            }
                                        }
                                    }
                                    OneUiFloatingActionPill(vm, s, Modifier.align(Alignment.BottomEnd))
                                }
                            }
                        }
                    }
                    }
                    }
                    if (focusState.isCompactViewport && s.compactSidebarOpen) {
                        Box(Modifier.onFocusChanged { focusState.drawerZoneFocused = it.hasFocus }) {
                            CompactSidebarDrawer(vm, s)
                        }
                    } else if (focusState.drawerZoneFocused) {
                        SideEffect { focusState.drawerZoneFocused = false }
                    }
                    Box(Modifier.onFocusChanged { focusState.quickLookZoneFocused = it.hasFocus }) {
                        QuickLook(vm, s)
                    }
                    if (s.paletteOpen) {
                        CommandPalette(
                            vm = vm,
                            s = s,
                            windowId = windowDragId,
                            currentDisplayId = currentDisplayId,
                            connectedDisplays = connectedDisplays,
                        )
                    }
                    MenuHost(menu)
                    Dialogs(vm, s)
                    AppSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                    if (drag.active) DragGhost(drag)
                    InProcessTabDragBus.activeVisual?.takeIf { it.sourceWindowId == windowDragId }?.let { DetachedTabGhost(it) }
                }
            }
        }
    }
}

private fun handleUiEvent(
    e: UiEvent,
    ctx: Context,
    vm: BrowserViewModel,
    toasts: TransientSnackbarController,
    bluetoothPermissionLauncher: androidx.activity.result.ActivityResultLauncher<String>,
    systemIntelligencePermissionLauncher: androidx.activity.result.ActivityResultLauncher<String>,
    treeLauncher: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>,
    systemTreeLauncher: androidx.activity.result.ActivityResultLauncher<Intent>,
    accountLauncher: androidx.activity.result.ActivityResultLauncher<Intent>,
    phoneImportLauncher: androidx.activity.result.ActivityResultLauncher<Intent>,
) {
    when (e) {
        is UiEvent.OpenFile -> openWithSystem(ctx, e.path, e.chooser, e.uri)
        is UiEvent.Share -> shareFiles(ctx, e.paths, e.uris)
        is UiEvent.CopyText -> {
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(e.what, e.text))
            toasts.show("${e.what} copied")
        }
        is UiEvent.NewWindow -> openNewWindowOnDisplay(ctx, e.path, e.targetDisplayId)
        is UiEvent.NewFloatingWindow -> openFloatingWindow(ctx, e.path)
        is UiEvent.LaunchTransferredTabWindow -> openTransferredTabWindow(ctx, e)
        is UiEvent.OpenExternalUrl -> {
            val uri = runCatching { android.net.Uri.parse(e.url) }.getOrNull()
            val scheme = uri?.scheme?.lowercase()
            if (uri != null && (scheme == "https" || scheme == "http")) {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    toasts.show("No browser available to open ${e.url}")
                }
            }
        }
        UiEvent.RequestBluetoothPermission -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            bluetoothPermissionLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            vm.onBluetoothPermissionResult(true)
        }
        UiEvent.RequestSystemIntelligencePermission -> {
            systemIntelligencePermissionLauncher.launch(
                com.droid.wayfinder.data.SystemIntelligenceBridge.PERMISSION_ACCESS_INDEXED_FILES,
            )
        }
        is UiEvent.Toast -> {
            toasts.show(
                message = e.message,
                actionLabel = if (e.undo) ctx.getString(com.droid.wayfinder.R.string.action_undo) else null,
                key = e.key,
                durationMs = e.durationMs,
                onAction = if (e.undo) vm::undo else null,
            )
        }
        is UiEvent.PickDocumentTree -> try {
            launchSystemDocumentTreePicker(
                ctx = ctx,
                initialUri = e.initialUri,
                launchTargeted = { systemTreeLauncher.launch(it) },
                fallbackLaunch = { treeLauncher.launch(e.initialUri) },
            )
        } catch (_: ActivityNotFoundException) {
            toasts.show("No document provider is available")
        }
        UiEvent.PickGoogleAccount -> try {
            @Suppress("DEPRECATION")
            val intent = android.accounts.AccountManager.newChooseAccountIntent(
                null, null, arrayOf("com.google"), null, null, null, null,
            )
            accountLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            vm.requestMountSaf()
        }
        is UiEvent.ImportPhoneDocuments -> try {
            phoneImportLauncher.launch(buildSystemDocumentOpenFilePickerIntent(ctx, e.initialUri))
        } catch (_: ActivityNotFoundException) {
            toasts.show("No document provider is available")
        }
        UiEvent.OpenSystemPhoneFiles -> {
            val sysIntent = buildSystemPhoneFilesWindowIntent(ctx)
            if (sysIntent != null) {
                try {
                    ctx.startActivity(sysIntent)
                } catch (_: ActivityNotFoundException) {
                    vm.requestImportFromPhone()
                }
            } else {
                vm.requestImportFromPhone()
            }
        }
        is UiEvent.PickResult -> returnPicked(ctx, e.paths)
        is UiEvent.PickTreeResult -> returnPickedTree(ctx, e.path, e.uri)
        is UiEvent.CreateDocumentResult -> returnCreatedDocument(ctx, e.path, e.uri, e.mimeType)
        UiEvent.PickCancel -> ctx.findActivity()?.let { a -> a.setResult(Activity.RESULT_CANCELED); a.finish() }
        UiEvent.Finish -> ctx.findActivity()?.let { a -> if (vm.state.value.secondaryWindow) a.finishAndRemoveTask() else a.finish() }
    }
}
