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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.core.view.WindowCompat
import com.droid.wayfinder.data.FsPath
import com.droid.wayfinder.data.LineEnding
import com.droid.wayfinder.data.NotepadEngine
import com.droid.wayfinder.data.NotepadTab
import com.droid.wayfinder.data.Settings
import com.droid.wayfinder.data.ThemeMode
import com.droid.wayfinder.data.WayfinderHandoff
import com.droid.wayfinder.ui.NotepadScreen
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
                }

                fun openLocalPath(path: String) {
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

                val saveAsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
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
                            statusMessage = "Continued via Handoff"
                        }
                        extraPath != null -> openLocalPath(extraPath)
                        dataUri != null && dataUri.scheme == "file" && !dataUri.path.isNullOrBlank() -> openLocalPath(dataUri.path!!)
                        dataUri != null -> openContentUri(dataUri)
                        tabs.isEmpty() -> addNewUntitled(markdown = false)
                    }
                }

                SideEffect {
                    activeTabSnapshot = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
                }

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
                            if (tabs.isEmpty()) finish()
                            else if (activeTabId == id) activeTabId = tabs[idx.coerceAtMost(tabs.lastIndex)].id
                        }
                    },
                    onOpenFile = { openDocLauncher.launch(arrayOf("text/*", "application/json", "application/xml", "*/*")) },
                    onSaveTab = ::saveTab,
                    onSaveAsTab = ::triggerSaveAs,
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
                    onCloseWindow = { finish() },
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
            if (f.length() > MAX_BYTES) throw IOException("File is larger than 4 MB")
            f.readText(Charsets.UTF_8)
        }
    }

    private suspend fun saveLocalFile(path: String, text: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            File(path).writeText(text, Charsets.UTF_8)
        }
    }

    private suspend fun loadUriText(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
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

    private suspend fun saveUriText(uri: Uri, text: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: throw IOException("Document is read-only")
        }
    }
}
