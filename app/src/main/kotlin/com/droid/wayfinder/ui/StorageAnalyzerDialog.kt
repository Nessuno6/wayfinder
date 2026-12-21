// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.painterResource
import com.droid.wayfinder.R
import com.droid.wayfinder.data.DuplicateFinder
import com.droid.wayfinder.data.DuplicateScanResult
import com.droid.wayfinder.data.StorageAnalyzer
import com.droid.wayfinder.data.StorageCategory
import com.droid.wayfinder.data.StorageReport
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.RecoilKind
import com.droid.wayfinder.ui.theme.recoilClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun categoryColor(cat: StorageCategory): Color = when (cat) {
    StorageCategory.Video -> Color(0xFFE53935)
    StorageCategory.Image -> Color(0xFFFB8C00)
    StorageCategory.Audio -> Color(0xFF8E24AA)
    StorageCategory.Document -> Color(0xFF1E88E5)
    StorageCategory.Archive -> Color(0xFF00897B)
    StorageCategory.Code -> Color(0xFF43A047)
    StorageCategory.Apk -> Color(0xFF3949AB)
    StorageCategory.Other -> Color(0xFF757575)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StorageAnalyzerDialog(
    rootPath: String,
    displayPath: String,
    onNavigate: (String) -> Unit,
    onRevealFile: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var report by remember(rootPath) { mutableStateOf(StorageReport(rootPath = rootPath, scanning = true)) }
    var dupResult by remember(rootPath) { mutableStateOf<DuplicateScanResult?>(null) }
    var dupStatusMsg by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) } // 0 = Folders, 1 = Largest Files, 2 = Duplicates

    LaunchedEffect(rootPath) {
        withContext(Dispatchers.IO) {
            StorageAnalyzer.analyzeLocal(rootPath) { progress ->
                report = progress
            }
        }
    }

    LaunchedEffect(tab, rootPath) {
        if (tab == 2 && dupResult == null) {
            dupResult = DuplicateScanResult(scanning = true)
            withContext(Dispatchers.IO) {
                dupResult = DuplicateFinder.findDuplicates(rootPath) { prog -> dupResult = prog }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = com.droid.wayfinder.ui.theme.rememberDevicePopupShape(),
        containerColor = OneUi.colors.surface,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 680.dp).fillMaxWidth(),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.PieChart, null, Modifier.size(22.dp), tint = OneUi.colors.accent)
                Column(Modifier.weight(1f)) {
                    Text("Storage Analyzer", style = OneUi.type.subpageTitle)
                    Text(
                        displayPath,
                        style = OneUi.type.caption,
                        color = OneUi.colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (report.scanning) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = OneUi.colors.accent)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Summary stats
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Total: ${formatSize(report.totalBytes)}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        "${report.fileCount} files • ${report.dirCount} folders",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }

                // Stacked category bar
                val sortedCats = report.byCategory.entries.filter { it.value > 0L }.sortedByDescending { it.value }
                if (report.totalBytes > 0L && sortedCats.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(cs.surfaceVariant),
                    ) {
                        sortedCats.forEach { (cat, bytes) ->
                            val frac = (bytes.toFloat() / report.totalBytes.toFloat()).coerceAtLeast(0.01f)
                            Box(Modifier.weight(frac).fillMaxHeight().background(categoryColor(cat)))
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        sortedCats.forEach { (cat, bytes) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(categoryColor(cat)))
                                Text(
                                    "${cat.label}: ${formatSize(bytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // View switch capsule chips (One UI 9)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        shape = OneUiShapes.Capsule,
                        label = { Text("Top Folders", maxLines = 1, softWrap = false) },
                    )
                    FilterChip(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        shape = OneUiShapes.Capsule,
                        label = { Text("Largest Files", maxLines = 1, softWrap = false) },
                    )
                    FilterChip(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        shape = OneUiShapes.Capsule,
                        label = { Text("Duplicates", maxLines = 1, softWrap = false) },
                    )
                }

                HorizontalDivider(color = OneUi.colors.divider)

                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tab == 0) {
                        items(report.topFolders, key = { it.path }) { folder ->
                            val frac = if (report.totalBytes > 0L) (folder.bytes.toFloat() / report.totalBytes).coerceIn(0f, 1f) else 0f
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(OneUiShapes.TileSmall)
                                    .recoilClickable(RecoilKind.List, OneUiShapes.TileSmall) {
                                        onDismiss()
                                        onNavigate(folder.path)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = cs.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (folder.path == rootPath) "(Files directly in folder)" else folder.name,
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${formatSize(folder.bytes)} (${(frac * 100).toInt()}%)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                )
                            }
                        }
                    } else if (tab == 1) {
                        items(report.largestFiles, key = { it.path }) { file ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onDismiss()
                                        onRevealFile(file.path)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Description, null, Modifier.size(18.dp), tint = cs.secondary)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        file.path.removePrefix(rootPath).trimStart('/'),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(formatSize(file.size), style = MaterialTheme.typography.labelMedium, color = cs.primary)
                            }
                        }
                    } else {
                        val dr = dupResult
                        if (dr == null || dr.scanning) {
                            item {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        "Scanning duplicates (${dr?.scannedFiles ?: 0} files)…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        } else if (dr.groups.isEmpty()) {
                            item {
                                Text(
                                    dupStatusMsg ?: "No duplicate files found in this folder.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 20.dp, horizontal = 8.dp),
                                )
                            }
                        } else {
                            item {
                                Row(
                                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "${dr.duplicateFileCount} duplicates · ${formatSize(dr.totalReclaimableBytes)} reclaimable",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = cs.primary,
                                    )
                                    FilledTonalButton(
                                        shape = OneUiShapes.Capsule,
                                        onClick = {
                                            scope.launch {
                                                val (deleted, freed) = withContext(Dispatchers.IO) {
                                                    DuplicateFinder.cleanDuplicates(dr.groups)
                                                }
                                                dupStatusMsg = "Removed $deleted duplicate(s), freed ${formatSize(freed)}."
                                                dupResult = DuplicateScanResult(scanning = false, scannedFiles = dr.scannedFiles)
                                            }
                                        },
                                    ) {
                                        Text("Clean all")
                                    }
                                }
                            }
                            items(dr.groups, key = { it.sha256 }) { grp ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(cs.surfaceContainerLow)
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(
                                            "${grp.files.first().name} (${grp.files.size} copies)",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            formatSize(grp.reclaimableBytes),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cs.primary,
                                        )
                                    }
                                    grp.files.forEachIndexed { idx, f ->
                                        Text(
                                            text = (if (idx == 0) "Keep: " else "Dup:  ") + f.absolutePath.removePrefix(rootPath).trimStart('/'),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (idx == 0) OneUi.colors.positive else cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.clickable {
                                                onDismiss()
                                                onRevealFile(f.absolutePath)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
