/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/services/romanization/kana.dart
 */

package com.evergreenpro.mornyeprovider.lyrics

/*
 * Hepburn romanization of hiragana and katakana, letter by letter: long vowels are written as they are
 * spelled (ou, ee, and the vowel again for ー), ん before a vowel takes an apostrophe and を is "o".
 * Telling the particles は and へ from the syllables needs the words, so they read "ha" and "he".
 * Kanji need a dictionary and are not romanized here.
 */

/** Hiragana from U+3041 to U+3096; katakana are 0x60 above. */
private val kanaTable = (
        "a a i i u u e e o o ka ga ki gi ku gu ke ge ko go sa za shi ji su zu " +
                "se ze so zo ta da chi ji - tsu zu te de to do na ni nu ne no " +
                "ha ba pa hi bi pi fu bu pu he be pe ho bo po ma mi mu me mo " +
                "ya ya yu yu yo yo ra ri ru re ro wa wa i e o n vu ka ke"
        ).split(" ")

private const val SMALL_TSU = 0x3063
private val smallY = mapOf(0x3083 to "a", 0x3085 to "u", 0x3087 to "o")
private val smallVowels = mapOf(0x3041 to "a", 0x3043 to "i", 0x3045 to "u", 0x3047 to "e", 0x3049 to "o", 0x308E to "wa")

/** Whether a small vowel after [previous] makes one syllable with it. */
private fun joinsSmallVowel(previous: String, small: String): Boolean {
    if (previous.isEmpty() || previous.endsWith(small)) return false
    if (previous == "i") return small == "e"
    if (previous.endsWith("u")) return true
    return when (previous) {
        "te", "de" -> small == "i" || small == "u"
        "to", "do" -> small == "u"
        "shi", "chi", "ji" -> small == "e"
        else -> false
    }
}

fun isKana(unit: Int): Boolean =
    unit in 0x3041..0x3096 || unit in 0x309D..0x309E || unit in 0x30A1..0x30FA || unit in 0x30FC..0x30FE

/** [unit] as hiragana, when it is a katakana letter with one. */
private fun hiragana(unit: Int): Int = if (unit in 0x30A1..0x30F6) unit - 0x60 else unit

private const val VOWEL_LETTERS = "aeiou"

/** Writes the romanization of the kana in [text] from [start] to [end] into [out], one entry per UTF-16 code unit. */
fun romanizeKana(text: String, start: Int, end: Int, out: Array<String>) {
    for (i in start until end) {
        val unit = text[i].code
        val kana = hiragana(unit)
        val previous = if (i > start) out[i - 1] else ""
        // ゃ, ゅ and ょ join the i-row syllable before them: kya, sha, ja.
        val y = smallY[kana]
        if (y != null && previous.endsWith("i") && previous.length > 1) {
            val stem = previous.substring(0, previous.length - 1)
            val hushed = stem == "sh" || stem == "ch" || stem == "j"
            out[i - 1] = stem
            out[i] = if (hushed) y else "y$y"
            continue
        }
        // Small vowels make new syllables (fa, ti, che, wo), or lengthen the vowel before them (nee).
        val small = smallVowels[kana]
        if (small != null && joinsSmallVowel(previous, small)) {
            out[i - 1] = if (previous.length == 1) (if (previous == "u") "w" else "y")
            else previous.substring(0, previous.length - 1)
            out[i] = small
            continue
        }
        when (unit) {
            0x30F7 -> out[i] = "va"
            0x30F8 -> out[i] = "vi"
            0x30F9 -> out[i] = "ve"
            0x30FA -> out[i] = "vo"
            0x30FC -> {
                // The long vowel mark repeats the vowel before it.
                val vowel = if (previous.isEmpty()) ' ' else previous[previous.length - 1]
                out[i] = if (VOWEL_LETTERS.indexOf(vowel) >= 0) vowel.toString() else ""
            }
            0x309D, 0x30FD -> out[i] = previous
            0x309E, 0x30FE -> out[i] = voiced(previous)
            else -> if (kana in 0x3041..0x3096) {
                val value = kanaTable[kana - 0x3041]
                out[i] = if (value == "-") "" else value
            }
        }
    }
    // Small っ doubles the consonant after it (tch for ch); ん takes an apostrophe before a vowel or y.
    for (i in start until end) {
        val kana = hiragana(text[i].code)
        val next = if (i + 1 < end) out[i + 1] else ""
        if (kana == SMALL_TSU) {
            out[i] = when {
                next.startsWith("ch") -> "t"
                next.isNotEmpty() && VOWEL_LETTERS.indexOf(next[0]) < 0 -> next[0].toString()
                else -> ""
            }
        } else if (kana == 0x3093 && next.isNotEmpty() && (VOWEL_LETTERS.indexOf(next[0]) >= 0 || next[0] == 'y')) {
            out[i] = "n'"
        }
    }
}

private fun voiced(syllable: String): String {
    for ((plain, voicedForm) in listOf("sh" to "j", "ch" to "j", "ts" to "z", "k" to "g", "s" to "z", "t" to "d", "h" to "b", "f" to "b")) {
        if (syllable.startsWith(plain)) return voicedForm + syllable.substring(plain.length)
    }
    return syllable
}
