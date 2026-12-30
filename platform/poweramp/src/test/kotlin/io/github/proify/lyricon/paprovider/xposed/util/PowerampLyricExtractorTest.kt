/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class PowerampLyricExtractorTest {

    @Test
    fun matchesAllStandardAndExtendedLyricTagKeysAndRejectsLyricist() {
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("SYNCEDLYRICS"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("Synced Lyrics"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("SYNCED_LYRICS:eng"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("WM/Lyrics_Synchronised"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("SYLT"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("TXXX:SYNCEDLYRICS"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("LYRICS"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("lyrics"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("LYRICS:eng"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("LYRICS:Lyrics"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("LYRICS-ENG"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("LYRICS_ENG"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("TXXX:LYRICS"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("©lyr"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("WM/Lyrics"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("UNSYNCEDLYRICS"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("UNSYNCED LYRICS"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("UNSYNCED_LYRICS:chi"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("LYRICS_UNSYNCED"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("TXXX:UNSYNCEDLYRICS"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("USLT"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("LYRIC"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("UNSYNCEDLYRICS:chi"))

        assertNull(PowerampLyricExtractor.lyricTagPriority("LYRICIST"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("LYRICIST:eng"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("ORIGINALLYRICIST"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("WM/OriginalLyricist"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("iTunes:LYRICIST"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("TITLE"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("ARTIST"))
        assertNull(PowerampLyricExtractor.lyricTagPriority(""))
    }

    @Test
    fun matchesMp4FreeformLyricAtomsAndRejectsFreeformLyricistOrInvalidKeys() {
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:SYNCEDLYRICS"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:Synced Lyrics"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:SYNCED_LYRICS:eng"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICS_SYNCED"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICS_SYNCED:eng"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("LYRICS_SYNCED:eng"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("SYNCEDLYRICS-ENG"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("TXXX:SYNCHRONIZED LYRICS"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:SYNCHRONISEDLYRICS"))
        assertEquals(0, PowerampLyricExtractor.lyricTagPriority("WM/Lyrics_Synchronised:eng"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICS"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:lyrics"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICS:eng"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("----:org.musicbrainz:LYRICS"))
        assertEquals(1, PowerampLyricExtractor.lyricTagPriority("----::LYRICS"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:UNSYNCEDLYRICS"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:UNSYNCED LYRICS"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:UNSYNCEDLYRICS:chi"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:UNSYNCEDLYRICS_CHI"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICS_UNSYNCED"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICS_UNSYNCED:chi"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("LYRICS_UNSYNCED:chi"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:UNSYNCHRONIZED LYRICS"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:UNSYNCHRONISED_LYRICS:eng"))
        assertEquals(2, PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRIC"))

        // 显式拒绝所有 *LYRICIST* 与非歌词/畸形自由格式原子
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICIST"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:LYRICIST:eng"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:ORIGINALLYRICIST"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:ORIGINAL LYRICIST"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.example.lyricist:LYRICS"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:COMMENT"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:LYRICS"))
        assertNull(PowerampLyricExtractor.lyricTagPriority("----:com.apple.iTunes:CUSTOM:LYRICS"))
    }

    @Test
    fun extractsAndPrioritizesMp4FreeformLyricCandidates() {
        val m4aPropertyMap = linkedMapOf(
            "----:com.apple.iTunes:LYRICIST" to arrayOf("[00:01.00]Not lyrics"),
            "----:com.apple.iTunes:UNSYNCEDLYRICS" to arrayOf("[00:01.00]From iTunes unsynced"),
            "----:com.apple.iTunes:LYRICS" to arrayOf("[00:01.00]From iTunes lyrics"),
            "LYRICS" to arrayOf("[00:01.00]From standard ©lyr"),
            "----:com.apple.iTunes:SYNCEDLYRICS" to arrayOf("[00:01.00]From iTunes synced")
        )

        val candidates = PowerampLyricExtractor.extractLyricCandidates(m4aPropertyMap)
        assertEquals(
            listOf(
                "[00:01.00]From iTunes synced",
                "[00:01.00]From standard ©lyr",
                "[00:01.00]From iTunes lyrics",
                "[00:01.00]From iTunes unsynced"
            ),
            candidates
        )
    }

    @Test
    fun joinsLinePerTagVorbisArraysAndKeepsMultiLineEntriesSeparate() {
        val linePerTag = mapOf(
            "LYRICS" to arrayOf("[00:01.00]Line 1", "[00:05.00]Line 2", "[00:05.00]第二行")
        )
        val joinedCandidates = PowerampLyricExtractor.extractLyricCandidates(linePerTag)
        assertEquals(1, joinedCandidates.size)
        val parsed = PowerampLyricExtractor.parseLrc(joinedCandidates.single(), durationMs = 10_000L)
        assertEquals(2, parsed.size)
        assertEquals("Line 1", parsed[0].text)
        assertEquals("Line 2", parsed[1].text)
        assertEquals("第二行", parsed[1].translation)

        val separateMultiLine = mapOf(
            "LYRICS" to arrayOf(
                "[00:01.00]English 1\n[00:05.00]English 2",
                "[00:01.00]中文 1\n[00:05.00]中文 2"
            )
        )
        assertEquals(2, PowerampLyricExtractor.extractLyricCandidates(separateMultiLine).size)
    }

    @Test
    fun ordersLyricCandidatesByPriorityAndSkipsBlankValues() {
        val map = linkedMapOf(
            "LYRICIST" to arrayOf("方文山"),
            "UNSYNCEDLYRICS" to arrayOf("   ", "[00:01.00]From unsynced"),
            "LYRICS:eng" to arrayOf("[00:01.00]From USLT desc"),
            "SYNCEDLYRICS" to arrayOf("[00:01.00]From synced")
        )

        val candidates = PowerampLyricExtractor.extractLyricCandidates(map)
        assertEquals(
            listOf(
                "[00:01.00]From synced",
                "[00:01.00]From USLT desc",
                "[00:01.00]From unsynced"
            ),
            candidates
        )
    }

    @Test
    fun decodesUtf8BomUtf16AndGb18030Bytes() {
        val sample = "[00:01.00]你好世界"

        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            sample.toByteArray(Charsets.UTF_8)
        assertEquals(sample, PowerampLyricExtractor.decodeLyricBytes(utf8Bom))

        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            sample.toByteArray(Charsets.UTF_16LE)
        assertEquals(sample, PowerampLyricExtractor.decodeLyricBytes(utf16Le))

        val utf16Be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            sample.toByteArray(Charsets.UTF_16BE)
        assertEquals(sample, PowerampLyricExtractor.decodeLyricBytes(utf16Be))

        val gb18030Bytes = sample.toByteArray(Charset.forName("GB18030"))
        assertEquals(sample, PowerampLyricExtractor.decodeLyricBytes(gb18030Bytes))

        assertEquals("", PowerampLyricExtractor.decodeLyricBytes(ByteArray(0)))
    }

    @Test
    fun parsesEnhancedWordByWordAndBilingualLyrics() {
        val raw = """
            [offset:500]
            [00:10.00]<00:10.000>Hello <00:10.500>world<00:11.000>
            [00:10.00]你好世界
            [00:15.00]Second line
            [00:15.00]//
            [00:20.00]
            [00:30.00]After interlude
        """.trimIndent()

        val lines = PowerampLyricExtractor.parseLrc(raw, durationMs = 40_000L)
        assertEquals(3, lines.size)

        // 第一行：保留逐字时间轴，并按 offset=500ms 对齐翻译
        assertEquals(10_500L, lines[0].begin)
        assertEquals(11_500L, lines[0].end)
        assertEquals("Hello world", lines[0].text)
        assertEquals("你好世界", lines[0].translation)
        assertNotNull(lines[0].words)
        assertEquals(listOf("Hello ", "world"), lines[0].words!!.map { it.text })

        // 第二行：忽略 // 占位翻译；间奏空白行 [00:20.00]（+500ms=20500）应作为其结束时间
        assertEquals(15_500L, lines[1].begin)
        assertEquals(20_500L, lines[1].end)
        assertEquals("Second line", lines[1].text)
        assertNull(lines[1].translation)

        // 第三行：末行使用总时长
        assertEquals(30_500L, lines[2].begin)
        assertEquals(40_000L, lines[2].end)
        assertEquals("After interlude", lines[2].text)
    }

    @Test
    fun stripsUnsyncedLanguagePrefixBomNulAndNormalizesDecimals() {
        val raw = "xxx||\uFEFF\u0000[00:00,50]第一行\r\n[00:05,2567]第二行"
        val lines = PowerampLyricExtractor.parseLrc(raw, durationMs = 10_000L)

        assertEquals(2, lines.size)
        assertEquals(500L, lines[0].begin)
        assertEquals("第一行", lines[0].text)
        assertEquals(5_256L, lines[1].begin)
        assertEquals("第二行", lines[1].text)

        val spaceBeforeBom = " \uFEFF[00:01.00]首行保留"
        val bomLines = PowerampLyricExtractor.parseLrc(spaceBeforeBom, durationMs = 5_000L)
        assertEquals(1, bomLines.size)
        assertEquals("首行保留", bomLines[0].text)
    }

    @Test
    fun preventsNegativeOffsetTranslationStealingAndDuplicateOffsetMismatch() {
        val negativeOffsetRaw = """
            [offset:-5000]
            [00:01.00]Line1
            [00:02.00]Line2
            [00:02.00]翻译2
            [00:10.00]Line3
            [00:10.00]翻译3
        """.trimIndent()
        val negLines = PowerampLyricExtractor.parseLrc(negativeOffsetRaw, durationMs = 20_000L)
        assertEquals(2, negLines.size)
        assertEquals(0L, negLines[0].begin)
        assertEquals("Line1", negLines[0].text)
        assertNull(negLines[0].translation)
        assertEquals(5_000L, negLines[1].begin)
        assertEquals("Line3", negLines[1].text)
        assertEquals("翻译3", negLines[1].translation)

        val duplicateOffsetRaw = """
            [offset:500]
            [OFFSET:1000]
            [00:10.00]Hello
            [00:10.00]你好
        """.trimIndent()
        val dupLines = PowerampLyricExtractor.parseLrc(duplicateOffsetRaw, durationMs = 20_000L)
        assertEquals(1, dupLines.size)
        assertEquals(10_500L, dupLines[0].begin)
        assertEquals("Hello", dupLines[0].text)
        assertEquals("你好", dupLines[0].translation)
    }

    @Test
    fun handlesSameTimestampBlankLineBeforeTextAndMalformedTail() {
        val raw = "\uFEFF[id:]\r\n[ti:]\r\n[01:00]\r\n[01:00]晚安\r\n\"},\"klyric\":{\"version\":0,\"lyric\":\"\"}"
        val lines = PowerampLyricExtractor.parseLrc(raw, durationMs = 236_330L)

        assertEquals(1, lines.size)
        assertEquals(60_000L, lines[0].begin)
        assertEquals(236_330L, lines[0].end)
        assertEquals("晚安", lines[0].text)
    }

    @Test
    fun returnsEmptyForPlainUnsyncedOrBlankText() {
        assertTrue(PowerampLyricExtractor.parseLrc(null).isEmpty())
        assertTrue(PowerampLyricExtractor.parseLrc("   ").isEmpty())
        assertTrue(PowerampLyricExtractor.parseLrc("Just plain unsynced lyrics\nSecond line").isEmpty())
    }
}
