// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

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
import com.droid.wayfinder.data.GalleryAlbum
import com.droid.wayfinder.data.GalleryFilter
import com.droid.wayfinder.data.GalleryGroupBy
import com.droid.wayfinder.data.GalleryPhoto
import com.droid.wayfinder.data.GallerySortBy
import com.droid.wayfinder.data.PhotoFormatEngine
import com.droid.wayfinder.data.RawGalleryRepository
import com.droid.wayfinder.ui.theme.OneUiShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lightroom-inspired One UI 9 Dark Glass Gallery for standalone RAW Studio:
 * - Tappable `"Photos on device ▾"` header opens the full Albums & Open-From sheet.
 * - Dedicated Filter (`All`, `RAW / DNG`, `Edited`, `Large`) & Sort/Group (`Day`, `Month`, `Album`, `None`) icons.
 * - Full-span date/group headers with item counts (e.g. `"December 6, 2026     5"`).
 * - Crisp 512px RAW thumbnails, `RAW` amber badge, and blue `Edited` badge for non-destructive sidecars.
 */
@Composable
fun RawStudioGalleryHome(
    onPickDocument: () -> Unit,
    onSelectLocalPhoto: (File) -> Unit,
) {
    val ctx = LocalContext.current
    var allPhotos by remember { mutableStateOf<List<GalleryPhoto>>(emptyList()) }
    var albums by remember { mutableStateOf<List<GalleryAlbum>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    var selectedAlbumId by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(GalleryFilter.All) }
    var sortBy by remember { mutableStateOf(GallerySortBy.DateNewest) }
    var groupBy by remember { mutableStateOf(GalleryGroupBy.Day) }

    var albumsSheetOpen by remember { mutableStateOf(false) }
    var filterMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val (photos, albumList) = withContext(Dispatchers.IO) {
            RawGalleryRepository.scanDevicePhotos(ctx)
        }
        allPhotos = photos
        albums = albumList
        loading = false
    }

    val activeAlbumName = remember(selectedAlbumId, albums) {
        if (selectedAlbumId == null) "Photos on device"
        else albums.firstOrNull { it.id == selectedAlbumId }?.name ?: "Album"
    }

    val sections = remember(allPhotos, selectedAlbumId, filter, sortBy, groupBy) {
        RawGalleryRepository.buildSections(allPhotos, selectedAlbumId, filter, sortBy, groupBy)
    }

    // Back gesture never closes RAW Studio: dismisses Albums sheet / active filter / album selection first.
    BackHandler(enabled = true) {
        when {
            albumsSheetOpen -> albumsSheetOpen = false
            filter != GalleryFilter.All -> filter = GalleryFilter.All
            selectedAlbumId != null -> selectedAlbumId = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF010102)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            // Top Bar: "Photos on device ▾" + Filter + Sort/Group
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(OneUiShapes.Capsule)
                        .clickable { albumsSheetOpen = true }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = activeAlbumName,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OneUiIcon(
                        resId = OneUiIcons.ChevronDown,
                        contentDescription = "Choose album",
                        modifier = Modifier.size(18.dp),
                        tint = Color(0xFFC8C8CE),
                    )
                }

                Spacer(Modifier.weight(1f))

                // Filter menu button
                Box {
                    GalleryHeaderIcon(
                        iconRes = OneUiIcons.Filter,
                        desc = "Filter photos",
                        active = filter != GalleryFilter.All,
                    ) { filterMenuOpen = true }
                    DropdownMenu(expanded = filterMenuOpen, onDismissRequest = { filterMenuOpen = false }) {
                        GalleryFilter.entries.forEach { f ->
                            val selected = f == filter
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (selected) "✓  ${f.label}" else f.label,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    filter = f
                                    filterMenuOpen = false
                                },
                            )
                        }
                    }
                }

                // Sort & Group menu button
                Box {
                    GalleryHeaderIcon(
                        iconRes = OneUiIcons.Sort,
                        desc = "Group & Sort",
                        active = groupBy != GalleryGroupBy.Day || sortBy != GallerySortBy.DateNewest,
                    ) { sortMenuOpen = true }
                    DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                        Text(
                            text = "GROUP BY",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF8E8E93),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        GalleryGroupBy.entries.forEach { g ->
                            val selected = g == groupBy
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (selected) "✓  ${g.label}" else g.label,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    groupBy = g
                                    sortMenuOpen = false
                                },
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = "SORT BY",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF8E8E93),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        GallerySortBy.entries.forEach { s ->
                            val selected = s == sortBy
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (selected) "✓  ${s.label}" else s.label,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    sortBy = s
                                    sortMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }

            // Optional active filter pill indicator (only shown when a filter is active)
            if (filter != GalleryFilter.All) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(OneUiShapes.Capsule)
                            .background(Color(0xFF3E91FF).copy(alpha = 0.25f))
                            .border(1.dp, Color(0xFF5CA8FF), OneUiShapes.Capsule)
                            .clickable { filter = GalleryFilter.All }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = "${filter.label}  ✕",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }
            }

            // Sectioned Photo Grid
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF5FA4FF))
                }
                sections.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        OneUiIcon(OneUiIcons.Gallery, null, Modifier.size(48.dp), tint = Color(0xFF6E6E74))
                        Text(
                            text = if (filter != GalleryFilter.All) "No matching ${filter.label.lowercase()}" else "No photos found",
                            color = Color(0xFFA0A0A6),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(
                            onClick = if (filter != GalleryFilter.All) { { filter = GalleryFilter.All } } else onPickDocument,
                            shape = OneUiShapes.Capsule,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3E91FF)),
                        ) {
                            Text(if (filter != GalleryFilter.All) "Show all photos" else "Browse device files", color = Color.White)
                        }
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 96.dp),
                    contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    sections.forEach { section ->
                        if (section.title.isNotEmpty()) {
                            item(
                                key = "hdr_${section.key}",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = section.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color(0xFFE8E8ED),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${section.photos.size}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF8E8E93),
                                    )
                                }
                            }
                        }
                        items(section.photos, key = { it.file.absolutePath }) { photo ->
                            GalleryPhotoTile(photo = photo, onClick = { onSelectLocalPhoto(photo.file) })
                        }
                    }
                }
            }
        }

        // Lightroom-style Full Albums Picker Sheet Overlay
        AnimatedVisibility(
            visible = albumsSheetOpen,
            enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut(),
        ) {
            AlbumsPickerOverlay(
                totalCount = allPhotos.size,
                albums = albums,
                selectedAlbumId = selectedAlbumId,
                onSelectAlbum = { id ->
                    selectedAlbumId = id
                    albumsSheetOpen = false
                },
                onBrowseSystem = {
                    albumsSheetOpen = false
                    onPickDocument()
                },
                onDismiss = { albumsSheetOpen = false },
            )
        }
    }
}

