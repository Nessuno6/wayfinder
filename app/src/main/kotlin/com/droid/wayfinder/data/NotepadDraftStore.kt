// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Auto-save & crash-recovery draft store + Markdown/Text to PDF & HTML exporter for Wayfinder Notepad.
 */
object NotepadDraftStore {
    private const val FILE_NAME = "notepad_drafts.json"
    private const val MAX_DRAFT_CHARS = 250_000

    fun saveDrafts(context: Context, tabs: List<NotepadTab>) {
        runCatching {
            val f = File(context.filesDir, FILE_NAME)
            val dirtyTabs = tabs.filter { it.dirty && it.text.length <= MAX_DRAFT_CHARS }
            if (dirtyTabs.isEmpty()) {
                if (f.exists()) f.delete()
                return
            }
            val arr = JSONArray()
            for (t in dirtyTabs) {
                arr.put(
                    JSONObject().apply {
                        put("title", t.title)
                        put("path", t.path ?: "")
                        put("text", t.text)
                        put("isMarkdown", t.isMarkdown)
                        put("lineEnding", t.lineEnding.name)
                    },
                )
            }
            f.writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    fun loadDrafts(context: Context, nextId: () -> Long): List<NotepadTab> = runCatching {
        val f = File(context.filesDir, FILE_NAME)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText(Charsets.UTF_8))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("path", "").takeIf { it.isNotBlank() }
                val text = o.optString("text", "")
                val le = runCatching { LineEnding.valueOf(o.optString("lineEnding", "LF")) }.getOrDefault(LineEnding.LF)
                add(
                    NotepadTab(
                        id = nextId(),
                        title = o.optString("title", "Recovered.txt"),
                        path = path,
                        text = text,
                        savedText = "", // marks recovered draft as dirty so user can review/save
                        lineEnding = le,
                        isMarkdown = o.optBoolean("isMarkdown", false),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    /** Exports [text] (plain or Markdown) to a clean paginated A4 PDF in Documents/Downloads. */
    fun exportToPdf(title: String, text: String, targetDir: File?): Result<File> = runCatching {
        val dir = targetDir?.takeIf { it.isDirectory && it.canWrite() }
            ?: File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOCUMENTS).apply { mkdirs() }
        val base = title.substringBeforeLast('.').ifBlank { "Document" }
        var outFile = File(dir, "$base.pdf")
        var n = 1
        while (outFile.exists()) {
            outFile = File(dir, "${base}_$n.pdf")
            n++
        }

        val pageW = 595 // A4 points
        val pageH = 842
        val margin = 44f
        val maxWidth = pageW - margin * 2

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(24, 24, 28)
            textSize = 11.5f
            typeface = Typeface.SANS_SERIF
        }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(12, 42, 110)
            textSize = 16f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val doc = PdfDocument()
        try {
            var pageNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            var canvas = page.canvas
            var y = margin + 16f

            fun ensureSpace(lineH: Float) {
                if (y + lineH > pageH - margin) {
                    doc.finishPage(page)
                    pageNum++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                    canvas = page.canvas
                    y = margin + 16f
                }
            }

            for (rawLine in text.split('\n')) {
                val trimmed = rawLine.trimStart()
                val isHeading = trimmed.startsWith("#")
                val paint = if (isHeading) headingPaint else bodyPaint
                val cleanLine = if (isHeading) trimmed.trimStart('#').trim() else rawLine
                val lineH = if (isHeading) 24f else 17f

                if (cleanLine.isEmpty()) {
                    y += 10f
                    ensureSpace(lineH)
                    continue
                }

                var start = 0
                while (start < cleanLine.length) {
                    val count = paint.breakText(cleanLine, start, cleanLine.length, true, maxWidth, null).coerceAtLeast(1)
                    ensureSpace(lineH)
                    canvas.drawText(cleanLine, start, start + count, margin, y, paint)
                    y += lineH
                    start += count
                }
            }
            doc.finishPage(page)

            FileOutputStream(outFile).use { out ->
                doc.writeTo(out)
                out.flush()
            }
        } finally {
            doc.close()
        }
        outFile
    }

    /** Exports [text] to a clean standalone HTML document with dark/light CSS styling. */
    fun exportToHtml(title: String, text: String, targetDir: File?): Result<File> = runCatching {
        val dir = targetDir?.takeIf { it.isDirectory && it.canWrite() }
            ?: File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOCUMENTS).apply { mkdirs() }
        val base = title.substringBeforeLast('.').ifBlank { "Document" }
        var outFile = File(dir, "$base.html")
        var n = 1
        while (outFile.exists()) {
            outFile = File(dir, "${base}_$n.html")
            n++
        }
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val bodyHtml = text.split('\n').joinToString("\n") { line ->
            val t = line.trimStart()
            when {
                t.startsWith("### ") -> "<h3>${esc(t.removePrefix("### "))}</h3>"
                t.startsWith("## ") -> "<h2>${esc(t.removePrefix("## "))}</h2>"
                t.startsWith("# ") -> "<h1>${esc(t.removePrefix("# "))}</h1>"
                t.isBlank() -> "<br/>"
                else -> "<p>${esc(line)}</p>"
            }
        }
        val html = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8"/>
              <meta name="viewport" content="width=device-width,initial-scale=1"/>
              <title>${esc(base)}</title>
              <style>
                body { font-family: system-ui, -apple-system, sans-serif; max-width: 780px; margin: 36px auto; padding: 0 20px; line-height: 1.65; color: #18181c; background: #fcfcff; }
                @media (prefers-color-scheme: dark) { body { color: #e8e8ed; background: #0f0f12; } }
                h1, h2, h3 { color: #2b72e8; }
                p { margin: 0 0 8px 0; white-space: pre-wrap; }
              </style>
            </head>
            <body>
            $bodyHtml
            </body>
            </html>
        """.trimIndent()
        outFile.writeText(html, Charsets.UTF_8)
        outFile
    }
}
