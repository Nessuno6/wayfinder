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
import android.os.Environment
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.droid.wayfinder.data.DocxEngine
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.LineEnding
import com.droid.wayfinder.data.NotepadDraftStore
import com.droid.wayfinder.data.NotepadEngine
import com.droid.wayfinder.data.NotepadTab
import com.droid.wayfinder.data.Settings
import com.droid.wayfinder.data.ThemeMode
import com.droid.wayfinder.data.WayfinderHandoff
import com.droid.wayfinder.data.formatSize
import com.droid.wayfinder.ui.NotepadScreen
import com.droid.wayfinder.ui.OneUiIcon
import com.droid.wayfinder.ui.OneUiIcons
import com.droid.wayfinder.ui.formatDate
import com.droid.wayfinder.ui.theme.OneUi
import com.droid.wayfinder.ui.theme.OneUiShapes
import com.droid.wayfinder.ui.theme.WayfinderTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Independent, resizable freeform Notepad plugin window for Wayfinder.
 * Supports multi-tab TXT / Markdown / Code editing, Save / Save As, and external ACTION_VIEW / ACTION_EDIT intents.
 */
class NotepadActivity : ComponentActivity() {
    companion object {
        const val EXTRA_NOTEPAD_PATH = "com.droid.wayfinder.extra.NOTEPAD_PATH"
        private const val EXTRA_HANDOFF_DRAFT_TITLE = "com.droid.wayfinder.extra.HANDOFF_DRAFT_TITLE"
        private const val EXTRA_HANDOFF_DRAFT_TEXT = "com.droid.wayfinder.extra.HANDOFF_DRAFT_TEXT"
        private const val EXTRA_HANDOFF_DRAFT_MARKDOWN = "com.droid.wayfinder.extra.HANDOFF_DRAFT_MARKDOWN"
        private const val EXTRA_HANDOFF_DRAFT_LINE_ENDING = "com.droid.wayfinder.extra.HANDOFF_DRAFT_LINE_ENDING"
        private const val WINDOWING_MODE_FREEFORM = 5
        private const val MAX_BYTES = 4 * 1024 * 1024
        private val cascadeCounter = AtomicInteger(0)
        private val nextTabIdGen = AtomicLong(1L)

        fun launchFromHandoff(ctx: Context, payload: WayfinderHandoff.HandoffPayload.Notepad) {
            val exactLocal = WayfinderHandoff.resolveExactLocalFile(payload.portablePath)
            val intent = Intent(ctx, NotepadActivity::class.java).apply {
                if (exactLocal != null) putExtra(EXTRA_NOTEPAD_PATH, exactLocal)
                putExtra(EXTRA_HANDOFF_DRAFT_TITLE, payload.title)
                if (payload.inlineText != null) putExtra(EXTRA_HANDOFF_DRAFT_TEXT, payload.inlineText)
                putExtra(EXTRA_HANDOFF_DRAFT_MARKDOWN, payload.isMarkdown)
                putExtra(EXTRA_HANDOFF_DRAFT_LINE_ENDING, payload.lineEnding.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }

        fun launch(ctx: Context, path: String? = null, freeform: Boolean = true) {
            val isLargeScreen = ctx.resources.configuration.smallestScreenWidthDp >= 600
            val useFreeform = freeform && isLargeScreen
            val intent = Intent(ctx, NotepadActivity::class.java).apply {
                if (!path.isNullOrBlank()) putExtra(EXTRA_NOTEPAD_PATH, path)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (useFreeform) {
                val opts = ActivityOptions.makeBasic()
                runCatching {
                    val m = ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                    m.invoke(opts, WINDOWING_MODE_FREEFORM)
                }
                val dm = ctx.resources.displayMetrics
                val w = (dm.widthPixels * 0.62f).toInt().coerceIn(720, 1480)
                val h = (dm.heightPixels * 0.72f).toInt().coerceIn(580, 1120)
                val step = (cascadeCounter.getAndIncrement() % 5) * 36
                val left = ((dm.widthPixels - w) / 2 + step).coerceAtLeast(24)
                val top = ((dm.heightPixels - h) / 2 + step).coerceAtLeast(48)
                opts.launchBounds = Rect(left, top, left + w, top + h)
                runCatching { ctx.startActivity(intent, opts.toBundle()) }.onFailure {
                    ctx.startActivity(intent)
                }
            } else {
                ctx.startActivity(intent)
            }
        }
    }

    private var incomingIntentState by mutableStateOf<Intent?>(null)
    @Volatile private var activeTabSnapshot: NotepadTab? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        @Suppress("DEPRECATION")
        window.statusBarColor = AndroidColor.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = AndroidColor.TRANSPARENT
        incomingIntentState = intent

        val settings = Settings(applicationContext)
        WayfinderHandoff.applyHandoffEnabled(this, settings.handoffEnabled)
        setContent {
            val dark = when (settings.themeMode) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }

            WayfinderTheme(dark = dark) {
                val scope = rememberCoroutineScope()
                val tabs = remember { mutableStateListOf<NotepadTab>() }
                var activeTabId by remember { mutableLongStateOf(-1L) }
                var statusMessage by remember { mutableStateOf<String?>(null) }
                var pendingSaveAsTabId by remember { mutableLongStateOf(-1L) }
                val launchedStandalone = remember {
                    intent.action == Intent.ACTION_MAIN &&
                        intent.getStringExtra(EXTRA_NOTEPAD_PATH).isNullOrBlank() &&
                        intent.getStringExtra(EXTRA_HANDOFF_DRAFT_TEXT) == null &&
                        intent.data == null
                }
                var showStandaloneHome by remember { mutableStateOf(launchedStandalone) }
                var sidebarRecentFiles by remember { mutableStateOf<List<File>>(emptyList()) }
                LaunchedEffect(Unit) {
                    sidebarRecentFiles = withContext(Dispatchers.IO) {
                        val root = Environment.getExternalStorageDirectory()
                        listOf(File(root, "Documents"), File(root, "Download"), File(root, "Notes"))
                            .filter { it.isDirectory }
                            .flatMap { d ->
                                d.walkTopDown().maxDepth(2)
                                    .filter { it.isFile && !it.name.startsWith('.') && NotepadEngine.isNotepadFile(it.name) }
                                    .toList()
                            }
                            .distinctBy { it.absolutePath }
                            .sortedByDescending { it.lastModified() }
                            .take(20)
                    }
                }

                // Back gesture never closes Notepad: returns to Notepad Home instead.
                BackHandler(enabled = true) {
                    if (!showStandaloneHome) {
                        showStandaloneHome = true
                    }
                }

                fun updateTab(id: Long, transform: (NotepadTab) -> NotepadTab) {
                    val idx = tabs.indexOfFirst { it.id == id }
                    if (idx >= 0) tabs[idx] = transform(tabs[idx])
                }

                fun addNewUntitled(markdown: Boolean) {
                    val count = tabs.count { it.path == null && it.contentUri == null } + 1
                    val ext = if (markdown) "md" else "txt"
                    val title = if (count == 1) "Untitled.$ext" else "Untitled $count.$ext"
                    val t = NotepadTab(
                        id = nextTabIdGen.getAndIncrement(),
                        title = title,
                        isMarkdown = markdown,
                    )
                    tabs.add(t)
                    activeTabId = t.id
                    showStandaloneHome = false
                }

                fun openLocalPath(path: String) {
                    showStandaloneHome = false
                    val existing = tabs.firstOrNull { it.path == path }
                    if (existing != null) {
                        activeTabId = existing.id
                        return
                    }
                    val name = FsPath.name(path)
                    val id = nextTabIdGen.getAndIncrement()
                    tabs.add(
                        NotepadTab(
                            id = id,
                            title = name,
                            path = path,
                            isMarkdown = NotepadEngine.isMarkdownFile(name),
                            loading = true,
                        ),
                    )
                    activeTabId = id
                    scope.launch {
                        val res = loadLocalFile(path)
                        res.fold(
                            onSuccess = { raw ->
                                val ending = NotepadEngine.detectLineEnding(raw)
                                val norm = NotepadEngine.normalizeForEditor(raw)
                                val ro = !File(path).canWrite()
                                updateTab(id) {
                                    it.copy(
                                        text = norm,
                                        savedText = norm,
                                        lineEnding = ending,
                                        readOnly = ro,
                                        loading = false,
                                        error = null,
                                    )
                                }
                            },
                            onFailure = { e ->
                                updateTab(id) { it.copy(loading = false, error = e.message ?: "Couldn't open file") }
                            },
                        )
                    }
                }

                fun openContentUri(uri: Uri) {
                    showStandaloneHome = false
                    val uriStr = uri.toString()
                    val existing = tabs.firstOrNull { it.contentUri == uriStr }
                    if (existing != null) {
                        activeTabId = existing.id
                        return
                    }
                    val name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document.txt"
                    val id = nextTabIdGen.getAndIncrement()
                    tabs.add(
                        NotepadTab(
                            id = id,
                            title = name,
                            contentUri = uriStr,
                            isMarkdown = NotepadEngine.isMarkdownFile(name),
                            loading = true,
                        ),
                    )
                    activeTabId = id
                    scope.launch {
                        val res = loadUriText(uri)
                        res.fold(
                            onSuccess = { raw ->
                                val ending = NotepadEngine.detectLineEnding(raw)
                                val norm = NotepadEngine.normalizeForEditor(raw)
                                updateTab(id) {
                                    it.copy(
                                        text = norm,
                                        savedText = norm,
                                        lineEnding = ending,
                                        loading = false,
                                        error = null,
                                    )
                                }
                            },
                            onFailure = { e ->
                                updateTab(id) { it.copy(loading = false, error = e.message ?: "Couldn't open URI") }
                            },
                        )
                    }
                }

                val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        runCatching {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                            )
                        }
                        openContentUri(uri)
                    }
                }

                // Use application/octet-stream so Android SAF doesn't force-append ".txt" to custom extensions like .bat, .sh, .md, .json
                val saveAsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                    val targetId = pendingSaveAsTabId
                    pendingSaveAsTabId = -1L
                    if (uri != null && targetId > 0L) {
                        val tab = tabs.firstOrNull { it.id == targetId } ?: return@rememberLauncherForActivityResult
                        val displayName = queryDisplayName(uri) ?: tab.title
                        scope.launch {
                            val payload = NotepadEngine.applyLineEnding(tab.text, tab.lineEnding)
                            saveUriText(uri, payload).fold(
                                onSuccess = {
                                    updateTab(targetId) {
                                        it.copy(
                                            title = displayName,
                                            contentUri = uri.toString(),
                                            path = null,
                                            savedText = it.text,
                                            isMarkdown = NotepadEngine.isMarkdownFile(displayName) || it.isMarkdown,
                                        )
                                    }
                                    statusMessage = "Saved $displayName"
                                },
                                onFailure = { e ->
                                    statusMessage = "Save failed: ${e.message ?: "error"}"
                                },
                            )
                        }
                    }
                }

