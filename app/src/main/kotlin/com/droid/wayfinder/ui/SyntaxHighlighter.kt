// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Lightweight, zero-lag Compose [VisualTransformation] syntax highlighter for Notepad.
 * Highlights Markdown, JSON, Kotlin/Java, Python, Bash/Batch (.sh/.bat/.cmd/.ps1), XML/HTML, and YAML.
 */
class NotepadSyntaxTransformation(
    private val fileName: String,
    private val isDark: Boolean,
) : VisualTransformation {
    private val ext = fileName.substringAfterLast('.', "").lowercase()

    private val keywordColor = if (isDark) Color(0xFF7CB8FF) else Color(0xFF0055CC)
    private val stringColor = if (isDark) Color(0xFF8CE08A) else Color(0xFF1A7A3A)
    private val commentColor = if (isDark) Color(0xFF7D8590) else Color(0xFF6A737D)
    private val numberColor = if (isDark) Color(0xFFFFB86C) else Color(0xFFB35300)
    private val headingColor = if (isDark) Color(0xFF8CC4FF) else Color(0xFF004FB8)
    private val tagColor = if (isDark) Color(0xFFFF7B9C) else Color(0xFFB52048)

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.isEmpty() || raw.length > 60_000) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val highlighted = buildAnnotatedString {
            append(raw)
            when (ext) {
                "md", "markdown", "mdown", "mkd" -> highlightMarkdown(raw)
                "json", "jsonl" -> highlightJson(raw)
                "xml", "html", "htm" -> highlightMarkup(raw)
                "bat", "cmd", "sh", "bash", "zsh", "ps1" -> highlightShell(raw)
                "kt", "kts", "java", "py", "js", "ts", "c", "cpp", "h", "rs", "go", "yaml", "yml" -> highlightCode(raw)
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }

    private fun AnnotatedString.Builder.highlightMarkdown(raw: String) {
        MD_HEADING.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = headingColor, fontWeight = FontWeight.Bold), m.range.first, m.range.last + 1)
        }
        MD_CODE.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = numberColor), m.range.first, m.range.last + 1)
        }
        MD_BOLD.findAll(raw).forEach { m ->
            addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = keywordColor), m.range.first, m.range.last + 1)
        }
    }

    private fun AnnotatedString.Builder.highlightJson(raw: String) {
        JSON_KEY.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.Medium), m.range.first, m.range.last + 1)
        }
        STRING_LIT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
        }
        NUMBER_LIT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = numberColor), m.range.first, m.range.last + 1)
        }
        JSON_BOOL.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = tagColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
        }
    }

    private fun AnnotatedString.Builder.highlightMarkup(raw: String) {
        XML_COMMENT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
        }
        XML_TAG.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = tagColor), m.range.first, m.range.last + 1)
        }
        STRING_LIT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
        }
    }

    private fun AnnotatedString.Builder.highlightShell(raw: String) {
        SHELL_COMMENT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
        }
        SHELL_KEYWORDS.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
        }
        STRING_LIT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
        }
    }

    private fun AnnotatedString.Builder.highlightCode(raw: String) {
        CODE_KEYWORDS.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
        }
        NUMBER_LIT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = numberColor), m.range.first, m.range.last + 1)
        }
        STRING_LIT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
        }
        CODE_COMMENT.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
        }
    }

    companion object {
        private val MD_HEADING = Regex("(?m)^#{1,6}\\s+.*$")
        private val MD_CODE = Regex("`[^`]+`")
        private val MD_BOLD = Regex("\\*\\*[^*]+\\*\\*")
        private val JSON_KEY = Regex("\"[^\"]+\"(?=\\s*:)")
        private val JSON_BOOL = Regex("\\b(true|false|null)\\b")
        private val STRING_LIT = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'")
        private val NUMBER_LIT = Regex("\\b\\d+(\\.\\d+)?\\b")
        private val XML_TAG = Regex("</?[a-zA-Z0-9_:-]+|/?>")
        private val XML_COMMENT = Regex("<!--[\\s\\S]*?-->")
        private val SHELL_COMMENT = Regex("(?m)^\\s*(#|REM\\b|::).*$", RegexOption.IGNORE_CASE)
        private val SHELL_KEYWORDS = Regex("\\b(echo|set|if|else|for|in|do|done|fi|then|goto|call|exit|cd|mkdir|del|copy|move|export|function|return)\\b", RegexOption.IGNORE_CASE)
        private val CODE_KEYWORDS = Regex("\\b(fun|val|var|class|object|interface|data|enum|sealed|if|else|when|for|while|return|import|package|def|async|await|try|catch|finally|true|false|null|None|const|let|public|private|internal|override|suspend)\\b")
        private val CODE_COMMENT = Regex("(?m)(//.*$|#.*$)")
    }
}
