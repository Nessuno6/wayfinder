// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import android.app.ActivityOptions
import android.app.HandoffActivityData
import android.app.HandoffActivityDataRequestInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.droid.wayfinder.data.DecodedPhoto
import com.droid.wayfinder.data.EraserPoint
import com.droid.wayfinder.data.EraserStroke
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.NeuralPhotoEngine
import com.droid.wayfinder.data.NeuralSceneAnalysis
import com.droid.wayfinder.data.PhotoAdjustments
import com.droid.wayfinder.data.PhotoEditStore
import com.droid.wayfinder.data.PhotoEditorEngine
import com.droid.wayfinder.data.PhotoExportFormat
import com.droid.wayfinder.data.PhotoFormatEngine
import com.droid.wayfinder.data.PhotoMetadata
import com.droid.wayfinder.data.RgbHistogram
import com.droid.wayfinder.data.Settings
import com.droid.wayfinder.data.WayfinderHandoff
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.ui.OneUiIcon
import com.droid.wayfinder.ui.OneUiIcons
import com.droid.wayfinder.ui.PhotoEditorStudioPanel
import com.droid.wayfinder.ui.RawStudioGalleryHome
import com.droid.wayfinder.ui.StudioMode
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.WayfinderTheme
import com.droid.wayfinder.ui.theme.rememberDevicePopupShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Optional Wayfinder Photos plugin viewer supporting PNG, JPG, HEIC, HEIF, AVIF, WebP, GIF, BMP,
 * TIFF, and Camera RAW (DNG / Expert RAW, CR2, CR3, NEF, ARW, RAF, ORF, RW2) with EXIF metadata,
 * pinch/pan zoom, rotation, folder gallery stepping, and PNG/JPEG/WebP export conversion.
 */
class PhotoViewerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PHOTO_PATH = "com.droid.wayfinder.extra.PHOTO_PATH"
        private const val WINDOWING_MODE_FREEFORM = 5
        private val cascadeCounter = AtomicInteger(0)

        fun launch(ctx: Context, path: String, freeform: Boolean = false) {
            val isLargeScreen = ctx.resources.configuration.smallestScreenWidthDp >= 600
            val useFreeform = freeform && isLargeScreen
            val intent = Intent(ctx, PhotoViewerActivity::class.java).apply {
                putExtra(EXTRA_PHOTO_PATH, path)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (useFreeform) {
                val opts = ActivityOptions.makeBasic()
                runCatching {
                    val m = ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                    m.invoke(opts, WINDOWING_MODE_FREEFORM)
                }
                val dm = ctx.resources.displayMetrics
                val w = (dm.widthPixels * 0.68f).toInt().coerceIn(720, 1520)
                val h = (dm.heightPixels * 0.76f).toInt().coerceIn(580, 1140)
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

    @Volatile private var activePhotoPath: String? = null
    @Volatile private var activePhotoName: String? = null
    private var selectedPathState by mutableStateOf<String?>(null)
    private var selectedUriState by mutableStateOf<Uri?>(null)
    private var startInEditorState by mutableStateOf(false)
    private var launchedStandaloneState by mutableStateOf(false)

    private fun applyIncomingIntent(incoming: Intent) {
        val path = incoming.getStringExtra(EXTRA_PHOTO_PATH)?.takeIf { it.isNotBlank() }
            ?: incoming.data?.takeIf { it.scheme == "file" }?.path
        val uri = if (path == null) incoming.data else null
        if (path != null || uri != null) {
            selectedPathState = path
            selectedUriState = uri
            startInEditorState = incoming.action == Intent.ACTION_EDIT
            launchedStandaloneState = false
            activePhotoPath = path
            activePhotoName = path?.let { File(it).name }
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
        // Request HDR swapchain so Ultra HDR Gainmap & 10-bit/16-bit HDR photos render at peak HDR brightness even while editing.
        runCatching { window.colorMode = ActivityInfo.COLOR_MODE_HDR }
        @Suppress("DEPRECATION")
        window.statusBarColor = AndroidColor.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = AndroidColor.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        WayfinderHandoff.applyHandoffEnabled(this, Settings(applicationContext).handoffEnabled)
        applyIncomingIntent(intent)

        setContent {
            WayfinderTheme(dark = true) {
                val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        selectedPathState = null
                        selectedUriState = uri
                        startInEditorState = true
                    }
                }

                if (selectedPathState == null && selectedUriState == null) {
                    RawStudioGalleryHome(
                        onPickDocument = {
                            openDocLauncher.launch(arrayOf("image/*", "application/octet-stream"))
                        },
                        onSelectLocalPhoto = { file ->
                            selectedPathState = file.absolutePath
                            selectedUriState = null
                            startInEditorState = true
                        },
                    )
                } else {
                    PhotoViewerContent(
                        initialPath = selectedPathState,
                        initialUri = selectedUriState,
                        startEditing = startInEditorState,
                        isMultiWindow = isInMultiWindowMode,
                        queryName = ::queryDisplayName,
                        onActivePhotoChanged = { path, name ->
                            activePhotoPath = path
                            activePhotoName = name
                        },
                        onShareFile = ::shareLocalFile,
                        onShareUri = ::shareUri,
                        onBackToGallery = {
                            selectedPathState = null
                            selectedUriState = null
                        },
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
        val path = activePhotoPath
        val extras = if (!path.isNullOrBlank()) {
            WayfinderHandoff.buildPhotoExtras(
                path = path,
                fileName = activePhotoName ?: File(path).name,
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
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Share ${file.name}"))
        }
    }

    private fun shareUri(uri: Uri, name: String) {
        runCatching {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Share $name"))
        }
    }
}

private enum class TabletDockPosition(val label: String) {
    Right("Right"),
    Bottom("Bottom"),
    Left("Left"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoViewerContent(
    initialPath: String?,
    initialUri: Uri?,
    startEditing: Boolean = false,
    isMultiWindow: Boolean,
    queryName: (Uri) -> String?,
    onActivePhotoChanged: (path: String?, name: String) -> Unit,
    onShareFile: (File) -> Unit,
    onShareUri: (Uri, String) -> Unit,
    onBackToGallery: () -> Unit,
    onClose: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    var siblings by remember(initialPath) { mutableStateOf<List<File>>(emptyList()) }
    var currentIndex by remember(initialPath) { mutableIntStateOf(0) }
    var decoded by remember { mutableStateOf<DecodedPhoto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var chromeVisible by remember { mutableStateOf(true) }
    var showInfo by remember { mutableStateOf(false) }
    var showEditor by remember(initialPath, initialUri) { mutableStateOf(startEditing) }
    var studioMode by remember(initialPath, initialUri) { mutableStateOf(StudioMode.Edit) }
    var tabletDockPosition by remember { mutableStateOf(TabletDockPosition.Right) }
    var adjustments by remember { mutableStateOf(PhotoAdjustments()) }
    var undoStack by remember { mutableStateOf<List<PhotoAdjustments>>(emptyList()) }
    var redoStack by remember { mutableStateOf<List<PhotoAdjustments>>(emptyList()) }
    var eraserActive by remember { mutableStateOf(false) }
    var relightActive by remember { mutableStateOf(false) }
    var eraserStrokes by remember { mutableStateOf<List<EraserStroke>>(emptyList()) }
    var activeStrokePoints by remember { mutableStateOf<List<EraserPoint>>(emptyList()) }
    var pendingUriExportFormat by remember { mutableStateOf<PhotoExportFormat?>(null) }
    var compareOriginal by remember { mutableStateOf(false) }
    var histogram by remember { mutableStateOf<RgbHistogram?>(null) }
    var sceneAnalysis by remember { mutableStateOf<NeuralSceneAnalysis?>(null) }
    var analyzingScene by remember { mutableStateOf(false) }
    var imageBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var exporting by remember { mutableStateOf(false) }
    var exportMenuOpen by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    // Discover sibling photos in the same folder when viewing a local file
    LaunchedEffect(initialPath) {
        if (initialPath != null) {
            val target = File(initialPath)
            val list = withContext(Dispatchers.IO) {
                val parent = target.parentFile
                val all = parent?.listFiles()
                    ?.filter { it.isFile && PhotoFormatEngine.isSupportedPhoto(it.name) }
                    ?.sortedBy { it.name.lowercase() }
                    .orEmpty()
                if (all.any { it.absolutePath == target.absolutePath }) all else listOf(target)
            }
            siblings = list
            currentIndex = list.indexOfFirst { it.absolutePath == target.absolutePath }.coerceAtLeast(0)
        }
    }

    val currentFile: File? = siblings.getOrNull(currentIndex)
    val displayTitle = currentFile?.name ?: initialUri?.let(queryName) ?: "Photo"

    LaunchedEffect(currentFile?.absolutePath, displayTitle) {
        onActivePhotoChanged(currentFile?.absolutePath, displayTitle)
    }

    // Decode active photo whenever index or URI changes
    LaunchedEffect(currentFile?.absolutePath, initialUri) {
        loading = true
        error = null
        scale = 1f
        offset = Offset.Zero
        rotationDeg = 0f
        adjustments = PhotoAdjustments()
        undoStack = emptyList()
        redoStack = emptyList()
        eraserStrokes = emptyList()
        activeStrokePoints = emptyList()
        compareOriginal = false
        histogram = null
        sceneAnalysis = null
        analyzingScene = false
        toastMsg = null
        val result = withContext(Dispatchers.IO) {
            when {
                currentFile != null -> PhotoFormatEngine.decodeFile(currentFile)
                initialUri != null -> PhotoFormatEngine.decodeUri(ctx, initialUri, displayTitle)
                else -> Result.failure(IllegalArgumentException("No photo specified"))
            }
        }
        result.fold(
            onSuccess = { photo ->
                decoded = photo
                loading = false
                // Restore saved non-destructive sidecar edit recipe if one exists
                if (currentFile != null) {
                    val saved = withContext(Dispatchers.IO) { PhotoEditStore.load(ctx, currentFile.absolutePath) }
                    if (saved != null) {
                        adjustments = saved.first
                        rotationDeg = saved.second
                    }
                }
                histogram = withContext(Dispatchers.Default) {
                    PhotoEditorEngine.computeHistogram(photo.bitmap)
                }
            },
            onFailure = { e ->
                decoded = null
                error = e.message ?: "Couldn't open photo"
                loading = false
            },
        )
    }

    // Run on-device Snapdragon/MediaTek NPU Subject Segmentation & Face Detection when AI Studio opens
    LaunchedEffect(decoded?.bitmap, showEditor, studioMode) {
        val bmp = decoded?.bitmap ?: return@LaunchedEffect
        if (showEditor && studioMode == StudioMode.Ai && sceneAnalysis == null && !analyzingScene) {
            analyzingScene = true
            sceneAnalysis = runCatching { NeuralPhotoEngine.analyzeScene(ctx, bmp) }.getOrNull()
            analyzingScene = false
        }
    }

    // Persist non-destructive sidecar edit recipe automatically for local files
    LaunchedEffect(currentFile?.absolutePath, adjustments, rotationDeg) {
        val path = currentFile?.absolutePath ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            PhotoEditStore.save(ctx, path, adjustments, rotationDeg)
        }
    }

    val saveUriLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        val fmt = pendingUriExportFormat ?: PhotoExportFormat.JPEG
        pendingUriExportFormat = null
        val bmp = decoded?.bitmap ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        exporting = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val rendered = PhotoEditorEngine.renderEditedBitmap(bmp, adjustments, rotationDeg, sceneAnalysis)
                    try {
                        val cf = when (fmt) {
                            PhotoExportFormat.PNG -> android.graphics.Bitmap.CompressFormat.PNG
                            PhotoExportFormat.JPEG -> android.graphics.Bitmap.CompressFormat.JPEG
                            PhotoExportFormat.WEBP -> android.graphics.Bitmap.CompressFormat.WEBP_LOSSY
                        }
                        val q = if (fmt == PhotoExportFormat.PNG) 100 else 92
                        ctx.contentResolver.openOutputStream(uri)?.use { out ->
                            rendered.compress(cf, q, out)
                            out.flush()
                        } ?: throw java.io.IOException("Couldn't write destination")
                    } finally {
                        if (rendered !== bmp) rendered.recycle()
                    }
                }
            }
            exporting = false
            toastMsg = res.fold(onSuccess = { "Saved edited copy" }, onFailure = { e -> "Save failed: ${e.message}" })
        }
    }

    fun applyAdjustments(next: PhotoAdjustments) {
        if (next == adjustments) return
        undoStack = (undoStack + adjustments).takeLast(30)
        redoStack = emptyList()
        adjustments = next
        compareOriginal = false
    }

    fun doUndo() {
        val prev = undoStack.lastOrNull() ?: return
        redoStack = (redoStack + adjustments).takeLast(30)
        undoStack = undoStack.dropLast(1)
        adjustments = prev
    }

    fun doRedo() {
        val next = redoStack.lastOrNull() ?: return
        undoStack = (undoStack + adjustments).takeLast(30)
        redoStack = redoStack.dropLast(1)
        adjustments = next
    }

    fun applyEraserNow() {
        val cur = decoded ?: return
        if (eraserStrokes.isEmpty()) return
        val strokesSnapshot = eraserStrokes
        eraserStrokes = emptyList()
        activeStrokePoints = emptyList()
        scope.launch {
            toastMsg = "Erasing object…"
            val erasedBmp = withContext(Dispatchers.Default) {
                PhotoEditStore.applyObjectEraser(cur.bitmap, strokesSnapshot)
            }
            decoded = cur.copy(bitmap = erasedBmp)
            toastMsg = "Object erased"
        }
    }

    fun step(delta: Int) {
        if (siblings.size <= 1) return
        currentIndex = (currentIndex + delta + siblings.size) % siblings.size
    }

    // Back gesture should never close RAW Studio: dismiss overlays first, then return to RAW Studio Home gallery.
    BackHandler(enabled = true) {
        when {
            eraserActive -> eraserActive = false
            showInfo -> showInfo = false
            else -> onBackToGallery()
        }
    }

    val rootMod = Modifier
        .fillMaxSize()
        .then(if (isMultiWindow) Modifier.clip(rememberDevicePopupShape()) else Modifier)
        .background(Color(0xFF010102))
        .onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                ev.key == Key.Escape -> { onClose(); true }
                ev.key == Key.DirectionLeft -> { step(-1); true }
                ev.key == Key.DirectionRight -> { step(1); true }
                ev.key == Key.R -> { rotationDeg = (rotationDeg + 90f) % 360f; true }
                ev.key == Key.I -> { showInfo = !showInfo; true }
                ev.isCtrlPressed && (ev.key == Key.Equals || ev.key == Key.NumPadAdd) -> {
                    scale = (scale * 1.25f).coerceAtMost(8f); true
                }
                ev.isCtrlPressed && (ev.key == Key.Minus || ev.key == Key.NumPadSubtract) -> {
                    scale = (scale / 1.25f).coerceAtLeast(1f)
                    if (scale == 1f) offset = Offset.Zero
                    true
                }
                ev.isCtrlPressed && ev.key == Key.Zero -> {
                    scale = 1f; offset = Offset.Zero; true
                }
                else -> false
            }
        }

    androidx.compose.foundation.layout.BoxWithConstraints(rootMod) {
        val isNarrowPhone = maxWidth < 520.dp
        val isTabletLayout = maxWidth >= 600.dp
        val isHdr = decoded?.metadata?.isHdr == true

        val onAutoEnhanceAction: () -> Unit = {
            val bmp = decoded?.bitmap
            if (bmp != null) {
                scope.launch {
                    val auto = withContext(Dispatchers.Default) { PhotoEditorEngine.autoEnhance(bmp) }
                    adjustments = auto
                    compareOriginal = false
                    toastMsg = "Auto-enhanced"
                }
            }
        }
        val onSaveCopyAction: (PhotoExportFormat) -> Unit = { fmt ->
            val bmp = decoded?.bitmap
            val file = currentFile
            val dir = file?.parentFile
            if (bmp != null && file != null && dir != null) {
                exporting = true
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        val rendered = PhotoEditorEngine.renderEditedBitmap(bmp, adjustments, rotationDeg, sceneAnalysis)
                        try {
                            PhotoFormatEngine.exportConverted(rendered, file.name, dir, fmt)
                        } finally {
                            if (rendered !== bmp) rendered.recycle()
                        }
                    }
                    exporting = false
                    toastMsg = res.fold(
                        onSuccess = { saved -> "Saved ${saved.name}" },
                        onFailure = { e -> "Save failed: ${e.message}" },
                    )
                }
            } else if (bmp != null) {
                pendingUriExportFormat = fmt
                val base = displayTitle.substringBeforeLast('.').ifBlank { "edited_photo" }
                saveUriLauncher.launch("${base}_edited.${fmt.ext}")
            }
        }

        val photoViewport: @Composable (Modifier) -> Unit = { vpMod ->
            Box(
                modifier = vpMod
                    .pointerInput(showEditor) {
                        detectTapGestures(
                            onTap = { if (!showEditor) chromeVisible = !chromeVisible },
                            onDoubleTap = {
                                if (scale > 1.05f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 8f)
                            scale = nextScale
                            offset = if (nextScale > 1.02f) offset + pan else Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loading -> CircularProgressIndicator(color = Color(0xFF5FA4FF))
                    error != null -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        OneUiIcon(OneUiIcons.Gallery, null, Modifier.size(48.dp), tint = Color(0xFF848487))
                        Text(error!!, color = Color(0xFFFF6B61), style = MaterialTheme.typography.bodyLarge)
                    }
                    decoded != null -> {
                        val bmp = decoded!!.bitmap
                        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                        val activeAdj = if (compareOriginal) PhotoAdjustments() else adjustments
                        val gpuEffect = remember(activeAdj, imageBoxSize, isHdr, sceneAnalysis) {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                PhotoEditorEngine.createAgslRenderEffect(
                                    adj = activeAdj,
                                    widthPx = imageBoxSize.width.toFloat(),
                                    heightPx = imageBoxSize.height.toFloat(),
                                    bitmapWidth = bmp.width,
                                    bitmapHeight = bmp.height,
                                    isHdr = isHdr,
                                    sceneAnalysis = sceneAnalysis,
                                )?.asComposeRenderEffect()
                            } else null
                        }
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = displayTitle,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .onSizeChanged { imageBoxSize = it }
                                .graphicsLayer(
                                    scaleX = scale * (if (!compareOriginal && adjustments.flipH) -1f else 1f),
                                    scaleY = scale * (if (!compareOriginal && adjustments.flipV) -1f else 1f),
                                    translationX = offset.x,
                                    translationY = offset.y,
                                    rotationZ = rotationDeg + (if (compareOriginal) 0f else adjustments.straightenDeg),
                                    renderEffect = gpuEffect,
                                ),
                        )
                        // Interactive Relight 3D Key-Light Orb (drag anywhere on the photo to reposition the light)
                        if (showEditor && relightActive && imageBoxSize.width > 0 && imageBoxSize.height > 0) {
                            val fitScale = kotlin.math.min(
                                imageBoxSize.width.toFloat() / bmp.width.coerceAtLeast(1),
                                imageBoxSize.height.toFloat() / bmp.height.coerceAtLeast(1),
                            )
                            val dstW = bmp.width * fitScale
                            val dstH = bmp.height * fitScale
                            val dstL = (imageBoxSize.width - dstW) * 0.5f
                            val dstT = (imageBoxSize.height - dstH) * 0.5f
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(bmp, imageBoxSize) {
                                        detectDragGestures(
                                            onDragStart = { pos ->
                                                val nx = (((pos.x - dstL) / dstW).coerceIn(0f, 1f) - 0.5f) * 200f
                                                val ny = (((pos.y - dstT) / dstH).coerceIn(0f, 1f) - 0.5f) * 200f
                                                val base = if (adjustments.relightStrength <= 0f) adjustments.copy(relightStrength = 60f) else adjustments
                                                adjustments = base.copy(relightX = nx, relightY = ny)
                                                compareOriginal = false
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                val pos = change.position
                                                val nx = (((pos.x - dstL) / dstW).coerceIn(0f, 1f) - 0.5f) * 200f
                                                val ny = (((pos.y - dstT) / dstH).coerceIn(0f, 1f) - 0.5f) * 200f
                                                val base = if (adjustments.relightStrength <= 0f) adjustments.copy(relightStrength = 60f) else adjustments
                                                adjustments = base.copy(relightX = nx, relightY = ny)
                                                compareOriginal = false
                                            },
                                        )
                                    },
                            ) {
                                val lx = dstL + (0.5f + adjustments.relightX / 200f) * dstW
                                val ly = dstT + (0.5f + adjustments.relightY / 200f) * dstH
                                val orbColor = if (adjustments.relightWarmth >= 0f) Color(0xFFFFD480) else Color(0xFF9ED4FF)
                                val alphaGlow = if (adjustments.relightStrength > 0f) 0.45f else 0.20f
                                drawCircle(color = orbColor.copy(alpha = alphaGlow * 0.45f), radius = 34.dp.toPx(), center = Offset(lx, ly))
                                drawCircle(color = orbColor.copy(alpha = alphaGlow), radius = 16.dp.toPx(), center = Offset(lx, ly))
                                drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(lx, ly))
                            }
                        }
                        // Interactive Object Eraser brush overlay when AI Studio → Eraser is active
                        if (eraserActive && imageBoxSize.width > 0 && imageBoxSize.height > 0) {
                            val fitScale = kotlin.math.min(
                                imageBoxSize.width.toFloat() / bmp.width.coerceAtLeast(1),
                                imageBoxSize.height.toFloat() / bmp.height.coerceAtLeast(1),
                            )
                            val dstW = bmp.width * fitScale
                            val dstH = bmp.height * fitScale
                            val dstL = (imageBoxSize.width - dstW) * 0.5f
                            val dstT = (imageBoxSize.height - dstH) * 0.5f
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(bmp, imageBoxSize) {
                                        detectDragGestures(
                                            onDragStart = { pos ->
                                                val nx = ((pos.x - dstL) / dstW).coerceIn(0f, 1f)
                                                val ny = ((pos.y - dstT) / dstH).coerceIn(0f, 1f)
                                                activeStrokePoints = listOf(EraserPoint(nx, ny))
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                val pos = change.position
                                                val nx = ((pos.x - dstL) / dstW).coerceIn(0f, 1f)
                                                val ny = ((pos.y - dstT) / dstH).coerceIn(0f, 1f)
                                                activeStrokePoints = activeStrokePoints + EraserPoint(nx, ny)
                                            },
                                            onDragEnd = {
                                                if (activeStrokePoints.isNotEmpty()) {
                                                    eraserStrokes = eraserStrokes + EraserStroke(activeStrokePoints)
                                                    activeStrokePoints = emptyList()
                                                }
                                            },
                                        )
                                    },
                            ) {
                                val rPx = kotlin.math.min(dstW, dstH) * 0.035f
                                val allStrokes = eraserStrokes.map { it.points } + listOf(activeStrokePoints)
                                allStrokes.forEach { pts ->
                                    pts.forEach { pt ->
                                        drawCircle(
                                            color = Color(0x88FF4D8D),
                                            radius = rPx,
                                            center = Offset(dstL + pt.x * dstW, dstT + pt.y * dstH),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isTabletLayout && showEditor && decoded != null && tabletDockPosition != TabletDockPosition.Bottom) {
            val dockOnLeft = tabletDockPosition == TabletDockPosition.Left
            val sideDock: @Composable () -> Unit = {
                Column(
                    modifier = Modifier
                        .width(340.dp)
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(
                            top = 66.dp,
                            start = if (dockOnLeft) 12.dp else 0.dp,
                            end = if (dockOnLeft) 0.dp else 12.dp,
                            bottom = 12.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (toastMsg != null) {
                        Surface(shape = OneUiShapes.Capsule, color = Color(0xE63A3A3D)) {
                            Text(
                                text = toastMsg!!,
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                    PhotoEditorStudioPanel(
                        studioMode = studioMode,
                        onStudioModeChange = { studioMode = it },
                        adjustments = adjustments,
                        histogram = histogram,
                        sceneAnalysis = sceneAnalysis,
                        analyzingScene = analyzingScene,
                        isHdr = isHdr,
                        sidePanelMode = true,
                        compareOriginal = compareOriginal,
                        exporting = exporting,
                        canSave = decoded != null,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        eraserActive = eraserActive,
                        eraserStrokeCount = eraserStrokes.size,
                        onUndo = ::doUndo,
                        onRedo = ::doRedo,
                        onToggleEraser = { eraserActive = it },
                        onToggleRelight = { relightActive = it },
                        onApplyEraser = ::applyEraserNow,
                        onClearEraser = { eraserStrokes = emptyList(); activeStrokePoints = emptyList() },
                        onAdjustmentsChange = ::applyAdjustments,
                        onAutoEnhance = onAutoEnhanceAction,
                        onRotate90 = { rotationDeg = (rotationDeg + 90f) % 360f },
                        onToggleCompare = { compareOriginal = !compareOriginal },
                        onReset = { applyAdjustments(PhotoAdjustments()); rotationDeg = 0f },
                        onSaveCopy = onSaveCopyAction,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
            val vpBaseMod = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(
                    top = 66.dp,
                    start = if (dockOnLeft) 8.dp else 16.dp,
                    end = if (dockOnLeft) 16.dp else 8.dp,
                    bottom = 12.dp,
                )
            // Tablet / Desktop: Unobstructed HDR photo alongside the RAW Studio side dock (Left or Right).
            Row(Modifier.fillMaxSize()) {
                if (dockOnLeft) {
                    sideDock()
                    photoViewport(Modifier.weight(1f).then(vpBaseMod))
                } else {
                    photoViewport(Modifier.weight(1f).then(vpBaseMod))
                    sideDock()
                }
            }
        } else {
            // Phone (or non-editing view): Photo cleanly in the upper room, single-slider studio dock at the bottom.
            Column(Modifier.fillMaxSize()) {
                photoViewport(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(
                            if (showEditor) {
                                Modifier
                                    .windowInsetsPadding(WindowInsets.statusBars)
                                    .padding(top = 64.dp, start = 10.dp, end = 10.dp, bottom = 6.dp)
                            } else {
                                Modifier
                            },
                        ),
                )
                if (showEditor && decoded != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (toastMsg != null) {
                            Surface(shape = OneUiShapes.Capsule, color = Color(0xE63A3A3D)) {
                                Text(
                                    text = toastMsg!!,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                )
                            }
                        }
                        PhotoEditorStudioPanel(
                            studioMode = studioMode,
                            onStudioModeChange = { studioMode = it },
                            adjustments = adjustments,
                            histogram = histogram,
                            sceneAnalysis = sceneAnalysis,
                            analyzingScene = analyzingScene,
                            isHdr = isHdr,
                            sidePanelMode = false,
                            compareOriginal = compareOriginal,
                            exporting = exporting,
                            canSave = decoded != null,
                            canUndo = undoStack.isNotEmpty(),
                            canRedo = redoStack.isNotEmpty(),
                            eraserActive = eraserActive,
                            eraserStrokeCount = eraserStrokes.size,
                            onUndo = ::doUndo,
                            onRedo = ::doRedo,
                            onToggleEraser = { eraserActive = it },
                            onToggleRelight = { relightActive = it },
                            onApplyEraser = ::applyEraserNow,
                            onClearEraser = { eraserStrokes = emptyList(); activeStrokePoints = emptyList() },
                            onAdjustmentsChange = ::applyAdjustments,
                            onAutoEnhance = onAutoEnhanceAction,
                            onRotate90 = { rotationDeg = (rotationDeg + 90f) % 360f },
                            onToggleCompare = { compareOriginal = !compareOriginal },
                            onReset = { applyAdjustments(PhotoAdjustments()); rotationDeg = 0f },
                            onSaveCopy = onSaveCopyAction,
                        )
                    }
                }
            }
        }

        // Top Floating One UI 9 Glass Header (always visible while editing)
        AnimatedVisibility(
            visible = chromeVisible || showEditor,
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
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC252528))
                        .border(1.dp, Color(0x28FFFFFF), CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.Back, "Back", Modifier.size(20.dp), tint = Color.White)
                }

                // Title + Format badge pill (single-line guaranteed, never wraps or overlaps)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC252528))
                        .border(1.dp, Color(0x28FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val badge = decoded?.metadata?.formatBadge ?: PhotoFormatEngine.formatBadgeForName(displayTitle)
                    val isRaw = decoded?.metadata?.isRaw ?: PhotoFormatEngine.isRawPhoto(displayTitle)
                    Box(
                        modifier = Modifier
                            .clip(OneUiShapes.Capsule)
                            .background(if (isRaw) Color(0xFFF59E1B).copy(alpha = 0.25f) else Color(0xFF3E91FF).copy(alpha = 0.25f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isRaw) Color(0xFFFFC25C) else Color(0xFF82B8FF),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (isHdr) {
                        Box(
                            modifier = Modifier
                                .clip(OneUiShapes.Capsule)
                                .background(Color(0xFF00D4AA).copy(alpha = 0.25f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "HDR",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF5CFFE0),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (siblings.size > 1) {
                        Text(
                            text = "${currentIndex + 1}/${siblings.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFA3A3A7),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                // Minimalist Action Glass Pill (no duplicate Edit/AI buttons while studio panel is open)
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC252528))
                        .border(1.dp, Color(0x28FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isNarrowPhone && !showEditor) {
                        GlassActionSlot(OneUiIcons.Refresh, "Rotate 90°") {
                            rotationDeg = (rotationDeg + 90f) % 360f
                        }
                        if (currentFile != null && decoded != null) {
                            Box {
                                GlassActionSlot(OneUiIcons.Download, "Convert / Export") {
                                    exportMenuOpen = true
                                }
                                DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                                    PhotoExportFormat.entries.forEach { fmt ->
                                        DropdownMenuItem(
                                            text = { Text("Save copy as ${fmt.label}") },
                                            onClick = {
                                                exportMenuOpen = false
                                                val bmp = decoded?.bitmap ?: return@DropdownMenuItem
                                                val dir = currentFile.parentFile ?: return@DropdownMenuItem
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        PhotoFormatEngine.exportConverted(bmp, currentFile.name, dir, fmt)
                                                    }
                                                    toastMsg = res.fold(
                                                        onSuccess = { saved -> "Saved ${saved.name}" },
                                                        onFailure = { e -> "Export failed: ${e.message}" },
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (!showEditor) {
                        GlassActionSlot(OneUiIcons.Edit, "Photo / RAW Editor") {
                            studioMode = StudioMode.Edit
                            showEditor = true
                            showInfo = false
                        }
                    }
                    if (isTabletLayout && showEditor) {
                        GlassActionSlot(
                            iconRes = OneUiIcons.DetailsPane,
                            desc = "Move studio dock (${tabletDockPosition.label})",
                            active = tabletDockPosition != TabletDockPosition.Right,
                        ) {
                            tabletDockPosition = when (tabletDockPosition) {
                                TabletDockPosition.Right -> TabletDockPosition.Bottom
                                TabletDockPosition.Bottom -> TabletDockPosition.Left
                                TabletDockPosition.Left -> TabletDockPosition.Right
                            }
                            toastMsg = "Dock: ${tabletDockPosition.label}"
                        }
                    }
                    GlassActionSlot(OneUiIcons.Info, "Photo info (EXIF)", active = showInfo) {
                        showInfo = !showInfo
                    }
                    GlassActionSlot(OneUiIcons.Share, "Share") {
                        when {
                            currentFile != null -> onShareFile(currentFile)
                            initialUri != null -> onShareUri(initialUri, displayTitle)
                        }
                    }
                }
            }
        }

        // Floating EXIF Metadata Card when toggled while editing (never closes the editor dock)
        AnimatedVisibility(
            visible = showInfo && showEditor && decoded != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 68.dp, start = 16.dp, end = 16.dp),
        ) {
            decoded?.let { d ->
                ExifGlassCard(meta = d.metadata, usedPreview = d.usedEmbeddedPreview)
            }
        }

        // Bottom Controls + Optional EXIF Metadata Glass Card (hidden when docked RAW Studio is open)
        AnimatedVisibility(
            visible = chromeVisible && !showEditor,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (toastMsg != null) {
                    Surface(
                        shape = OneUiShapes.Capsule,
                        color = Color(0xE63A3A3D),
                    ) {
                        Text(
                            text = toastMsg!!,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }

                if (showInfo && decoded != null) {
                    ExifGlassCard(meta = decoded!!.metadata, usedPreview = decoded!!.usedEmbeddedPreview)
                }

                // Bottom navigation / zoom glass pill (includes Rotate + Convert on narrow phones)
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC252528))
                        .border(1.dp, Color(0x28FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (siblings.size > 1) {
                        GlassActionSlot(OneUiIcons.Back, "Previous photo") { step(-1) }
                    }
                    if (isNarrowPhone) {
                        GlassActionSlot(OneUiIcons.Refresh, "Rotate 90°") {
                            rotationDeg = (rotationDeg + 90f) % 360f
                        }
                        if (currentFile != null && decoded != null) {
                            Box {
                                GlassActionSlot(OneUiIcons.Download, "Convert / Export") {
                                    exportMenuOpen = true
                                }
                                DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                                    PhotoExportFormat.entries.forEach { fmt ->
                                        DropdownMenuItem(
                                            text = { Text("Save copy as ${fmt.label}") },
                                            onClick = {
                                                exportMenuOpen = false
                                                val bmp = decoded?.bitmap ?: return@DropdownMenuItem
                                                val dir = currentFile.parentFile ?: return@DropdownMenuItem
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        PhotoFormatEngine.exportConverted(bmp, currentFile.name, dir, fmt)
                                                    }
                                                    toastMsg = res.fold(
                                                        onSuccess = { saved -> "Saved ${saved.name}" },
                                                        onFailure = { e -> "Export failed: ${e.message}" },
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        text = "${(scale * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier
                            .clip(OneUiShapes.Capsule)
                            .clickable { scale = 1f; offset = Offset.Zero }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    if (siblings.size > 1) {
                        GlassActionSlot(OneUiIcons.Forward, "Next photo") { step(1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassActionSlot(
    iconRes: Int,
    desc: String,
    active: Boolean = false,
    activeColor: Color = Color(0xFF3E91FF),
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (active) activeColor.copy(alpha = 0.35f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OneUiIcon(iconRes, desc, Modifier.size(19.dp), tint = if (active) Color.White else Color.White)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExifGlassCard(
    meta: PhotoMetadata,
    usedPreview: Boolean,
) {
    Surface(
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = Color(0xE01C1C20),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = meta.camera ?: meta.formatBadge,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    modifier = Modifier.weight(1f),
                )
                if (meta.megapixels != null) {
                    Text(meta.megapixels!!, style = MaterialTheme.typography.labelMedium, color = Color(0xFF82B8FF))
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (meta.width > 0 && meta.height > 0) ExifChip("${meta.width} × ${meta.height}")
                if (meta.fileSizeBytes > 0) ExifChip(formatSize(meta.fileSizeBytes))
                meta.focalLength?.let { ExifChip(it) }
                meta.aperture?.let { ExifChip(it) }
                meta.exposure?.let { ExifChip(it) }
                meta.iso?.let { ExifChip(it) }
                meta.dateTaken?.let { ExifChip(it) }
                meta.colorSpaceName?.let { ExifChip(it) }
            }
            if (usedPreview) {
                Text(
                    text = "Displaying embedded RAW preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFC25C),
                )
            }
        }
    }
}

@Composable
private fun ExifChip(text: String) {
    Box(
        modifier = Modifier
            .clip(OneUiShapes.Capsule)
            .background(Color(0x1FFFFFFF))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Color(0xFFE4E4E7))
    }
}

/**
 * Standalone RAW Studio Home screen shown when launched directly from the Android Launcher ("RAW Studio").
 * Scans recent photos & RAW/DNG captures across DCIM/Camera, DCIM/Expert RAW, Pictures, and Download,
 * plus offers a system file picker button for any folder or cloud drive.
 */
@Composable
private fun RawStudioStandaloneHome(
    onPickDocument: () -> Unit,
    onSelectLocalPhoto: (File) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var recentPhotos by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var rawOnly by remember { mutableStateOf(false) }

    // Back gesture should never close RAW Studio: reset filter if active, otherwise stay open.
    BackHandler(enabled = true) {
        if (rawOnly) rawOnly = false
    }

    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) {
            val root = Environment.getExternalStorageDirectory()
            val dirs = listOf(
                File(root, "DCIM/Expert RAW"),
                File(root, "DCIM/Camera"),
                File(root, "Pictures"),
                File(root, "Download"),
            )
            dirs.filter { it.isDirectory }
                .flatMap { d -> d.listFiles()?.filter { it.isFile && PhotoFormatEngine.isSupportedPhoto(it.name) }.orEmpty() }
                .distinctBy { it.absolutePath }
                .sortedByDescending { it.lastModified() }
                .take(120)
        }
        recentPhotos = found
        loading = false
    }

    val displayed = remember(recentPhotos, rawOnly) {
        if (rawOnly) recentPhotos.filter { PhotoFormatEngine.isRawPhoto(it.name) } else recentPhotos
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
        // Standalone App Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "RAW Studio",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                )
                Text(
                    text = "HDR & RAW non-destructive photo editor",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF9E9EA4),
                )
            }
            Button(
                onClick = onPickDocument,
                shape = OneUiShapes.Capsule,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3E91FF)),
            ) {
                Text("Open file", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }

        // Filter Chips: All Photos vs RAW / DNG Only
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterPill("All (${recentPhotos.size})", selected = !rawOnly) { rawOnly = false }
            val rawCount = remember(recentPhotos) { recentPhotos.count { PhotoFormatEngine.isRawPhoto(it.name) } }
            FilterPill("RAW / DNG ($rawCount)", selected = rawOnly) { rawOnly = true }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color(0xFF5FA4FF))
            }
            displayed.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OneUiIcon(OneUiIcons.Gallery, null, Modifier.size(48.dp), tint = Color(0xFF6E6E74))
                    Text(
                        text = if (rawOnly) "No RAW / DNG photos found in DCIM" else "No recent photos found",
                        color = Color(0xFFA0A0A6),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = onPickDocument, shape = OneUiShapes.Capsule) {
                        Text("Browse device files")
                    }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 112.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(displayed, key = { it.absolutePath }) { file ->
                    val isRaw = PhotoFormatEngine.isRawPhoto(file.name)
                    var thumbModel by remember(file.absolutePath) { mutableStateOf<Any?>(if (isRaw) null else file) }
                    LaunchedEffect(file.absolutePath, isRaw) {
                        if (isRaw) {
                            thumbModel = withContext(Dispatchers.IO) {
                                PhotoFormatEngine.getOrCreateLowResThumbnail(ctx, file, file.lastModified(), targetPx = 512)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF17171B))
                            .clickable { onSelectLocalPhoto(file) },
                    ) {
                        if (thumbModel != null) {
                            coil3.compose.AsyncImage(
                                model = thumbModel,
                                contentDescription = file.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                OneUiIcon(OneUiIcons.Gallery, null, Modifier.size(28.dp), tint = Color(0xFF5A5A60))
                            }
                        }
                        if (isRaw) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .clip(OneUiShapes.Capsule)
                                    .background(Color(0xCCF59E1B))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text("RAW", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(OneUiShapes.Capsule)
            .background(if (selected) Color(0xFF3E91FF).copy(alpha = 0.28f) else Color(0x18FFFFFF))
            .border(1.dp, if (selected) Color(0xFF5CA8FF) else Color(0x20FFFFFF), OneUiShapes.Capsule)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else Color(0xFFC8C8CE),
        )
    }
}
