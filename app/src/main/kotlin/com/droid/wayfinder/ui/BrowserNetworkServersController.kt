// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.os.Environment
import android.os.StatFs
import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.ConnectConfig
import com.droid.wayfinder.data.CredentialProvider
import com.droid.wayfinder.data.DirectoryIndex
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.FtpFileSystem
import com.droid.wayfinder.data.GoogleDriveManager
import com.droid.wayfinder.data.GooglebookEcosystem
import com.droid.wayfinder.data.PhoneDetector
import com.droid.wayfinder.data.Protocol
import com.droid.wayfinder.data.RemoteAuthException
import com.droid.wayfinder.data.RemoteFileSystem
import com.droid.wayfinder.data.RemoteUri
import com.droid.wayfinder.data.SavedServer
import com.droid.wayfinder.data.SftpFileSystem
import com.droid.wayfinder.data.SmbCred
import com.droid.wayfinder.data.SmbFileSystem
import com.droid.wayfinder.data.WebDavFileSystem
import com.droid.wayfinder.data.naturalCompare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Manages storage roots, network/cloud mounts, SMB/SFTP/WebDAV/FTP connections, and address opening. */
internal class BrowserNetworkServersController(private val vm: BrowserViewModel) {

    internal val recentHosts = LinkedHashSet<String>()
    internal var refreshMountsJob: Job? = null

    fun cancelJobs() {
        refreshMountsJob?.cancel()
        refreshMountsJob = null
    }

    fun loadRoots(): List<RootVolume> {
        val app = vm.app
        val primary = vm.primary
        val sm = app.getSystemService(android.os.storage.StorageManager::class.java)
        val disallowPhysicalMedia = GooglebookEcosystem.isPhysicalMediaMountDisallowed(app)
        val primaryFree = runCatching {
            val stat = StatFs(primary)
            val gb = stat.availableBytes / (1024L * 1024 * 1024)
            "$gb GB free"
        }.getOrNull()
        val vols = sm.storageVolumes
            .filter { it.state == Environment.MEDIA_MOUNTED && it.directory != null && (!disallowPhysicalMedia || it.isPrimary) }
            .map { RootVolume(it.directory!!.path, if (it.isPrimary) "Internal storage" else it.getDescription(app), !it.isPrimary, if (it.isPrimary) primaryFree else null) }
            .toMutableList()

        // Also discover any additional mounted storage directories under /storage (SD cards, USB drives, MTP mounts)
        if (!disallowPhysicalMedia) {
            runCatching {
                File("/storage").listFiles()?.forEach { f ->
                    if (f.isDirectory && f.name != "emulated" && f.name != "self") {
                        val p = f.absolutePath
                        if (vols.none { it.path == p }) {
                            vols += RootVolume(p, f.name, true)
                        }
                    }
                }
            }
        }
        GooglebookEcosystem.discoverLinuxRoot(app, primary, safMounts = vm.safMounts)?.let { linuxRoot ->
            if (vols.none { it.path == linuxRoot.path }) {
                vols += linuxRoot
            }
        }
        return vols.ifEmpty { listOf(RootVolume(primary, "Internal storage", false, primaryFree)) }
            .sortedByDescending { !it.removable }
    }

    fun defaultPins(roots: List<RootVolume>): List<String> {
        val base = roots.first().path
        return listOf("Download", "Documents", "Pictures", "Music", "Movies")
            .map { File(base, it) }.filter { it.isDirectory }.map { it.path }
    }

    /** Saved (mounted) servers and SAF mounts for the sidebar's "Network & cloud" section. */
    fun computeMounts(
        saved: List<SavedServer>,
        mountedPhonePath: String? = vm._state.value.pairedPhone?.takeIf { it.isMounted }?.path,
        linuxPath: String? = vm._state.value.linuxRootPath,
    ): List<Mount> =
        saved.filter { it.mounted }.map { sv ->
            Mount(sv.rootPath, sv.label, "${sv.protocol.label}${if (sv.user.isNotEmpty() && !sv.guest) " · ${sv.user}" else ""}", sv.key, saf = false)
        } + vm.safMounts
            .filter { m -> (!vm.phoneCtl.isPhoneSafMount(m) || m.path == mountedPhonePath) && m.path != linuxPath }
            .map { m -> Mount(m.path, m.label, "Cloud / storage provider", m.id, saf = true) }

