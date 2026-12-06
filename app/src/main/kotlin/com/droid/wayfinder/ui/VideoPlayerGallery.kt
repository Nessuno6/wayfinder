// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.data.VideoPlayerEngine
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class GalleryVideo(
    val file: File,
    val folderId: String,
    val folderName: String,
    val dateMs: Long,
    val sizeBytes: Long,
    val durationMs: Long,
    val resumeMs: Long,
)

private data class VideoFolder(
    val id: String,
    val name: String,
    val count: Int,
    val coverVideo: GalleryVideo?,
)

private enum class VideoGroupBy(val label: String) {
    Day("By Day"),
    Month("By Month"),
    Folder("By Folder"),
    None("No Grouping"),
}

private enum class VideoSortBy(val label: String) {
    DateNewest("Date (Newest)"),
    DateOldest("Date (Oldest)"),
    NameAsc("Name (A–Z)"),
    SizeLargest("Size (Largest)"),
}

private enum class VideoFilter(val label: String) {
    All("All videos"),
    InProgress("In progress"),
    LargeOnly("Large (> 100 MB)"),
}

private data class VideoSection(
    val key: String,
    val title: String,
    val videos: List<GalleryVideo>,
)

private fun scanDeviceVideos(context: Context): Pair<List<GalleryVideo>, List<VideoFolder>> {
    val byPath = LinkedHashMap<String, GalleryVideo>(256)

    runCatching {
        val projection = arrayOf(
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
        )
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Video.Media.DATE_MODIFIED} DESC",
        )?.use { c ->
            val dataCol = c.getColumnIndex(MediaStore.Video.Media.DATA)
            val bIdCol = c.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
            val bNameCol = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val takenCol = c.getColumnIndex(MediaStore.Video.Media.DATE_TAKEN)
            val modCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
            val sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE)
            val durCol = c.getColumnIndex(MediaStore.Video.Media.DURATION)
            while (c.moveToNext()) {
                val path = if (dataCol >= 0) c.getString(dataCol) else null
                if (path.isNullOrBlank()) continue
                val file = File(path)
                if (!file.isFile || !VideoPlayerEngine.isSupportedVideo(file.name)) continue
                val fName = (if (bNameCol >= 0) c.getString(bNameCol) else null)?.takeIf { it.isNotBlank() }
                    ?: file.parentFile?.name ?: "Videos"
                val fId = (if (bIdCol >= 0) c.getString(bIdCol) else null)?.takeIf { it.isNotBlank() }
                    ?: (file.parentFile?.absolutePath ?: fName)
                val taken = if (takenCol >= 0) c.getLong(takenCol) else 0L
                val modSec = if (modCol >= 0) c.getLong(modCol) else 0L
                val dateMs = when {
                    taken > 0L -> taken
                    modSec > 0L -> modSec * 1000L
                    else -> file.lastModified()
                }
                val size = (if (sizeCol >= 0) c.getLong(sizeCol) else 0L).takeIf { it > 0L } ?: file.length()
                val dur = if (durCol >= 0) c.getLong(durCol).coerceAtLeast(0L) else 0L
                byPath[file.absolutePath] = GalleryVideo(
                    file = file,
                    folderId = fId,
                    folderName = fName,
                    dateMs = dateMs,
                    sizeBytes = size,
                    durationMs = dur,
                    resumeMs = VideoPlayerEngine.loadResumePosition(context, file.absolutePath),
                )
            }
        }
    }

    // Supplement with Movies / DCIM / Download for unindexed MKV / WebM files
    val root = Environment.getExternalStorageDirectory()
    listOf(File(root, "Movies"), File(root, "DCIM"), File(root, "Download")).forEach { dir ->
        if (!dir.isDirectory) return@forEach
        dir.walkTopDown().maxDepth(3).forEach { f ->
            if (f.isFile && !f.name.startsWith('.') && VideoPlayerEngine.isSupportedVideo(f.name) && !byPath.containsKey(f.absolutePath)) {
                val parent = f.parentFile
                val fName = parent?.name ?: "Videos"
                val fId = parent?.absolutePath ?: fName
                byPath[f.absolutePath] = GalleryVideo(
                    file = f,
                    folderId = fId,
                    folderName = fName,
                    dateMs = f.lastModified(),
                    sizeBytes = f.length(),
                    durationMs = 0L,
                    resumeMs = VideoPlayerEngine.loadResumePosition(context, f.absolutePath),
                )
            }
        }
    }

    val all = byPath.values.sortedByDescending { it.dateMs }
    val folders = all.groupBy { it.folderId }
        .map { (id, list) ->
            val newest = list.maxByOrNull { it.dateMs }
            VideoFolder(id = id, name = newest?.folderName ?: "Folder", count = list.size, coverVideo = newest)
        }
        .sortedByDescending { it.coverVideo?.dateMs ?: 0L }
    return all to folders
}