@Composable
private fun GalleryHeaderIcon(
    iconRes: Int,
    desc: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF3E91FF).copy(alpha = 0.28f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OneUiIcon(
            resId = iconRes,
            contentDescription = desc,
            modifier = Modifier.size(20.dp),
            tint = if (active) Color(0xFF82B8FF) else Color.White,
        )
    }
}

@Composable
private fun GalleryPhotoTile(
    photo: GalleryPhoto,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    var thumbModel by remember(photo.file.absolutePath) { mutableStateOf<Any?>(if (photo.isRaw) null else photo.file) }
    LaunchedEffect(photo.file.absolutePath, photo.isRaw) {
        if (photo.isRaw) {
            thumbModel = withContext(Dispatchers.IO) {
                PhotoFormatEngine.getOrCreateLowResThumbnail(ctx, photo.file, photo.file.lastModified(), targetPx = 512)
            }
        }
    }
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF17171B))
            .clickable(onClick = onClick),
    ) {
        if (thumbModel != null) {
            coil3.compose.AsyncImage(
                model = thumbModel,
                contentDescription = photo.file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                OneUiIcon(OneUiIcons.Gallery, null, Modifier.size(24.dp), tint = Color(0xFF5A5A60))
            }
        }
        if (photo.isEdited) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xCC3E91FF)),
                contentAlignment = Alignment.Center,
            ) {
                OneUiIcon(OneUiIcons.Edit, "Edited", Modifier.size(12.dp), tint = Color.White)
            }
        }
        if (photo.isRaw) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .clip(OneUiShapes.Capsule)
                    .background(Color(0xCCF59E1B))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text("RAW", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
            }
        }
    }
}

