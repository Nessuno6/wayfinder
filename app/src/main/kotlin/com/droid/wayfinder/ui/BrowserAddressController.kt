// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.DirectoryIndex
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.PickerMode
import com.droid.wayfinder.data.Protocol
import com.droid.wayfinder.data.RemoteUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manages address bar validation, UNC/network bare-host fallback, and `Enter` / IME Go submission. */
internal class BrowserAddressController(private val vm: BrowserViewModel) {

    private fun isLocalTargetAllowedForAddress(
        target: String,
        rootPathsSnap: Collection<String>,
        pickerMode: PickerMode? = vm._state.value.picker?.mode,
    ): Boolean {
        if (!DirectoryIndex.isAllowedForPicker(target, pickerMode)) return false
        val localPart = FsPath.normalize(FsPath.zipSplit(target)?.first ?: target)
        if (!FsPath.isLocal(localPart)) return true
        if (!vm.isWithinKnownRoots(localPart, rootPathsSnap)) return false
        if (vm.isUnsafeLocalAddressTarget(target, rootPathsSnap)) return false
        if ((pickerMode == PickerMode.OpenTree || pickerMode == PickerMode.CreateDocument) &&
            vm.navCtl.archiveTarget(target) != null
        ) {
            return false
        }
        return true
    }

    fun navigateValidatedFromAddress(target: String, rootPathsSnap: List<String>) {
        val pickerMode = vm._state.value.picker?.mode
        if (!DirectoryIndex.isAllowedForPicker(target, pickerMode)) {
            vm.toast("Can't open this location")
            vm.setAddressEditing(false)
            return
        }
        if (!FsPath.isLocal(target)) {
            vm.navigate(target)
            return
        }
        val localPart = FsPath.normalize(FsPath.zipSplit(target)?.first ?: target)
        if (vm.isLexicalPrivateLocalPath(localPart) || !vm.isWithinKnownRoots(localPart, rootPathsSnap)) {
            vm.toast("Can't open this location")
            vm.setAddressEditing(false)
            return
        }
        vm.viewModelScope.launch {
            val allowed = withContext(Dispatchers.IO) {
                isLocalTargetAllowedForAddress(target, rootPathsSnap, pickerMode)
            }
            if (allowed) {
                vm.navigate(target)
            } else {
                vm.toast("Can't open this location")
                vm.setAddressEditing(false)
            }
        }
    }

    private fun isExplicitUncAddress(trimmed: String): Boolean {
        val rest = when {
            trimmed.startsWith("\\\\") -> trimmed.removePrefix("\\\\")
            trimmed.startsWith("//") -> trimmed.removePrefix("//")
            else -> return false
        }
        if (rest.isEmpty() || rest[0] == '/' || rest[0] == '\\') return false
        val auth = rest.substringBefore('/').substringBefore('\\')
        return auth.isNotEmpty() && auth != "." && auth != ".."
    }

    private fun isStrictlyLocalOrRestrictedAddressInput(trimmed: String, s: AppState): Boolean {
        if (isExplicitUncAddress(trimmed) || BrowserViewModel.ADDRESS_SCHEME_REGEX.containsMatchIn(trimmed)) return false
        if (trimmed.startsWith("/") || trimmed.startsWith("~") || trimmed.startsWith("\\")) return true
        val slashNorm = trimmed.replace('\\', '/')
        val rawSegs = slashNorm.split('/').filter { it.isNotEmpty() }
        if (rawSegs.any { it == "." || it == ".." || it == ".Wayfinder-Trash" }) return true
        if (DirectoryIndex.hasRestrictedAndroidAppSegment("/" + rawSegs.joinToString("/"))) return true
        if (slashNorm.equals("phone", ignoreCase = true) || slashNorm.startsWith("phone/", ignoreCase = true)) return true
        return s.rootLabels.values.any { label ->
            label.isNotBlank() && (
                slashNorm.equals(label, ignoreCase = true) ||
                    slashNorm.startsWith("$label/", ignoreCase = true)
                )
        }
    }

    private fun canBareInputFallbackToNetwork(trimmed: String, s: AppState, topLevelLocalExists: Boolean): Boolean {
        if (topLevelLocalExists) return false
        val firstSeg = trimmed.replace('\\', '/').substringBefore('/').trim()
        if (firstSeg.isEmpty() || firstSeg == "." || firstSeg == "..") return false
        if (firstSeg.equals("localhost", ignoreCase = true)) return true
        if (firstSeg.any { it == ':' || it == '@' || it == '[' || it == ']' }) return true
        if (!firstSeg.startsWith('.') && !firstSeg.endsWith('.') && !firstSeg.contains("..") && firstSeg.contains('.')) {
            return true
        }
        if (vm.networkCtl.recentHosts.any { h ->
                h.equals(firstSeg, ignoreCase = true) ||
                    RemoteUri.splitAuthority(h, Protocol.SMB.defaultPort).first.equals(firstSeg, ignoreCase = true)
            }
        ) {
            return true
        }
        if (s.savedServers.any { sv ->
                sv.host.equals(firstSeg, ignoreCase = true) ||
                    sv.address.authority.equals(firstSeg, ignoreCase = true)
            }
        ) {
            return true
        }
        if (s.mounts.any { m ->
                !m.saf && RemoteUri.rootOf(m.path)?.substringAfter("://")?.let { auth ->
                    auth.equals(firstSeg, ignoreCase = true) ||
                        RemoteUri.splitAuthority(auth, Protocol.SMB.defaultPort).first.equals(firstSeg, ignoreCase = true)
                } == true
            }
        ) {
            return true
        }
        return s.network.any { e ->
            e.path.startsWith("smb://") && e.path.removePrefix("smb://").substringBefore('/').let { auth ->
                auth.isNotEmpty() && (
                    auth.equals(firstSeg, ignoreCase = true) ||
                        RemoteUri.splitAuthority(auth, Protocol.SMB.defaultPort).first.equals(firstSeg, ignoreCase = true)
                    )
            }
        }
    }