                fun triggerSaveAs(tabId: Long) {
                    val tab = tabs.firstOrNull { it.id == tabId } ?: return
                    pendingSaveAsTabId = tabId
                    saveAsLauncher.launch(tab.title)
                }

                fun saveTab(tabId: Long) {
                    val tab = tabs.firstOrNull { it.id == tabId } ?: return
                    if (tab.readOnly || tab.loading) return
                    val payload = NotepadEngine.applyLineEnding(tab.text, tab.lineEnding)
                    when {
                        tab.path != null -> scope.launch {
                            saveLocalFile(tab.path, payload).fold(
                                onSuccess = {
                                    updateTab(tabId) { it.copy(savedText = it.text) }
                                    statusMessage = "Saved"
                                },
                                onFailure = { e -> statusMessage = "Save failed: ${e.message ?: "error"}" },
                            )
                        }
                        tab.contentUri != null -> scope.launch {
                            saveUriText(Uri.parse(tab.contentUri), payload).fold(
                                onSuccess = {
                                    updateTab(tabId) { it.copy(savedText = it.text) }
                                    statusMessage = "Saved"
                                },
                                onFailure = { e -> statusMessage = "Save failed: ${e.message ?: "error"}" },
                            )
                        }
                        else -> triggerSaveAs(tabId)
                    }
                }

