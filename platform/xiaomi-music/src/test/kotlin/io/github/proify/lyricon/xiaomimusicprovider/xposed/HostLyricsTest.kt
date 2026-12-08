package io.github.proify.lyricon.xiaomimusicprovider.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class HostLyricsTest {
    private fun read(lyric: Any) = HostLyrics.read(lyric) { error -> throw AssertionError(error) }

    @Test
    fun mapsHostWordTimingAndPreservesUntimedText() {
        val parsed = read(
            SampleLyric(
                listOf(
                    Sentence("你，好！", 1_000, null, listOf(Character(0, 1, 1_000), Character(2, 3, 1_400, 500))),
                    Sentence("下一行", 2_000, 3_000, emptyList()),
                )
            )
        )!!
        val lines = parsed.toRichLines(4_000)

        assertEquals("你，好！", lines.first().text)
        assertEquals(listOf("你，", "好！"), lines.first().words.orEmpty().map { it.text })
        assertEquals(listOf(1_000L, 1_400L), lines.first().words.orEmpty().map { it.begin })
        assertEquals(listOf(1_400L, 1_900L), lines.first().words.orEmpty().map { it.end })
        assertEquals(3_000L, lines.last().end)
        assertTrue(lines.last().words.orEmpty().isEmpty())
    }

    @Test
    fun keepsExplicitOverlapsBetweenLinesAndWords() {
        val parsed = read(
            SampleLyric(
                listOf(
                    Sentence("甲乙", 1_000, 2_080, listOf(Character(0, 1, 1_000, 500), Character(1, 2, 1_450, 640))),
                    Sentence("丙", 2_040, 3_000, emptyList()),
                )
            )
        )!!
        val lines = parsed.toRichLines(4_000)

        assertEquals(2_080L, lines[0].end)
        assertEquals(2_040L, lines[1].begin)
        assertEquals(listOf(1_500L, 2_090L), lines[0].words.orEmpty().map { it.end })
    }

    @Test
    fun preservesLineTimingWhenWordRangesAreMalformed() {
        val issues = mutableListOf<String>()
        val parsed = HostLyrics.read(
            SampleLyric(listOf(Sentence("歌词", 100, 400, listOf(Character(8, 9, 200))))),
            onInvalidData = issues::add,
        )!!
        val line = parsed.toRichLines(1_000).single()

        assertEquals("歌词", line.text)
        assertEquals(100L, line.begin)
        assertEquals(400L, line.end)
        assertTrue(line.words.orEmpty().isEmpty())
        assertTrue(issues.single().contains("Invalid word range"))
    }

    @Test
    fun identifiesMissingHostFields() {
        val error = assertThrows(HostLyricFormatException::class.java) { read(Any()) }
        assertTrue(error.message.orEmpty().contains("mSentences"))
    }

    @Test
    fun reportsUnresolvableLastLineEnd() {
        val lyrics = read(SampleLyric(listOf(Sentence("歌词", 100, null, emptyList()))))!!
        val error = assertThrows(HostLyricFormatException::class.java) { lyrics.toRichLines(0) }
        assertTrue(error.message.orEmpty().contains("no end time"))
    }

    @Test
    fun rejectsConflictingTrackMetadata() {
        val lyrics = Track("同名歌曲", "歌手", "现场版")
        assertTrue(lyrics.matches(Track("同名歌曲", "歌手", "")))
        assertFalse(lyrics.matches(Track("同名歌曲", "另一位歌手", "现场版")))
        assertFalse(lyrics.matches(Track("同名歌曲", "歌手", "录音室版")))
    }

    @Test
    fun matchesPlaybackTrackByHostIdAcrossMetadataUpdates() {
        val session = Track("歌曲", "歌手", "单曲", id = "first")
        assertTrue(session.sameSong(Track("歌曲", "歌手", "精选辑", id = "first")))
        assertFalse(session.sameSong(Track("歌曲", "歌手", "精选辑", id = "second")))
        assertFalse(session.sameSong(Track("另一首", "歌手", "精选辑", id = "first")))
    }

    @Test
    fun pairsTranslationByHostIndexBeforeFilteringAndSorting() {
        val lyric = SampleLyric(listOf(
            Sentence("Second", 2_000, 3_000, emptyList()),
            Sentence("", 1_500, 1_600, emptyList()),
            Sentence("First", 1_000, 1_800, emptyList()),
            Sentence("Last", 3_100, 4_000, emptyList()),
        ))
        val translation = SampleLyric(listOf(
            Sentence("第二句", 10, null, emptyList()),
            Sentence("跳过", 20, null, emptyList()),
            Sentence("第一句", 30, null, emptyList()),
            Sentence("//", 40, null, emptyList()),
        ))

        val lines = HostLyrics.read(lyric, translation) { throw AssertionError(it) }!!.toRichLines(5_000)

        assertEquals(listOf(1_000L, 2_000L, 3_100L), lines.map { it.begin })
        assertEquals(listOf("第一句", "第二句", null), lines.map { it.translation })
    }

    @Test
    fun keepsOriginalWhenTranslationLineCountDiffers() {
        val lyric = SampleLyric(listOf(Sentence("Original", 100, 400, emptyList())))
        val issues = mutableListOf<String>()
        val lines = HostLyrics.read(lyric, SampleLyric(emptyList()), issues::add)!!.toRichLines(1_000)

        assertEquals("Original", lines.single().text)
        assertEquals(null, lines.single().translation)
        assertTrue(issues.single().contains("0 lines for 1 lyric lines"))
    }

    private class SampleLyric(private val mSentences: List<Sentence>)

    private class Sentence(
        private val mText: String,
        private val mStartTime: Long,
        private val mEndTime: Long?,
        private val mCharacters: List<Character>,
    )

    private class Character(
        private val mStart: Int,
        private val mEnd: Int,
        private val mStartTime: Long,
        private val mDuration: Long? = null,
    )
}