private fun buildVideoSections(
    all: List<GalleryVideo>,
    folderId: String?,
    filter: VideoFilter,
    sortBy: VideoSortBy,
    groupBy: VideoGroupBy,
): List<VideoSection> {
    val largeBytes = 100L * 1024L * 1024L
    val filtered = all.asSequence()
        .filter { folderId == null || it.folderId == folderId }
        .filter { v ->
            when (filter) {
                VideoFilter.All -> true
                VideoFilter.InProgress -> v.resumeMs > 0L
                VideoFilter.LargeOnly -> v.sizeBytes >= largeBytes
            }
        }
        .toList()

    val sorted = when (sortBy) {
        VideoSortBy.DateNewest -> filtered.sortedByDescending { it.dateMs }
        VideoSortBy.DateOldest -> filtered.sortedBy { it.dateMs }
        VideoSortBy.NameAsc -> filtered.sortedBy { it.file.name.lowercase(Locale.getDefault()) }
        VideoSortBy.SizeLargest -> filtered.sortedByDescending { it.sizeBytes }
    }
    if (sorted.isEmpty()) return emptyList()

    return when (groupBy) {
        VideoGroupBy.None -> listOf(VideoSection("all", "", sorted))
        VideoGroupBy.Day -> {
            val fmt = SimpleDateFormat("MMMM d, yyyy", Locale.getDefault())
            sorted.groupBy { fmt.format(Date(it.dateMs)) }
                .map { (lbl, list) -> VideoSection("day_$lbl", lbl, list) }
        }
        VideoGroupBy.Month -> {
            val fmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
            sorted.groupBy { fmt.format(Date(it.dateMs)) }
                .map { (lbl, list) -> VideoSection("mon_$lbl", lbl, list) }
        }
        VideoGroupBy.Folder -> {
            sorted.groupBy { it.folderName }
                .map { (lbl, list) -> VideoSection("fld_$lbl", lbl, list) }
        }
    }
}

/**
 * Standalone One UI 9 Video Player Gallery Home with Folder picker (`Videos on device ▾`),
 * Grouping (`By Day`, `By Month`, `By Folder`, `No Grouping`), Sorting, and Filters.
 */
