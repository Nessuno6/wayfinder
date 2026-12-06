// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin Microsoft Word OOXML (`.docx`) reader and writer using standard `java.util.zip` + `XmlPullParser`.
 * - Reads `word/document.xml` preserving paragraphs, Heading1–Heading3 (`# `, `## `, `### `),
 *   bold runs (`**text**`), tabs, line breaks, and table cells.
 * - Writes 100% Word / Google Docs / LibreOffice–compatible `.docx` packages with clean styles.
 */
object DocxEngine {
    const val DOCX_MIME_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    fun isDocxFile(name: String): Boolean = name.endsWith(".docx", ignoreCase = true)

    fun readFile(file: File): Result<String> = runCatching {
        FileInputStream(file).use { readStream(it) }
    }

    fun writeFile(file: File, text: String): Result<Unit> = runCatching {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent ?: file.absoluteFile.parentFile, ".${file.name}.tmp")
        FileOutputStream(tmp).use { writeStream(it, text) }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun readStream(input: InputStream): String {
        var docXmlBytes: ByteArray? = null
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                    docXmlBytes = zis.readBytes()
                    break
                }
                entry = zis.nextEntry
            }
        }
        val bytes = docXmlBytes ?: throw IOException("Invalid .docx archive (missing word/document.xml)")
        return parseDocumentXml(bytes)
    }

    fun writeStream(output: OutputStream, text: String) {
        ZipOutputStream(output).use { zos ->
            fun putTextEntry(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            putTextEntry("[Content_Types].xml", CONTENT_TYPES_XML)
            putTextEntry("_rels/.rels", ROOT_RELS_XML)
            putTextEntry("word/_rels/document.xml.rels", DOC_RELS_XML)
            putTextEntry("word/styles.xml", STYLES_XML)
            putTextEntry("word/document.xml", buildDocumentXml(text))
            zos.finish()
        }
    }

    fun exportToDocx(title: String, text: String, targetDir: File?): Result<File> = runCatching {
        val dir = targetDir?.takeIf { it.isDirectory && it.canWrite() }
            ?: android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS)
                .apply { mkdirs() }
        val base = title.substringBeforeLast('.').ifBlank { "Document" }
        var out = File(dir, "$base.docx")
        var idx = 1
        while (out.exists()) {
            out = File(dir, "${base}_$idx.docx")
            idx++
        }
        writeFile(out, text).getOrThrow()
        out
    }

    private fun parseDocumentXml(xmlBytes: ByteArray): String {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }

        val paragraphs = mutableListOf<String>()
        val paraBuf = StringBuilder()
        var inParagraph = false
        var inRun = false
        var inRunProps = false
        var runBold = false
        var headingLevel = 0
        var inTableCell = false
        var cellCountInRow = 0

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name.substringAfter(':')
                    when (local) {
                        "tr" -> cellCountInRow = 0
                        "tc" -> {
                            inTableCell = true
                            if (cellCountInRow > 0 && paraBuf.isNotEmpty()) {
                                paraBuf.append(" | ")
                            }
                            cellCountInRow++
                        }
                        "p" -> {
                            inParagraph = true
                            headingLevel = 0
                            if (!inTableCell) paraBuf.clear()
                        }
                        "pStyle" -> {
                            val styleVal = parser.getAttributeValue(null, "w:val")
                                ?: parser.getAttributeValue(null, "val")
                                ?: ""
                            headingLevel = when {
                                styleVal.equals("Heading1", ignoreCase = true) || styleVal.equals("Title", ignoreCase = true) -> 1
                                styleVal.equals("Heading2", ignoreCase = true) || styleVal.equals("Subtitle", ignoreCase = true) -> 2
                                styleVal.equals("Heading3", ignoreCase = true) -> 3
                                else -> 0
                            }
                        }
                        "r" -> {
                            inRun = true
                            runBold = false
                        }
                        "rPr" -> inRunProps = true
                        "b" -> if (inRunProps) {
                            val v = parser.getAttributeValue(null, "w:val") ?: parser.getAttributeValue(null, "val")
                            runBold = v == null || (v != "0" && !v.equals("false", ignoreCase = true))
                        }
                        "t" -> if (inRun) {
                            val txt = parser.nextText()
                            if (txt.isNotEmpty()) {
                                if (runBold && headingLevel == 0) {
                                    paraBuf.append("**").append(txt).append("**")
                                } else {
                                    paraBuf.append(txt)
                                }
                            }
                        }
                        "tab" -> if (inParagraph) paraBuf.append('\t')
                        "br" -> if (inParagraph) paraBuf.append('\n')
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name.substringAfter(':')
                    when (local) {
                        "rPr" -> inRunProps = false
                        "r" -> {
                            inRun = false
                            runBold = false
                        }
                        "p" -> {
                            if (!inTableCell) {
                                val prefix = when (headingLevel) {
                                    1 -> "# "
                                    2 -> "## "
                                    3 -> "### "
                                    else -> ""
                                }
                                paragraphs.add(prefix + paraBuf.toString())
                                paraBuf.clear()
                            }
                            inParagraph = false
                        }
                        "tc" -> inTableCell = false
                        "tr" -> {
                            if (paraBuf.isNotEmpty()) {
                                paragraphs.add(paraBuf.toString())
                                paraBuf.clear()
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return paragraphs.joinToString("\n")
    }

    private fun buildDocumentXml(text: String): String {
        val sb = StringBuilder(text.length + 1024)
        sb.append(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
""",
        )
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        for (rawLine in lines) {
            val (styleId, bodyLine) = when {
                rawLine.startsWith("### ") -> "Heading3" to rawLine.removePrefix("### ")
                rawLine.startsWith("## ") -> "Heading2" to rawLine.removePrefix("## ")
                rawLine.startsWith("# ") -> "Heading1" to rawLine.removePrefix("# ")
                else -> null to rawLine
            }
            sb.append("    <w:p>")
            if (styleId != null) {
                sb.append("<w:pPr><w:pStyle w:val=\"").append(styleId).append("\"/></w:pPr>")
            }
            if (bodyLine.isNotEmpty()) {
                appendStyledRuns(sb, bodyLine)
            }
            sb.append("</w:p>\n")
        }
        sb.append(
            """    <w:sectPr>
      <w:pgSz w:w="12240" w:h="15840"/>
      <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
    </w:sectPr>
  </w:body>
</w:document>""",
        )
        return sb.toString()
    }

    private fun appendStyledRuns(sb: StringBuilder, line: String) {
        var idx = 0
        while (idx < line.length) {
            val open = line.indexOf("**", idx)
            if (open < 0) {
                appendRun(sb, line.substring(idx), bold = false)
                break
            }
            val close = line.indexOf("**", open + 2)
            if (close < 0) {
                appendRun(sb, line.substring(idx), bold = false)
                break
            }
            if (open > idx) {
                appendRun(sb, line.substring(idx, open), bold = false)
            }
            val boldSegment = line.substring(open + 2, close)
            if (boldSegment.isNotEmpty()) {
                appendRun(sb, boldSegment, bold = true)
            }
            idx = close + 2
        }
    }

    private fun appendRun(sb: StringBuilder, text: String, bold: Boolean) {
        sb.append("<w:r>")
        if (bold) sb.append("<w:rPr><w:b/></w:rPr>")
        sb.append("<w:t xml:space=\"preserve\">")
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '\t' -> sb.append("</w:t><w:tab/><w:t xml:space=\"preserve\">")
                else -> if (ch.code >= 0x20 || ch == '\n') sb.append(ch)
            }
        }
        sb.append("</w:t></w:r>")
    }

    private const val CONTENT_TYPES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>"""

    private const val ROOT_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

    private const val DOC_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

    private const val STYLES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
    <w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:sz w:val="22"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading1">
    <w:name w:val="heading 1"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:spacing w:before="240" w:after="120"/></w:pPr>
    <w:rPr><w:b/><w:sz w:val="36"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading2">
    <w:name w:val="heading 2"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:spacing w:before="200" w:after="80"/></w:pPr>
    <w:rPr><w:b/><w:sz w:val="30"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading3">
    <w:name w:val="heading 3"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:spacing w:before="160" w:after="60"/></w:pPr>
    <w:rPr><w:b/><w:sz w:val="26"/></w:rPr>
  </w:style>
</w:styles>"""
}
