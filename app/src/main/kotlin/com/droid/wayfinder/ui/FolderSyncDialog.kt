// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.droid.wayfinder.data.FolderSyncEngine
import com.droid.wayfinder.data.SyncActionType
import com.droid.wayfinder.data.SyncMode
import com.droid.wayfinder.data.SyncPlan
import com.droid.wayfinder.data.SyncProfile
import com.droid.wayfinder.data.SyncProfileStore
import com.droid.wayfinder.data.SyncProgress
import com.droid.wayfinder.data.SyncResult
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class SyncDialogScreen { Profiles, Create, Preview }

/**
 * One UI 9 Folder Sync & Backup dialog supporting saved sync pairs, One-Way Backup, One-Way Mirror,
 * Two-Way Sync, dry-run diff preview, and live progress execution.
 */
@Composable
fun FolderSyncDialog(
    initialSourcePath: String,
    onSyncCompleted: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme
    val extRoot = remember { Environment.getExternalStorageDirectory().absolutePath }

    var profiles by remember { mutableStateOf<List<SyncProfile>>(emptyList()) }
    var screen by remember { mutableStateOf(SyncDialogScreen.Profiles) }

    // Create / Edit state
    var formName by remember { mutableStateOf("") }
    var formSource by remember {
        val valid = File(initialSourcePath).isDirectory
        mutableStateOf(if (valid) initialSourcePath else "$extRoot/DCIM/Camera")
    }
    var formTarget by remember { mutableStateOf("$extRoot/Backups/Wayfinder") }
    var formMode by remember { mutableStateOf(SyncMode.Backup) }
    var formIgnoreHidden by remember { mutableStateOf(true) }
    var formError by remember { mutableStateOf<String?>(null) }

    // Preview & Execution state
    var activeProfile by remember { mutableStateOf<SyncProfile?>(null) }
    var planning by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<SyncPlan?>(null) }
    var planError by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<SyncProgress?>(null) }
    var lastResult by remember { mutableStateOf<SyncResult?>(null) }

    LaunchedEffect(Unit) {
        profiles = withContext(Dispatchers.IO) { SyncProfileStore.loadAll(ctx) }
    }

    fun openPreview(profile: SyncProfile, runImmediately: Boolean = false) {
        activeProfile = profile
        screen = SyncDialogScreen.Preview
        planning = true
        plan = null
        planError = null
        running = false
        progress = null
        lastResult = null
        scope.launch {
            val res = withContext(Dispatchers.IO) { FolderSyncEngine.buildPlan(profile) }
            planning = false
            res.fold(
                onSuccess = { p ->
                    plan = p
                    if (runImmediately && !p.isUpToDate) {
                        running = true
                        val exec = withContext(Dispatchers.IO) {
                            FolderSyncEngine.executePlan(profile, p) { prog -> progress = prog }
                        }
                        running = false
                        lastResult = exec
                        val updated = profile.copy(lastSyncMs = System.currentTimeMillis(), lastSummary = exec.summary)
                        profiles = withContext(Dispatchers.IO) { SyncProfileStore.upsert(ctx, updated) }
                        activeProfile = updated
                        onSyncCompleted()
                    }
                },
                onFailure = { e -> planError = e.message ?: "Could not scan folders" },
            )
        }
    }

    Dialog(
        onDismissRequest = { if (!running) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .heightIn(min = 380.dp, max = 720.dp),
            shape = OneUiShapes.Card,
            color = oneUi.surface,
            tonalElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (screen != SyncDialogScreen.Profiles && !running) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(oneUi.surfaceContainer)
                                .clickable { screen = SyncDialogScreen.Profiles },
                            contentAlignment = Alignment.Center,
                        ) {
                            OneUiIcon(OneUiIcons.Back, "Back", Modifier.size(18.dp), tint = oneUi.onSurface)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when (screen) {
                                SyncDialogScreen.Profiles -> "Folder Sync & Backup"
                                SyncDialogScreen.Create -> "New Sync Pair"
                                SyncDialogScreen.Preview -> activeProfile?.name ?: "Sync Preview"
                            },
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = oneUi.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when (screen) {
                                SyncDialogScreen.Profiles -> "One-Way Backup, Mirror & Two-Way Sync"
                                SyncDialogScreen.Create -> "Compare & sync local, SD, or USB folders"
                                SyncDialogScreen.Preview -> activeProfile?.mode?.label.orEmpty()
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = oneUi.onSurfaceVariant,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !running, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        OneUiIcon(OneUiIcons.Close, "Close", Modifier.size(18.dp), tint = oneUi.onSurfaceVariant)
                    }
                }

                HorizontalDivider(color = oneUi.divider)

                when (screen) {
                    SyncDialogScreen.Profiles -> {
                        if (profiles.isEmpty()) {
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(16.dp),
                                ) {
                                    OneUiIcon(OneUiIcons.Refresh, null, Modifier.size(44.dp), tint = cs.primary)
                                    Text(
                                        text = "No sync pairs yet",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = oneUi.onSurface,
                                    )
                                    Text(
                                        text = "Create a pair to back up Camera, Documents, or any folder with dry-run preview.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = oneUi.onSurfaceVariant,
                                    )
                                    Button(
                                        onClick = {
                                            formError = null
                                            screen = SyncDialogScreen.Create
                                        },
                                        shape = OneUiShapes.Capsule,
                                    ) {
                                        OneUiIcon(OneUiIcons.Add, null, Modifier.size(16.dp), tint = cs.onPrimary)
                                        Spacer(Modifier.size(6.dp))
                                        Text("New Sync Pair")
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(vertical = 4.dp),
                            ) {
                                items(profiles, key = { it.id }) { p ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(oneUi.surfaceContainer)
                                            .border(1.dp, oneUi.divider, RoundedCornerShape(18.dp))
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = p.name,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                color = oneUi.onSurface,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .clip(OneUiShapes.Capsule)
                                                    .background(cs.primary.copy(alpha = 0.16f))
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            ) {
                                                Text(p.mode.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = cs.primary)
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .clickable {
                                                        scope.launch {
                                                            profiles = withContext(Dispatchers.IO) { SyncProfileStore.delete(ctx, p.id) }
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                OneUiIcon(OneUiIcons.Trash, "Delete pair", Modifier.size(16.dp), tint = oneUi.onSurfaceVariant)
                                            }
                                        }
                                        Text(
                                            text = "${p.sourcePath.removePrefix(extRoot).ifEmpty { "/" }}  →  ${p.targetPath.removePrefix(extRoot).ifEmpty { "/" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = oneUi.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (p.lastSyncMs > 0L) {
                                            Text(
                                                text = "Last sync: ${formatDate(p.lastSyncMs)} · ${p.lastSummary}",
                                                fontSize = 11.sp,
                                                color = cs.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = { openPreview(p, runImmediately = false) },
                                                shape = OneUiShapes.Capsule,
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text("Preview")
                                            }
                                            Button(
                                                onClick = { openPreview(p, runImmediately = true) },
                                                shape = OneUiShapes.Capsule,
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text("Sync Now")
                                            }
                                        }
                                    }
                                }
                            }
                            Button(
                                onClick = {
                                    formError = null
                                    screen = SyncDialogScreen.Create
                                },
                                shape = OneUiShapes.Capsule,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                            ) {
                                OneUiIcon(OneUiIcons.Add, null, Modifier.size(18.dp), tint = cs.onPrimary)
                                Spacer(Modifier.size(6.dp))
                                Text("New Sync Pair", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    SyncDialogScreen.Create -> {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = formName,
                                onValueChange = { formName = it },
                                label = { Text("Sync pair name") },
                                placeholder = { Text("e.g. Camera → Backups") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            OutlinedTextField(
                                value = formSource,
                                onValueChange = { formSource = it; formError = null },
                                label = { Text("Source folder") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    "Camera" to "$extRoot/DCIM/Camera",
                                    "Documents" to "$extRoot/Documents",
                                    "Download" to "$extRoot/Download",
                                    "Pictures" to "$extRoot/Pictures",
                                ).forEach { (lbl, path) ->
                                    SyncQuickChip(lbl, selected = formSource == path) { formSource = path }
                                }
                            }

                            OutlinedTextField(
                                value = formTarget,
                                onValueChange = { formTarget = it; formError = null },
                                label = { Text("Destination folder") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    "Backups" to "$extRoot/Backups/Wayfinder",
                                    "Docs Backup" to "$extRoot/Backups/Documents",
                                    "Photos Backup" to "$extRoot/Backups/Camera",
                                ).forEach { (lbl, path) ->
                                    SyncQuickChip(lbl, selected = formTarget == path) { formTarget = path }
                                }
                            }

                            Text("Sync Mode", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = oneUi.onSurface)
                            SyncMode.entries.forEach { m ->
                                val sel = m == formMode
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (sel) cs.primary.copy(alpha = 0.14f) else oneUi.surfaceContainer)
                                        .border(1.dp, if (sel) cs.primary else oneUi.divider, RoundedCornerShape(14.dp))
                                        .clickable { formMode = m }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(m.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (sel) cs.primary else oneUi.onSurface)
                                        Text(m.shortDesc, fontSize = 11.sp, color = oneUi.onSurfaceVariant)
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Ignore hidden files (.dot)", style = MaterialTheme.typography.bodyMedium, color = oneUi.onSurface, modifier = Modifier.weight(1f))
                                Switch(checked = formIgnoreHidden, onCheckedChange = { formIgnoreHidden = it })
                            }

                            if (formError != null) {
                                Text(formError!!, color = oneUi.negative, style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { screen = SyncDialogScreen.Profiles },
                                shape = OneUiShapes.Capsule,
                                modifier = Modifier.weight(1f),
                            ) { Text("Cancel") }
                            Button(
                                onClick = {
                                    val src = formSource.trim()
                                    val dst = formTarget.trim()
                                    if (!File(src).isDirectory) {
                                        formError = "Source folder does not exist."
                                        return@Button
                                    }
                                    if (dst.isBlank()) {
                                        formError = "Destination folder is required."
                                        return@Button
                                    }
                                    val title = formName.trim().ifEmpty {
                                        "${File(src).name} → ${File(dst).name}"
                                    }
                                    val newProfile = SyncProfile(
                                        name = title,
                                        sourcePath = src,
                                        targetPath = dst,
                                        mode = formMode,
                                        ignoreHidden = formIgnoreHidden,
                                    )
                                    scope.launch {
                                        profiles = withContext(Dispatchers.IO) { SyncProfileStore.upsert(ctx, newProfile) }
                                        openPreview(newProfile, runImmediately = false)
                                    }
                                },
                                shape = OneUiShapes.Capsule,
                                modifier = Modifier.weight(1f),
                            ) { Text("Save & Preview") }
                        }
                    }

                    SyncDialogScreen.Preview -> {
                        val curProfile = activeProfile
                        when {
                            planning -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator()
                                    Text("Comparing folders…", style = MaterialTheme.typography.bodyMedium, color = oneUi.onSurfaceVariant)
                                }
                            }
                            planError != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(planError!!, color = oneUi.negative, style = MaterialTheme.typography.bodyMedium)
                            }
                            plan != null -> {
                                val p = plan!!
                                // Summary chips
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    val totalCopies = p.copyToTargetCount + p.copyToSourceCount
                                    SyncStatBadge("Copy: $totalCopies (${formatSize(p.totalCopyBytes)})", cs.primary)
                                    if (p.deleteCount > 0) SyncStatBadge("Remove: ${p.deleteCount}", oneUi.negative)
                                    SyncStatBadge("Unchanged: ${p.unchangedCount}", oneUi.onSurfaceVariant)
                                }

                                if (running && progress != null) {
                                    val pr = progress!!
                                    val frac = if (pr.total > 0) pr.done.toFloat() / pr.total.toFloat() else 0f
                                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                                        Text(
                                            text = "Syncing ${pr.done}/${pr.total}: ${pr.currentFile}",
                                            fontSize = 11.sp,
                                            color = oneUi.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                if (lastResult != null) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = cs.primary.copy(alpha = 0.14f),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = "✓  ${lastResult!!.summary}",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = cs.primary,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        )
                                    }
                                }

                                if (p.isUpToDate) {
                                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        Text("Folders are already up to date.", style = MaterialTheme.typography.bodyLarge, color = oneUi.onSurfaceVariant)
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        items(p.items.take(300), key = { "${it.action}_${it.relativePath}" }) { item ->
                                            val badgeColor = when (item.action) {
                                                SyncActionType.CopyToTarget -> cs.primary
                                                SyncActionType.CopyToSource -> Color(0xFF19A97E)
                                                SyncActionType.DeleteFromTarget -> oneUi.negative
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(oneUi.surfaceContainer)
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(item.action.badge, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = badgeColor)
                                                Text(
                                                    text = item.relativePath,
                                                    fontSize = 12.sp,
                                                    color = oneUi.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(formatSize(item.sizeBytes), fontSize = 11.sp, color = oneUi.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }

                                if (lastResult == null && !p.isUpToDate && curProfile != null) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        OutlinedButton(
                                            onClick = { screen = SyncDialogScreen.Profiles },
                                            enabled = !running,
                                            shape = OneUiShapes.Capsule,
                                            modifier = Modifier.weight(1f),
                                        ) { Text("Cancel") }
                                        Button(
                                            onClick = {
                                                running = true
                                                scope.launch {
                                                    val exec = withContext(Dispatchers.IO) {
                                                        FolderSyncEngine.executePlan(curProfile, p) { prog -> progress = prog }
                                                    }
                                                    running = false
                                                    lastResult = exec
                                                    val updated = curProfile.copy(lastSyncMs = System.currentTimeMillis(), lastSummary = exec.summary)
                                                    profiles = withContext(Dispatchers.IO) { SyncProfileStore.upsert(ctx, updated) }
                                                    activeProfile = updated
                                                    onSyncCompleted()
                                                }
                                            },
                                            enabled = !running,
                                            shape = OneUiShapes.Capsule,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(if (running) "Syncing…" else "Run Sync") }
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = { screen = SyncDialogScreen.Profiles },
                                        enabled = !running,
                                        shape = OneUiShapes.Capsule,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Done") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncQuickChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val oneUi = OneUi.colors
    Box(
        modifier = Modifier
            .clip(OneUiShapes.Capsule)
            .background(if (selected) cs.primary.copy(alpha = 0.16f) else oneUi.surfaceContainer)
            .border(1.dp, if (selected) cs.primary else oneUi.divider, OneUiShapes.Capsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (selected) cs.primary else oneUi.onSurfaceVariant)
    }
}

@Composable
private fun SyncStatBadge(label: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(OneUiShapes.Capsule)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}