@Composable
fun VideoPlayerGalleryHome(
    onPickVideo: () -> Unit,
    onSelectLocalVideo: (File) -> Unit,
) {
    val ctx = LocalContext.current
    var allVideos by remember { mutableStateOf<List<GalleryVideo>>(emptyList()) }
    var folders by remember { mutableStateOf<List<VideoFolder>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(VideoFilter.All) }
    var sortBy by remember { mutableStateOf(VideoSortBy.DateNewest) }
    var groupBy by remember { mutableStateOf(VideoGroupBy.Day) }

    var foldersSheetOpen by remember { mutableStateOf(false) }
    var filterMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val (vids, flds) = withContext(Dispatchers.IO) { scanDeviceVideos(ctx) }
        allVideos = vids
        folders = flds
        loading = false
    }

    val activeFolderName = remember(selectedFolderId, folders) {
        if (selectedFolderId == null) "Videos on device"
        else folders.firstOrNull { it.id == selectedFolderId }?.name ?: "Folder"
    }

    val sections = remember(allVideos, selectedFolderId, filter, sortBy, groupBy) {
        buildVideoSections(allVideos, selectedFolderId, filter, sortBy, groupBy)
    }

    BackHandler(enabled = true) {
        when {
            foldersSheetOpen -> foldersSheetOpen = false
            filter != VideoFilter.All -> filter = VideoFilter.All
            selectedFolderId != null -> selectedFolderId = null
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF010102))) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(OneUiShapes.Capsule)
                        .clickable { foldersSheetOpen = true }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = activeFolderName,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OneUiIcon(OneUiIcons.ChevronDown, "Choose folder", Modifier.size(18.dp), tint = Color(0xFFC8C8CE))
                }

                Spacer(Modifier.weight(1f))

                Box {
                    VideoHeaderIcon(OneUiIcons.Filter, "Filter videos", filter != VideoFilter.All) {
                        filterMenuOpen = true
                    }
                    DropdownMenu(expanded = filterMenuOpen, onDismissRequest = { filterMenuOpen = false }) {
                        VideoFilter.entries.forEach { f ->
                            val sel = f == filter
                            DropdownMenuItem(
                                text = { Text(if (sel) "✓  ${f.label}" else f.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal) },
                                onClick = { filter = f; filterMenuOpen = false },
                            )
                        }
                    }
                }

                Box {
                    VideoHeaderIcon(
                        OneUiIcons.Sort,
                        "Group & Sort",
                        groupBy != VideoGroupBy.Day || sortBy != VideoSortBy.DateNewest,
                    ) { sortMenuOpen = true }
                    DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                        Text("GROUP BY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8E8E93), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        VideoGroupBy.entries.forEach { g ->
                            val sel = g == groupBy
                            DropdownMenuItem(
                                text = { Text(if (sel) "✓  ${g.label}" else g.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal) },
                                onClick = { groupBy = g; sortMenuOpen = false },
                            )
                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Text("SORT BY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8E8E93), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        VideoSortBy.entries.forEach { s ->
                            val sel = s == sortBy
                            DropdownMenuItem(
                                text = { Text(if (sel) "✓  ${s.label}" else s.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal) },
                                onClick = { sortBy = s; sortMenuOpen = false },
                            )
                        }
                    }
                }
            }

            if (filter != VideoFilter.All) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(OneUiShapes.Capsule)
                            .background(Color(0xFF7238EB).copy(alpha = 0.28f))
                            .border(1.dp, Color(0xFF9A5BFF), OneUiShapes.Capsule)
                            .clickable { filter = VideoFilter.All }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text("${filter.label}  ✕", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }

            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF9A5BFF))
                }
                sections.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OneUiIcon(OneUiIcons.Video, null, Modifier.size(48.dp), tint = Color(0xFF6E6E74))
                        Text("No matching videos found", color = Color(0xFFA0A0A6))
                        Button(
                            onClick = if (filter != VideoFilter.All) { { filter = VideoFilter.All } } else onPickVideo,
                            shape = OneUiShapes.Capsule,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7238EB)),
                        ) {
                            Text(if (filter != VideoFilter.All) "Show all videos" else "Browse videos", color = Color.White)
                        }
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    sections.forEach { section ->
                        if (section.title.isNotEmpty()) {
                            item(key = "vhdr_${section.key}", span = { GridItemSpan(maxLineSpan) }) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = section.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color(0xFFE8E8ED),
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text("${section.videos.size}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8E8E93))
                                }
                            }
                        }
                        items(section.videos, key = { it.file.absolutePath }) { vid ->
                            VideoGridCard(video = vid, onClick = { onSelectLocalVideo(vid.file) })
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = foldersSheetOpen,
            enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut(),
        ) {
            VideoFoldersOverlay(
                totalCount = allVideos.size,
                folders = folders,
                selectedFolderId = selectedFolderId,
                onSelectFolder = { id -> selectedFolderId = id; foldersSheetOpen = false },
                onBrowseSystem = { foldersSheetOpen = false; onPickVideo() },
                onDismiss = { foldersSheetOpen = false },
            )
        }
    }
}

