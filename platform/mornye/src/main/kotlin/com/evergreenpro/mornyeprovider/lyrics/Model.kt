/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/utils/lyrics_parser.dart (data classes)
 */

package com.evergreenpro.mornyeprovider.lyrics

/** A word of a line with its own time, in milliseconds. */
data class SungWord(val timeMs: Long, val endMs: Long?, val text: String)

data class LrcVoice(val id: String, val index: Int, val isGroup: Boolean = false)

data class LrcLine(
    val timeMs: Long,
    val endMs: Long? = null,
    val text: String,
    val words: List<SungWord> = emptyList(),
    val romanization: String? = null,
    val romanizationWords: List<SungWord> = emptyList(),
    val translation: String? = null,
    val translationWords: List<SungWord> = emptyList(),
    val voice: LrcVoice? = null,
    val isBackground: Boolean = false,
    /** Links backing vocals to their lead even when another singer overlaps. */
    val vocalGroup: Int? = null,
) {
    val hasWordTiming: Boolean get() = words.isNotEmpty()

    /** This line showing [translation] instead of its own, and [romanization] when one is given. */
    fun withTranslation(
        translation: String?,
        romanization: String? = null,
        romanizationWords: List<SungWord>? = null,
        translationWords: List<SungWord>? = null,
    ): LrcLine = copy(
        romanization = romanization ?: this.romanization,
        romanizationWords = romanizationWords
            ?: if (romanization == null || romanization == this.romanization) this.romanizationWords else emptyList(),
        translation = translation,
        translationWords = translationWords
            ?: if (translation == this.translation) this.translationWords else emptyList(),
    )
}

class ParsedLyrics(
    val synced: Boolean,
    val wordSynced: Boolean,
    val lines: List<LrcLine>,
    val plainText: String,
) {
    val isEmpty: Boolean get() = lines.isEmpty() && plainText.isBlank()

    companion object {
        val EMPTY = ParsedLyrics(synced = false, wordSynced = false, lines = emptyList(), plainText = "")
    }
}
