// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.data.PluginKind
import com.droid.wayfinder.data.WayfinderPluginInfo
import com.droid.wayfinder.data.WayfinderPluginRegistry
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes

/**
 * Unified Software Update card (shown in both Settings → Plugins and Settings → System & about)
 * that checks GitHub Releases for both the main Wayfinder app and all registered plugins.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoftwareUpdateCard(
    vm: BrowserViewModel,
    s: AppState,
) {
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val installedVer = remember(ctx) {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: "3.7"
    }
    val report = s.updateReport

    Text(
        text = "Software & Plugin Updates",
        style = OneUi.type.sectionLabel,
        color = oneUi.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp),
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = OneUiShapes.Card,
        color = oneUi.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(OneUiShapes.TileSmall)
                        .background(oneUi.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.Refresh, null, Modifier.size(20.dp), tint = oneUi.accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Wayfinder & Plugins", style = OneUi.type.listPrimary, fontWeight = FontWeight.SemiBold)
                    val summary = when {
                        s.checkingUpdates -> "Checking…"
                        s.updateError != null -> "Check failed: ${s.updateError}"
                        report == null -> "Version $installedVer"
                        report.appUpdateAvailable && report.externalUpdatesAvailable > 0 ->
                            "v${report.appLatestVersion} + ${report.externalUpdatesAvailable} plugin update(s)"
                        report.appUpdateAvailable ->
                            "Version ${report.appLatestVersion} available"
                        report.externalUpdatesAvailable > 0 ->
                            "${report.externalUpdatesAvailable} plugin update(s) available"
                        else -> "Up to date (v${report.appInstalledVersion})"
                    }
                    Text(
                        text = summary,
                        style = OneUi.type.listSecondary,
                        color = when {
                            s.updateError != null -> oneUi.negative
                            report != null && report.totalUpdatesAvailable > 0 -> cs.primary
                            report != null -> oneUi.positive
                            else -> oneUi.onSurfaceVariant
                        },
                    )
                }
                FilledTonalButton(
                    onClick = { vm.checkAllUpdates() },
                    enabled = !s.checkingUpdates,
                    shape = OneUiShapes.Capsule,
                ) {
                    if (s.checkingUpdates) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Checking…")
                    } else {
                        Text("Check for updates")
                    }
                }
            }

            if (report != null) {
                HorizontalDivider(color = oneUi.divider)
                // Main App Row (bundled plugins update together with Wayfinder)
                UpdateStatusRow(
                    title = "Wayfinder",
                    subtitle = if (report.appUpdateAvailable) {
                        "v${report.appInstalledVersion} → v${report.appLatestVersion} · Includes built-in plugins"
                    } else {
                        "v${report.appInstalledVersion} · Up to date (built-in plugins included)"
                    },
                    updateAvailable = report.appUpdateAvailable,
                    onUpdate = report.appRelease?.takeIf { report.appUpdateAvailable }?.let { rel ->
                        { vm.downloadAndInstallUpdate(rel) }
                    },
                )
                // Only show separate update rows for standalone external plugin APKs
                report.externalPluginUpdates.forEach { p ->
                    HorizontalDivider(color = oneUi.divider)
                    UpdateStatusRow(
                        title = p.name,
                        subtitle = p.note ?: if (p.updateAvailable) {
                            "v${p.installedVersion} → v${p.latestVersion}"
                        } else {
                            "v${p.installedVersion} · Up to date"
                        },
                        updateAvailable = p.updateAvailable,
                        onUpdate = p.release?.takeIf { p.updateAvailable }?.let { rel ->
                            { vm.downloadAndInstallUpdate(rel) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateStatusRow(
    title: String,
    subtitle: String,
    updateAvailable: Boolean,
    onUpdate: (() -> Unit)?,
) {
    val oneUi = OneUi.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = OneUi.type.body, fontWeight = FontWeight.Medium, color = oneUi.onSurface)
            Text(
                text = subtitle,
                style = OneUi.type.caption,
                color = if (updateAvailable) MaterialTheme.colorScheme.primary else oneUi.positive,
            )
        }
        if (updateAvailable && onUpdate != null) {
            FilledTonalButton(onClick = onUpdate, shape = OneUiShapes.Capsule) {
                Text("Update")
            }
        } else {
            Box(
                modifier = Modifier
                    .clip(OneUiShapes.Capsule)
                    .background(oneUi.positive.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text("Up to date", style = OneUi.type.caption, color = oneUi.positive, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/**
 * Dedicated Settings → Plugins page listing all installed built-in and external Wayfinder plugins
 * with enable/disable toggles, launch actions, version badges, and unified update checking.
 */
