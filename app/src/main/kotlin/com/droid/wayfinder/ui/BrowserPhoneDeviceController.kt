// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.GoogleDriveManager
import com.droid.wayfinder.data.PairedPhone
import com.droid.wayfinder.data.PhoneDetector
import com.droid.wayfinder.data.SafMount
import com.droid.wayfinder.data.SystemDocumentsBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manages Phone Hub / Cross-Device / MTP detection, BT/USB/package/storage receivers, and phone transitions. */
internal class BrowserPhoneDeviceController(private val vm: BrowserViewModel) {

    private var phoneReceiver: BroadcastReceiver? = null
    private var packageReceiver: BroadcastReceiver? = null
    private var rootsObserver: ContentObserver? = null
    private val observedPhoneTreeUris = HashSet<String>()
    private var phoneRetryJob: Job? = null
    private var storageVolumeCallback: Any? = null

    fun cancelRetryJob() {
        phoneRetryJob?.cancel()
        phoneRetryJob = null
    }

    fun registerReceiversAndObservers(phoneInitiallyVisible: Boolean) {
        val app = vm.app
        phoneReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!vm._state.value.sidebarVisibility.phone) return
                val btDevice = intent?.let {
                    IntentCompat.getParcelableExtra(it, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                }
                when (intent?.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        PhoneDetector.onBluetoothAclChanged(btDevice, connected = true)
                        refreshPhoneStatus(stagedRetry = true)
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        PhoneDetector.onBluetoothAclChanged(btDevice, connected = false)
                        refreshPhoneStatus(disconnectRetry = true)
                    }
                    BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                        if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                            PhoneDetector.clearActiveBluetoothPhones()
                            refreshPhoneStatus(disconnectRetry = true)
                        } else if (state == BluetoothAdapter.STATE_ON) {
                            PhoneDetector.warmConnectedClassicProfiles(app) { refreshPhoneStatus() }
                            refreshPhoneStatus(stagedRetry = true)
                        }
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> refreshPhoneStatus(disconnectRetry = true)
                    else -> refreshPhoneStatus(stagedRetry = true)
                }
            }
        }
        val phoneFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        runCatching {
            ContextCompat.registerReceiver(app, phoneReceiver, phoneFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        packageReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val pkg = intent?.data?.schemeSpecificPart.orEmpty()
                if (
                    pkg.isEmpty() ||
                    pkg == "com.google.ambient.streaming" ||
                    pkg == "com.android.mtp" ||
                    pkg == "com.google.android.apps.docs" ||
                    pkg.contains("virtualization.terminal")
                ) {
                    vm.refreshMounts()
                    if (vm._state.value.sidebarVisibility.phone) {
                        refreshPhoneStatus(stagedRetry = true)
                    }
                }
            }
        }
        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        runCatching {
            ContextCompat.registerReceiver(app, packageReceiver, pkgFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val sm = app.getSystemService(StorageManager::class.java)
                val cb = object : StorageManager.StorageVolumeCallback() {
                    override fun onStateChanged(volume: android.os.storage.StorageVolume) {
                        vm._state.update { it.copy(roots = vm.networkCtl.loadRoots()) }
                        if (vm._state.value.sidebarVisibility.phone) {
                            refreshPhoneStatus(stagedRetry = true)
                        }
                        vm.refreshDirectoryIndex()
                    }
                }
                sm?.registerStorageVolumeCallback(ContextCompat.getMainExecutor(app), cb)
                storageVolumeCallback = cb
            }
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (!vm._state.value.sidebarVisibility.phone && PhoneDetector.isPhoneAuthority(uri?.authority)) return
                vm.refreshMounts()
            }
        }
        rootsObserver = observer
        for (auth in listOf(GoogleDriveManager.DOCS_AUTHORITY, PhoneDetector.QUICK_ACCESS_AUTHORITY, PhoneDetector.MTP_AUTHORITY)) {
            runCatching {
                val rootsUri = DocumentsContract.buildRootsUri(auth)
                app.contentResolver.registerContentObserver(rootsUri, true, observer)
            }
        }
        if (phoneInitiallyVisible) {
            registerPhoneTreeObservers()
        }
    }

    fun unregisterReceiversAndObservers() {
        val app = vm.app
        phoneRetryJob?.cancel()
        phoneRetryJob = null
        phoneReceiver?.let {
            runCatching { app.unregisterReceiver(it) }
            phoneReceiver = null
        }
        packageReceiver?.let {
            runCatching { app.unregisterReceiver(it) }
            packageReceiver = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            (storageVolumeCallback as? StorageManager.StorageVolumeCallback)?.let { cb ->
                runCatching { app.getSystemService(StorageManager::class.java)?.unregisterStorageVolumeCallback(cb) }
            }
            storageVolumeCallback = null
        }
        rootsObserver?.let {
            runCatching { app.contentResolver.unregisterContentObserver(it) }
            rootsObserver = null
        }
        observedPhoneTreeUris.clear()
    }

    /** Registers [rootsObserver] on persisted phone tree URIs so 3P installs receive live Cross-Device / MTP updates. */
    fun registerPhoneTreeObservers() {
        val observer = rootsObserver ?: return
        for (sm in vm.safMounts) {
            if (!isPhoneSafMount(sm)) continue
            if (observedPhoneTreeUris.add(sm.uri)) {
                runCatching {
                    vm.app.contentResolver.registerContentObserver(Uri.parse(sm.uri), true, observer)
                }
            }
        }
    }

    fun isPhoneSafMount(m: SafMount): Boolean {
        val auth = runCatching { Uri.parse(m.uri).authority }.getOrNull()
        return PhoneDetector.isPhoneAuthority(auth) || PhoneDetector.isPhoneMount(m.label)
    }

    fun detectPhone(
        mounts: List<Mount>,
        safs: List<SafMount> = vm.safMounts,
    ): PairedPhone? {
        val override = vm.safPhoneMountReachabilityOverride
        return if (override != null) {
            PhoneDetector.detectPairedPhone(vm.app, mounts, safs, override)
        } else {
            PhoneDetector.detectPairedPhone(vm.app, mounts, safs)
        }
    }

    /**
     * Updates tabs and sidebar tree state when a phone dynamically mounts or disconnects:
     *  - On auto-mount: tabs waiting at `phone://` automatically enter the newly mounted phone path.
     *  - On disconnect: tabs inside the disconnected phone mount fall back cleanly to `phone://`.
     */
    fun applyPhoneTransition(
        previousPhone: PairedPhone?,
        newPhone: PairedPhone?,
    ) {
        val prevMountedPath = previousPhone?.takeIf { it.isMounted && it.path != FsPath.PHONE_ROOT }?.path
        val newMountedPath = newPhone?.takeIf { it.isMounted && it.path != FsPath.PHONE_ROOT }?.path
        if (prevMountedPath == newMountedPath) return

        val tabsToReload = ArrayList<Long>()
        if (newMountedPath != null) {
            vm._state.update { s ->
                val updatedTabs = s.tabs.map { t ->
                    if (t.path == FsPath.PHONE_ROOT) {
                        tabsToReload += t.id
                        t.navigatedTo(newMountedPath)
                    } else {
                        t
                    }
                }
                val updatedSecondary = s.secondary?.let { t ->
                    if (t.path == FsPath.PHONE_ROOT) {
                        tabsToReload += t.id
                        t.navigatedTo(newMountedPath)
                    } else {
                        t
                    }
                }
                s.copy(tabs = updatedTabs, secondary = updatedSecondary)
            }
        }
        if (prevMountedPath != null && newMountedPath != prevMountedPath) {
            val fallbackPath = newMountedPath ?: FsPath.PHONE_ROOT
            vm._state.update { s ->
                val updatedTabs = s.tabs.map { t ->
                    if (FsPath.isWithin(prevMountedPath, t.path)) {
                        tabsToReload += t.id
                        t.navigatedTo(fallbackPath).copy(
                            back = t.back.filterNot { FsPath.isWithin(prevMountedPath, it) },
                        )
                    } else {
                        t
                    }
                }
                val updatedSecondary = s.secondary?.let { t ->
                    if (FsPath.isWithin(prevMountedPath, t.path)) {
                        tabsToReload += t.id
                        t.navigatedTo(fallbackPath).copy(
                            back = t.back.filterNot { FsPath.isWithin(prevMountedPath, it) },
                        )
                    } else {
                        t
                    }
                }
                val prunedTree = s.tree.copy(
                    expanded = s.tree.expanded.filterNotTo(HashSet()) { FsPath.isWithin(prevMountedPath, it) },
                    children = s.tree.children.filterKeys { !FsPath.isWithin(prevMountedPath, it) },
                    loading = s.tree.loading.filterNotTo(HashSet()) { FsPath.isWithin(prevMountedPath, it) },
                )
                s.copy(tabs = updatedTabs, secondary = updatedSecondary, tree = prunedTree)
            }
        }
        if (tabsToReload.isNotEmpty()) {
            vm.persist()
            tabsToReload.distinct().forEach { vm.load(it) }
        }
    }

    fun requestBluetoothPermission() {
        vm.emit(UiEvent.RequestBluetoothPermission)
    }

    fun onBluetoothPermissionResult(granted: Boolean) {
        vm._state.update { it.copy(bluetoothPermissionGranted = granted || PhoneDetector.hasBluetoothConnectPermission(vm.app)) }
        if (granted) {
            PhoneDetector.warmConnectedClassicProfiles(vm.app) { refreshPhoneStatus() }
        }
        refreshPhoneStatus(stagedRetry = granted)
    }

    fun refreshPhoneStatus(stagedRetry: Boolean = false, disconnectRetry: Boolean = false) {
        if (stagedRetry || disconnectRetry) {
            phoneRetryJob?.cancel()
        }
        val delays = when {
            stagedRetry -> vm.phoneConnectRetryDelaysMs
            disconnectRetry -> vm.phoneDisconnectRetryDelaysMs
            else -> longArrayOf(0L)
        }
        val job = vm.viewModelScope.launch {
            for (delayMs in delays) {
                if (delayMs > 0L) withContext(Dispatchers.Default) { delay(delayMs) }
                val snapshot = withContext(Dispatchers.IO) {
                    vm.safMounts = vm.settings.safMounts
                    vm.safImportCtl.syncPersistedSafMounts()
                    val saved = vm.servers.saved()
                    val serverMounts = saved.filter { it.mounted }.map { sv ->
                        Mount(
                            sv.rootPath,
                            sv.label,
                            "${sv.protocol.label}${if (sv.user.isNotEmpty() && !sv.guest) " · ${sv.user}" else ""}",
                            sv.key,
                            saf = false,
                        )
                    }
                    val phone = detectPhone(serverMounts, vm.safMounts)
                    val btGranted = PhoneDetector.hasBluetoothConnectPermission(vm.app)
                    val qaAvailable = PhoneDetector.isQuickAccessProviderAvailable(vm.app)
                    val currentMounts = vm.networkCtl.computeMounts(saved, phone?.takeIf { it.isMounted }?.path)
                    Triple(saved, phone, currentMounts) to (btGranted to qaAvailable)
                }
                val (triple, flags) = snapshot
                val (btGranted, qaAvailable) = flags
                val (saved, phone, currentMounts) = triple
                val prevPhone = vm._state.value.pairedPhone
                vm._state.update {
                    it.copy(
                        savedServers = saved,
                        mounts = currentMounts,
                        network = vm.networkCtl.networkEntries(saved, currentMounts),
                        pairedPhone = phone,
                        phoneConnected = phone != null,
                        bluetoothPermissionGranted = btGranted,
                        quickAccessAvailable = qaAvailable,
                    )
                }
                registerPhoneTreeObservers()
                applyPhoneTransition(prevPhone, phone)
                if (stagedRetry && phone?.isMounted == true) break
                if (disconnectRetry && phone?.isMounted != true) break
            }
        }
        if (stagedRetry || disconnectRetry) {
            phoneRetryJob = job
        }
    }

    fun openPairedPhone(phone: PairedPhone) {
        if (phone.isMounted && phone.path != FsPath.PHONE_ROOT) {
            vm.navigate(phone.path)
        } else {
            vm.navigate(FsPath.PHONE_ROOT)
        }
    }

    fun requestMountPhoneStorage(phone: PairedPhone? = vm._state.value.pairedPhone) {
        vm.setCompactSidebarOpen(false)
        // QuickAccessDocumentsProvider omits FLAG_SUPPORTS_IS_CHILD on user builds, so folder-tree
        // mounting via ACTION_OPEN_DOCUMENT_TREE targets MTP (or another tree-capable provider).
        val targetAuth = phone?.authority?.takeIf { it != PhoneDetector.QUICK_ACCESS_AUTHORITY }
            ?: PhoneDetector.MTP_AUTHORITY
        vm.viewModelScope.launch {
            val initialUri = withContext(Dispatchers.IO) {
                runCatching {
                    val root = SystemDocumentsBridge.discoverRoots(vm.app)
                        .firstOrNull { it.authority == targetAuth && it.rootId.isNotBlank() }
                    root?.let { DocumentsContract.buildRootUri(targetAuth, it.rootId) }
                }.getOrNull()
            }
            vm.emit(UiEvent.PickDocumentTree(initialUri = initialUri))
        }
    }

    fun openCrossDevicePhoneInSystemFiles() {
        vm.setCompactSidebarOpen(false)
        vm.emit(UiEvent.OpenSystemPhoneFiles)
    }

    fun requestImportFromPhone() {
        vm.setCompactSidebarOpen(false)
        val initialUri = PhoneDetector.buildInitialQuickAccessRootUri(vm.settings.lastQuickAccessRootId)
        vm.emit(UiEvent.ImportPhoneDocuments(initialUri = initialUri))
    }
}