    fun refreshMounts() {
        refreshMountsJob?.cancel()
        refreshMountsJob = vm.viewModelScope.launch {
            val phoneVisible = vm._state.value.sidebarVisibility.phone
            val prevPhone = vm._state.value.pairedPhone
            val prevLinux = vm._state.value.linuxRootPath
            val prevBtGranted = vm._state.value.bluetoothPermissionGranted
            val result = withContext(Dispatchers.IO) {
                vm.safMounts = vm.settings.safMounts // other windows may have (un)mounted locations
                vm.safImportCtl.syncPersistedSafMounts()
                val saved = vm.servers.saved()
                val serverMounts = saved.filter { it.mounted }.map { sv ->
                    Mount(sv.rootPath, sv.label, "${sv.protocol.label}${if (sv.user.isNotEmpty() && !sv.guest) " · ${sv.user}" else ""}", sv.key, saf = false)
                }
                val driveAccs = GoogleDriveManager.discoverAccounts(vm.app, vm.safMounts)
                val phone = if (phoneVisible) vm.phoneCtl.detectPhone(serverMounts, vm.safMounts) else null
                val btGranted = if (phoneVisible) PhoneDetector.hasBluetoothConnectPermission(vm.app) else prevBtGranted
                val qaAvailable = if (phoneVisible) PhoneDetector.isQuickAccessProviderAvailable(vm.app) else false
                val linuxPath = GooglebookEcosystem.discoverLinuxRoot(vm.app, vm.primary, safMounts = vm.safMounts)?.path
                val linuxProvider = GooglebookEcosystem.findInstalledLinuxProviderAuthority(vm.app)
                val currentMounts = computeMounts(saved, phone?.takeIf { it.isMounted }?.path, linuxPath)
                val workProfiles = GooglebookEcosystem.discoverWorkProfiles(vm.app)
                val updatedRoots = if (linuxPath != prevLinux) loadRoots() else null
                val persistedPins = vm.settings.pins
                val oneDriveAccs = vm.oneDriveStore.accounts()
                val dropboxAccs = vm.dropboxStore.accounts()
                val netEntries = networkEntries(saved, currentMounts)
                object {
                    val savedServers = saved
                    val driveAccounts = driveAccs
                    val pairedPhone = phone
                    val bluetoothPermissionGranted = btGranted
                    val quickAccessAvailable = qaAvailable
                    val linuxRootPath = linuxPath
                    val linuxProviderAuthority = linuxProvider
                    val mounts = currentMounts
                    val workProfiles = workProfiles
                    val roots = updatedRoots
                    val pins = persistedPins
                    val oneDriveAccounts = oneDriveAccs
                    val dropboxAccounts = dropboxAccs
                    val network = netEntries
                }
            }
            vm._state.update {
                it.copy(
                    roots = result.roots ?: it.roots,
                    pins = result.pins ?: it.pins,
                    savedServers = result.savedServers,
                    mounts = result.mounts,
                    network = result.network,
                    driveAccounts = result.driveAccounts,
                    oneDriveAccounts = result.oneDriveAccounts,
                    oneDriveDefaultClientId = vm.oneDriveStore.defaultClientId,
                    dropboxAccounts = result.dropboxAccounts,
                    dropboxDefaultAppKey = vm.dropboxStore.defaultAppKey,
                    pairedPhone = result.pairedPhone,
                    phoneConnected = result.pairedPhone != null,
                    bluetoothPermissionGranted = result.bluetoothPermissionGranted,
                    quickAccessAvailable = result.quickAccessAvailable,
                    linuxRootPath = result.linuxRootPath,
                    linuxProviderAuthority = result.linuxProviderAuthority,
                    workProfiles = result.workProfiles,
                )
            }
            if (phoneVisible) {
                vm.phoneCtl.registerPhoneTreeObservers()
                vm.phoneCtl.applyPhoneTransition(prevPhone, result.pairedPhone)
            }
            vm.syncAppShortcuts()
        }
    }

    /** The Network root listing: mounts first, then servers seen this session or found on the LAN. */
    fun networkEntries(
        saved: List<SavedServer> = vm.servers.saved(),
        activeMounts: List<Mount> = computeMounts(saved),
    ): List<FileEntry> {
        val mounts = activeMounts.map { FileEntry(it.path, it.label, true, isServer = true, subtitle = it.subtitle) }
        val map = LinkedHashMap<String, FileEntry>()
        saved.filter { it.protocol == Protocol.SMB }.forEach { sv ->
            val authority = sv.address.authority
            map[authority] = FileEntry("smb://$authority", authority, true, isServer = true)
        }
        recentHosts.forEach { h -> map.putIfAbsent(h, FileEntry("smb://$h", h, true, isServer = true)) }
        vm.discovery.hosts.value.forEach { d ->
            val existing = map[d.address]
            if (existing == null || existing.name == existing.path.removePrefix("smb://")) {
                map[d.address] = FileEntry("smb://${d.address}", d.label, true, isServer = true, subtitle = d.address.takeIf { it != d.label })
            }
        }
        val mountPaths = mounts.mapTo(HashSet()) { it.path }
        return mounts + map.values.filter { it.path !in mountPaths }.sortedWith { a, b -> naturalCompare(a.name, b.name) }
    }

