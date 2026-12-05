// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotepadEngineTest {

    @Test
    fun detectsTextAndMarkdownFiles() {
        assertTrue(NotepadEngine.isNotepadFile("notes.txt"))
        assertTrue(NotepadEngine.isNotepadFile("README.md"))
        assertTrue(NotepadEngine.isNotepadFile("config.json"))
        assertTrue(NotepadEngine.isNotepadFile("LICENSE"))
        assertFalse(NotepadEngine.isNotepadFile("photo.jpg"))
        assertFalse(NotepadEngine.isNotepadFile("archive.zip"))

        assertTrue(NotepadEngine.isMarkdownFile("guide.md"))
        assertTrue(NotepadEngine.isMarkdownFile("doc.MARKDOWN"))
        assertFalse(NotepadEngine.isMarkdownFile("notes.txt"))
    }

    @Test
    fun preservesAndConvertsLineEndings() {
        assertEquals(LineEnding.CRLF, NotepadEngine.detectLineEnding("a\r\nb\r\n"))
        assertEquals(LineEnding.LF, NotepadEngine.detectLineEnding("a\nb\n"))
        assertEquals("a\nb\nc", NotepadEngine.normalizeForEditor("a\r\nb\rc"))
        assertEquals("a\r\nb", NotepadEngine.applyLineEnding("a\nb", LineEnding.CRLF))
        assertEquals("a\nb", NotepadEngine.applyLineEnding("a\r\nb", LineEnding.LF))
    }

    @Test
    fun computesCursorStatsAndGoToLine() {
        val text = "Hello world\nSecond line here\nEnd"
        val stats = NotepadEngine.computeStats(text, cursorOffset = 18)
        assertEquals(2, stats.line)
        assertEquals(7, stats.column)
        assertEquals(3, stats.lineCount)
        assertEquals(text.length, stats.charCount)
        assertEquals(6, stats.wordCount)

        assertEquals(0, NotepadEngine.offsetForLine(text, 1))
        assertEquals(12, NotepadEngine.offsetForLine(text, 2))
        assertEquals(29, NotepadEngine.offsetForLine(text, 3))
    }

    @Test
    fun findAndReplaceWorksCaseSensitiveAndInsensitive() {
        val text = "Foo bar foo FOO"
        assertEquals(3, NotepadEngine.findMatches(text, "foo", matchCase = false).size)
        assertEquals(1, NotepadEngine.findMatches(text, "foo", matchCase = true).size)

        val (replaced, count) = NotepadEngine.replaceAll(text, "foo", "baz", matchCase = false)
        assertEquals(3, count)
        assertEquals("baz bar baz baz", replaced)
    }
}