                LaunchedEffect(incomingIntentState) {
                    val inc = incomingIntentState ?: return@LaunchedEffect
                    val extraPath = inc.getStringExtra(EXTRA_NOTEPAD_PATH)?.takeIf { it.isNotBlank() }
                    val handoffText = inc.getStringExtra(EXTRA_HANDOFF_DRAFT_TEXT)
                    val handoffTitle = inc.getStringExtra(EXTRA_HANDOFF_DRAFT_TITLE)?.takeIf { it.isNotBlank() }
                    val handoffMd = inc.getBooleanExtra(EXTRA_HANDOFF_DRAFT_MARKDOWN, false)
                    val handoffLe = inc.getStringExtra(EXTRA_HANDOFF_DRAFT_LINE_ENDING)
                        ?.let { name -> runCatching { LineEnding.valueOf(name) }.getOrNull() }
                        ?: LineEnding.LF
                    val dataUri = inc.data
                    when {
                        handoffText != null -> {
                            val norm = NotepadEngine.normalizeForEditor(handoffText)
                            val id = nextTabIdGen.getAndIncrement()
                            tabs.add(
                                NotepadTab(
                                    id = id,
                                    title = handoffTitle ?: extraPath?.let { FsPath.name(it) } ?: "Untitled.txt",
                                    path = extraPath,
                                    text = norm,
                                    savedText = if (extraPath == null) "" else norm,
                                    lineEnding = handoffLe,
                                    isMarkdown = handoffMd,
                                ),
                            )
                            activeTabId = id
                            showStandaloneHome = false
                            statusMessage = "Continued via Handoff"
                        }
                        extraPath != null -> openLocalPath(extraPath)
                        dataUri != null && dataUri.scheme == "file" && !dataUri.path.isNullOrBlank() -> openLocalPath(dataUri.path!!)
                        dataUri != null -> openContentUri(dataUri)
                        tabs.isEmpty() && !launchedStandalone -> addNewUntitled(markdown = false)
                    }
                }

