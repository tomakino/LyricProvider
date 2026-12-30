/*
 * Test expectations ported from Mornye (https://github.com/mornyeapp/Mornye) tests, LGPL-3.0,
 * used and adapted with the permission of its author (Zars).
 */

package com.evergreenpro.mornyeprovider.lyrics

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    private fun tag(kind: String, time: Int, text: String) =
        "[x-$kind:$time:${Base64.getEncoder().encodeToString(text.toByteArray())}]"

    @Test
    fun voicesAndSupplements() {
        val lyrics = LyricsParser.parse(
            """
[offset:100]
${tag("romaji", 2000, "Second reading")}
${tag("translation", 2000, "Second translation")}
[00:01.00]v1:<00:01.00>First<00:03.00>
[00:02.00]<00:02.00> V2: Second<00:04.00>
[00:04.00]v3:Third
[00:06.00]v12:Twelfth
[00:08.00]The v2: label stays inside a sentence
"""
        )
        assertEquals(listOf("v1", "v2", "v3", "v12", null), lyrics.lines.map { it.voice?.id })
        assertEquals(listOf(0, 1, 2, 11, null), lyrics.lines.map { it.voice?.index })
        val second = lyrics.lines[1]
        assertEquals("Second", second.text)
        assertEquals("Second", second.words.single().text)
        assertEquals(1900L, second.words.single().timeMs)
        assertEquals(3900L, second.endMs)
        assertEquals("Second reading", second.romanization)
        assertEquals("Second translation", second.translation)
        assertEquals("The v2: label stays inside a sentence", lyrics.lines.last().text)
        assertTrue(lyrics.lines[2].voice!!.isGroup)
    }

    @Test
    fun backgroundKeepsParentVoice() {
        val lyrics = LyricsParser.parse("[00:01.00]v2:<00:01.00>Main<00:05.00>\n[bg:<00:02.00>Backing<00:04.00>]\n")
        assertEquals(listOf("Main", "Backing"), lyrics.lines.map { it.text })
        val backing = lyrics.lines.last()
        assertEquals("v2", backing.voice?.id)
        assertTrue(backing.isBackground)
        assertEquals(2000L, backing.timeMs)
        assertEquals(4000L, backing.endMs)
        assertEquals(lyrics.lines.first().vocalGroup, backing.vocalGroup)
    }

    @Test
    fun offsetAndZeroStarts() {
        val zero = LyricsParser.parse("[00:00.00]First line\n[00:02.00]Second line")
        assertTrue(zero.synced)
        assertEquals(0L, zero.lines.first().timeMs)
        val shifted = LyricsParser.parse("[offset:5000]\n[00:00.00]First line\n[00:02.00]Second line")
        assertTrue(shifted.synced)
        assertEquals(listOf(0L, 0L), shifted.lines.map { it.timeMs })
    }

    @Test
    fun spacesAfterClosingTimestamps() {
        val line = LyricsParser.parse("[00:01.00]<00:01.00>First<00:01.50> <00:02.00>second<00:02.50> <00:03.00>line<00:04.00>").lines.single()
        assertEquals("First second line", line.text)
        assertEquals(listOf("First ", "second ", "line"), line.words.map { it.text })
        assertEquals(listOf(1000L, 2000L, 3000L), line.words.map { it.timeMs })
        assertEquals(listOf<Long?>(1500L, 2500L, 4000L), line.words.map { it.endMs })
    }

    @Test
    fun threeTextsAndMillisecondTiming() {
        val lyrics = LyricsParser.parse(
            "${tag("romaji", 1009, "Romanized")}\n${tag("translation", 1009, "English")}\n" +
                    "[00:01.009]<00:01.009>First <00:01.307><00:02.003>second<00:02.497>\n"
        )
        val line = lyrics.lines.single()
        assertTrue(lyrics.wordSynced)
        assertEquals("First second", line.text)
        assertEquals("Romanized", line.romanization)
        assertEquals("English", line.translation)
        assertEquals(1009L, line.timeMs)
        assertEquals(2497L, line.endMs)
        assertEquals(listOf<Long?>(1307L, 2497L), line.words.map { it.endMs })
    }

    @Test
    fun matchesTagsWithinTenMilliseconds() {
        val lyrics = LyricsParser.parse(
            "${tag("romaji", 1009, "Rounded up")}\n${tag("translation", 2009, "Truncated")}\n" +
                    "${tag("romaji", 2990, "Boundary")}\n${tag("translation", 4011, "Too far")}\n" +
                    "[00:01.01]A\n[00:02.00]B\n[00:03.00]C\n[00:04.00]D\n"
        )
        assertEquals("Rounded up", lyrics.lines[0].romanization)
        assertEquals("Truncated", lyrics.lines[1].translation)
        assertEquals("Boundary", lyrics.lines[2].romanization)
        assertNull(lyrics.lines[3].translation)
    }

    @Test
    fun exactMatchesWinCollisions() {
        val lyrics = LyricsParser.parse(
            "${tag("romaji", 1009, "Near")}\n${tag("romaji", 1010, "Exact")}\n${tag("romaji", 1001, "Further")}\n" +
                    "${tag("translation", 2005, "Tie")}\n[00:01.010]A\n[00:02.000]B\n[00:02.010]C\n"
        )
        assertEquals("Exact", lyrics.lines[0].romanization)
        assertEquals("Tie", lyrics.lines[1].translation)
        assertNull(lyrics.lines[2].translation)
    }

    @Test
    fun offsetMovesWordEnds() {
        val line = LyricsParser.parse("[offset:109]\n${tag("romaji", 1009, "Romanized")}\n[00:01.009]<00:01.009>Word<00:01.307>\n").lines.single()
        assertEquals("Romanized", line.romanization)
        assertEquals(900L, line.timeMs)
        assertEquals(1198L, line.endMs)
        assertEquals(900L, line.words.single().timeMs)
        assertEquals(1198L, line.words.single().endMs)
    }

    @Test
    fun invalidOptionalTagsAreHidden() {
        val tags = "[x-romaji:1000:%%%]\n[x-romaji:1000:/w==]\n[x-translation:bad:YQ==]\n[x-translation:1000:]\n"
        assertTrue(LyricsParser.parse(tags).isEmpty)
        val lyrics = LyricsParser.parse("$tags[00:01.00]Original")
        assertEquals("Original", lyrics.lines.single().text)
        assertNull(lyrics.lines.single().romanization)
        assertNull(lyrics.lines.single().translation)
        assertEquals("Plain text", LyricsParser.parse("${tags}Plain text").plainText)
    }

    @Test
    fun supplementKeepsUnicodeAndNewlines() {
        val text = "日本語 ]\nSecond line"
        val lyrics = LyricsParser.parse("${tag("translation", 1000, text)}\n[00:01.00]Original")
        assertEquals(text, lyrics.lines.single().translation)
    }

    @Test
    fun startOnlyAndEmptyTags() {
        val startOnly = LyricsParser.parse("[00:01.00]<00:01.00>First <00:02.00>second").lines.single()
        assertEquals(listOf<Long?>(null, null), startOnly.words.map { it.endMs })
        assertNull(startOnly.endMs)
        val empty = LyricsParser.parse("[00:01.00]<00:01.00>First <00:00.90><00:01.30><00:01.40><00:02.00>second<00:02.00>").lines.single()
        assertEquals(listOf<Long?>(1300L, 2000L), empty.words.map { it.endMs })
    }

    @Test
    fun wordsTag() {
        val words = decodeLyricWordsTag("<00:01.00>Hel\\<lo <00:01.50>world<00:02.00>")
        assertEquals(listOf("Hel<lo ", "world"), words.map { it.text })
        assertEquals(listOf(1000L, 1500L), words.map { it.timeMs })
        assertEquals(listOf<Long?>(1500L, 2000L), words.map { it.endMs })
    }
}

class PlaybackTest {

    @Test
    fun savedSupplementsLayOverTheSongsOwnLyrics() {
        val base = LyricsParser.parse("[00:01.00]사랑해\n[00:03.00]Hello")
        val mlrc = LyricsParser.parse(
            "[x-romanized:1005:sa-rang-hae]\n[x-translated:1005:I love you]\n[00:01.005]사랑해\n[00:03.00]Hello"
        )
        val merged = overlaySupplements(base, mlrc)
        assertEquals("sa-rang-hae", merged.lines[0].romanization)
        assertEquals("I love you", merged.lines[0].translation)
        assertNull(merged.lines[1].romanization)
    }

    @Test
    fun endTimesAreFilled() {
        val lines = withEndTimes(LyricsParser.parse("[00:01.00]<00:01.00>a <00:01.50>b\n[00:04.00]c").lines, 9_000L)
        assertEquals(4000L, lines[0].endMs)
        assertEquals(listOf<Long?>(1500L, 4000L), lines[0].words.map { it.endMs })
        assertEquals(9000L, lines[1].endMs)
    }
}
