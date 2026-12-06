// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GalleryPhoto(
    val file: File,
    val albumId: String,
    val albumName: String,
    val dateTakenMs: Long,
    val sizeBytes: Long,
    val isRaw: Boolean,
    val isEdited: Boolean,
)

data class GalleryAlbum(
    val id: String,
    val name: String,
    val count: Int,
    val coverPhoto: GalleryPhoto?,
)

enum class GalleryGroupBy(val label: String) {
    Day("By Day"),
    Month("By Month"),
    Album("By Album"),
    None("No Grouping"),
}

enum class GallerySortBy(val label: String) {
    DateNewest("Date (Newest)"),
    DateOldest("Date (Oldest)"),
    NameAsc("Name (A–Z)"),
    SizeLargest("Size (Largest)"),
}

enum class GalleryFilter(val label: String) {
    All("All photos"),
    RawOnly("RAW / DNG"),
    EditedOnly("Edited"),
    LargeOnly("Large (> 5 MB)"),
}

data class PhotoSection(
    val key: String,
    val title: String,
    val photos: List<GalleryPhoto>,
)

/**
 * Fast device-wide photo & album repository for RAW Studio Home:
 * queries [MediaStore.Images.Media] for instant album/bucket discovery across all device folders
 * (Camera, Expert RAW, Screenshots, WhatsApp Images, Quick Share, Download, etc.) and supplements
 * with direct filesystem scanning for proprietary RAW formats not always indexed by MediaStore.
 */
object RawGalleryRepository {
    private const val LARGE_FILE_BYTES = 5L * 1024L * 1024L

    fun scanDevicePhotos(context: Context): Pair<List<GalleryPhoto>, List<GalleryAlbum>> {
        val editedSet = PhotoEditStore.editedHashes(context)
        val byPath = LinkedHashMap<String, GalleryPhoto>(512)

        // 1. Fast MediaStore query (discovers all albums & thousands of photos in ~40ms)
        runCatching {
            val projection = arrayOf(
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.BUCKET_ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE,
            )
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_MODIFIED} DESC",
            )?.use { cursor ->
                val dataCol = cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                val bucketIdCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val modCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                while (cursor.moveToNext()) {
                    val path = if (dataCol >= 0) cursor.getString(dataCol) else null
                    if (path.isNullOrBlank()) continue
                    val file = File(path)
                    if (!file.isFile || !PhotoFormatEngine.isSupportedPhoto(file.name)) continue
                    val albumName = (if (bucketNameCol >= 0) cursor.getString(bucketNameCol) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: file.parentFile?.name
                        ?: "Device"
                    val albumId = (if (bucketIdCol >= 0) cursor.getString(bucketIdCol) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: (file.parentFile?.absolutePath ?: albumName)
                    val taken = if (takenCol >= 0) cursor.getLong(takenCol) else 0L
                    val modSec = if (modCol >= 0) cursor.getLong(modCol) else 0L
                    val dateMs = when {
                        taken > 0L -> taken
                        modSec > 0L -> modSec * 1000L
                        else -> file.lastModified()
                    }
                    val size = (if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L).takeIf { it > 0L } ?: file.length()
                    byPath[file.absolutePath] = GalleryPhoto(
                        file = file,
                        albumId = albumId,
                        albumName = albumName,
                        dateTakenMs = dateMs,
                        sizeBytes = size,
                        isRaw = PhotoFormatEngine.isRawPhoto(file.name),
                        isEdited = editedSet.isNotEmpty() && PhotoEditStore.pathHash(file.absolutePath) in editedSet,
                    )
                }
            }
        }

        // 2. Supplement with direct filesystem scan of DCIM/*, Pictures/*, Download for unindexed RAW/DNG
        val root = Environment.getExternalStorageDirectory()
        val scanRoots = listOf(
            File(root, "DCIM"),
            File(root, "Pictures"),
            File(root, "Download"),
        )
        fun scanDir(dir: File, depth: Int) {
            if (!dir.isDirectory || depth > 2) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    scanDir(child, depth + 1)
                } else if (child.isFile && PhotoFormatEngine.isSupportedPhoto(child.name)) {
                    if (byPath.containsKey(child.absolutePath)) continue
                    val parent = child.parentFile
                    val albumName = parent?.name ?: "Device"
                    val albumId = parent?.absolutePath ?: albumName
                    byPath[child.absolutePath] = GalleryPhoto(
                        file = child,
                        albumId = albumId,
                        albumName = albumName,
                        dateTakenMs = child.lastModified(),
                        sizeBytes = child.length(),
                        isRaw = PhotoFormatEngine.isRawPhoto(child.name),
                        isEdited = editedSet.isNotEmpty() && PhotoEditStore.pathHash(child.absolutePath) in editedSet,
                    )
                }
            }
        }
        scanRoots.forEach { scanDir(it, 0) }

        val allPhotos = byPath.values.sortedByDescending { it.dateTakenMs }

        // Group into Albums sorted by recency (with Camera / Expert RAW / Screenshots naturally near top)
        val albums = allPhotos
            .groupBy { it.albumId }
            .map { (id, items) ->
                val newest = items.maxByOrNull { it.dateTakenMs }
                GalleryAlbum(
                    id = id,
                    name = newest?.albumName ?: "Album",
                    count = items.size,
                    coverPhoto = newest,
                )
            }
            .sortedByDescending { it.coverPhoto?.dateTakenMs ?: 0L }

        return allPhotos to albums
    }

    fun buildSections(
        allPhotos: List<GalleryPhoto>,
        selectedAlbumId: String?,
        filter: GalleryFilter,
        sortBy: GallerySortBy,
        groupBy: GalleryGroupBy,
    ): List<PhotoSection> {
        val filtered = allPhotos.asSequence()
            .filter { selectedAlbumId == null || it.albumId == selectedAlbumId }
            .filter { p ->
                when (filter) {
                    GalleryFilter.All -> true
                    GalleryFilter.RawOnly -> p.isRaw
                    GalleryFilter.EditedOnly -> p.isEdited
                    GalleryFilter.LargeOnly -> p.sizeBytes >= LARGE_FILE_BYTES
                }
            }
            .toList()

        val sorted = when (sortBy) {
            GallerySortBy.DateNewest -> filtered.sortedByDescending { it.dateTakenMs }
            GallerySortBy.DateOldest -> filtered.sortedBy { it.dateTakenMs }
            GallerySortBy.NameAsc -> filtered.sortedBy { it.file.name.lowercase(Locale.getDefault()) }
            GallerySortBy.SizeLargest -> filtered.sortedByDescending { it.sizeBytes }
        }

        if (sorted.isEmpty()) return emptyList()

        return when (groupBy) {
            GalleryGroupBy.None -> listOf(PhotoSection(key = "all", title = "", photos = sorted))
            GalleryGroupBy.Day -> {
                val fmt = SimpleDateFormat("MMMM d, yyyy", Locale.getDefault())
                sorted.groupBy { fmt.format(Date(it.dateTakenMs)) }
                    .map { (label, list) -> PhotoSection(key = "day_$label", title = label, photos = list) }
            }
            GalleryGroupBy.Month -> {
                val fmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
                sorted.groupBy { fmt.format(Date(it.dateTakenMs)) }
                    .map { (label, list) -> PhotoSection(key = "month_$label", title = label, photos = list) }
            }
            GalleryGroupBy.Album -> {
                sorted.groupBy { it.albumName }
                    .map { (label, list) -> PhotoSection(key = "album_$label", title = label, photos = list) }
            }
        }
    }
}
