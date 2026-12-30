/*
 * Test expectations ported from Mornye (https://github.com/mornyeapp/Mornye) tests, LGPL-3.0,
 * used and adapted with the permission of its author (Zars).
 */

package com.evergreenpro.mornyeprovider.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RomanizationTest {

    private val pinyin: PinyinData by lazy {
        val bytes = RomanizationTest::class.java.getResourceAsStream("/romanization/pinyin.bin")!!.use { it.readBytes() }
        PinyinData.decode(bytes)
    }

    private fun romanize(song: List<String>, pinyin: PinyinData? = null): List<String?> {
        val romanizer = TextRomanizer.forTexts(song, pinyin)
        return song.map { romanizer.romanize(it)?.joinToString("")?.trim() }
    }

    private fun lyrics(lines: List<LrcLine>) =
        ParsedLyrics(true, lines.any { it.hasWordTiming }, lines, lines.joinToString("\n") { it.text })

    private fun line(second: Int, text: String, words: List<String> = emptyList()) = LrcLine(
        timeMs = second * 1000L,
        text = text,
        words = words.mapIndexed { i, w -> SungWord(second * 1000L + i * 200L, null, w) },
    )

    @Test
    fun korean() {
        assertEquals(
            listOf(
                "saranghae", "joa", "gachi gaja", "meogeo", "gungmul", "silla", "seollal", "jongno", "jota",
                "ana", "eopseo", "ilgeoyo", "hamnida", "dachida", "chukahae",
            ),
            romanize(
                listOf(
                    "사랑해", "좋아", "같이 가자", "먹어", "국물", "신라", "설날", "종로", "좋다",
                    "않아", "없어", "읽어요", "합니다", "닫히다", "축하해",
                )
            ),
        )
        assertEquals(listOf("oneul bam baby", "kk"), romanize(listOf("오늘 밤 baby", "ㅋㅋ")))
    }

    @Test
    fun cyrillicLanguageGuess() {
        assertEquals(CyrillicLanguage.UKRAINIAN, guessCyrillicLanguage("Привіт, як справи"))
        assertEquals(CyrillicLanguage.BELARUSIAN, guessCyrillicLanguage("Ён ішоў дадому"))
        assertEquals(CyrillicLanguage.SERBIAN, guessCyrillicLanguage("Љубав и ђаци"))
        assertEquals(CyrillicLanguage.MACEDONIAN, guessCyrillicLanguage("Ѓавол и ќерка"))
        assertEquals(CyrillicLanguage.KYRGYZ, guessCyrillicLanguage("Жаңы күн"))
        assertEquals(CyrillicLanguage.BULGARIAN, guessCyrillicLanguage("България и пътят към морето"))
        assertEquals(CyrillicLanguage.RUSSIAN, guessCyrillicLanguage("Мы идём домой"))
    }

    @Test
    fun cyrillic() {
        assertEquals(
            listOf("Ya tebya lyublyu", "Yeshcho zhizn", "ZHIZN", "Chornyy"),
            romanize(listOf("Я тебя люблю", "Ещё жизнь", "ЖИЗНЬ", "Чёрный")),
        )
        assertEquals(
            listOf("Pryvit, yak spravy", "Yizhak", "Piat", "Zghoda", "Ukraina"),
            romanize(listOf("Привіт, як справи", "Їжак", "П'ять", "Згода", "Україна")),
        )
        assertEquals(listOf("Yon ishow dadomu", "Bielarus"), romanize(listOf("Ён ішоў дадому", "Беларусь")))
        assertEquals(listOf("Balgaria", "patyat", "Shtastie"), romanize(listOf("България", "пътят", "Щастие")))
        assertEquals(listOf("Ljubav i đaci", "Džep", "Hvala"), romanize(listOf("Љубав и ђаци", "Џеп", "Хвала")))
        assertEquals(listOf("Gjavol i kjerka", "Djeb", "Dzvezda"), romanize(listOf("Ѓавол и ќерка", "Џеб", "Ѕвезда")))
        assertEquals(listOf("Jangy kün", "Ömür"), romanize(listOf("Жаңы күн", "Өмүр")))
    }

    @Test
    fun hindi() {
        assertEquals(
            listOf("dil", "pyaar", "mera", "zindagi", "samajhna", "dhadkan", "tum ho", "main", "nahin", "kamal", "ambar", "jeevan"),
            romanize(listOf("दिल", "प्यार", "मेरा", "ज़िंदगी", "समझना", "धड़कन", "तुम हो", "मैं", "नहीं", "कमल", "अंबर", "जीवन")),
        )
    }

    @Test
    fun punjabi() {
        assertEquals(
            listOf("saccha", "kudi", "munda", "dil", "gall", "preet"),
            romanize(listOf("ਸੱਚਾ", "ਕੁੜੀ", "ਮੁੰਡਾ", "ਦਿਲ", "ਗੱਲ", "ਪ੍ਰੀਤ")),
        )
    }

    @Test
    fun japanese() {
        assertEquals(
            listOf("arigatou", "kyou", "chotto", "matcha", "shin'ya", "koohii", "fan", "nee", "tii", "jetto"),
            romanize(listOf("ありがとう", "きょう", "ちょっと", "まっちゃ", "しんや", "コーヒー", "ファン", "ねぇ", "ティー", "ジェット")),
        )
        assertEquals(listOf("kiminonamae", null), romanize(listOf("きみのなまえ", "君の名前"), pinyin))
    }

    @Test
    fun chinese() {
        assertEquals(
            listOf(
                "wǒ ài nǐ", "zhǎng dà le", "tóu fà hěn cháng", "yín háng", "yīn yuè", "pǎo de kuài", "dé dào", "nǐ hǎo, shì jiè",
            ),
            romanize(listOf("我爱你", "长大了", "头发很长", "银行", "音乐", "跑得快", "得到", "你好，世界"), pinyin),
        )
        assertEquals(listOf("tóu fà hěn cháng", "I love nǐ"), romanize(listOf("頭髮很長", "I love 你"), pinyin))
        assertEquals(listOf<String?>(null), romanize(listOf("我爱你")))
    }

    @Test
    fun wordTimingAndMainLines() {
        val song = lyrics(listOf(line(1, "먹어", listOf("먹", "어")), line(2, "我爱你", listOf("我", "爱", "你"))))
        val romanized = lyricsWithOfflineRomanization(song, pinyin)
        val korean = romanized.lines[0]
        assertEquals("meogeo", korean.romanization)
        assertEquals(listOf("meo", "geo"), korean.romanizationWords.map { it.text })
        assertEquals(song.lines[0].words.map { it.timeMs }, korean.romanizationWords.map { it.timeMs })
        assertEquals(listOf("wǒ ", "ài ", "nǐ"), romanized.lines[1].romanizationWords.map { it.text })

        val swapped = lyricsWithRomanizedMainLines(lyricsWithOfflineRomanization(lyrics(listOf(line(1, "먹어", listOf("먹", "어")), line(2, "좋아")))))
        assertEquals(listOf("meogeo", "joa"), swapped.lines.map { it.text })
        assertEquals(listOf("먹어", "좋아"), swapped.lines.map { it.romanization })
        assertEquals(listOf("meo", "geo"), swapped.lines[0].words.map { it.text })
        assertEquals(listOf("먹", "어"), swapped.lines[0].romanizationWords.map { it.text })
    }

    @Test
    fun providerRomanizationAndPlainLyrics() {
        val own = lyrics(listOf(LrcLine(timeMs = 1000, text = "사랑해", romanization = "salanghae"), line(2, "Hello")))
        assertSame(own, lyricsWithOfflineRomanization(own))
        val plain = ParsedLyrics(false, false, emptyList(), "사랑해\n\n좋아")
        val romanized = lyricsWithOfflineRomanization(plain)
        assertEquals(listOf<String?>("saranghae", "joa"), romanized.lines.map { it.romanization })
        assertEquals("saranghae\n\njoa", lyricsWithRomanizedMainLines(romanized).plainText)
    }

    @Test
    fun untimedRomanizationKeepsOriginalUnlessAsked() {
        val song = lyrics(
            listOf(
                LrcLine(
                    timeMs = 0, text = "먹어", words = listOf(SungWord(0, null, "먹"), SungWord(200, null, "어")),
                    romanization = "meogeo",
                )
            )
        )
        assertSame(song, lyricsWithRomanizedMainLines(song))
        assertEquals("meogeo", lyricsWithRomanizedMainLines(song, romanizeUntimed = true).lines.single().text)
    }

    @Test
    fun readerLanguage() {
        for (code in listOf("ru", "uk", "be", "bg", "sr", "mk", "ky", "kk")) {
            assertEquals(code, setOf(LyricsScript.CYRILLIC), scriptsReadIn(code))
        }
        assertEquals(setOf(LyricsScript.HAN), scriptsReadIn("zh"))
        assertEquals(setOf(LyricsScript.KANA, LyricsScript.HAN), scriptsReadIn("ja"))
        assertEquals(setOf(LyricsScript.HANGUL), scriptsReadIn("ko"))
        assertEquals(setOf(LyricsScript.DEVANAGARI), scriptsReadIn("hi"))
        assertEquals(setOf(LyricsScript.GURMUKHI), scriptsReadIn("pa"))
        assertTrue(scriptsReadIn("sr", "Latn").isEmpty())
        assertTrue(scriptsReadIn("pa", "Arab").isEmpty())
        assertTrue(scriptsReadIn("en").isEmpty())

        val song = lyrics(listOf(line(1, "사랑해"), line(2, "Я тебя люблю"), line(3, "我爱你")))
        val out = lyricsWithOfflineRomanization(song, pinyin, scriptsReadIn("ko"))
        assertEquals(listOf<String?>(null, "Ya tebya lyublyu", "wǒ ài nǐ"), out.lines.map { it.romanization })
        assertTrue(!lyricsNeedPinyin(song, scriptsReadIn("zh")))
        assertTrue(lyricsNeedPinyin(lyrics(listOf(line(1, "我爱你")))))
        assertTrue(!lyricsNeedPinyin(lyrics(listOf(line(1, "君の名前は")))))
    }
}
