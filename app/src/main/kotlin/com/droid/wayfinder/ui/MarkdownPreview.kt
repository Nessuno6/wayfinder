// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droid.wayfinder.ui.theme.OneUi

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class CodeBlock(val lang: String, val code: String) : MdBlock
    data class Bullet(val text: String) : MdBlock
    data class Ordered(val number: String, val text: String) : MdBlock
    data class Task(val checked: Boolean, val text: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data object Divider : MdBlock
}

private fun parseMarkdownBlocks(source: String): List<MdBlock> {
    val lines = source.replace("\r\n", "\n").split('\n')
    val blocks = ArrayList<MdBlock>()
    var i = 0
    val para = StringBuilder()

    fun flushPara() {
        if (para.isNotEmpty()) {
            blocks.add(MdBlock.Paragraph(para.toString().trimEnd()))
            para.clear()
        }
    }

    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        when {
            trimmed.startsWith("```") -> {
                flushPara()
                val lang = trimmed.removePrefix("```").trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                blocks.add(MdBlock.CodeBlock(lang, code.toString()))
            }
            trimmed.isEmpty() -> flushPara()
            trimmed.matches(Regex("^([-*_])\\1{2,}$")) -> {
                flushPara()
                blocks.add(MdBlock.Divider)
            }
            trimmed.startsWith("#") && trimmed.indexOf(' ') in 1..6 && trimmed.substring(0, trimmed.indexOf(' ')).all { it == '#' } -> {
                flushPara()
                val sp = trimmed.indexOf(' ')
                blocks.add(MdBlock.Heading(sp, trimmed.substring(sp + 1).trim()))
            }
            trimmed.startsWith("- [x] ", ignoreCase = true) || trimmed.startsWith("* [x] ", ignoreCase = true) -> {
                flushPara()
                blocks.add(MdBlock.Task(true, trimmed.substring(6).trim()))
            }
            trimmed.startsWith("- [ ] ") || trimmed.startsWith("* [ ] ") -> {
                flushPara()
                blocks.add(MdBlock.Task(false, trimmed.substring(6).trim()))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                flushPara()
                blocks.add(MdBlock.Bullet(trimmed.substring(2).trim()))
            }
            trimmed.matches(Regex("^\\d+\\.\\s+.*")) -> {
                flushPara()
                val dot = trimmed.indexOf('.')
                blocks.add(MdBlock.Ordered(trimmed.substring(0, dot + 1), trimmed.substring(dot + 1).trim()))
            }
            trimmed.startsWith(">") -> {
                flushPara()
                blocks.add(MdBlock.Quote(trimmed.removePrefix(">").trim()))
            }
            else -> {
                if (para.isNotEmpty()) para.append('\n')
                para.append(raw)
            }
        }
        i++
    }
    flushPara()
    return blocks
}

