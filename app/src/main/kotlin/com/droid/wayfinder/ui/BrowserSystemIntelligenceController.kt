// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.lifecycle.viewModelScope
import com.droid.wayfinder.data.SystemIntelligenceBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates permission prompting and file description syncing with the companion
 * **System Intelligence** app (`com.nessuno6.systemintelligence`).
 */
internal class BrowserSystemIntelligenceController(private val vm: BrowserViewModel) {

    private var syncJob: Job? = null

    fun cancelJobs() {
        syncJob?.cancel()
        syncJob = null
    }

    /** Prompts for `ACCESS_INDEXED_FILES` once automatically on launch if System Intelligence is installed. */
    fun maybePromptOnStartup() {
        if (vm.picker != null || vm.secondaryWindow) return
        val installed = SystemIntelligenceBridge.isInstalled(vm.app)
        val granted = installed && SystemIntelligenceBridge.hasPermission(vm.app)
        vm._state.update {
            it.copy(
                systemIntelligenceInstalled = installed,
                systemIntelligencePermissionGranted = granted,
            )
        }
        if (installed && !granted && !vm.settings.promptedSystemIntelligencePermission) {
            vm.settings.promptedSystemIntelligencePermission = true
            vm.emit(UiEvent.RequestSystemIntelligencePermission)
        } else if (granted) {
            refreshDescriptions()
        }
    }

    fun requestPermission() {
        vm.settings.promptedSystemIntelligencePermission = true
        vm.emit(UiEvent.RequestSystemIntelligencePermission)
    }

    fun onPermissionResult(granted: Boolean) {
        val installed = SystemIntelligenceBridge.isInstalled(vm.app)
        val effectiveGranted = installed && (granted || SystemIntelligenceBridge.hasPermission(vm.app))
        vm._state.update {
            it.copy(
                systemIntelligenceInstalled = installed,
                systemIntelligencePermissionGranted = effectiveGranted,
                systemIntelligenceAccessLocked = if (!effectiveGranted) false else it.systemIntelligenceAccessLocked,
                systemIntelligenceDescriptions = if (!effectiveGranted) emptyMap() else it.systemIntelligenceDescriptions,
            )
        }
        if (effectiveGranted) {
            refreshDescriptions(notifyIfLocked = true)
        }
    }

    fun openCompanionApp() {
        if (!SystemIntelligenceBridge.launchCompanionApp(vm.app)) {
            vm.toast("System Intelligence app is not installed")
        }
    }

    fun refreshDescriptions(notifyIfLocked: Boolean = false) {
        syncJob?.cancel()
        syncJob = vm.viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { SystemIntelligenceBridge.queryStatus(vm.app) }
            if (!status.installed || !status.permissionGranted) {
                vm._state.update {
                    it.copy(
                        systemIntelligenceInstalled = status.installed,
                        systemIntelligencePermissionGranted = status.permissionGranted,
                        systemIntelligenceAccessLocked = false,
                        systemIntelligenceTotalItems = 0,
                        systemIntelligenceDescriptions = emptyMap(),
                    )
                }
                return@launch
            }
            if (status.accessLocked) {
                vm._state.update {
                    it.copy(
                        systemIntelligenceInstalled = true,
                        systemIntelligencePermissionGranted = true,
                        systemIntelligenceAccessLocked = true,
                        systemIntelligenceTotalItems = 0,
                        systemIntelligenceDescriptions = emptyMap(),
                    )
                }
                if (notifyIfLocked) {
                    vm.toast("Approve Wayfinder in System Intelligence to show file descriptions")
                }
                return@launch
            }

            val fetched = withContext(Dispatchers.IO) {
                SystemIntelligenceBridge.fetchDescriptions(vm.app, vm.primary)
            }
            vm._state.update {
                it.copy(
                    systemIntelligenceInstalled = true,
                    systemIntelligencePermissionGranted = true,
                    systemIntelligenceAccessLocked = fetched.accessLocked,
                    systemIntelligenceTotalItems = status.totalIndexedItems,
                    systemIntelligenceDescriptions = fetched.descriptions,
                )
            }
            if (fetched.accessLocked && notifyIfLocked) {
                vm.toast("Approve Wayfinder in System Intelligence to show file descriptions")
            }
        }
    }

    /**
     * Requests a single file's description on-demand via System Intelligence's `/describe`
     * ContentProvider endpoint (useful for older files not in the initial recent batch).
     */
    fun ensureFileDescription(path: String) {
        val st = vm._state.value
        if (!st.systemIntelligencePermissionGranted || st.systemIntelligenceAccessLocked) return
        if (path in st.systemIntelligenceDescriptions) return
        vm.viewModelScope.launch {
            val desc = withContext(Dispatchers.IO) {
                SystemIntelligenceBridge.describeFile(vm.app, path, vm.primary, preferAi = true)
            } ?: return@launch
            vm._state.update { cur ->
                if (path in cur.systemIntelligenceDescriptions) cur
                else cur.copy(systemIntelligenceDescriptions = cur.systemIntelligenceDescriptions + (path to desc))
            }
        }
    }
}