                // Restore any unsaved crash-recovery drafts on launch
                LaunchedEffect(Unit) {
                    val recovered = withContext(Dispatchers.IO) {
                        NotepadDraftStore.loadDrafts(applicationContext) { nextTabIdGen.getAndIncrement() }
                    }
                    if (recovered.isNotEmpty() && tabs.isEmpty()) {
                        tabs.addAll(recovered)
                        activeTabId = recovered.first().id
                        showStandaloneHome = false
                        statusMessage = "Recovered ${recovered.size} unsaved draft(s)"
                    }
                }

                // Auto-save unsaved drafts on every text change
                LaunchedEffect(tabs.toList()) {
                    val snapshot = tabs.toList()
                    withContext(Dispatchers.IO) {
                        NotepadDraftStore.saveDrafts(applicationContext, snapshot)
                    }
                }

                SideEffect {
                    activeTabSnapshot = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
                }

                if (showStandaloneHome && tabs.isEmpty()) {
                    NotepadStandaloneHome(
                        onNewText = { addNewUntitled(markdown = false) },
                        onNewMarkdown = { addNewUntitled(markdown = true) },
                        onOpenPicker = { openDocLauncher.launch(arrayOf("text/*", "application/json", "application/xml", "*/*")) },
                        onOpenFile = { file -> openLocalPath(file.absolutePath) },
                    )
                } else {
                    NotepadScreen(
                        tabs = tabs,
                        activeTabId = activeTabId,
                        statusMessage = statusMessage,
                        onSelectTab = { activeTabId = it; statusMessage = null },
                        onNewTab = { md -> addNewUntitled(md); statusMessage = null },
                        onCloseTab = { id ->
                            val idx = tabs.indexOfFirst { it.id == id }
                            if (idx >= 0) {
                                tabs.removeAt(idx)
                                if (tabs.isEmpty()) {
                                    if (launchedStandalone) showStandaloneHome = true else finish()
                                } else if (activeTabId == id) {
                                    activeTabId = tabs[idx.coerceAtMost(tabs.lastIndex)].id
                                }
                            }
                        },
                        onOpenFile = { openDocLauncher.launch(arrayOf("text/*", "application/json", "application/xml", "*/*")) },
                        onSaveTab = ::saveTab,
                        onSaveAsTab = ::triggerSaveAs,
                        onExportPdf = { id ->
                            val tab = tabs.firstOrNull { it.id == id } ?: return@NotepadScreen
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    NotepadDraftStore.exportToPdf(tab.title, tab.text, tab.path?.let { File(it).parentFile })
                                }
                                statusMessage = res.fold(
                                    onSuccess = { f -> "Exported ${f.name}" },
                                    onFailure = { e -> "PDF export failed: ${e.message}" },
                                )
                            }
                        },
                        onExportHtml = { id ->
                            val tab = tabs.firstOrNull { it.id == id } ?: return@NotepadScreen
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    NotepadDraftStore.exportToHtml(tab.title, tab.text, tab.path?.let { File(it).parentFile })
                                }
                                statusMessage = res.fold(
                                    onSuccess = { f -> "Exported ${f.name}" },
                                    onFailure = { e -> "HTML export failed: ${e.message}" },
                                )
                            }
                        },
                        onExportDocx = { id ->
                            val tab = tabs.firstOrNull { it.id == id } ?: return@NotepadScreen
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    DocxEngine.exportToDocx(tab.title, tab.text, tab.path?.let { File(it).parentFile })
                                }
                                statusMessage = res.fold(
                                    onSuccess = { f -> "Exported ${f.name}" },
                                    onFailure = { e -> "DOCX export failed: ${e.message}" },
                                )
                            }
                        },
                        onUpdateTabText = { id, newText, pushUndo ->
                            statusMessage = null
                            updateTab(id) { cur ->
                                cur.copy(
                                    text = newText,
                                    undoStack = if (pushUndo) NotepadEngine.pushUndo(cur.undoStack, cur.text) else cur.undoStack,
                                    redoStack = emptyList(),
                                )
                            }
                        },
                        onUndo = { id ->
                            updateTab(id) { cur ->
                                val prev = cur.undoStack.lastOrNull() ?: return@updateTab cur
                                cur.copy(
                                    text = prev,
                                    undoStack = cur.undoStack.dropLast(1),
                                    redoStack = NotepadEngine.pushUndo(cur.redoStack, cur.text),
                                )
                            }
                        },
                        onRedo = { id ->
                            updateTab(id) { cur ->
                                val next = cur.redoStack.lastOrNull() ?: return@updateTab cur
                                cur.copy(
                                    text = next,
                                    redoStack = cur.redoStack.dropLast(1),
                                    undoStack = NotepadEngine.pushUndo(cur.undoStack, cur.text),
                                )
                            }
                        },
                        onToggleLineEnding = { id ->
                            updateTab(id) { cur ->
                                val next = if (cur.lineEnding == LineEnding.LF) LineEnding.CRLF else LineEnding.LF
                                cur.copy(lineEnding = next)
                            }
                        },
                        onToggleMarkdown = { id ->
                            updateTab(id) { cur -> cur.copy(isMarkdown = !cur.isMarkdown) }
                        },
                        onCloseWindow = {
                            if (launchedStandalone) {
                                tabs.clear()
                                showStandaloneHome = true
                            } else {
                                finish()
                            }
                        },
                        recentFiles = sidebarRecentFiles,
                        onOpenRecentFile = { f -> openLocalPath(f.absolutePath) },
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.systemBars)
                            .let { mod ->
                                if (isInMultiWindowMode) {
                                    mod.then(androidx.compose.ui.Modifier.clip(com.droid.wayfinder.ui.theme.rememberDevicePopupShape()))
                                } else mod
                            },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingIntentState = intent
    }

    @RequiresApi(37)
    override fun onHandoffActivityDataRequested(
        handoffRequestInfo: HandoffActivityDataRequestInfo,
    ): HandoffActivityData {
        val tab = activeTabSnapshot
        val extras = WayfinderHandoff.buildNotepadExtras(
            title = tab?.title ?: "Untitled.txt",
            path = tab?.path,
            text = tab?.text.orEmpty(),
            isMarkdown = tab?.isMarkdown ?: false,
            lineEnding = tab?.lineEnding ?: LineEnding.LF,
        )
        return WayfinderHandoff.buildActivityData(ComponentName(this, MainActivity::class.java), extras)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    private suspend fun loadLocalFile(path: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(path)
            if (DocxEngine.isDocxFile(f.name)) {
                if (f.length() > 20L * 1024L * 1024L) throw IOException("DOCX file is larger than 20 MB")
                DocxEngine.readFile(f).getOrThrow()
            } else {
                if (f.length() > MAX_BYTES) throw IOException("File is larger than 4 MB")
                f.readText(Charsets.UTF_8)
            }
        }
    }

    private suspend fun saveLocalFile(path: String, text: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (DocxEngine.isDocxFile(path)) {
                DocxEngine.writeFile(File(path), text).getOrThrow()
            } else {
                File(path).writeText(text, Charsets.UTF_8)
            }
        }
    }

    private suspend fun loadUriText(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val name = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty()
            if (DocxEngine.isDocxFile(name)) {
                contentResolver.openInputStream(uri)?.use { input ->
                    DocxEngine.readStream(input)
                } ?: throw IOException("Couldn't read DOCX document")
            } else {
                contentResolver.openInputStream(uri)?.use { input ->
                    val buf = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("File is larger than 4 MB")
                        buf.write(chunk, 0, n)
                    }
                    buf.toString(Charsets.UTF_8.name())
                } ?: throw IOException("Couldn't read document")
            }
        }
    }

    private suspend fun saveUriText(uri: Uri, text: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val name = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty()
            if (DocxEngine.isDocxFile(name)) {
                contentResolver.openOutputStream(uri, "w")?.use { out ->
                    DocxEngine.writeStream(out, text)
                    out.flush()
                } ?: throw IOException("Document is read-only")
            } else {
                contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: throw IOException("Document is read-only")
            }
        }
    }
}

