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

enum class SyntaxLanguage(val label: String) {
    Auto("Auto"),
    Plaintext("Plaintext"),
    Markdown("Markdown"),
    Kotlin("Kotlin"),
    JavaScript("JavaScript"),
    TypeScript("TypeScript"),
    Python("Python"),
    Json("JSON"),
    Markup("XML / HTML"),
    Shell("Shell / Batch");

    companion object {
        fun detectForFile(fileName: String): SyntaxLanguage {
            return when (fileName.substringAfterLast('.', "").lowercase()) {
                "md", "markdown", "mdown", "mkd" -> Markdown
                "kt", "kts", "java" -> Kotlin
                "js", "jsx", "mjs", "cjs" -> JavaScript
                "ts", "tsx" -> TypeScript
                "py" -> Python
                "json", "jsonl" -> Json
                "xml", "html", "htm", "svg" -> Markup
                "bat", "cmd", "sh", "bash", "zsh", "ps1" -> Shell
                "c", "cpp", "h", "hpp", "rs", "go", "yaml", "yml", "gradle" -> Kotlin
                else -> Plaintext
            }
        }
    }
}

/**
 * Lightweight, zero-lag Compose [VisualTransformation] syntax highlighter & Find-in-page highlighter
 * for Notepad. Supports manual language override (Plaintext, Markdown, Kotlin, JavaScript, TypeScript,
 * Python, JSON, XML/HTML, Shell/Batch) plus live search match background highlighting.
 */
class NotepadSyntaxTransformation(
    private val fileName: String,
    private val isDark: Boolean,
    private val language: SyntaxLanguage = SyntaxLanguage.Auto,
    private val findMatches: List<IntRange> = emptyList(),
    private val activeMatchRange: IntRange? = null,
) : VisualTransformation {
    private val effectiveLanguage = if (language == SyntaxLanguage.Auto) {
        SyntaxLanguage.detectForFile(fileName)
    } else {
        language
    }

    private val keywordColor = if (isDark) Color(0xFF7CB8FF) else Color(0xFF0055CC)
    private val typeColor = if (isDark) Color(0xFFD2A8FF) else Color(0xFF6F42C1)
    private val stringColor = if (isDark) Color(0xFF8CE08A) else Color(0xFF1A7A3A)
    private val commentColor = if (isDark) Color(0xFF7D8590) else Color(0xFF6A737D)
    private val numberColor = if (isDark) Color(0xFFFFB86C) else Color(0xFFB35300)
    private val headingColor = if (isDark) Color(0xFF8CC4FF) else Color(0xFF004FB8)
    private val tagColor = if (isDark) Color(0xFFFF7B9C) else Color(0xFFB52048)
    private val matchBg = if (isDark) Color(0x553E91FF) else Color(0x443E91FF)
    private val activeMatchBg = if (isDark) Color(0xAAFFB84D) else Color(0xBBFFB84D)

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.isEmpty() || raw.length > 60_000) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val highlighted = buildAnnotatedString {
            append(raw)
            when (effectiveLanguage) {
                SyntaxLanguage.Plaintext, SyntaxLanguage.Auto -> Unit
                SyntaxLanguage.Markdown -> highlightMarkdown(raw)
                SyntaxLanguage.Json -> highlightJson(raw)
                SyntaxLanguage.Markup -> highlightMarkup(raw)
                SyntaxLanguage.Shell -> highlightShell(raw)
                SyntaxLanguage.Kotlin,
                SyntaxLanguage.JavaScript,
                SyntaxLanguage.TypeScript,
                SyntaxLanguage.Python,
                -> highlightCode(raw)
            }
            // Live Find & Replace match highlighting
            for (r in findMatches) {
                val s = r.first.coerceIn(0, raw.length)
                val e = (r.last + 1).coerceIn(s, raw.length)
                if (e > s) {
                    val isCurrent = activeMatchRange != null && r.first == activeMatchRange.first && r.last == activeMatchRange.last
                    addStyle(
                        SpanStyle(
                            background = if (isCurrent) activeMatchBg else matchBg,
                            color = if (isCurrent && !isDark) Color.Black else Color.Unspecified,
                        ),
                        s,
                        e,
                    )
                }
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
        CODE_TYPES.findAll(raw).forEach { m ->
            addStyle(SpanStyle(color = typeColor), m.range.first, m.range.last + 1)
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
        private val STRING_LIT = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'|`([^`\\\\]|\\\\.)*`")
        private val NUMBER_LIT = Regex("\\b\\d+(\\.\\d+)?\\b")
        private val XML_TAG = Regex("</?[a-zA-Z0-9_:-]+|/?>")
        private val XML_COMMENT = Regex("<!--[\\s\\S]*?-->")
        private val SHELL_COMMENT = Regex("(?m)^\\s*(#|REM\\b|::).*$", RegexOption.IGNORE_CASE)
        private val SHELL_KEYWORDS = Regex("\\b(echo|set|if|else|for|in|do|done|fi|then|goto|call|exit|cd|mkdir|del|copy|move|export|function|return)\\b", RegexOption.IGNORE_CASE)
        private val CODE_KEYWORDS = Regex("\\b(fun|val|var|class|object|interface|data|enum|sealed|if|else|when|for|while|return|import|export|package|def|async|await|try|catch|finally|throw|new|true|false|null|None|const|let|function|public|private|internal|override|suspend|type|from|as|in)\\b")
        private val CODE_TYPES = Regex("\\b(String|Int|Long|Float|Double|Boolean|Unit|Any|List|Map|Set|Promise|Error|number|string|boolean|void|never|unknown)\\b")
        private val CODE_COMMENT = Regex("(?m)(//.*$|#.*$)")
    }
}
