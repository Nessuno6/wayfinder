// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import java.util.Locale

enum class VideoAspectMode(val label: String) {
    Fit("Fit"),
    Fill("Fill"),
    Stretch("Stretch"),
}

data class VideoTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val selected: Boolean,
    val group: TrackGroup? = null,
)

/**
 * Format & utility helpers for the optional Wayfinder Video Player plugin (Media3 ExoPlayer).
 */
object VideoPlayerEngine {
    val VIDEO_EXTENSIONS: Set<String> = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "3g2", "ts", "m2ts", "mts", "flv", "ogv", "wmv",
    )

    val PLAYBACK_SPEEDS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    fun isSupportedVideo(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in VIDEO_EXTENSIONS
    }

    fun formatDuration(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSec = clamped / 1000L
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(Locale.US, hours, mins, secs)
        } else {
            "%02d:%02d".format(Locale.US, mins, secs)
        }
    }

    fun formatSpeed(speed: Float): String = when {
        speed == 1.0f -> "1×"
        speed == 2.0f -> "2×"
        speed == 0.5f -> "0.5×"
        speed == 1.5f -> "1.5×"
        else -> "${speed}×"
    }

    fun trackTypeLabel(trackType: Int): String = when (trackType) {
        C.TRACK_TYPE_AUDIO -> "Audio"
        C.TRACK_TYPE_TEXT -> "Subtitles"
        else -> "Track"
    }
}
