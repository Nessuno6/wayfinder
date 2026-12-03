// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.R
import com.droid.wayfinder.data.DropboxAccount
import com.droid.wayfinder.data.DropboxAuthManager
import com.droid.wayfinder.data.FsPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manages Dropbox sign-in flows, account lifecycle, quota refresh, and web links. */
internal class BrowserDropboxController(private val vm: BrowserViewModel) {

    internal var authJob: Job? = null

    fun cancelJobs() {
        authJob?.cancel()
        authJob = null
    }

    fun showConnectDropboxDialog(reauthAccountId: String? = null) {
        val cur = vm._state.value.dialog
        vm.returnToSettingsSection = (cur as? Dialog.Settings)?.initialSection
        vm.oneDriveCtl.cancelJobs()
        cancelJobs()
        val savedAppKey = reauthAccountId?.let { vm.dropboxStore.getAccount(it)?.appKey }
            ?.takeIf { it.isNotBlank() }
            ?: vm.dropboxStore.defaultAppKey
        vm._state.update {
            it.copy(
                dialog = Dialog.ConnectDropbox(reauthAccountId),
                dropboxDefaultAppKey = savedAppKey,
                dropboxSigningIn = false,
                dropboxAuthError = null,
                dropboxCodeSession = null,
                compactSidebarOpen = false,
            )
        }
    }

    fun dismissDropboxDialog() {
        cancelJobs()
        val back = vm.returnToSettingsSection
        vm.returnToSettingsSection = null
        vm._state.update {
            it.copy(
                dialog = back?.let { sec -> Dialog.Settings(sec) },
                dropboxSigningIn = false,
                dropboxAuthError = null,
                dropboxCodeSession = null,
            )
        }
    }

    fun cancelDropboxSignIn() {
        cancelJobs()
        vm._state.update { it.copy(dropboxSigningIn = false) }
    }

    fun startDropboxBrowserSignIn(appKey: String, aliasLabel: String) {
        val key = appKey.trim()
        if (!DropboxAuthManager.isValidAppKey(key)) {
            vm._state.update { it.copy(dropboxAuthError = "Enter a valid Dropbox App Key") }
            return
        }
        vm.dropboxStore.defaultAppKey = key
        authJob?.cancel()
        vm._state.update {
            it.copy(
                dropboxDefaultAppKey = key,
                dropboxSigningIn = true,
                dropboxAuthError = null,
                dropboxCodeSession = null,
            )
        }
        authJob = vm.viewModelScope.launch {
            try {
                val account = withContext(Dispatchers.IO) {
                    vm.dropboxAuth.authorizeViaRedirect(
                        appKeyInput = key,
                        aliasLabel = aliasLabel,
                        onLaunchBrowser = { url -> vm.emit(UiEvent.OpenExternalUrl(url)) },
                    )
                }
                onDropboxAccountConnected(account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm._state.update {
                    it.copy(
                        dropboxSigningIn = false,
                        dropboxAuthError = e.message ?: "Dropbox sign-in failed",
                    )
                }
            }
        }
    }

    fun startDropboxCodePasteSession(appKey: String) {
        val key = appKey.trim()
        if (!DropboxAuthManager.isValidAppKey(key)) {
            vm._state.update { it.copy(dropboxAuthError = "Enter a valid Dropbox App Key") }
            return
        }
        try {
            val session = vm.dropboxAuth.startCodePasteSession(key)
            vm._state.update {
                it.copy(
                    dropboxDefaultAppKey = key,
                    dropboxAuthError = null,
                    dropboxCodeSession = session,
                )
            }
            vm.emit(UiEvent.OpenExternalUrl(session.authorizeUrl))
        } catch (e: Exception) {
            vm._state.update {
                it.copy(dropboxAuthError = e.message ?: "Couldn't start Dropbox sign-in")
            }
        }
    }

    fun completeDropboxCodePasteSignIn(pastedCode: String, aliasLabel: String) {
        val session = vm._state.value.dropboxCodeSession
        if (session == null) {
            vm._state.update { it.copy(dropboxAuthError = "Please request a Dropbox sign-in code first") }
            return
        }
        val code = pastedCode.trim()
        if (!DropboxAuthManager.isValidAuthorizationCode(code)) {
            vm._state.update { it.copy(dropboxAuthError = "Paste the valid authorization code shown by Dropbox") }
            return
        }
        authJob?.cancel()
        vm._state.update {
            it.copy(
                dropboxSigningIn = true,
                dropboxAuthError = null,
            )
        }
        authJob = vm.viewModelScope.launch {
            try {
                val account = vm.dropboxAuth.completeCodePasteSignIn(
                    session = session,
                    pastedCode = code,
                    aliasLabel = aliasLabel,
                )
                onDropboxAccountConnected(account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm._state.update {
                    it.copy(
                        dropboxSigningIn = false,
                        dropboxAuthError = e.message ?: "Dropbox code verification failed",
                    )
                }
            }
        }
    }

    private fun onDropboxAccountConnected(account: DropboxAccount) {
        vm.dropbox.disconnect(account.accountId)
        vm.returnToSettingsSection = null
        vm._state.update {
            it.copy(
                dialog = null,
                dropboxSigningIn = false,
                dropboxAuthError = null,
                dropboxCodeSession = null,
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
        vm.toast(vm.str(R.string.toast_dropbox_connected, account.sidebarTitle))
    }

    fun signOutDropbox(accountId: String) {
        val acc = vm.dropboxStore.getAccount(accountId)
        val rootPath = "dropbox://$accountId"
        vm.dropboxStore.remove(accountId)
        vm.dropbox.disconnect(accountId)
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
            )
        }
        vm.refreshMounts()
        vm.toast(vm.str(R.string.toast_dropbox_signed_out, acc?.sidebarTitle ?: accountId))
    }

    fun refreshDropboxQuota(accountId: String) {
        vm.viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { vm.dropboxAuth.refreshAccountQuota(accountId) }.getOrNull()
            }
            vm.refreshMounts()
            if (updated != null) {
                vm.toast("${updated.sidebarTitle}: ${updated.sidebarSubtitle}")
            } else {
                vm.toast("Couldn't refresh Dropbox storage quota")
            }
        }
    }

    fun openInDropboxWeb(path: String) {
        vm.viewModelScope.launch {
            val url = withContext(Dispatchers.IO) {
                runCatching { vm.dropbox.resolveWebUrl(path) }.getOrNull()
            }
            if (!url.isNullOrBlank()) {
                vm.emit(UiEvent.OpenExternalUrl(url))
            } else {
                vm.toast("Couldn't resolve Dropbox web link")
            }
        }
    }
}
