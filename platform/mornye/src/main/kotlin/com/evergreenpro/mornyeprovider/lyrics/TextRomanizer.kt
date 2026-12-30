/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/services/romanization/text_romanizer.dart
 */

package com.evergreenpro.mornyeprovider.lyrics

/** The scripts offline romanization reads. */
enum class LyricsScript { HANGUL, CYRILLIC, DEVANAGARI, GURMUKHI, KANA, HAN }

/** Languages written in Cyrillic, among those an app or system language can be. */
private val cyrillicLanguages = setOf(
    // Slavic languages.
    "ru", "uk", "be", "bg", "sr", "mk",
    // Turkic, Iranian, Mongolic, Caucasian and Uralic ones.
    "ky", "kk", "tg", "mn", "tt", "ba", "cv", "sah", "os", "ce", "ab", "av", "kv", "udm",
)

private val devanagariLanguages = setOf("hi", "mr", "ne", "sa", "kok", "mai", "bho")

/** The scripts a reader of [languageCode] (in [scriptCode], when the locale names one) reads without romanization. */
fun scriptsReadIn(languageCode: String, scriptCode: String? = null): Set<LyricsScript> {
    val language = languageCode.lowercase()
    val script = scriptCode?.lowercase()?.ifEmpty { null }
    // A language can be written in another script than its usual one, as Serbian in Latin or Punjabi in Arabic.
    fun writes(usual: String) = script == null || script == usual
    if (language in cyrillicLanguages && writes("cyrl")) return setOf(LyricsScript.CYRILLIC)
    return when {
        language == "zh" -> setOf(LyricsScript.HAN)
        language == "ja" -> setOf(LyricsScript.KANA, LyricsScript.HAN)
        language == "ko" -> setOf(LyricsScript.HANGUL)
        language == "pa" && writes("guru") -> setOf(LyricsScript.GURMUKHI)
        language in devanagariLanguages && writes("deva") -> setOf(LyricsScript.DEVANAGARI)
        else -> emptySet()
    }
}

private fun isHangul(unit: Int) = unit in 0xAC00..0xD7A3 || unit in 0x1100..0x11FF || unit in 0x3131..0x318E

private fun isHan(rune: Int) =
    rune in 0x3400..0x4DBF || rune in 0x4E00..0x9FFF || rune in 0xF900..0xFAFF || rune in 0x20000..0x2FA1F ||
            rune == 0x3005 || rune == 0x3007

private fun runeAt(text: String, index: Int): Int = text.codePointAt(index)

private fun scriptOf(rune: Int): LyricsScript? {
    if (rune < 0x400) return null
    if (isCyrillic(rune)) return LyricsScript.CYRILLIC
    if (isDevanagari(rune)) return LyricsScript.DEVANAGARI
    if (isGurmukhi(rune)) return LyricsScript.GURMUKHI
    if (isHangul(rune)) return LyricsScript.HANGUL
    if (isKana(rune)) return LyricsScript.KANA
    if (isHan(rune)) return LyricsScript.HAN
    return null
}

private val nonLatinLetter = Regex("""(?!\p{IsLatin})\p{L}""")
private val wordChar = Regex("""[\p{L}\p{N}]""")

/** Full-width punctuation of Chinese and Japanese, as romanized text writes it. */
private val cjkPunctuation = mapOf(
    '、' to ", ", '。' to ". ", '，' to ", ", '！' to "! ", '？' to "? ", '：' to ": ", '；' to "; ",
    '「' to "\"", '」' to "\"", '『' to "\"", '』' to "\"", '（' to "(", '）' to ")", '　' to " ",
    '～' to "~", '〜' to "~", '・' to " ",
)

private fun codePoints(text: String): List<Int> = text.codePoints().toArray().toList()

/** Whether [text] has a letter of one of [scripts]. */
fun writtenIn(text: String, scripts: Set<LyricsScript>): Boolean {
    if (scripts.isEmpty()) return false
    return codePoints(text).any { scriptOf(it) in scripts }
}

/**
 * Romanizes the lines of one song offline, with what the whole song tells about them: the language of its
 * Cyrillic, and whether its Han characters are Chinese (Japanese kanji and Korean hanja are not
 * romanized). Lines in a script of [readerScripts], which the user reads as they are, stay unromanized.
 */
