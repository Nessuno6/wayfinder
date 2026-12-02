// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.droid.wayfinder.data.FileEntry
import com.droid.wayfinder.data.FileKind
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.Settings
import com.droid.wayfinder.data.ThemeMode
import com.droid.wayfinder.data.ZipFileSystem
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.ui.openWithSystem
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiDimens
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.WayfinderTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Independent, resizable freeform Quick Look window for viewing PDFs, images, text/code, and archives
 * side-by-side while continuing to browse files in Wayfinder.
 */
class QuickLookActivity : ComponentActivity() {
    companion object {
        const val EXTRA_FILE_PATH = "com.droid.wayfinder.extra.QUICKLOOK_PATH"
        private const val WINDOWING_MODE_FREEFORM = 5
        private val cascadeCounter = AtomicInteger(0)

        fun launchFreeform(ctx: Context, path: String) {
            val intent = Intent(ctx, QuickLookActivity::class.java)
                .putExtra(EXTRA_FILE_PATH, path)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NEW_TASK,
                )
            val dm = ctx.resources.displayMetrics
            val w = (dm.widthPixels * 0.68f).toInt().coerceAtLeast(640)
            val h = (dm.heightPixels * 0.78f).toInt().coerceAtLeast(480)
            val offset = (cascadeCounter.getAndIncrement() % 5) * (28 * dm.density).toInt()
            val left = ((dm.widthPixels - w) / 2 + offset).coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
            val top = ((dm.heightPixels - h) / 2 + offset).coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
            val bounds = Rect(left, top, left + w, top + h)

            val opts = ActivityOptions.makeBasic()
            runCatching { opts.setLaunchBounds(bounds) }
            runCatching {
                val m = ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                m.invoke(opts, WINDOWING_MODE_FREEFORM)
            }
            try {
                ctx.startActivity(intent, opts.toBundle())
            } catch (_: Exception) {
                ctx.startActivity(intent)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val path = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        if (path.isBlank()) {
            finish()
            return
        }
        val settings = Settings(applicationContext)
        setContent {
            val dark = when (settings.themeMode) {
                ThemeMode.Dark -> true
                ThemeMode.Light -> false
                ThemeMode.System -> isSystemInDarkTheme()
            }
            WayfinderTheme(dark = dark) {
                FreeformQuickLookScreen(
                    path = path,
                    onOpenExternal = { openWithSystem(this, path, chooser = false) },
                    onClose = { finish() },
                )
            }
        }
    }
}

@Composable
private fun FreeformQuickLookScreen(
    path: String,
    onOpenExternal: () -> Unit,
    onClose: () -> Unit,
) {
    val oneUi = OneUi.colors
    val file = remember(path) { File(path) }
    val entry = remember(path) {
        FileEntry(
            path = path,
            name = FsPath.name(path),
            isDir = file.isDirectory,
            size = if (file.isFile) file.length() else 0L,
            modified = file.lastModified(),
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars),
        color = oneUi.background,
    ) {
        Column(Modifier.fillMaxSize().padding(OneUiDimens.PageMargin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // One UI 9 flat header bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = OneUiShapes.Card,
                color = oneUi.surface,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(22.dp), tint = oneUi.accent)
                    Column(Modifier.weight(1f)) {
                        Text(
                            entry.name,
                            style = OneUi.type.subpageTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${entry.typeLabel}  ·  ${formatSize(entry.size)}",
                            style = OneUi.type.caption,
                            color = oneUi.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FilledTonalButton(onClick = onOpenExternal, shape = OneUiShapes.Capsule) {
                        Text("Open")
                    }
                    IconButton(onClick = onClose) {
                        Icon(painterResource(R.drawable.ic_oneui_close), "Close", Modifier.size(20.dp), tint = oneUi.onSurfaceVariant)
                    }
                }
            }

            // Preview card (26dp One UI 9 flat card)
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = OneUiShapes.Card,
                color = oneUi.surface,
            ) {
                FreeformPreviewBody(entry = entry, file = file)
            }
        }
    }
}