private fun renderInlineMarkdown(
    text: String,
    codeBg: Color,
    accent: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(text.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append("**"); i += 2
                }
            }
            text.startsWith("~~", i) -> {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    append(text.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append("~~"); i += 2
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg))
                    append(" ${text.substring(i + 1, end)} ")
                    pop()
                    i = end + 1
                } else {
                    append('`'); i++
                }
            }
            text[i] == '*' || text[i] == '_' -> {
                val marker = text[i]
                val end = text.indexOf(marker, i + 1)
                if (end > i + 1 && (i == 0 || text[i - 1].isWhitespace() || text[i - 1] == '(')) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(text.substring(i + 1, end))
                    pop()
                    i = end + 1
                } else {
                    append(marker); i++
                }
            }
            text[i] == '[' -> {
                val closeBracket = text.indexOf("](", i + 1)
                val closeParen = if (closeBracket > 0) text.indexOf(')', closeBracket + 2) else -1
                if (closeBracket > i + 1 && closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    pushStyle(SpanStyle(color = accent, textDecoration = TextDecoration.Underline))
                    append(label)
                    pop()
                    i = closeParen + 1
                } else {
                    append('['); i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}

@Composable
fun MarkdownPreviewPane(
    markdown: String,
    zoomScale: Float,
    modifier: Modifier = Modifier,
) {
    val oneUi = OneUi.colors
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val scroll = rememberScrollState()
    val codeBg = oneUi.surfaceContainer

    SelectionContainer {
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (blocks.isEmpty()) {
                Text(
                    "Start typing Markdown to see live preview…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = oneUi.onSurfaceVariant,
                )
            }
            blocks.forEach { block ->
                when (block) {
                    is MdBlock.Heading -> {
                        val sizeSp = when (block.level) {
                            1 -> 26f
                            2 -> 21f
                            3 -> 17.5f
                            else -> 15.5f
                        } * zoomScale
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = renderInlineMarkdown(block.text, codeBg, oneUi.accent),
                                fontSize = sizeSp.sp,
                                lineHeight = (sizeSp * 1.3f).sp,
                                fontWeight = FontWeight.Bold,
                                color = oneUi.onSurface,
                            )
                            if (block.level <= 2) {
                                HorizontalDivider(color = oneUi.divider)
                            }
                        }
                    }
                    is MdBlock.Paragraph -> {
                        Text(
                            text = renderInlineMarkdown(block.text, codeBg, oneUi.accent),
                            fontSize = (14.5f * zoomScale).sp,
                            lineHeight = (22f * zoomScale).sp,
                            color = oneUi.onSurface,
                        )
                    }
                    is MdBlock.Bullet -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("•", fontSize = (15f * zoomScale).sp, fontWeight = FontWeight.Bold, color = oneUi.accent)
                            Text(
                                text = renderInlineMarkdown(block.text, codeBg, oneUi.accent),
                                fontSize = (14.5f * zoomScale).sp,
                                lineHeight = (22f * zoomScale).sp,
                                color = oneUi.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MdBlock.Ordered -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(block.number, fontSize = (14.5f * zoomScale).sp, fontWeight = FontWeight.SemiBold, color = oneUi.accent)
                            Text(
                                text = renderInlineMarkdown(block.text, codeBg, oneUi.accent),
                                fontSize = (14.5f * zoomScale).sp,
                                lineHeight = (22f * zoomScale).sp,
                                color = oneUi.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MdBlock.Task -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (block.checked) oneUi.accent else Color.Transparent)
                                    .border(1.5.dp, if (block.checked) oneUi.accent else oneUi.onSurfaceVariant, RoundedCornerShape(5.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (block.checked) {
                                    Text("✓", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                            Text(
                                text = renderInlineMarkdown(block.text, codeBg, oneUi.accent),
                                fontSize = (14.5f * zoomScale).sp,
                                lineHeight = (22f * zoomScale).sp,
                                color = if (block.checked) oneUi.onSurfaceVariant else oneUi.onSurface,
                                textDecoration = if (block.checked) TextDecoration.LineThrough else TextDecoration.None,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MdBlock.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(oneUi.surfaceContainer.copy(alpha = 0.55f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(oneUi.accent),
                            )
                            Text(
                                text = renderInlineMarkdown(block.text, codeBg, oneUi.accent),
                                fontSize = (14f * zoomScale).sp,
                                lineHeight = (21f * zoomScale).sp,
                                fontStyle = FontStyle.Italic,
                                color = oneUi.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MdBlock.CodeBlock -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(codeBg)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (block.lang.isNotEmpty()) {
                                Text(
                                    text = block.lang,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = oneUi.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = block.code,
                                fontFamily = FontFamily.Monospace,
                                fontSize = (13f * zoomScale).sp,
                                lineHeight = (19f * zoomScale).sp,
                                color = oneUi.onSurface,
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            )
                        }
                    }
                    MdBlock.Divider -> {
                        Spacer(Modifier.height(2.dp))
                        HorizontalDivider(color = oneUi.divider)
                        Spacer(Modifier.height(2.dp))
                    }
                }
            }
        }
    }
}