    fun showConnectDialog(initial: ConnectConfig? = null) = vm.showDialog(Dialog.Connect(initial))

    /** Connect dialog values for a saved server (the stored password is reused when the field is left empty). */
    fun connectConfigFor(sv: SavedServer) =
        ConnectConfig(sv.protocol, sv.host, sv.port, sv.path, sv.user, "", sv.domain, sv.guest, sv.alias, remember = sv.hasPassword || sv.guest)

    private fun liveFs(proto: Protocol): RemoteFileSystem = when {
        proto == Protocol.SMB -> vm.smb
        proto.isSftp -> vm.sftp
        proto.isWebDav -> vm.dav
        else -> vm.ftp
    }

    fun disconnectKey(key: String) {
        val proto = if (key.contains("://")) RemoteUri.protocolOf(key) else Protocol.SMB
        proto?.let { liveFs(it).disconnect(key) }
    }

    /** Credentials from the dialog; an empty password falls back to the remembered one for the same user. */
    private fun effectiveCred(cfg: ConnectConfig): SmbCred {
        val c = cfg.cred
        if (cfg.guest || c.password.isNotEmpty() || c.user.isBlank()) return c
        val saved = vm.servers.get(cfg.address.credKey)
        return if (saved != null && saved.user == c.user) c.copy(password = saved.password) else c
    }

    /** "Test connection": signs in on a throw-away connection and lists the location; returns the latency in ms. */
    suspend fun testConnection(cfg: ConnectConfig): Result<Long> = withContext(Dispatchers.IO) {
        val addr = cfg.address
        if (!RemoteUri.isValidHost(addr.host)) return@withContext Result.failure(IOException("Enter a valid server address"))
        val cred = effectiveCred(cfg)
        val creds = CredentialProvider { cred }
        val fs: RemoteFileSystem = when {
            addr.protocol == Protocol.SMB -> SmbFileSystem(creds)
            addr.protocol.isSftp -> SftpFileSystem(creds)
            addr.protocol.isWebDav -> WebDavFileSystem(creds)
            else -> FtpFileSystem(creds)
        }
        val t0 = System.nanoTime()
        try {
            fs.list(addr.rootPath)
            Result.success((System.nanoTime() - t0) / 1_000_000)
        } catch (e: CancellationException) {
            throw e
        } catch (_: RemoteAuthException) {
            Result.failure(IOException(if (cred.user.isBlank()) "The server requires a user name and password" else "Sign-in failed: check the user name and password"))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { fs.disconnect(addr.credKey) }
        }
    }

    /** "Connect & Mount": remembers the server (alias, credentials), shows it in the sidebar and opens it. */
    fun connectMount(cfg: ConnectConfig) {
        val addr = cfg.address
        if (!RemoteUri.isValidHost(addr.host)) { vm.toast(vm.str(R.string.toast_invalid_server_address)); return }
        vm.returnToSettingsSection = null
        vm.showDialog(null)
        val cred = effectiveCred(cfg)
        vm.servers.save(
            SavedServer(
                key = addr.credKey, user = cred.user, domain = cred.domain, hasPassword = false, protocol = addr.protocol,
                host = addr.host, port = addr.port, path = addr.path, alias = cfg.alias.trim(), guest = cfg.guest, mounted = true,
            ),
            cred, cfg.remember,
        )
        disconnectKey(addr.credKey)
        if (addr.protocol == Protocol.SMB) recentHosts += addr.authority
        refreshMounts()
        vm.navigate(addr.rootPath)
    }

