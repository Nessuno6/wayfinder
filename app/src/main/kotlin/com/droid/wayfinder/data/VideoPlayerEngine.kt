// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import java.io.File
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
 * Format, external subtitle discovery, and per-file resume position helpers for Wayfinder Video Player.
 */
object VideoPlayerEngine {
    val VIDEO_EXTENSIONS: Set<String> = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "3g2", "ts", "m2ts", "mts", "flv", "ogv", "wmv",
    )

    val PLAYBACK_SPEEDS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    private const val RESUME_PREFS = "wayfinder_video_resume"

    fun isSupportedVideo(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in VIDEO_EXTENSIONS
    }

    /** Auto-discovers a matching sidecar subtitle (.srt / .vtt / .ass) in the same folder as [videoFile]. */
    fun findMatchingSubtitle(videoFile: File): File? {
        val parent = videoFile.parentFile ?: return null
        val base = videoFile.nameWithoutExtension
        for (ext in listOf("srt", "vtt", "ass", "ssa")) {
            val cand = File(parent, "$base.$ext")
            if (cand.isFile && cand.length() > 0L) return cand
        }
        return null
    }

    fun subtitleMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "vtt" -> MimeTypes.TEXT_VTT
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        else -> MimeTypes.APPLICATION_SUBRIP
    }

    fun saveResumePosition(context: Context, key: String, positionMs: Long, durationMs: Long) {
        if (key.isBlank() || durationMs <= 15_000L) return
        val prefs = context.applicationContext.getSharedPreferences(RESUME_PREFS, Context.MODE_PRIVATE)
        val frac = positionMs.toFloat() / durationMs.toFloat()
        if (positionMs < 3_000L || frac > 0.94f) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putLong(key, positionMs).apply()
        }
    }

    fun loadResumePosition(context: Context, key: String): Long {
        if (key.isBlank()) return 0L
        return context.applicationContext.getSharedPreferences(RESUME_PREFS, Context.MODE_PRIVATE)
            .getLong(key, 0L)
            .coerceAtLeast(0L)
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