private enum class NotepadHomeFilter(val label: String) {
    All("All"),
    Markdown("Markdown"),
    Text("Text"),
    Code("Code"),
}

private enum class NotepadGroupBy(val label: String) {
    Day("By Day"),
    Month("By Month"),
    Folder("By Folder"),
    FileType("By File Type"),
    None("No Grouping"),
}

private enum class NotepadSortBy(val label: String) {
    DateNewest("Date (Newest)"),
    DateOldest("Date (Oldest)"),
    NameAsc("Name (A–Z)"),
    SizeLargest("Size (Largest)"),
}

private data class NotepadSection(
    val key: String,
    val title: String,
    val files: List<File>,
)

/**
 * Standalone One UI 9 Notepad Home screen shown when launched directly from the Android App Drawer ("Notepad").
 * Offers 1-tap New Note (.txt), New Markdown (.md), Folder selector (`Notepad ▾`), Group & Sort menu,
 * and a filterable, sectioned list of recent text / Markdown / code files.
 */
@Composable
private fun NotepadStandaloneHome(
    onNewText: () -> Unit,
    onNewMarkdown: () -> Unit,
    onOpenPicker: () -> Unit,
    onOpenFile: (File) -> Unit,
) {
    val oneUi = OneUi.colors
    val cs = MaterialTheme.colorScheme
    var recentFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var filter by remember { mutableStateOf(NotepadHomeFilter.All) }
    var selectedFolderPath by remember { mutableStateOf<String?>(null) }
    var groupBy by remember { mutableStateOf(NotepadGroupBy.Day) }
    var sortBy by remember { mutableStateOf(NotepadSortBy.DateNewest) }
    var folderMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) {
            val root = Environment.getExternalStorageDirectory()
            val dirs = listOf(
                File(root, "Documents"),
                File(root, "Download"),
                File(root, "Notes"),
            )
            dirs.filter { it.isDirectory }
                .flatMap { d ->
                    d.walkTopDown().maxDepth(3)
                        .filter { it.isFile && !it.name.startsWith('.') && NotepadEngine.isNotepadFile(it.name) }
                        .toList()
                }
                .distinctBy { it.absolutePath }
                .sortedByDescending { it.lastModified() }
                .take(250)
        }
        recentFiles = found
        loading = false
    }

    val folders = remember(recentFiles) {
        recentFiles.groupBy { it.parentFile?.absolutePath ?: "" }
            .filterKeys { it.isNotEmpty() }
            .map { (path, list) -> Triple(path, File(path).name, list.size) }
            .sortedByDescending { it.third }
    }

    val activeFolderLabel = remember(selectedFolderPath, folders) {
        if (selectedFolderPath == null) "Notepad"
        else folders.firstOrNull { it.first == selectedFolderPath }?.second ?: "Folder"
    }

    val sections = remember(recentFiles, filter, selectedFolderPath, groupBy, sortBy) {
        val filtered = recentFiles.asSequence()
            .filter { selectedFolderPath == null || it.parentFile?.absolutePath == selectedFolderPath }
            .filter { file ->
                when (filter) {
                    NotepadHomeFilter.All -> true
                    NotepadHomeFilter.Markdown -> NotepadEngine.isMarkdownFile(file.name)
                    NotepadHomeFilter.Text -> file.extension.lowercase() in setOf("txt", "docx", "log", "csv", "ini", "cfg", "conf")
                    NotepadHomeFilter.Code -> !NotepadEngine.isMarkdownFile(file.name) &&
                        file.extension.lowercase() !in setOf("txt", "docx", "log", "csv", "ini", "cfg", "conf")
                }
            }
            .toList()

        val sorted = when (sortBy) {
            NotepadSortBy.DateNewest -> filtered.sortedByDescending { it.lastModified() }
            NotepadSortBy.DateOldest -> filtered.sortedBy { it.lastModified() }
            NotepadSortBy.NameAsc -> filtered.sortedBy { it.name.lowercase(java.util.Locale.getDefault()) }
            NotepadSortBy.SizeLargest -> filtered.sortedByDescending { it.length() }
        }
        if (sorted.isEmpty()) emptyList()
        else when (groupBy) {
            NotepadGroupBy.None -> listOf(NotepadSection("all", "", sorted))
            NotepadGroupBy.Day -> {
                val fmt = java.text.SimpleDateFormat("MMMM d, yyyy", java.util.Locale.getDefault())
                sorted.groupBy { fmt.format(java.util.Date(it.lastModified())) }
                    .map { (lbl, list) -> NotepadSection("day_$lbl", lbl, list) }
            }
            NotepadGroupBy.Month -> {
                val fmt = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.getDefault())
                sorted.groupBy { fmt.format(java.util.Date(it.lastModified())) }
                    .map { (lbl, list) -> NotepadSection("mon_$lbl", lbl, list) }
            }
            NotepadGroupBy.Folder -> {
                sorted.groupBy { it.parentFile?.name ?: "Device" }
                    .map { (lbl, list) -> NotepadSection("fld_$lbl", lbl, list) }
            }
            NotepadGroupBy.FileType -> {
                sorted.groupBy { it.extension.uppercase().ifEmpty { "TXT" } }
                    .map { (lbl, list) -> NotepadSection("ext_$lbl", ".$lbl", list) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(oneUi.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header with tappable Folder picker + Sort/Group menu + Open file
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .clip(OneUiShapes.Capsule)
                        .clickable { folderMenuOpen = true }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = activeFolderLabel,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = oneUi.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OneUiIcon(OneUiIcons.ChevronDown, "Choose folder", Modifier.size(18.dp), tint = oneUi.onSurfaceVariant)
                }
                DropdownMenu(expanded = folderMenuOpen, onDismissRequest = { folderMenuOpen = false }) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (selectedFolderPath == null) "✓  All folders (${recentFiles.size})" else "All folders (${recentFiles.size})",
                                fontWeight = if (selectedFolderPath == null) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        onClick = { selectedFolderPath = null; folderMenuOpen = false },
                    )
                    folders.forEach { (path, name, count) ->
                        val sel = selectedFolderPath == path
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (sel) "✓  $name ($count)" else "$name ($count)",
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            onClick = { selectedFolderPath = path; folderMenuOpen = false },
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        text = { Text("Browse device files…") },
                        onClick = { folderMenuOpen = false; onOpenPicker() },
                    )
                }
            }

            // Sort & Group icon button
            Box {
                val customSort = groupBy != NotepadGroupBy.Day || sortBy != NotepadSortBy.DateNewest
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (customSort) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { sortMenuOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    OneUiIcon(OneUiIcons.Sort, "Group & Sort", Modifier.size(20.dp), tint = if (customSort) cs.primary else oneUi.onSurface)
                }
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    Text("GROUP BY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    NotepadGroupBy.entries.forEach { g ->
                        val sel = g == groupBy
                        DropdownMenuItem(
                            text = { Text(if (sel) "✓  ${g.label}" else g.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal) },
                            onClick = { groupBy = g; sortMenuOpen = false },
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("SORT BY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = oneUi.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    NotepadSortBy.entries.forEach { s ->
                        val sel = s == sortBy
                        DropdownMenuItem(
                            text = { Text(if (sel) "✓  ${s.label}" else s.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal) },
                            onClick = { sortBy = s; sortMenuOpen = false },
                        )
                    }
                }
            }

            OutlinedButton(onClick = onOpenPicker, shape = OneUiShapes.Capsule) {
                Text("Open file")
            }
        }

        // Quick Create Cards Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onNewText,
                shape = OneUiShapes.Capsule,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f).height(46.dp),
            ) {
                OneUiIcon(OneUiIcons.Add, null, Modifier.size(18.dp), tint = cs.onPrimary)
                Spacer(Modifier.size(6.dp))
                Text("New Note", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = onNewMarkdown,
                shape = OneUiShapes.Capsule,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f).height(46.dp),
            ) {
                OneUiIcon(OneUiIcons.Document, null, Modifier.size(18.dp), tint = cs.onSecondaryContainer)
                Spacer(Modifier.size(6.dp))
                Text("New Markdown", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }

        // Filter Chips
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NotepadHomeFilter.entries.forEach { f ->
                val selected = f == filter
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(OneUiShapes.Capsule)
                        .background(if (selected) cs.primary.copy(alpha = 0.16f) else oneUi.surface)
                        .border(1.dp, if (selected) cs.primary else oneUi.divider, OneUiShapes.Capsule)
                        .clickable { filter = f }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = f.label,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) cs.primary else oneUi.onSurfaceVariant,
                    )
                }
            }
        }

        // Recent Documents Card (Sectioned by Day / Month / Folder / File Type)
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            sections.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OneUiIcon(OneUiIcons.Document, null, Modifier.size(48.dp), tint = oneUi.onSurfaceVariant)
                    Text("No recent notes found", style = MaterialTheme.typography.bodyMedium, color = oneUi.onSurfaceVariant)
                    FilledTonalButton(onClick = onNewMarkdown, shape = OneUiShapes.Capsule) {
                        Text("Start writing")
                    }
                }
            }
            else -> Surface(
                modifier = Modifier.fillMaxSize(),
                shape = OneUiShapes.Card,
                color = oneUi.surface,
                tonalElevation = 0.dp,
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    sections.forEach { section ->
                        if (section.title.isNotEmpty()) {
                            item(key = "nhdr_${section.key}") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = section.title,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = oneUi.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${section.files.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = oneUi.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        items(section.files, key = { it.absolutePath }) { file ->
                        val ext = file.extension.uppercase().ifEmpty { "TXT" }
                        val isMd = NotepadEngine.isMarkdownFile(file.name)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFile(file) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isMd) Color(0xFF7B61FF).copy(alpha = 0.16f) else cs.primary.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = ext.take(4),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isMd) Color(0xFF7B61FF) else cs.primary,
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = file.name,
                                    style = OneUi.type.listPrimary,
                                    color = oneUi.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${formatDate(file.lastModified())} · ${formatSize(file.length())}",
                                    style = OneUi.type.listSecondary,
                                    color = oneUi.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = oneUi.divider)
                        }
                    }
                }
            }
        }
    }
}
