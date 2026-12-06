// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LineEnding(val label: String, val sequence: String) {
    LF("Unix (LF)", "\n"),
    CRLF("Windows (CRLF)", "\r\n"),
}

enum class NotepadViewMode(val label: String) {
    Edit("Edit"),
    Split("Split"),
    Preview("Preview"),
}

data class TextCursorStats(
    val line: Int,
    val column: Int,
    val lineCount: Int,
    val charCount: Int,
    val wordCount: Int,
)

data class NotepadTab(
    val id: Long,
    val title: String,
    val path: String? = null,
    val contentUri: String? = null,
    val text: String = "",
    val savedText: String = "",
    val readOnly: Boolean = false,
    val lineEnding: LineEnding = LineEnding.LF,
    val isMarkdown: Boolean = false,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
) {
    val dirty: Boolean get() = !loading && text != savedText
}

object NotepadEngine {

    private val textExtensions = setOf(
        "txt", "docx", "md", "markdown", "mdown", "mkd", "log", "csv", "tsv",
        "json", "jsonl", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties", "env",
        "sh", "bash", "zsh", "bat", "cmd", "ps1", "kt", "kts", "java", "py", "js", "mjs", "cjs", "ts", "tsx", "jsx",
        "c", "h", "cpp", "hpp", "cc", "rs", "go", "rb", "php", "swift", "dart", "sql", "html", "htm", "css", "scss",
        "gradle", "gitignore", "dockerignore", "editorconfig",
    )

    private val markdownExtensions = setOf("md", "markdown", "mdown", "mkd")

    fun isNotepadFile(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        if (lower in setOf("readme", "license", "notice", "changelog", "makefile", "dockerfile")) return true
        val ext = lower.substringAfterLast('.', "")
        return ext.isNotEmpty() && ext in textExtensions
    }

    fun isMarkdownFile(name: String): Boolean {
        val ext = name.lowercase(Locale.ROOT).substringAfterLast('.', "")
        return ext in markdownExtensions
    }

    fun detectLineEnding(raw: String): LineEnding =
        if (raw.contains("\r\n")) LineEnding.CRLF else LineEnding.LF

    fun normalizeForEditor(raw: String): String =
        raw.replace("\r\n", "\n").replace("\r", "\n")

    fun applyLineEnding(text: String, lineEnding: LineEnding): String =
        if (lineEnding == LineEnding.CRLF) text.replace("\r\n", "\n").replace("\n", "\r\n")
        else text.replace("\r\n", "\n")

    fun computeStats(text: String, cursorOffset: Int): TextCursorStats {
        val safeCursor = cursorOffset.coerceIn(0, text.length)
        var line = 1
        var lastNewline = -1
        for (i in 0 until safeCursor) {
            if (text[i] == '\n') {
                line++
                lastNewline = i
            }
        }
        val col = safeCursor - lastNewline
        val lineCount = text.count { it == '\n' } + 1
        val wordCount = if (text.isBlank()) 0 else {
            var count = 0
            var inWord = false
            for (c in text) {
                if (!c.isWhitespace()) {
                    if (!inWord) {
                        count++
                        inWord = true
                    }
                } else {
                    inWord = false
                }
            }
            count
        }
        return TextCursorStats(
            line = line,
            column = col,
            lineCount = lineCount,
            charCount = text.length,
            wordCount = wordCount,
        )
    }

    fun findMatches(text: String, query: String, matchCase: Boolean): List<IntRange> {
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>()
        var idx = 0
        while (idx <= text.length - query.length) {
            val found = text.indexOf(query, startIndex = idx, ignoreCase = !matchCase)
            if (found < 0) break
            out.add(found until (found + query.length))
            idx = found + maxOf(1, query.length)
        }
        return out
    }

    fun replaceRange(text: String, range: IntRange, replacement: String): String {
        if (range.first < 0 || range.last >= text.length) return text
        return buildString(text.length - (range.last - range.first + 1) + replacement.length) {
            append(text, 0, range.first)
            append(replacement)
            append(text, range.last + 1, text.length)
        }
    }

    fun replaceAll(text: String, query: String, replacement: String, matchCase: Boolean): Pair<String, Int> {
        if (query.isEmpty()) return text to 0
        val matches = findMatches(text, query, matchCase)
        if (matches.isEmpty()) return text to 0
        val out = StringBuilder(text.length)
        var last = 0
        for (r in matches) {
            out.append(text, last, r.first)
            out.append(replacement)
            last = r.last + 1
        }
        out.append(text, last, text.length)
        return out.toString() to matches.size
    }

    fun offsetForLine(text: String, targetLine: Int): Int {
        if (targetLine <= 1) return 0
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') {
                line++
                if (line == targetLine) return (i + 1).coerceAtMost(text.length)
            }
        }
        return text.length
    }

    fun currentDateTimeStamp(): String =
        SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault()).format(Date())

    fun pushUndo(stack: List<String>, snapshot: String, maxEntries: Int = 80): List<String> {
        if (stack.lastOrNull() == snapshot) return stack
        val next = stack + snapshot
        return if (next.size > maxEntries) next.drop(next.size - maxEntries) else next
    }
}
