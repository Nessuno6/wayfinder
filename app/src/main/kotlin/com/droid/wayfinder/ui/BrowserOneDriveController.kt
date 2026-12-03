// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.OneDriveAccount
import com.droid.wayfinder.data.OneDriveAuthManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manages Microsoft OneDrive sign-in flows, account lifecycle, quota refresh, and web links. */
internal class BrowserOneDriveController(private val vm: BrowserViewModel) {

    internal var authJob: Job? = null

    fun cancelJobs() {
        authJob?.cancel()
        authJob = null
    }

    fun showConnectOneDriveDialog(reauthAccountId: String? = null) {
        val cur = vm._state.value.dialog
        vm.returnToSettingsSection = (cur as? Dialog.Settings)?.initialSection
        cancelJobs()
        vm.dropboxCtl.cancelJobs()
        val savedClientId = reauthAccountId?.let { vm.oneDriveStore.getAccount(it)?.clientId }
            ?.takeIf { it.isNotBlank() }
            ?: vm.oneDriveStore.defaultClientId
        vm._state.update {
            it.copy(
                dialog = Dialog.ConnectOneDrive(reauthAccountId),
                oneDriveDefaultClientId = savedClientId,
                oneDriveSigningIn = false,
                oneDriveAuthError = null,
                oneDriveDeviceSession = null,
                compactSidebarOpen = false,
            )
        }
    }

    fun dismissOneDriveDialog() {
        cancelJobs()
        val back = vm.returnToSettingsSection
        vm.returnToSettingsSection = null
        vm._state.update {
            it.copy(
                dialog = back?.let { sec -> Dialog.Settings(sec) },
                oneDriveSigningIn = false,
                oneDriveAuthError = null,
                oneDriveDeviceSession = null,
            )
        }
    }

    fun cancelOneDriveSignIn() {
        cancelJobs()
        vm._state.update {
            it.copy(
                oneDriveSigningIn = false,
                oneDriveDeviceSession = null,
            )
        }
    }

    fun startOneDriveBrowserSignIn(clientId: String, aliasLabel: String) {
        val cid = clientId.trim()
        if (!OneDriveAuthManager.isValidClientId(cid)) {
            vm._state.update { it.copy(oneDriveAuthError = "Enter a valid Entra Application (Client) ID UUID") }
            return
        }
        vm.oneDriveStore.defaultClientId = cid
        authJob?.cancel()
        vm._state.update {
            it.copy(
                oneDriveDefaultClientId = cid,
                oneDriveSigningIn = true,
                oneDriveAuthError = null,
                oneDriveDeviceSession = null,
            )
        }
        authJob = vm.viewModelScope.launch {
            try {
                val account = withContext(Dispatchers.IO) {
                    vm.oneDriveAuth.authorizeViaLoopback(
                        clientIdInput = cid,
                        aliasLabel = aliasLabel,
                        onLaunchBrowser = { url -> vm.emit(UiEvent.OpenExternalUrl(url)) },
                    )
                }
                onOneDriveAccountConnected(account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm._state.update {
                    it.copy(
                        oneDriveSigningIn = false,
                        oneDriveAuthError = e.message ?: "Microsoft OneDrive sign-in failed",
                    )
                }
            }
        }
    }

    fun startOneDriveDeviceCodeSignIn(clientId: String, aliasLabel: String) {
        val cid = clientId.trim()
        if (!OneDriveAuthManager.isValidClientId(cid)) {
            vm._state.update { it.copy(oneDriveAuthError = "Enter a valid Entra Application (Client) ID UUID") }
            return
        }
        vm.oneDriveStore.defaultClientId = cid
        authJob?.cancel()
        vm._state.update {
            it.copy(
                oneDriveDefaultClientId = cid,
                oneDriveSigningIn = true,
                oneDriveAuthError = null,
                oneDriveDeviceSession = null,
            )
        }
        authJob = vm.viewModelScope.launch {
            try {
                val session = withContext(Dispatchers.IO) { vm.oneDriveAuth.startDeviceCode(cid) }
                vm._state.update { it.copy(oneDriveDeviceSession = session) }
                val account = withContext(Dispatchers.IO) {
                    vm.oneDriveAuth.pollDeviceCode(
                        session = session,
                        aliasLabel = aliasLabel,
                    )
                }
                onOneDriveAccountConnected(account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm._state.update {
                    it.copy(
                        oneDriveSigningIn = false,
                        oneDriveAuthError = e.message ?: "Microsoft OneDrive device code sign-in failed",
                    )
                }
            }
        }
    }

    private fun onOneDriveAccountConnected(account: OneDriveAccount) {
        vm.onedrive.disconnect(account.accountId)
        vm.returnToSettingsSection = null
        vm._state.update {
            it.copy(
                dialog = null,
                oneDriveSigningIn = false,
                oneDriveAuthError = null,
                oneDriveDeviceSession = null,
            )
        }
        vm.refreshMounts()
        val matchingTabs = (vm._state.value.tabs + listOfNotNull(vm._state.value.secondary))
            .filter { FsPath.isWithin(account.rootPath, it.path) }
        if (matchingTabs.isNotEmpty()) {
            matchingTabs.forEach { vm.load(it.id) }
        } else {
            vm.navigate(account.rootPath)
        }
        vm.toast(vm.str(R.string.toast_onedrive_connected, account.sidebarTitle))
    }

    fun signOutOneDrive(accountId: String) {
        val acc = vm.oneDriveStore.getAccount(accountId)
        val rootPath = "onedrive://$accountId"
        vm.oneDriveStore.remove(accountId)
        vm.onedrive.disconnect(accountId)
        val fallback = vm.roots().firstOrNull()?.path ?: FsPath.RECENTS_ROOT
        val s = vm._state.value
        (s.tabs + listOfNotNull(s.secondary))
            .filter { FsPath.isWithin(rootPath, it.path) }
            .forEach { vm.navigate(fallback, it.id) }
        vm._state.update { st ->
            st.copy(
                tree = st.tree.copy(
                    children = st.tree.children.filterKeys { !FsPath.isWithin(rootPath, it) },
                    expanded = st.tree.expanded.filterTo(HashSet()) { !FsPath.isWithin(rootPath, it) },
                ),
                recentFolders = st.recentFolders.filter { !FsPath.isWithin(rootPath, it) },
                directoryIndex = st.directoryIndex.removedWithin(rootPath),
            )
        }
        vm.refreshMounts()
        vm.toast(vm.str(R.string.toast_onedrive_signed_out, acc?.sidebarTitle ?: accountId))
    }

    fun refreshOneDriveQuota(accountId: String) {
        vm.viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { vm.oneDriveAuth.refreshAccountQuota(accountId) }.getOrNull()
            }
            vm.refreshMounts()
            if (updated != null) {
                vm.toast("${updated.sidebarTitle}: ${updated.sidebarSubtitle}")
            } else {
                vm.toast("Couldn't refresh OneDrive storage quota")
            }
        }
    }

    fun openInOneDriveWeb(path: String) {
        vm.viewModelScope.launch {
            val url = withContext(Dispatchers.IO) {
                runCatching { vm.onedrive.resolveWebUrl(path) }.getOrNull()
            }
            if (!url.isNullOrBlank()) {
                vm.emit(UiEvent.OpenExternalUrl(url))
            } else {
                vm.toast("Couldn't resolve OneDrive web link")
            }
        }
    }
}