    /**
     * Submits the address bar on `Enter` / IME `Go`.
     * Navigates immediately to [suggestionPath] when highlighted, while still honoring exact existing paths
     * when the user hasn't explicitly arrow-selected a lower suggestion.
     */
    fun submitAddressInput(rawInput: String, suggestionPath: String?, userPickedSuggestion: Boolean) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            vm.setAddressEditing(false)
            return
        }
        val sNow = vm._state.value
        val pickerMode = sNow.picker?.mode
        val rootPathsSnap = vm.allKnownRootPaths(sNow)
        if (userPickedSuggestion && suggestionPath != null) {
            navigateValidatedFromAddress(suggestionPath, rootPathsSnap)
            return
        }
        if (suggestionPath != null) {
            val direct = resolveAddress(trimmed, sNow)
            if (direct == null || FsPath.normalize(direct) == FsPath.normalize(suggestionPath)) {
                navigateValidatedFromAddress(suggestionPath, rootPathsSnap)
                return
            }
            if (FsPath.isVirtual(direct)) {
                navigateValidatedFromAddress(direct, rootPathsSnap)
                return
            }
            vm.viewModelScope.launch {
                val chosen = withContext(Dispatchers.IO) {
                    val directOk = isLocalTargetAllowedForAddress(direct, rootPathsSnap, pickerMode) &&
                        runCatching { vm.repo.fs(direct).exists(direct) }.getOrDefault(false)
                    if (directOk) direct
                    else if (isLocalTargetAllowedForAddress(suggestionPath, rootPathsSnap, pickerMode)) suggestionPath
                    else null
                }
                if (chosen != null) {
                    vm.navigate(chosen)
                } else {
                    vm.toast("Can't open this location")
                    vm.setAddressEditing(false)
                }
            }
            return
        }
        val explicit = resolveAddress(trimmed, sNow, allowPrimaryRelativeFallback = false)
        if (explicit != null) {
            navigateValidatedFromAddress(explicit, rootPathsSnap)
            return
        }
        if (isStrictlyLocalOrRestrictedAddressInput(trimmed, sNow)) {
            vm.toast("Can't open this location")
            vm.setAddressEditing(false)
            return
        }
        val relCandidate = resolveAddress(trimmed, sNow, allowPrimaryRelativeFallback = true)
        if (relCandidate != null) {
            val localPart = FsPath.normalize(FsPath.zipSplit(relCandidate)?.first ?: relCandidate)
            if (!DirectoryIndex.isAllowedForPicker(relCandidate, pickerMode) ||
                (FsPath.isLocal(localPart) &&
                    (vm.isLexicalPrivateLocalPath(localPart) || !vm.isWithinKnownRoots(localPart, rootPathsSnap)))
            ) {
                vm.toast("Can't open this location")
                vm.setAddressEditing(false)
                return
            }
            val primaryRoot = sNow.primaryRootPath
            val firstSeg = trimmed.replace('\\', '/').substringBefore('/').trim()
            vm.viewModelScope.launch {
                val (status, topLevelExists) = withContext(Dispatchers.IO) {
                    if (!isLocalTargetAllowedForAddress(relCandidate, rootPathsSnap, pickerMode)) {
                        -1 to false
                    } else if (runCatching { vm.repo.fs(relCandidate).exists(relCandidate) }.getOrDefault(false)) {
                        1 to true
                    } else {
                        val topExists = primaryRoot != null && FsPath.isSafeName(firstSeg) &&
                            runCatching { vm.repo.fs("$primaryRoot/$firstSeg").exists("$primaryRoot/$firstSeg") }.getOrDefault(false)
                        0 to topExists
                    }
                }
                when (status) {
                    1 -> vm.navigate(relCandidate)
                    -1 -> {
                        vm.toast("Can't open this location")
                        vm.setAddressEditing(false)
                    }
                    else -> {
                        if (canBareInputFallbackToNetwork(trimmed, vm._state.value, topLevelExists)) {
                            if (!vm.openAddress(trimmed)) {
                                vm.setAddressEditing(false)
                            }
                        } else {
                            vm.toast("Can't open this location")
                            vm.setAddressEditing(false)
                        }
                    }
                }
            }
            return
        }
        if (isExplicitUncAddress(trimmed) || BrowserViewModel.ADDRESS_SCHEME_REGEX.containsMatchIn(trimmed)) {
            if (!vm.openAddress(trimmed)) {
                vm.setAddressEditing(false)
            }
            return
        }
        val primaryRoot = sNow.primaryRootPath
        val firstSeg = trimmed.replace('\\', '/').substringBefore('/').trim()
        vm.viewModelScope.launch {
            val topLevelExists = withContext(Dispatchers.IO) {
                primaryRoot != null && FsPath.isSafeName(firstSeg) &&
                    runCatching { vm.repo.fs("$primaryRoot/$firstSeg").exists("$primaryRoot/$firstSeg") }.getOrDefault(false)
            }
            if (canBareInputFallbackToNetwork(trimmed, vm._state.value, topLevelExists)) {
                if (!vm.openAddress(trimmed)) {
                    vm.setAddressEditing(false)
                }
            } else {
                vm.toast("Can't open this location")
                vm.setAddressEditing(false)
            }
        }
    }
}