@Composable
private fun VideoHeaderIcon(iconRes: Int, desc: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF7238EB).copy(alpha = 0.30f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OneUiIcon(iconRes, desc, Modifier.size(20.dp), tint = if (active) Color(0xFFCBB0FF) else Color.White)
    }
}

@Composable
private fun VideoGridCard(video: GalleryVideo, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF17171B))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF0E0E12)),
            contentAlignment = Alignment.Center,
        ) {
            coil3.compose.AsyncImage(
                model = video.file,
                contentDescription = video.file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (video.durationMs > 0L) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xB8000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(VideoPlayerEngine.formatDuration(video.durationMs), fontSize = 9.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
            if (video.resumeMs > 0L) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC7238EB))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "Resume ${VideoPlayerEngine.formatDuration(video.resumeMs)}",
                        fontSize = 9.sp,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(video.file.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${video.folderName} · ${formatSize(video.sizeBytes)}", color = Color(0xFF8E8E93), fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun VideoFoldersOverlay(
    totalCount: Int,
    folders: List<VideoFolder>,
    selectedFolderId: String?,
    onSelectFolder: (String?) -> Unit,
    onBrowseSystem: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF141418))
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                OneUiIcon(OneUiIcons.Close, "Close", Modifier.size(22.dp), tint = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            Text("Video Folders", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = Color.White)
        }
        Spacer(Modifier.height(14.dp))
        Text("OPEN FROM", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = Color(0xFF9E9EA4))
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { onSelectFolder(null) }.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF222228)), contentAlignment = Alignment.Center) {
                    OneUiIcon(OneUiIcons.Video, "All Videos", Modifier.size(24.dp), tint = Color(0xFF9A5BFF))
                }
                Text("All Videos", fontSize = 12.sp, color = Color(0xFFD8D8DE))
            }
            Column(
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onBrowseSystem).padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF222228)), contentAlignment = Alignment.Center) {
                    OneUiIcon(OneUiIcons.FolderFilled, "Browse", Modifier.size(24.dp), tint = Color(0xFFF5B731))
                }
                Text("Browse", fontSize = 12.sp, color = Color(0xFFD8D8DE))
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = Color(0x22FFFFFF))
        Spacer(Modifier.height(16.dp))
        Text("Folders", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
        Spacer(Modifier.height(12.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            item(key = "vf_all") {
                val sel = selectedFolderId == null
                Column(Modifier.clickable { onSelectFolder(null) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1D1D22))
                            .border(if (sel) 2.dp else 1.dp, if (sel) Color(0xFF9A5BFF) else Color(0x28FFFFFF), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        OneUiIcon(OneUiIcons.Video, null, Modifier.size(34.dp), tint = Color(0xFFD0D0D6))
                    }
                    Text("Videos on device", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$totalCount", fontSize = 12.sp, color = Color(0xFF8E8E93))
                }
            }
            items(folders, key = { it.id }) { fld ->
                val sel = selectedFolderId == fld.id
                Column(Modifier.clickable { onSelectFolder(fld.id) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1D1D22))
                            .then(if (sel) Modifier.border(2.dp, Color(0xFF9A5BFF), RoundedCornerShape(14.dp)) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (fld.coverVideo != null) {
                            coil3.compose.AsyncImage(
                                model = fld.coverVideo.file,
                                contentDescription = fld.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            OneUiIcon(OneUiIcons.Video, null, Modifier.size(28.dp), tint = Color(0xFF6E6E74))
                        }
                    }
                    Text(fld.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${fld.count}", fontSize = 12.sp, color = Color(0xFF8E8E93))
                }
            }
        }
    }
}
