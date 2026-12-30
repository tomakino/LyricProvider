/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/services/lyrics_romanization.dart, lib/services/lyrics_translation.dart (helpers)
 */

package com.evergreenpro.mornyeprovider.lyrics

/*
 * Offline romanization of lyrics, worked out on the device: Korean, Cyrillic, Hindi, Punjabi, Chinese and
 * Japanese kana. Lines in other scripts, and Japanese lines with kanji, keep their text unless the lyrics
 * carry a saved romanization for them.
 */

/** Whether [text] has letters outside the Latin alphabet, so reading it along needs a romanization. */
fun lyricNeedsRomanization(text: String): Boolean = Regex("""(?!\p{IsLatin})\p{L}""").containsMatchIn(text)

/** The scripts a user whose language is [languageCode] reads as they are written, so their lines are never romanized. */
fun lyricsReaderScripts(languageCode: String, scriptCode: String? = null): Set<LyricsScript> =
    scriptsReadIn(languageCode, scriptCode)

/** [lyrics] with a line per row for plain lyrics, as the players treat them. */
fun lyricsWithPlainLines(lyrics: ParsedLyrics): ParsedLyrics {
    if (lyrics.synced || lyrics.lines.isNotEmpty()) return lyrics
    return ParsedLyrics(
        synced = false,
        wordSynced = false,
        lines = lyrics.plainText.split("\n").filter { it.isNotBlank() }.map { LrcLine(timeMs = 0, text = it.trim()) },
        plainText = lyrics.plainText,
    )
}

/** Whether [lyrics] are Chinese, so romanizing them needs [PinyinData]. */
fun lyricsNeedPinyin(lyrics: ParsedLyrics, readerScripts: Set<LyricsScript> = emptySet()): Boolean =
    TextRomanizer.forTexts(lyricsWithPlainLines(lyrics).lines.map { it.text }, null, readerScripts).needsPinyin

/**
 * [lyrics] with an offline romanization on each line written outside the Latin alphabet that has none,
 * timed word by word on word-timed lines. Chinese lines wait for [pinyin]; lines in [readerScripts] get none.
 */
fun lyricsWithOfflineRomanization(
    lyrics: ParsedLyrics,
    pinyin: PinyinData? = null,
    readerScripts: Set<LyricsScript> = emptySet(),
): ParsedLyrics {
    val base = lyricsWithPlainLines(lyrics)
    val romanizer = TextRomanizer.forTexts(base.lines.map { it.text }, pinyin, readerScripts)
    var changed = false
    val lines = ArrayList<LrcLine>()
    for (line in base.lines) {
        val romanized = if (!line.romanization.isNullOrBlank() || !lyricNeedsRomanization(line.text)) null
        else romanizeLine(line, romanizer)
        if (romanized != null) changed = true
        lines += romanized ?: line
    }
    if (!changed) return lyrics
    return ParsedLyrics(base.synced, base.wordSynced, lines, base.plainText)
}

private fun romanizeLine(line: LrcLine, romanizer: TextRomanizer): LrcLine? {
    if (!line.hasWordTiming) {
        val parts = romanizer.romanize(line.text)
        val romanization = parts?.joinToString("")?.trim().orEmpty()
        if (romanization.isEmpty()) return null
        return line.withTranslation(line.translation, romanization = romanization)
    }
    // The words together, so sounds that run across them (Korean liaison, Chinese phrases) read right;
    // each word then takes its own part.
    val parts = romanizer.romanize(line.words.joinToString("") { it.text }) ?: return null
    val texts = ArrayList<String>()
    var offset = 0
    for (word in line.words) {
        texts += parts.subList(offset, offset + word.text.length).joinToString("")
        offset += word.text.length
    }
    texts[0] = texts.first().trimStart()
    texts[texts.size - 1] = texts.last().trimEnd()
    val words = ArrayList<SungWord>()
    for (i in line.words.indices) {
        val text = texts[i]
        if (text.isBlank()) {
            // A word that romanizes to nothing, or to a space, joins the one before it, as the lyrics
            // parsers join a lone space.
            val previous = words.lastOrNull()
            if (previous != null && text.isNotEmpty()) {
                words[words.size - 1] = SungWord(previous.timeMs, line.words[i].endMs ?: previous.endMs, previous.text + text)
            }
            continue
        }
        val word = line.words[i]
        words += SungWord(word.timeMs, word.endMs, text)
    }
    val romanization = words.joinToString("") { it.text }
    if (romanization.isBlank()) return null
    return line.withTranslation(line.translation, romanization = romanization, romanizationWords = words)
}

/**
 * [lyrics] with each line's romanization as the line itself and the original under it, where the line has
 * one. A word-timed line whose romanization is not timed keeps its original, so its words still light up as
 * they are sung — unless [romanizeUntimed], which shows the romanization without word timing instead.
 */
fun lyricsWithRomanizedMainLines(lyrics: ParsedLyrics, romanizeUntimed: Boolean = false): ParsedLyrics {
    var changed = false
    val lines = ArrayList<LrcLine>()
    for (line in lyrics.lines) {
        val romanization = line.romanization?.trim().orEmpty()
        val untimed = line.hasWordTiming && line.romanizationWords.isEmpty()
        if (romanization.isEmpty() || (untimed && !romanizeUntimed)) {
            lines += line
            continue
        }
        changed = true
        lines += LrcLine(
            timeMs = line.timeMs,
            endMs = line.endMs,
            text = if (line.romanizationWords.isEmpty()) romanization else line.romanizationWords.joinToString("") { it.text },
            words = line.romanizationWords,
            romanization = line.text,
            romanizationWords = if (line.romanizationWords.isEmpty()) emptyList() else line.words,
            translation = line.translation,
            translationWords = line.translationWords,
            voice = line.voice,
            isBackground = line.isBackground,
            vocalGroup = line.vocalGroup,
        )
    }
    if (!changed) return lyrics
    return ParsedLyrics(
        lyrics.synced,
        lyrics.wordSynced,
        lines,
        if (lyrics.synced) lyrics.plainText else plainTextOf(lyrics.plainText, lines),
    )
}

/** [plainText] with each of its rows replaced by the [lines] made of them, keeping the blank rows between verses. */
private fun plainTextOf(plainText: String, lines: List<LrcLine>): String {
    var next = 0
    return plainText.split("\n").joinToString("\n") { row ->
        if (row.isBlank() || next >= lines.size) row else lines[next++].text
    }
}