    /**
     * Address bar input for remote locations (`smb://`, `\\server\share`, `dav(s)://`, `http(s)://`, `ftp(s)://`,
     * `saf://`). User info in the URL becomes session credentials. Returns false if [input] isn't an address.
     */
    fun openAddress(input: String): Boolean {
        val t = input.trim()
        if (t.isEmpty() || t.length > DirectoryIndex.MAX_PATH_CHARS) return false
        if (t.any { it == '\u0000' || it < ' ' || it == '\u007f' }) return false
        val pickerMode = vm._state.value.picker?.mode
        if (FsPath.isDoc(t) || FsPath.isPhone(t) || FsPath.isOneDrive(t) || FsPath.isDropbox(t)) {
            val resolved = resolveAddress(t, vm._state.value, allowPrimaryRelativeFallback = false) ?: return false
            if (!DirectoryIndex.isAllowedForPicker(resolved, pickerMode)) {
                vm.toast("Can't open this location")
                vm.setAddressEditing(false)
                return false
            }
            vm.addressCtl.navigateValidatedFromAddress(resolved, vm.allKnownRootPaths())
            return true
        }
        if (FsPath.isSaf(t)) {
            val rest = t.removePrefix("saf://").trim('/')
            val segs = rest.split('/').filter { it.isNotEmpty() }
            if (segs.isEmpty() || segs.size > FsPath.MAX_DEPTH ||
                segs.any { !FsPath.isSafeName(it) || it.contains('\\') || it == ".Wayfinder-Trash" }
            ) {
                return false
            }
            val norm = "saf://${segs.joinToString("/")}"
            if (!DirectoryIndex.isAllowedForPicker(norm, pickerMode)) {
                vm.toast("Can't open this location")
                vm.setAddressEditing(false)
                return false
            }
            vm.navigate(norm)
            return true
        }
        val a = RemoteUri.parse(t) ?: return false
        if (a.host == "." || a.host == "..") return false
        if (!DirectoryIndex.isAllowedForPicker(a.rootPath, pickerMode)) {
            vm.toast("Can't open this location")
            vm.setAddressEditing(false)
            return false
        }
        if (a.user != null) {
            val stored = vm.servers.get(a.credKey)
            if (a.password != null || stored == null || stored.user != a.user) vm.servers.putSession(a.credKey, SmbCred(a.user, a.password.orEmpty()))
            disconnectKey(a.credKey)
        }
        if (a.protocol == Protocol.SMB) { recentHosts += a.authority; vm._state.update { it.copy(network = networkEntries()) } }
        vm.navigate(a.rootPath)
        return true
    }

    fun submitAuth(host: String, user: String, password: String, domain: String, remember: Boolean) {
        vm.dismissDialog()
        vm.servers.put(host, SmbCred(user, password, domain), remember)
        disconnectKey(host)
        val root = if (host.contains("://")) host else "smb://$host"
        vm._state.update { s ->
            s.copy(tree = s.tree.copy(children = s.tree.children.filterKeys { !FsPath.isWithin(root, it) }))
        }
        (vm._state.value.tabs + listOfNotNull(vm._state.value.secondary)).filter { FsPath.isWithin(root, it.path) }.forEach { vm.load(it.id) }
        vm._state.value.tree.expanded.filter { FsPath.isWithin(root, it) }.forEach { vm.ensureChildren(it, force = true) }
        refreshMounts()
    }

    fun forgetServer(host: String) {
        val root = if (host.contains("://")) host else "smb://$host"
        vm.servers.forget(host); disconnectKey(host); recentHosts.remove(host)
        leave(root)
        refreshMounts()
    }

    /** Sends tabs showing [root] (or below) back to Network and prunes the sidebar tree. */
    private fun leave(root: String) {
        val s = vm._state.value
        (s.tabs + listOfNotNull(s.secondary)).filter { FsPath.isWithin(root, it.path) }.forEach { vm.navigate(FsPath.SMB_ROOT, it.id) }
        vm._state.update { st ->
            st.copy(
                tree = st.tree.copy(
                    children = st.tree.children.filterKeys { !FsPath.isWithin(root, it) },
                    expanded = st.tree.expanded.filterTo(HashSet()) { !FsPath.isWithin(root, it) },
                ),
                recentFolders = st.recentFolders.filter { !FsPath.isWithin(root, it) },
                directoryIndex = st.directoryIndex.removedWithin(root),
            )
        }
    }

    /** Eject: disconnects and hides a mount (saved servers stay available in the Connect dialog). */
    fun eject(m: Mount) {
        if (m.saf) vm.safImportCtl.unmountSaf(m.key) else { vm.servers.setMounted(m.key, false); disconnectKey(m.key) }
        leave(m.path)
        refreshMounts()
        vm.toast(if (m.saf) vm.str(R.string.toast_unmounted_label, m.label) else vm.str(R.string.toast_disconnected_label, m.label))
    }

    /** Forget: removes the mount and any remembered credentials. */
    fun forgetMount(m: Mount) {
        if (m.saf) vm.safImportCtl.unmountSaf(m.key) else { vm.servers.forget(m.key); disconnectKey(m.key); recentHosts.remove(m.key) }
        val rootToLeave = if (!m.saf) (RemoteUri.rootOf(m.path) ?: m.path) else m.path
        leave(rootToLeave)
        refreshMounts()
    }
}