@Composable
private fun AlbumsPickerOverlay(
    totalCount: Int,
    albums: List<GalleryAlbum>,
    selectedAlbumId: String?,
    onSelectAlbum: (String?) -> Unit,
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
        // Close Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                OneUiIcon(OneUiIcons.Close, "Close", Modifier.size(22.dp), tint = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Albums",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
            )
        }

        Spacer(Modifier.height(14.dp))

        // OPEN FROM section
        Text(
            text = "OPEN FROM",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = Color(0xFF9E9EA4),
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            OpenFromTile(
                iconRes = OneUiIcons.Gallery,
                label = "All Photos",
                tint = Color(0xFF5CA8FF),
                onClick = { onSelectAlbum(null) },
            )
            OpenFromTile(
                iconRes = OneUiIcons.FolderFilled,
                label = "Browse",
                tint = Color(0xFFF5B731),
                onClick = onBrowseSystem,
            )
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = Color(0x22FFFFFF))
        Spacer(Modifier.height(16.dp))

        Text(
            text = "Albums",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
        )
        Spacer(Modifier.height(12.dp))

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            // First item: "Photos on device"
            item(key = "album_all_device") {
                val sel = selectedAlbumId == null
                Column(
                    modifier = Modifier.clickable { onSelectAlbum(null) },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF1D1D22))
                            .border(
                                width = if (sel) 2.dp else 1.dp,
                                color = if (sel) Color(0xFF3E91FF) else Color(0x28FFFFFF),
                                shape = RoundedCornerShape(14.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        OneUiIcon(OneUiIcons.Gallery, null, Modifier.size(34.dp), tint = Color(0xFFD0D0D6))
                    }
                    Text(
                        text = "Photos on device",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$totalCount",
                        fontSize = 12.sp,
                        color = Color(0xFF8E8E93),
                    )
                }
            }

            items(albums, key = { it.id }) { album ->
                AlbumCard(
                    album = album,
                    selected = selectedAlbumId == album.id,
                    onClick = { onSelectAlbum(album.id) },
                )
            }
        }
    }
}

@Composable
private fun OpenFromTile(
    iconRes: Int,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF222228)),
            contentAlignment = Alignment.Center,
        ) {
            OneUiIcon(iconRes, label, Modifier.size(24.dp), tint = tint)
        }
        Text(label, fontSize = 12.sp, color = Color(0xFFD8D8DE))
    }
}

@Composable
private fun AlbumCard(
    album: GalleryAlbum,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    val cover = album.coverPhoto
    var coverModel by remember(cover?.file?.absolutePath) {
        mutableStateOf<Any?>(if (cover != null && !cover.isRaw) cover.file else null)
    }
    LaunchedEffect(cover?.file?.absolutePath) {
        if (cover != null && cover.isRaw) {
            coverModel = withContext(Dispatchers.IO) {
                PhotoFormatEngine.getOrCreateLowResThumbnail(ctx, cover.file, cover.file.lastModified(), targetPx = 384)
            }
        }
    }
    Column(
        modifier = Modifier.clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1D1D22))
                .then(if (selected) Modifier.border(2.dp, Color(0xFF3E91FF), RoundedCornerShape(14.dp)) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (coverModel != null) {
                coil3.compose.AsyncImage(
                    model = coverModel,
                    contentDescription = album.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                OneUiIcon(OneUiIcons.Gallery, null, Modifier.size(28.dp), tint = Color(0xFF6E6E74))
            }
        }
        Text(
            text = album.name,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${album.count}",
            fontSize = 12.sp,
            color = Color(0xFF8E8E93),
        )
    }
}
