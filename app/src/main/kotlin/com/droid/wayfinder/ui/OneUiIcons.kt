// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.droid.wayfinder.R
import com.droid.wayfinder.data.FileKind
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.RemoteUri

/** Centralized One UI 9 vector icon registry (bundled oneui-icons + One UI rounded stroke glyphs). */
object OneUiIcons {
    @DrawableRes val Home = R.drawable.oui_home
    @DrawableRes val Gallery = R.drawable.oui_gallery
    @DrawableRes val Folder = R.drawable.oui_folder
    @DrawableRes val FolderFilled = R.drawable.oui_folder_filled
    @DrawableRes val Download = R.drawable.oui_download
    @DrawableRes val Document = R.drawable.oui_document
    @DrawableRes val Music = R.drawable.oui_ic_audio_media_note
    @DrawableRes val Video = R.drawable.oui_video
    @DrawableRes val Recent = R.drawable.oui_clock
    @DrawableRes val Star = R.drawable.oui_star
    @DrawableRes val StarFilled = R.drawable.oui_star_filled
    @DrawableRes val Pin = R.drawable.oui_pin
    @DrawableRes val Trash = R.drawable.oui_trash
    @DrawableRes val Add = R.drawable.oui_add
    @DrawableRes val Cut = R.drawable.oui_cut
    @DrawableRes val Copy = R.drawable.oui_copy
    @DrawableRes val Paste = R.drawable.oui_paste
    @DrawableRes val Edit = R.drawable.ic_oneui_edit
    @DrawableRes val GalaxyAi = R.drawable.oui_galaxy_ai
    @DrawableRes val ColorBrush = R.drawable.oui_color_adjustment
    @DrawableRes val Share = R.drawable.oui_share
    @DrawableRes val Sort = R.drawable.oui_sort
    @DrawableRes val Filter = R.drawable.oui_filter
    @DrawableRes val ViewList = R.drawable.oui_view_list
    @DrawableRes val ViewGrid = R.drawable.oui_view_grid
    @DrawableRes val ViewColumns = R.drawable.oui_view_columns
    @DrawableRes val SplitView = R.drawable.oui_ic_split_view
    @DrawableRes val DetailsPane = R.drawable.oui_details_pane
    @DrawableRes val Info = R.drawable.oui_info
    @DrawableRes val MoreHoriz = R.drawable.oui_more_horiz
    @DrawableRes val Search = R.drawable.oui_search
    @DrawableRes val Back = R.drawable.oui_back
    @DrawableRes val Forward = R.drawable.oui_forward
    @DrawableRes val Up = R.drawable.oui_up
    @DrawableRes val Refresh = R.drawable.oui_refresh
    @DrawableRes val ChevronDown = R.drawable.oui_chevron_down
    @DrawableRes val ChevronRight = R.drawable.oui_chevron_right
    @DrawableRes val Cloud = R.drawable.oui_cloud
    @DrawableRes val Network = R.drawable.oui_network
    @DrawableRes val Menu = R.drawable.oui_menu
    @DrawableRes val Mobile = R.drawable.oui_list_ic_mobile
    @DrawableRes val Tablet = R.drawable.oui_list_ic_tablet
    @DrawableRes val Laptop = R.drawable.oui_list_ic_laptop
    @DrawableRes val SdCard = R.drawable.oui_sd_card
    @DrawableRes val Settings = R.drawable.ic_oneui_settings
    @DrawableRes val Close = R.drawable.ic_oneui_close
    @DrawableRes val Storage = R.drawable.ic_oneui_storage
    @DrawableRes val Connections = R.drawable.ic_oneui_connections
}

@Composable
fun OneUiIcon(
    @DrawableRes resId: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    Icon(
        painter = painterResource(resId),
        contentDescription = contentDescription,
        modifier = modifier,
        tint = tint,
    )
}

/** Category color & inner glyph for One UI My Files–style folder tiles (Quick Access & Sidebar). */
data class OneUiFolderStyle(
    val folderColor: Color,
    @param:DrawableRes val badgeIcon: Int? = null,
)

fun oneUiFolderStyleForPath(path: String): OneUiFolderStyle {
    if ((FsPath.isOneDrive(path) || FsPath.isDropbox(path) || FsPath.isGdrive(path)) &&
        RemoteUri.relOf(path).isEmpty()
    ) {
        return OneUiFolderStyle(Color(0xFF3E91FF), OneUiIcons.Cloud)
    }
    return when (path.substringAfterLast('/').lowercase()) {
        "download", "downloads" -> OneUiFolderStyle(Color(0xFF19A97E), OneUiIcons.Download)
        "documents", "document" -> OneUiFolderStyle(Color(0xFF4C8DFF), OneUiIcons.Document)
        "pictures", "dcim", "screenshots" -> OneUiFolderStyle(Color(0xFF2B8CFF), OneUiIcons.Gallery)
        "music", "audio" -> OneUiFolderStyle(Color(0xFFE96A5B), OneUiIcons.Music)
        "movies", "videos", "video" -> OneUiFolderStyle(Color(0xFF8C62EC), OneUiIcons.Video)
        else -> OneUiFolderStyle(Color(0xFFF5B731), null)
    }
}

/**
 * Renders a vibrant One UI My Files–style folder icon (filled rounded folder silhouette with an optional
 * crisp white category emblem inside) for Quick Access cards and sidebar pinned folders.
 */
@Composable
fun OneUiFolderBadge(
    path: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    val style = oneUiFolderStyleForPath(path)
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        OneUiIcon(
            resId = OneUiIcons.FolderFilled,
            contentDescription = null,
            modifier = Modifier.size(size),
            tint = style.folderColor,
        )
        if (style.badgeIcon != null) {
            OneUiIcon(
                resId = style.badgeIcon,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = size * 0.14f)
                    .size(size * 0.44f),
                tint = Color.White,
            )
        }
    }
}

@Composable
fun OneUiCategoryTileIcon(
    @DrawableRes icon: Int,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(backgroundColor.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        OneUiIcon(
            resId = icon,
            contentDescription = null,
            modifier = Modifier.size(size * 0.72f),
            tint = backgroundColor,
        )
    }
}

@DrawableRes
fun oneUiPinIconRes(path: String, isKnownFile: Boolean = false): Int {
    if (isKnownFile) {
        return when (FileKind.fromName(FsPath.name(path))) {
            FileKind.Image -> OneUiIcons.Gallery
            FileKind.Video -> OneUiIcons.Video
            FileKind.Audio -> OneUiIcons.Music
            FileKind.Document, FileKind.Pdf, FileKind.Text -> OneUiIcons.Document
            else -> OneUiIcons.Folder
        }
    }
    if ((FsPath.isOneDrive(path) || FsPath.isDropbox(path)) && RemoteUri.relOf(path).isEmpty()) {
        return OneUiIcons.Cloud
    }
    return when (path.substringAfterLast('/').lowercase()) {
        "download", "downloads" -> OneUiIcons.Download
        "documents" -> OneUiIcons.Document
        "pictures", "dcim" -> OneUiIcons.Gallery
        "music" -> OneUiIcons.Music
        "movies", "videos" -> OneUiIcons.Video
        else -> OneUiIcons.Folder
    }
}