@Composable
private fun FreeformPreviewBody(entry: FileEntry, file: File) {
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    val isArchive = ext in setOf("zip", "tar", "tgz", "7z", "rar") || entry.name.endsWith(".tar.gz", ignoreCase = true)
    val isText = entry.kind == FileKind.Text || entry.kind == FileKind.Code || ext in setOf(
        "csv", "tsv", "srt", "properties", "toml", "env", "gitignore", "bat", "ps1", "sql",
        "ts", "tsx", "jsx", "swift", "rb", "php", "cs", "md", "txt", "json", "xml", "yaml", "yml",
    )

    Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
        when {
            !file.isFile -> Text("File not found", color = OneUi.colors.onSurfaceVariant)
            entry.kind == FileKind.Pdf -> FreeformPdfPreview(file)
            entry.kind == FileKind.Image -> {
                val ctx = LocalContext.current
                AsyncImage(
                    model = ImageRequest.Builder(ctx).data(Uri.fromFile(file)).build(),
                    contentDescription = entry.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().clip(OneUiShapes.TileSmall),
                )
            }
            isText -> FreeformTextPreview(file)
            isArchive -> FreeformArchivePreview(file)
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.InsertDriveFile, null, Modifier.size(48.dp), tint = OneUi.colors.onSurfaceVariant)
                Text(entry.name, style = OneUi.type.listPrimary)
                Text("Tap Open to view in an external app.", style = OneUi.type.caption, color = OneUi.colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FreeformPdfPreview(file: File) {
    var pages by remember(file.path) { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    var totalPages by remember(file.path) { mutableStateOf(0) }
    var loading by remember(file.path) { mutableStateOf(true) }
    var error by remember(file.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(file.path) {
        loading = true
        error = null
        val rendered = ArrayList<ImageBitmap>()
        withContext(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        totalPages = renderer.pageCount
                        val limit = minOf(renderer.pageCount, 48)
                        for (i in 0 until limit) {
                            renderer.openPage(i).use { page ->
                                val scale = (1400f / page.width.coerceAtLeast(1)).coerceIn(1f, 2.5f)
                                val bmp = Bitmap.createBitmap(
                                    (page.width * scale).toInt().coerceAtLeast(1),
                                    (page.height * scale).toInt().coerceAtLeast(1),
                                    Bitmap.Config.ARGB_8888,
                                )
                                bmp.eraseColor(AndroidColor.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                rendered += bmp.asImageBitmap()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "Couldn't render PDF"
            }
        }
        pages = rendered
        loading = false
    }

    when {
        loading -> CircularProgressIndicator(color = OneUi.colors.accent)
        error != null -> Text(error ?: "Error", color = OneUi.colors.negative)
        else -> LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(pages.size) { idx ->
                Image(
                    bitmap = pages[idx],
                    contentDescription = "Page ${idx + 1}",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().clip(OneUiShapes.Thumb).background(Color.White),
                )
            }
            if (totalPages > pages.size) {
                item {
                    Text(
                        "Showing ${pages.size} of $totalPages pages — tap Open for full PDF viewer.",
                        style = OneUi.type.caption,
                        color = OneUi.colors.onSurfaceVariant,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FreeformTextPreview(file: File) {
    val text by produceState<String?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                file.inputStream().use { input ->
                    val buf = ByteArray(512 * 1024)
                    val n = input.read(buf)
                    if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
                }
            }.getOrElse { "Couldn't read file: ${it.message}" }
        }
    }
    val t = text
    if (t == null) {
        CircularProgressIndicator(color = OneUi.colors.accent)
    } else {
        SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(
                t,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp),
                color = OneUi.colors.onSurface,
            )
        }
    }
}

@Composable
private fun FreeformArchivePreview(file: File) {
    val summary by produceState<com.droid.wayfinder.data.ZipSummary?>(null, file.path) {
        value = withContext(Dispatchers.IO) { runCatching { ZipFileSystem.summary(file) }.getOrNull() }
    }
    val s = summary
    if (s == null) {
        CircularProgressIndicator(color = OneUi.colors.accent)
    } else {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text(
                    "${s.total} entries  ·  ${formatSize(s.bytes)}",
                    style = OneUi.type.sectionLabel,
                    color = OneUi.colors.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            items(s.entries) { (name, size, isDir) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FolderZip, null, Modifier.size(16.dp), tint = OneUi.colors.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(name, Modifier.weight(1f), style = OneUi.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!isDir) Text(formatSize(size), style = OneUi.type.caption, color = OneUi.colors.onSurfaceVariant)
                }
            }
        }
    }
}