@Composable
fun PluginsSettingsSection(vm: BrowserViewModel, s: AppState) {
    val ctx = LocalContext.current
    val oneUi = OneUi.colors
    val allPlugins = remember(ctx) { WayfinderPluginRegistry.listPlugins(ctx) }
    val plugins = remember(allPlugins, s.developerMode) {
        if (s.developerMode) allPlugins
        else allPlugins.filter {
            it.id != WayfinderPluginRegistry.ID_TERMINAL &&
                it.id != WayfinderPluginRegistry.ID_PRIVILEGED
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Unified Update Checker for Main App + Plugins
        SoftwareUpdateCard(vm = vm, s = s)

        // 2. Installed Plugins List
        Text(
            text = "Installed Plugins (${plugins.size})",
            style = OneUi.type.sectionLabel,
            color = oneUi.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = OneUiShapes.Card,
            color = oneUi.surface,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.fillMaxWidth()) {
                plugins.forEachIndexed { idx, plugin ->
                    if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = oneUi.divider)
                    PluginRow(vm = vm, s = s, plugin = plugin)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginRow(
    vm: BrowserViewModel,
    s: AppState,
    plugin: WayfinderPluginInfo,
) {
    val ctx = LocalContext.current
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme

    val enabled = when (plugin.id) {
        WayfinderPluginRegistry.ID_NOTEPAD -> s.notepadPluginEnabled
        WayfinderPluginRegistry.ID_PHOTO_VIEWER -> s.photoViewerPluginEnabled
        WayfinderPluginRegistry.ID_VIDEO_PLAYER -> s.videoPlayerPluginEnabled
        WayfinderPluginRegistry.ID_PRIVILEGED -> s.privilegedEnabled
        else -> true
    }

    val iconRes = when (plugin.id) {
        WayfinderPluginRegistry.ID_NOTEPAD -> OneUiIcons.Document
        WayfinderPluginRegistry.ID_PHOTO_VIEWER -> OneUiIcons.Gallery
        WayfinderPluginRegistry.ID_VIDEO_PLAYER -> OneUiIcons.Video
        WayfinderPluginRegistry.ID_STORAGE_ANALYZER -> OneUiIcons.Storage
        WayfinderPluginRegistry.ID_PRIVILEGED -> OneUiIcons.Connections
        else -> OneUiIcons.Settings
    }

    val updateEntry = s.updateReport?.pluginUpdates?.firstOrNull { it.pluginId == plugin.id && !it.isBundled }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(OneUiShapes.TileSmall)
                    .background(if (enabled) cs.primary.copy(alpha = 0.12f) else oneUi.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                OneUiIcon(
                    resId = iconRes,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (enabled) cs.primary else oneUi.onSurfaceVariant,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = plugin.name,
                        style = OneUi.type.listPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                    )
                    if (s.developerMode || plugin.kind == PluginKind.External) {
                        Box(
                            modifier = Modifier
                                .clip(OneUiShapes.Capsule)
                                .background(oneUi.surfaceContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "v${plugin.version}",
                                style = OneUi.type.caption,
                                color = oneUi.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (updateEntry?.updateAvailable == true) {
                        Box(
                            modifier = Modifier
                                .clip(OneUiShapes.Capsule)
                                .background(cs.primary.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Update v${updateEntry.latestVersion}",
                                style = OneUi.type.caption,
                                color = cs.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                val conciseDescription = when (plugin.id) {
                    WayfinderPluginRegistry.ID_NOTEPAD -> "Notes, text & Markdown editor"
                    WayfinderPluginRegistry.ID_PHOTO_VIEWER -> "Photo & RAW editor"
                    WayfinderPluginRegistry.ID_VIDEO_PLAYER -> "Built-in video player"
                    WayfinderPluginRegistry.ID_STORAGE_ANALYZER -> "Disk usage & large files"
                    WayfinderPluginRegistry.ID_TERMINAL -> "Local & SSH terminal"
                    WayfinderPluginRegistry.ID_PRIVILEGED -> "Shizuku & Root access"
                    else -> plugin.description
                }
                Text(
                    text = if (s.developerMode) plugin.description else conciseDescription,
                    style = OneUi.type.listSecondary,
                    color = oneUi.onSurfaceVariant,
                )
            }
            if (plugin.toggleable) {
                Switch(
                    checked = enabled,
                    onCheckedChange = { checked ->
                        when (plugin.id) {
                            WayfinderPluginRegistry.ID_NOTEPAD -> vm.setNotepadPluginEnabled(checked)
                            WayfinderPluginRegistry.ID_PHOTO_VIEWER -> vm.setPhotoViewerPluginEnabled(checked)
                            WayfinderPluginRegistry.ID_VIDEO_PLAYER -> vm.setVideoPlayerPluginEnabled(checked)
                            WayfinderPluginRegistry.ID_PRIVILEGED -> vm.setPrivilegedEnabled(checked)
                        }
                    },
                )
            }
        }

        if (plugin.launchable || updateEntry?.updateAvailable == true) {
            Row(
                modifier = Modifier.padding(start = 50.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (plugin.launchable) {
                    OutlinedButton(
                        enabled = enabled,
                        shape = OneUiShapes.Capsule,
                        onClick = {
                            when (plugin.id) {
                                WayfinderPluginRegistry.ID_NOTEPAD -> { vm.closeSettings(); vm.launchNotepad(null) }
                                WayfinderPluginRegistry.ID_PHOTO_VIEWER -> {
                                    vm.closeSettings()
                                    ctx.startActivity(
                                        android.content.Intent(ctx, com.droid.wayfinder.PhotoViewerActivity::class.java)
                                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                WayfinderPluginRegistry.ID_TERMINAL -> { vm.closeSettings(); vm.toggleTerminal() }
                                WayfinderPluginRegistry.ID_STORAGE_ANALYZER -> { vm.closeSettings(); vm.openStorageAnalyzer() }
                                else -> plugin.packageName?.let { pkg ->
                                    ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it) }
                                }
                            }
                        },
                    ) {
                        Text(
                            when (plugin.id) {
                                WayfinderPluginRegistry.ID_NOTEPAD -> "Open Notepad"
                                WayfinderPluginRegistry.ID_PHOTO_VIEWER -> "Open RAW Studio"
                                else -> "Open"
                            },
                        )
                    }
                }
                if (updateEntry?.updateAvailable == true && updateEntry.release != null) {
                    FilledTonalButton(
                        shape = OneUiShapes.Capsule,
                        onClick = { vm.downloadAndInstallUpdate(updateEntry.release) },
                    ) {
                        Text("Update plugin")
                    }
                }
            }
        }
    }
}