class TextRomanizer private constructor(
    private val cyrillic: CyrillicLanguage,
    private val hanIsChinese: Boolean,
    private val hasHan: Boolean,
    val pinyin: PinyinData?,
    val readerScripts: Set<LyricsScript>,
) {

    /** Whether the song is Chinese, so its romanization needs [pinyin]. */
    val needsPinyin: Boolean get() = hanIsChinese && hasHan && LyricsScript.HAN !in readerScripts

    /** Whether [text] is written in a script of [readerScripts], so it reads as it is. */
    fun readsAsWritten(text: String): Boolean = writtenIn(text, readerScripts)

    /** Whether every letter of [text] outside the Latin alphabet romanizes here. With [assumePinyin], Chinese counts before [pinyin] is loaded. */
    fun canRomanize(text: String, assumePinyin: Boolean = false): Boolean {
        var i = 0
        while (i < text.length) {
            val rune = runeAt(text, i)
            i += Character.charCount(rune)
            if (rune < 0x80) continue
            val script = scriptOf(rune)
            if (script == LyricsScript.HAN) {
                if (!hanIsChinese) return false
                val data = pinyin
                if (if (data == null) !assumePinyin else data.reading(rune) == null) return false
                continue
            }
            if (script == null && !isKnownLatinOrPunctuation(rune) && nonLatinLetter.containsMatchIn(String(Character.toChars(rune)))) {
                return false
            }
        }
        return true
    }

    /**
     * [text] romanized, as one part per UTF-16 code unit of [text], so any slice of [text] (a word timed on
     * its own) maps to its slice of the result. Null when a letter of [text] does not romanize here, or
     * when [text] [readsAsWritten].
     */
    fun romanize(text: String): List<String>? {
        if (readsAsWritten(text) || !canRomanize(text)) return null
        val out = Array(text.length) { text[it].toString() }
        val cjk = BooleanArray(text.length)
        var i = 0
        while (i < text.length) {
            val script = scriptOf(runeAt(text, i))
            if (script == null) {
                i++
                continue
            }
            var end = i
            while (end < text.length) {
                val rune = runeAt(text, end)
                if (scriptOf(rune) == script) {
                    end += Character.charCount(rune)
                } else if (script == LyricsScript.CYRILLIC && isCyrillicApostrophe(text, end)) {
                    end++
                } else {
                    break
                }
            }
            when (script) {
                LyricsScript.HANGUL -> romanizeHangul(text, i, end, out)
                LyricsScript.CYRILLIC -> romanizeCyrillic(text, i, end, out, cyrillic)
                LyricsScript.DEVANAGARI -> romanizeDevanagari(text, i, end, out)
                LyricsScript.GURMUKHI -> romanizeGurmukhi(text, i, end, out)
                LyricsScript.KANA -> {
                    romanizeKana(text, i, end, out)
                    for (k in i until end) cjk[k] = true
                }
                LyricsScript.HAN -> {
                    romanizeHan(text, i, end, out)
                    for (k in i until end) cjk[k] = true
                }
            }
            i = end
        }
        for (k in text.indices) {
            val punctuation = cjkPunctuation[text[k]]
            if (punctuation != null) out[k] = punctuation
        }
        // Romanized Chinese and Japanese stand apart from the words around them, which their script did not need to space.
        for (k in text.indices) {
            if (!cjk[k]) continue
            if (k > 0 && !cjk[k - 1] && wordChar.matches(text[k - 1].toString())) out[k] = " ${out[k]}"
            if (k + 1 < text.length && !cjk[k + 1] && wordChar.matches(text[k + 1].toString())) out[k] = "${out[k]} "
        }
        // One space where the parts bring two.
        for (k in out.indices) {
            if (!out[k].endsWith(" ")) continue
            var next = k + 1
            while (next < out.size && out[next].isEmpty()) next++
            if (next == out.size || out[next].startsWith(" ")) out[k] = out[k].trimEnd()
        }
        return out.toList()
    }

    private fun romanizeHan(text: String, start: Int, end: Int, out: Array<String>) {
        val at = ArrayList<Int>()
        val runes = ArrayList<Int>()
        var i = start
        while (i < end) {
            at += i
            val rune = runeAt(text, i)
            runes += rune
            if (rune > 0xFFFF) {
                i++
                out[i] = ""
            }
            i++
        }
        val readings = pinyin!!.readings(runes.toIntArray())
        for (k in runes.indices) {
            val reading = readings[k] ?: out[at[k]]
            out[at[k]] = if (k + 1 < runes.size) "$reading " else reading
        }
    }

    companion object {
        fun forTexts(
            texts: Iterable<String>,
            pinyin: PinyinData? = null,
            readerScripts: Set<LyricsScript> = emptySet(),
        ): TextRomanizer {
            var kana = 0
            var han = 0
            var hangul = 0
            val cyrillic = StringBuilder()
            for (text in texts) {
                for (rune in codePoints(text)) {
                    when (scriptOf(rune)) {
                        LyricsScript.KANA -> kana++
                        LyricsScript.HAN -> han++
                        LyricsScript.HANGUL -> hangul++
                        LyricsScript.CYRILLIC -> cyrillic.appendCodePoint(rune)
                        else -> {}
                    }
                }
            }
            // Japanese writes kanji among its kana, Korean may write hanja.
            val japanese = kana >= 3 || (kana > 0 && kana * 20 >= han)
            return TextRomanizer(
                guessCyrillicLanguage(cyrillic.toString()),
                !japanese && hangul <= han,
                han > 0,
                pinyin,
                readerScripts,
            )
        }

        /** Ranges that hold no letter outside the Latin alphabet, so the regular expression has nothing to find there. */
        private fun isKnownLatinOrPunctuation(rune: Int): Boolean =
            // Latin-1 Supplement to Latin Extended-B, without the micro sign.
            (rune in 0x0080..0x024F && rune != 0x00B5) ||
                    // Punctuation, superscripts and currency.
                    rune in 0x2000..0x20FF ||
                    // Number forms, arrows and symbols, after the letterlike symbols.
                    rune in 0x2150..0x2BFF ||
                    // Chinese and Japanese punctuation, without its iteration marks.
                    rune in 0x3000..0x3004 || rune in 0x3008..0x3030 ||
                    // Full-width Latin letters and punctuation.
                    rune in 0xFF01..0xFF60
    }
}
