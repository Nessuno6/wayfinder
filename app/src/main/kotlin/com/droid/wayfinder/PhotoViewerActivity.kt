// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import android.app.ActivityOptions
import android.app.HandoffActivityData
import android.app.HandoffActivityDataRequestInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.PhotoAdjustments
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        @Suppress("DEPRECATION")
        window.statusBarColor = AndroidColor.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = AndroidColor.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        WayfinderHandoff.applyHandoffEnabled(this, Settings(applicationContext).handoffEnabled)

        val initialPath = intent.getStringExtra(EXTRA_PHOTO_PATH)?.takeIf { it.isNotBlank() }
            ?: intent.data?.takeIf { it.scheme == "file" }?.path
        val initialUri = if (initialPath == null) intent.data else null
        activePhotoPath = initialPath
        activePhotoName = initialPath?.let { File(it).name }

        setContent {
            WayfinderTheme(dark = true) {
                PhotoViewerContent(
                    initialPath = initialPath,
                    initialUri = initialUri,
                    isMultiWindow = isInMultiWindowMode,
                    queryName = ::queryDisplayName,
                    onActivePhotoChanged = { path, name ->
                        activePhotoPath = path
                        activePhotoName = name
                    },
                    onShareFile = ::shareLocalFile,
                    onShareUri = ::shareUri,
                    onClose = { finish() },
                )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoViewerContent(
    initialPath: String?,
    initialUri: Uri?,
    isMultiWindow: Boolean,
    queryName: (Uri) -> String?,
    onActivePhotoChanged: (path: String?, name: String) -> Unit,
    onShareFile: (File) -> Unit,
    onShareUri: (Uri, String) -> Unit,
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
    var showEditor by remember { mutableStateOf(false) }
    var adjustments by remember { mutableStateOf(PhotoAdjustments()) }
    var compareOriginal by remember { mutableStateOf(false) }
    var histogram by remember { mutableStateOf<RgbHistogram?>(null) }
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
        compareOriginal = false
        histogram = null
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

    fun step(delta: Int) {
        if (siblings.size <= 1) return
        currentIndex = (currentIndex + delta + siblings.size) % siblings.size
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
        // Main Photo Canvas with pinch-to-zoom, pan, and double-tap zoom
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { chromeVisible = !chromeVisible },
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
                    val gpuEffect = remember(activeAdj, imageBoxSize) {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            PhotoEditorEngine.createAgslRenderEffect(
                                activeAdj,
                                imageBoxSize.width.toFloat(),
                                imageBoxSize.height.toFloat(),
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
                                rotationZ = rotationDeg,
                                renderEffect = gpuEffect,
                            ),
                    )
                }
            }
        }

        // Top Floating One UI 9 Glass Header
        AnimatedVisibility(
            visible = chromeVisible,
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

                // Title + Format badge pill
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC252528))
                        .border(1.dp, Color(0x28FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val badge = decoded?.metadata?.formatBadge ?: PhotoFormatEngine.formatBadgeForName(displayTitle)
                    val isRaw = decoded?.metadata?.isRaw ?: PhotoFormatEngine.isRawPhoto(displayTitle)
                    Box(
                        modifier = Modifier
                            .clip(OneUiShapes.Capsule)
                            .background(if (isRaw) Color(0xFFF59E1B).copy(alpha = 0.25f) else Color(0xFF3E91FF).copy(alpha = 0.25f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badge,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isRaw) Color(0xFFFFC25C) else Color(0xFF82B8FF),
                        )
                    }
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = Color.White,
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

                // Action glass pill (compact on phone: Info + Share; wide: Rotate + Convert + Info + Share)
                Row(
                    modifier = Modifier
                        .height(46.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(Color(0xCC252528))
                        .border(1.dp, Color(0x28FFFFFF), OneUiShapes.Capsule)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isNarrowPhone) {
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
                    GlassActionSlot(OneUiIcons.Edit, "RAW / Photo Editor", active = showEditor) {
                        showEditor = !showEditor
                        if (showEditor) showInfo = false
                    }
                    GlassActionSlot(OneUiIcons.DetailsPane, "Photo info (EXIF)", active = showInfo) {
                        showInfo = !showInfo
                        if (showInfo) showEditor = false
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

        // Bottom Controls + Optional EXIF Metadata Glass Card
        AnimatedVisibility(
            visible = chromeVisible,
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

                if (showEditor && decoded != null) {
                    PhotoEditorStudioPanel(
                        adjustments = adjustments,
                        histogram = histogram,
                        compareOriginal = compareOriginal,
                        exporting = exporting,
                        canSave = currentFile != null,
                        onAdjustmentsChange = { adjustments = it; compareOriginal = false },
                        onAutoEnhance = {
                            val bmp = decoded?.bitmap ?: return@PhotoEditorStudioPanel
                            scope.launch {
                                val auto = withContext(Dispatchers.Default) { PhotoEditorEngine.autoEnhance(bmp) }
                                adjustments = auto
                                compareOriginal = false
                                toastMsg = "Auto-enhanced"
                            }
                        },
                        onRotate90 = { rotationDeg = (rotationDeg + 90f) % 360f },
                        onToggleCompare = { compareOriginal = !compareOriginal },
                        onReset = { adjustments = PhotoAdjustments(); rotationDeg = 0f; compareOriginal = false },
                        onSaveCopy = { fmt ->
                            val bmp = decoded?.bitmap ?: return@PhotoEditorStudioPanel
                            val file = currentFile ?: return@PhotoEditorStudioPanel
                            val dir = file.parentFile ?: return@PhotoEditorStudioPanel
                            exporting = true
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    val rendered = PhotoEditorEngine.renderEditedBitmap(bmp, adjustments, rotationDeg)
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
                        },
                    )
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
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF3E91FF).copy(alpha = 0.35f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OneUiIcon(iconRes, desc, Modifier.size(19.dp), tint = if (active) Color(0xFF82B8FF) else Color.White)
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
