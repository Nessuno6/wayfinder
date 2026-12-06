// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import android.app.ActivityOptions
import android.app.HandoffActivityData
import android.app.HandoffActivityDataRequestInfo
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.layout.ContentScale
import com.droid.wayfinder.data.formatSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.FastRewind
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.Settings
import com.droid.wayfinder.data.VideoAspectMode
import com.droid.wayfinder.data.VideoPlayerEngine
import com.droid.wayfinder.data.VideoTrackOption
import com.droid.wayfinder.data.WayfinderHandoff
import com.droid.wayfinder.ui.OneUiIcon
import com.droid.wayfinder.ui.OneUiIcons
import com.droid.wayfinder.ui.VideoPlayerGalleryHome
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.WayfinderTheme
import com.droid.wayfinder.ui.theme.rememberDevicePopupShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Optional Wayfinder Video Player plugin powered by AndroidX Media3 (ExoPlayer + Compose PlayerSurface),
 * inspired by Next Player's gesture controls (double-tap ±10s, left-edge brightness swipe, right-edge
 * volume swipe, horizontal timeline scrub, playback speed, audio/subtitle tracks, screen lock,
 * folder playlist stepping, and Android 17 Handoff with playback position).
 */
class VideoPlayerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_VIDEO_PATH = "com.droid.wayfinder.extra.VIDEO_PATH"
        const val EXTRA_START_POSITION_MS = "com.droid.wayfinder.extra.START_POSITION_MS"
        private const val WINDOWING_MODE_FREEFORM = 5
        private val cascadeCounter = AtomicInteger(0)

        fun launch(ctx: Context, path: String, startPositionMs: Long = 0L, freeform: Boolean = false) {
            val isLargeScreen = ctx.resources.configuration.smallestScreenWidthDp >= 600
            val useFreeform = freeform && isLargeScreen
            val intent = Intent(ctx, VideoPlayerActivity::class.java).apply {
                putExtra(EXTRA_VIDEO_PATH, path)
                if (startPositionMs > 0L) putExtra(EXTRA_START_POSITION_MS, startPositionMs)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (useFreeform) {
                val opts = ActivityOptions.makeBasic()
                runCatching {
                    val m = ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                    m.invoke(opts, WINDOWING_MODE_FREEFORM)
                }
                val dm = ctx.resources.displayMetrics
                val w = (dm.widthPixels * 0.72f).toInt().coerceIn(760, 1600)
                val h = (dm.heightPixels * 0.72f).toInt().coerceIn(520, 1080)
                val step = (cascadeCounter.getAndIncrement() % 5) * 32
                val left = ((dm.widthPixels - w) / 2 + step).coerceAtLeast(24)
                val top = ((dm.heightPixels - h) / 2 + step).coerceAtLeast(48)
                opts.launchBounds = Rect(left, top, left + w, top + h)
                runCatching { ctx.startActivity(intent, opts.toBundle()) }.onFailure { ctx.startActivity(intent) }
            } else {
                ctx.startActivity(intent)
            }
        }
    }

    @Volatile private var activeVideoPath: String? = null
    @Volatile private var activeVideoName: String? = null
    @Volatile private var activePositionMs: Long = 0L
    @Volatile private var isCurrentlyPlaying: Boolean = false
    @Volatile private var bgAudioEnabled: Boolean = false
    private var inPipState by mutableStateOf(false)
    private var activePlayerRef: ExoPlayer? = null

    private fun enterPipIfPossible() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isCurrentlyPlaying && !bgAudioEnabled && (activeVideoPath != null || intent.data != null)) {
            enterPipIfPossible()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipState = isInPictureInPictureMode
    }

    override fun onStop() {
        super.onStop()
        if (!bgAudioEnabled && !isInPictureInPictureMode) {
            activePlayerRef?.pause()
        }
    }

    private var selectedPathState by mutableStateOf<String?>(null)
    private var selectedUriState by mutableStateOf<Uri?>(null)
    private var startPosState by mutableLongStateOf(0L)
    private var launchedStandaloneState by mutableStateOf(false)

    private fun applyIncomingIntent(incoming: Intent) {
        val path = incoming.getStringExtra(EXTRA_VIDEO_PATH)?.takeIf { it.isNotBlank() }
            ?: incoming.data?.takeIf { it.scheme == "file" }?.path
        val uri = if (path == null) incoming.data else null
        val startPos = incoming.getLongExtra(EXTRA_START_POSITION_MS, 0L).coerceAtLeast(0L)
        if (path != null || uri != null) {
            selectedPathState = path
            selectedUriState = uri
            startPosState = startPos
            launchedStandaloneState = false
            activeVideoPath = path
            activeVideoName = path?.let { File(it).name }
            activePositionMs = startPos
        } else if (selectedPathState == null && selectedUriState == null) {
            launchedStandaloneState = true
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIncomingIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.statusBarColor = AndroidColor.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = AndroidColor.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        WayfinderHandoff.applyHandoffEnabled(this, Settings(applicationContext).handoffEnabled)
        applyIncomingIntent(intent)

        setContent {
            WayfinderTheme(dark = true) {
                // Back gesture never closes Video Player: returns to Recent Videos Home instead.
                BackHandler(enabled = true) {
                    if (selectedPathState != null || selectedUriState != null) {
                        activePlayerRef?.pause()
                        selectedPathState = null
                        selectedUriState = null
                    }
                }

                val openVideoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        selectedPathState = null
                        selectedUriState = uri
                        startPosState = 0L
                    }
                }

                if (selectedPathState == null && selectedUriState == null) {
                    VideoPlayerGalleryHome(
                        onPickVideo = { openVideoLauncher.launch(arrayOf("video/*")) },
                        onSelectLocalVideo = { file ->
                            selectedPathState = file.absolutePath
                            selectedUriState = null
                            startPosState = 0L
                        },
                    )
                } else {
                    VideoPlayerContent(
                        initialPath = selectedPathState,
                        initialUri = selectedUriState,
                        initialPositionMs = startPosState,
                        isMultiWindow = isInMultiWindowMode,
                        inPipMode = inPipState,
                        queryName = ::queryDisplayName,
                        getBrightness = { window.attributes.screenBrightness.takeIf { it >= 0f } ?: 0.5f },
                        setBrightness = { b ->
                            window.attributes = window.attributes.apply {
                                screenBrightness = b.coerceIn(0.02f, 1f)
                            }
                        },
                        onToggleSystemBars = { show ->
                            val ctrl = WindowCompat.getInsetsController(window, window.decorView)
                            if (show) ctrl.show(WindowInsetsCompat.Type.systemBars())
                            else ctrl.hide(WindowInsetsCompat.Type.systemBars())
                        },
                        onRegisterPlayer = { p -> activePlayerRef = p },
                        onBgAudioChanged = { bgAudioEnabled = it },
                        onEnterPip = ::enterPipIfPossible,
                        onPlaybackSnapshot = { path, name, posMs, playing ->
                            activeVideoPath = path
                            activeVideoName = name
                            activePositionMs = posMs
                            isCurrentlyPlaying = playing
                        },
                        onShareFile = ::shareLocalFile,
                        onShareUri = ::shareUri,
                        onClose = {
                            if (launchedStandaloneState) {
                                selectedPathState = null
                                selectedUriState = null
                            } else {
                                finish()
                            }
                        },
                    )
                }
            }
        }
    }

    @RequiresApi(37)
    override fun onHandoffActivityDataRequested(
        handoffRequestInfo: HandoffActivityDataRequestInfo,
    ): HandoffActivityData {
        val path = activeVideoPath
        val extras = if (!path.isNullOrBlank()) {
            WayfinderHandoff.buildVideoExtras(
                path = path,
                fileName = activeVideoName ?: File(path).name,
                positionMs = activePositionMs,
            )
        } else {
            WayfinderHandoff.buildBrowserExtras(path = FsPath.HOME_ROOT)
        }
        return WayfinderHandoff.buildActivityData(ComponentName(this, MainActivity::class.java), extras)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    private fun shareLocalFile(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "video/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Share ${file.name}"))
        }
    }

    private fun shareUri(uri: Uri, name: String) {
        runCatching {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "video/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Share $name"))
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayerContent(
    initialPath: String?,
    initialUri: Uri?,
    initialPositionMs: Long,
    isMultiWindow: Boolean,
    inPipMode: Boolean,
    queryName: (Uri) -> String?,
    getBrightness: () -> Float,
    setBrightness: (Float) -> Unit,
    onToggleSystemBars: (Boolean) -> Unit,
    onRegisterPlayer: (ExoPlayer?) -> Unit,
    onBgAudioChanged: (Boolean) -> Unit,
    onEnterPip: () -> Unit,
    onPlaybackSnapshot: (path: String?, name: String, posMs: Long, playing: Boolean) -> Unit,
    onShareFile: (File) -> Unit,
    onShareUri: (Uri, String) -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val audioManager = remember(ctx) { ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }

    var siblings by remember(initialPath) { mutableStateOf<List<File>>(emptyList()) }
    var currentIndex by remember(initialPath) { mutableIntStateOf(0) }

    LaunchedEffect(initialPath) {
        if (initialPath != null) {
            val target = File(initialPath)
            val list = withContext(Dispatchers.IO) {
                val parent = target.parentFile
                val all = parent?.listFiles()
                    ?.filter { it.isFile && VideoPlayerEngine.isSupportedVideo(it.name) }
                    ?.sortedBy { it.name.lowercase() }
                    .orEmpty()
                if (all.any { it.absolutePath == target.absolutePath }) all else listOf(target)
            }
            siblings = list
            currentIndex = list.indexOfFirst { it.absolutePath == target.absolutePath }.coerceAtLeast(0)
        }
    }

    val currentFile: File? = siblings.getOrNull(currentIndex)
    val displayTitle = currentFile?.name ?: initialUri?.let(queryName) ?: "Video"

    val player = remember(ctx) {
        ExoPlayer.Builder(ctx).build().apply {
            playWhenReady = true
        }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(initialPositionMs) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var videoAspect by remember { mutableFloatStateOf(16f / 9f) }
    var aspectMode by remember { mutableStateOf(VideoAspectMode.Fit) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var tracksDialogOpen by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var bgAudio by remember { mutableStateOf(false) }
    var externalSubUri by remember { mutableStateOf<Uri?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var hudBadge by remember { mutableStateOf<String?>(null) }
    var usedInitialSeek by remember { mutableStateOf(false) }

    val subPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            externalSubUri = uri
            hudBadge = "External subtitle loaded"
        }
    }

    val mediaKey = currentFile?.absolutePath ?: initialUri?.toString().orEmpty()

    // Load active video (with auto-discovered or user-picked external subtitle + saved resume position)
    LaunchedEffect(currentFile?.absolutePath, initialUri, externalSubUri) {
        val uri = when {
            currentFile != null -> Uri.fromFile(currentFile)
            initialUri != null -> initialUri
            else -> return@LaunchedEffect
        }
        val builder = MediaItem.Builder().setUri(uri)
        val subUri = externalSubUri ?: currentFile?.let { VideoPlayerEngine.findMatchingSubtitle(it) }?.let { Uri.fromFile(it) }
        if (subUri != null) {
            val subName = queryName(subUri) ?: subUri.lastPathSegment ?: "subtitle.srt"
            val subCfg = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(VideoPlayerEngine.subtitleMimeType(subName))
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(subCfg))
        }
        val preservePos = if (externalSubUri != null) player.currentPosition.coerceAtLeast(0L) else 0L
        player.setMediaItem(builder.build())
        player.prepare()
        val seekTarget = when {
            preservePos > 0L -> preservePos
            !usedInitialSeek && initialPositionMs > 0L -> {
                usedInitialSeek = true; initialPositionMs
            }
            else -> VideoPlayerEngine.loadResumePosition(ctx, mediaKey)
        }
        if (seekTarget > 0L) {
            player.seekTo(seekTarget)
            if (preservePos == 0L) hudBadge = "Resumed at ${VideoPlayerEngine.formatDuration(seekTarget)}"
        }
        player.playWhenReady = true
    }

    // Listen to player events
    DisposableEffect(player) {
        onRegisterPlayer(player)
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspect = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    durationMs = player.duration.coerceAtLeast(0L)
                } else if (playbackState == Player.STATE_ENDED && siblings.size > 1 && currentIndex < siblings.lastIndex) {
                    currentIndex += 1
                }
            }
        }
        player.addListener(listener)
        onDispose {
            VideoPlayerEngine.saveResumePosition(ctx, mediaKey, player.currentPosition, player.duration)
            onRegisterPlayer(null)
            player.removeListener(listener)
            player.release()
        }
    }

    // Poll playback position, save resume point & update Handoff snapshot
    LaunchedEffect(player, currentFile?.absolutePath, displayTitle) {
        var ticks = 0
        while (true) {
            if (!isScrubbing) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
            }
            val dur = player.duration
            if (dur > 0L) durationMs = dur
            onPlaybackSnapshot(currentFile?.absolutePath, displayTitle, positionMs, player.isPlaying)
            if (++ticks % 10 == 0 && durationMs > 0L) {
                VideoPlayerEngine.saveResumePosition(ctx, mediaKey, positionMs, durationMs)
            }
            delay(350L)
        }
    }

    // Auto-hide controls & transient HUD badge
    LaunchedEffect(controlsVisible, isPlaying, locked) {
        onToggleSystemBars(controlsVisible && !locked)
        if (controlsVisible && isPlaying && !locked) {
            delay(3500L)
            controlsVisible = false
        }
    }
    LaunchedEffect(hudBadge) {
        if (hudBadge != null) {
            delay(1100L)
            hudBadge = null
        }
    }

    fun seekBy(deltaMs: Long) {
        val target = (player.currentPosition + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(1L))
        player.seekTo(target)
        positionMs = target
        hudBadge = if (deltaMs >= 0) "+${deltaMs / 1000}s" else "${deltaMs / 1000}s"
    }

    fun stepPlaylist(delta: Int) {
        if (siblings.size <= 1) return
        currentIndex = (currentIndex + delta + siblings.size) % siblings.size
    }

    fun adjustVolume(deltaSteps: Int) {
        val am = audioManager ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val next = (curVol + deltaSteps).coerceIn(0, maxVol)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
        hudBadge = "Volume ${(next * 100) / maxVol}%"
    }

    val rootMod = Modifier
        .fillMaxSize()
        .then(if (isMultiWindow) Modifier.clip(rememberDevicePopupShape()) else Modifier)
        .background(Color.Black)
        .onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (ev.key) {
                Key.Escape -> { onClose(); true }
                Key.Spacebar -> {
                    if (player.isPlaying) player.pause() else player.play()
                    controlsVisible = true
                    true
                }
                Key.DirectionLeft -> { seekBy(-10_000L); true }
                Key.DirectionRight -> { seekBy(10_000L); true }
                Key.DirectionUp -> { adjustVolume(1); true }
                Key.DirectionDown -> { adjustVolume(-1); true }
                Key.M -> {
                    player.volume = if (player.volume > 0f) 0f else 1f
                    hudBadge = if (player.volume == 0f) "Muted" else "Unmuted"
                    true
                }
                Key.F -> {
                    val vals = VideoAspectMode.entries
                    aspectMode = vals[(aspectMode.ordinal + 1) % vals.size]
                    hudBadge = aspectMode.label
                    true
                }
                else -> false
            }
        }

    BoxWithConstraints(rootMod) {
        val boxWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val boxHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        // Video Surface with Fit / Fill / Stretch support
        val surfaceModifier = when (aspectMode) {
            VideoAspectMode.Fit -> Modifier.fillMaxWidth().aspectRatio(videoAspect.coerceIn(0.3f, 4f))
            VideoAspectMode.Stretch -> Modifier.fillMaxSize()
            VideoAspectMode.Fill -> {
                val containerAspect = boxWidthPx / boxHeightPx
                val scaleFill = if (videoAspect > containerAspect) {
                    videoAspect / containerAspect
                } else {
                    containerAspect / videoAspect
                }.coerceIn(1f, 3f)
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(videoAspect.coerceIn(0.3f, 4f))
                    .graphicsLayer(scaleX = scaleFill, scaleY = scaleFill)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(locked, durationMs) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            if (locked) return@detectTapGestures
                            if (offset.x < boxWidthPx * 0.42f) {
                                seekBy(-10_000L)
                            } else if (offset.x > boxWidthPx * 0.58f) {
                                seekBy(10_000L)
                            } else {
                                if (player.isPlaying) player.pause() else player.play()
                                hudBadge = if (player.isPlaying) "Playing" else "Paused"
                            }
                        },
                    )
                }
                .pointerInput(locked, durationMs) {
                    var dragMode = 0 // 0=undecided, 1=horiz scrub, 2=left brightness, 3=right volume
                    var startX = 0f
                    var startBright = 0.5f
                    var startVol = 0f
                    var startPos = 0L
                    var accumY = 0f
                    var accumX = 0f
                    detectDragGestures(
                        onDragStart = { offset ->
                            if (locked) return@detectDragGestures
                            dragMode = 0
                            startX = offset.x
                            startBright = getBrightness()
                            val am = audioManager
                            val maxV = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                            startVol = (am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 7).toFloat() / maxV
                            startPos = player.currentPosition.coerceAtLeast(0L)
                            accumX = 0f
                            accumY = 0f
                        },
                        onDragEnd = {
                            if (dragMode == 1 && isScrubbing) {
                                player.seekTo(scrubPositionMs)
                                positionMs = scrubPositionMs
                                isScrubbing = false
                            }
                            dragMode = 0
                        },
                        onDragCancel = {
                            isScrubbing = false
                            dragMode = 0
                        },
                        onDrag = { change, dragAmount ->
                            if (locked) return@detectDragGestures
                            change.consume()
                            accumX += dragAmount.x
                            accumY += dragAmount.y
                            if (dragMode == 0 && (abs(accumX) > 18f || abs(accumY) > 18f)) {
                                dragMode = when {
                                    abs(accumX) > abs(accumY) -> 1
                                    startX < boxWidthPx * 0.5f -> 2
                                    else -> 3
                                }
                            }
                            when (dragMode) {
                                1 -> if (durationMs > 0L) {
                                    isScrubbing = true
                                    val deltaMs = ((accumX / boxWidthPx) * 90_000f).toLong()
                                    scrubPositionMs = (startPos + deltaMs).coerceIn(0L, durationMs)
                                    hudBadge = "${VideoPlayerEngine.formatDuration(scrubPositionMs)} / ${VideoPlayerEngine.formatDuration(durationMs)}"
                                }
                                2 -> {
                                    val nextB = (startBright - accumY / (boxHeightPx * 0.65f)).coerceIn(0.02f, 1f)
                                    setBrightness(nextB)
                                    hudBadge = "Brightness ${(nextB * 100).toInt()}%"
                                }
                                3 -> {
                                    val am = audioManager ?: return@detectDragGestures
                                    val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    val nextFrac = (startVol - accumY / (boxHeightPx * 0.65f)).coerceIn(0f, 1f)
                                    val targetVol = (nextFrac * maxV).toInt().coerceIn(0, maxV)
                                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    hudBadge = "Volume ${(nextFrac * 100).toInt()}%"
                                }
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            PlayerSurface(
                player = player,
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                modifier = surfaceModifier,
            )
        }

        // Transient Center Gesture / Seek / Volume / Brightness HUD Badge
        AnimatedVisibility(
            visible = hudBadge != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Surface(
                shape = OneUiShapes.Capsule,
                color = Color(0xD91A1A1E),
            ) {
                Text(
                    text = hudBadge.orEmpty(),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .border(1.dp, Color(0x30FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }

        // Lock-screen unlock pill when locked
        AnimatedVisibility(
            visible = locked && controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .height(46.dp)
                    .clip(OneUiShapes.Capsule)
                    .background(Color(0xD9202024))
                    .border(1.dp, Color(0x30FFFFFF), OneUiShapes.Capsule)
                    .clickable { locked = false; controlsVisible = true }
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.LockOpen, "Unlock controls", tint = Color.White, modifier = Modifier.size(18.dp))
                Text("Unlock controls", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Top One UI 9 Glass Header (hidden in PiP)
        AnimatedVisibility(
            visible = controlsVisible && !locked && !inPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Back circle pill
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC222226))
                        .border(1.dp, Color(0x28FFFFFF), CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.Back, "Back", Modifier.size(20.dp), tint = Color.White)
                }

                // Title pill
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC222226))
                        .border(1.dp, Color(0x28FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = displayTitle,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (siblings.size > 1) {
                        Text(
                            text = "${currentIndex + 1}/${siblings.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFA3A3A7),
                        )
                    }
                }

                // Right action glass pill: Speed + Tracks + Lock + Share
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC222226))
                        .border(1.dp, Color(0x28FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        Text(
                            text = VideoPlayerEngine.formatSpeed(playbackSpeed),
                            color = if (playbackSpeed != 1f) Color(0xFF82B8FF) else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(OneUiShapes.Capsule)
                                .clickable { speedMenuOpen = true }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                        DropdownMenu(expanded = speedMenuOpen, onDismissRequest = { speedMenuOpen = false }) {
                            VideoPlayerEngine.PLAYBACK_SPEEDS.forEach { sp ->
                                DropdownMenuItem(
                                    text = { Text("${VideoPlayerEngine.formatSpeed(sp)} speed") },
                                    onClick = {
                                        speedMenuOpen = false
                                        playbackSpeed = sp
                                        player.setPlaybackSpeed(sp)
                                        hudBadge = "Speed ${VideoPlayerEngine.formatSpeed(sp)}"
                                    },
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (bgAudio) Color(0xFF3E91FF).copy(alpha = 0.35f) else Color.Transparent)
                            .clickable {
                                bgAudio = !bgAudio
                                onBgAudioChanged(bgAudio)
                                hudBadge = if (bgAudio) "Background audio ON" else "Background audio OFF"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Headphones, "Background audio", tint = if (bgAudio) Color(0xFF82B8FF) else Color.White, modifier = Modifier.size(18.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onEnterPip),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.PictureInPictureAlt, "Picture-in-Picture", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { tracksDialogOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Subtitles, "Audio & Subtitles", tint = Color.White, modifier = Modifier.size(19.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { locked = true; controlsVisible = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Lock, "Lock controls", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable {
                                when {
                                    currentFile != null -> onShareFile(currentFile)
                                    initialUri != null -> onShareUri(initialUri, displayTitle)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        OneUiIcon(OneUiIcons.Share, "Share", Modifier.size(18.dp), tint = Color.White)
                    }
                }
            }
        }

        // Bottom One UI 9 Glass Transport Card (hidden in PiP)
        AnimatedVisibility(
            visible = controlsVisible && !locked && !inPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                color = Color(0xD91A1A1E),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(26.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val shownPos = if (isScrubbing) scrubPositionMs else positionMs
                    val maxDur = durationMs.coerceAtLeast(1L)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = VideoPlayerEngine.formatDuration(shownPos),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Slider(
                            value = shownPos.toFloat().coerceIn(0f, maxDur.toFloat()),
                            onValueChange = {
                                isScrubbing = true
                                scrubPositionMs = it.toLong()
                            },
                            onValueChangeFinished = {
                                player.seekTo(scrubPositionMs)
                                positionMs = scrubPositionMs
                                isScrubbing = false
                            },
                            valueRange = 0f..maxDur.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color(0xFF3E91FF),
                                inactiveTrackColor = Color(0x33FFFFFF),
                            ),
                            modifier = Modifier.weight(1f).height(28.dp),
                        )
                        Text(
                            text = VideoPlayerEngine.formatDuration(durationMs),
                            color = Color(0xFFB4B4B8),
                            fontSize = 11.sp,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Aspect ratio cycle pill
                        Text(
                            text = aspectMode.label,
                            color = Color(0xFFD4D4D8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(OneUiShapes.Capsule)
                                .background(Color(0x1EFFFFFF))
                                .clickable {
                                    val vals = VideoAspectMode.entries
                                    aspectMode = vals[(aspectMode.ordinal + 1) % vals.size]
                                    hudBadge = aspectMode.label
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )

                        // Center playback transport controls
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (siblings.size > 1) {
                                TransportButton(Icons.Outlined.SkipPrevious, "Previous") { stepPlaylist(-1) }
                            }
                            TransportButton(Icons.Outlined.FastRewind, "Rewind 10s") { seekBy(-10_000L) }
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF3E91FF))
                                    .clickable {
                                        if (player.isPlaying) player.pause() else player.play()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            TransportButton(Icons.Outlined.FastForward, "Forward 10s") { seekBy(10_000L) }
                            if (siblings.size > 1) {
                                TransportButton(Icons.Outlined.SkipNext, "Next") { stepPlaylist(1) }
                            }
                        }

                        // Subtitles quick button
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(0x1EFFFFFF))
                                .clickable { tracksDialogOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.ClosedCaption, "Tracks", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Audio & Subtitle Track Selector Dialog
        if (tracksDialogOpen) {
            val audioTracks = remember(player.currentTracks) { extractTracks(player, C.TRACK_TYPE_AUDIO) }
            val textTracks = remember(player.currentTracks) { extractTracks(player, C.TRACK_TYPE_TEXT) }
            AlertDialog(
                onDismissRequest = { tracksDialogOpen = false },
                title = { Text("Audio & Subtitles") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Audio tracks", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        if (audioTracks.isEmpty()) {
                            Text("Default audio track", style = MaterialTheme.typography.bodySmall)
                        } else {
                            audioTracks.forEach { t ->
                                TrackChoiceRow(label = t.label, selected = t.selected) {
                                    t.group?.let { grp ->
                                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                            .setOverrideForType(TrackSelectionOverride(grp, t.trackIndex))
                                            .build()
                                    }
                                    tracksDialogOpen = false
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Subtitles", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        TrackChoiceRow(
                            label = "Off",
                            selected = textTracks.none { it.selected },
                        ) {
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                            tracksDialogOpen = false
                        }
                        textTracks.forEach { t ->
                            TrackChoiceRow(label = t.label, selected = t.selected) {
                                t.group?.let { grp ->
                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setOverrideForType(TrackSelectionOverride(grp, t.trackIndex))
                                        .build()
                                }
                                tracksDialogOpen = false
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = {
                                tracksDialogOpen = false
                                subPickerLauncher.launch(arrayOf("application/x-subrip", "text/vtt", "text/*", "*/*"))
                            },
                            shape = OneUiShapes.Capsule,
                        ) {
                            Text("Load external subtitle (.srt / .vtt)")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { tracksDialogOpen = false }) { Text("Done") }
                },
            )
        }
    }
}

@Composable
private fun TransportButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun TrackChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (selected) "●  $label" else "○  $label",
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(UnstableApi::class)
private fun extractTracks(player: ExoPlayer, trackType: Int): List<VideoTrackOption> {
    val out = mutableListOf<VideoTrackOption>()
    player.currentTracks.groups.forEachIndexed { gIdx, group ->
        if (group.type == trackType) {
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val lang = fmt.language?.uppercase()?.takeIf { it.isNotBlank() }
                val lbl = fmt.label?.takeIf { it.isNotBlank() }
                val name = listOfNotNull(lbl, lang).joinToString(" · ").ifEmpty {
                    "${VideoPlayerEngine.trackTypeLabel(trackType)} ${out.size + 1}"
                }
                out.add(
                    VideoTrackOption(
                        groupIndex = gIdx,
                        trackIndex = tIdx,
                        label = name,
                        selected = group.isTrackSelected(tIdx),
                        group = group.mediaTrackGroup,
                    ),
                )
            }
        }
    }
    return out
}

/**
 * Standalone One UI 9 Video Player Home screen shown when launched from the App Drawer ("Video Player").
 * Scans recent videos across DCIM, Movies, and Download with Coil video frame thumbnails & resume badges.
 */
@Composable
private fun VideoPlayerStandaloneHome(
    onPickVideo: () -> Unit,
    onSelectLocalVideo: (File) -> Unit,
) {
    val ctx = LocalContext.current
    var videos by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) {
            val root = Environment.getExternalStorageDirectory()
            val dirs = listOf(
                File(root, "Movies"),
                File(root, "DCIM"),
                File(root, "Download"),
            )
            dirs.filter { it.isDirectory }
                .flatMap { d ->
                    d.walkTopDown().maxDepth(3)
                        .filter { it.isFile && !it.name.startsWith('.') && VideoPlayerEngine.isSupportedVideo(it.name) }
                        .toList()
                }
                .distinctBy { it.absolutePath }
                .sortedByDescending { it.lastModified() }
                .take(100)
        }
        videos = found
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF010102))
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Video Player",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                )
                Text(
                    text = "Media3 · PiP · Subtitles · Handoff",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF9E9EA4),
                )
            }
            Button(
                onClick = onPickVideo,
                shape = OneUiShapes.Capsule,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7238EB)),
            ) {
                Text("Open file", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color(0xFF9A5BFF))
            }
            videos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OneUiIcon(OneUiIcons.Video, null, Modifier.size(48.dp), tint = Color(0xFF6E6E74))
                    Text("No recent videos found", color = Color(0xFFA0A0A6))
                    Button(onClick = onPickVideo, shape = OneUiShapes.Capsule) { Text("Browse videos") }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 156.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(videos, key = { it.absolutePath }) { file ->
                    val resumeMs = remember(file.absolutePath) { VideoPlayerEngine.loadResumePosition(ctx, file.absolutePath) }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF17171B))
                            .clickable { onSelectLocalVideo(file) },
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF0E0E12)),
                            contentAlignment = Alignment.Center,
                        ) {
                            coil3.compose.AsyncImage(
                                model = file,
                                contentDescription = file.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (resumeMs > 0L) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.dp)
                                        .clip(OneUiShapes.Capsule)
                                        .background(Color(0xCC000000))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = "Resume ${VideoPlayerEngine.formatDuration(resumeMs)}",
                                        fontSize = 9.sp,
                                        color = Color(0xFFD0B8FF),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(file.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(formatSize(file.length()), color = Color(0xFF9898A0), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
