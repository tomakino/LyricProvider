/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/utils/lyrics_parser.dart (LRC / enhanced LRC / .mlrc part)
 */

package com.evergreenpro.mornyeprovider.lyrics

import kotlin.math.abs

/** Mornye's LRC dialect: word timing, `v1:` voices, `[bg:]` backing vocals, `[offset:]`, `x-*` rows. */
object LyricsParser {

    private val lineTimeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val wordTimeTag = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val voicePrefix = Regex(
        """^(\s*(?:<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>\s*)*)(v[1-9]\d*):[ \t]*""",
        RegexOption.IGNORE_CASE,
    )
    private val backgroundLine = Regex("""^\[bg:(.*)]$""", RegexOption.IGNORE_CASE)
    private val idTag = Regex(
        """^\[(ti|ar|al|by|offset|length|re|ve|tool|au|la|encoder|instrumental|x-[a-z0-9_-]+):.*]$""",
        RegexOption.IGNORE_CASE,
    )
    private val writerCredit = Regex("""^Written\s+by\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

    /** Whether [text] is TTML, which the caller hands to a TTML parser. */
    fun looksLikeTtml(text: String): Boolean {
        val head = text.trimStart()
        return head.startsWith("<?xml") || head.startsWith("<tt") ||
                head.contains("<tt ") || head.contains("http://www.w3.org/ns/ttml")
    }

    private fun vocalText(content: String): Pair<String, LrcVoice?> {
        val match = voicePrefix.find(content) ?: return content to null
        val id = match.groupValues[2].lowercase()
        val number = id.substring(1).toIntOrNull()
        val text = match.groupValues[1].replace(Regex("""\s+"""), "") + content.substring(match.range.last + 1)
        return text to LrcVoice(id = id, index = (number ?: 1) - 1, isGroup = id == "v3")
    }

    private fun hasUsableTiming(lines: List<LrcLine>): Boolean {
        for ((i, line) in lines.withIndex()) {
            if (line.text.isBlank() || (i == lines.size - 1 && writerCredit.matches(line.text.trim()))) continue
            if (line.timeMs > 0 || (line.endMs ?: 0L) > 0 ||
                line.words.any { it.text.isNotBlank() && (it.timeMs > 0 || (it.endMs ?: 0L) > 0) }
            ) return true
        }
        return false
    }

    fun parse(raw: String?): ParsedLyrics {
        val text = (raw ?: "").replace('\u2800', ' ').trim()
        if (text.isEmpty()) return ParsedLyrics.EMPTY
        return withoutWriterCredit(parseLrcOrPlain(text))
    }

    /** A closing "Written by:" row is a credit, not a lyric. */
    private fun withoutWriterCredit(lyrics: ParsedLyrics): ParsedLyrics {
        val last = lyrics.lines.lastOrNull() ?: return lyrics
        if (!writerCredit.matches(last.text.trim())) return lyrics
        val lines = lyrics.lines.dropLast(1)
        return ParsedLyrics(lyrics.synced, lyrics.wordSynced, lines, lines.joinToString("\n") { it.text })
    }

    private fun toMillis(min: String?, sec: String?, frac: String?): Long? {
        if (min == null || sec == null) return null
        val m = min.toLongOrNull() ?: 0L
        val s = sec.toLongOrNull() ?: 0L
        var ms = 0L
        if (!frac.isNullOrEmpty()) ms = frac.padEnd(3, '0').substring(0, 3).toLongOrNull() ?: 0L
        return m * 60_000 + s * 1000 + ms
    }

    private fun parseLrcOrPlain(text: String): ParsedLyrics {
        val rawLines = text.split(Regex("""\r\n|\r|\n"""))
        val parsed = ArrayList<LrcLine>()
        val plainBuffer = ArrayList<String>()
        val romanization = HashMap<Long, String>()
        val romanizationWords = HashMap<Long, List<SungWord>>()
        val translation = HashMap<Long, String>()
        val translationWords = HashMap<Long, List<SungWord>>()
        var sawTimestamp = false
        var sawWordTiming = false
        var offsetMs = 0L

        for (rawLine in rawLines) {
            var line = rawLine.trimEnd()
            if (line.isBlank()) continue

            val background = backgroundLine.matchEntire(line.trim())
            if (background != null) line = background.groupValues[1].trim()

            val supplement = readLyricSupplementTag(line.trim())
            if (supplement != null) {
                val time = supplement.key
                if (time != null) {
                    if (supplement.words.isNotEmpty()) {
                        (if (supplement.kind == "romaji-words") romanizationWords else translationWords)
                            .putIfAbsent(time, supplement.words)
                    } else if (!supplement.text.isNullOrEmpty()) {
                        (if (supplement.kind == "romaji") romanization else translation)
                            .putIfAbsent(time, supplement.text)
                    }
                }
                continue
            }

            // Capture [offset:] for timing correction, drop other ID tags.
            val idMatch = idTag.matchEntire(line.trim())
            if (idMatch != null) {
                if (idMatch.groupValues[1].lowercase() == "offset") {
                    val value = line.substring(line.indexOf(':') + 1).replace("]", "").trim()
                    offsetMs = value.toLongOrNull() ?: 0L
                }
                continue
            }

            val timeMatches = lineTimeTag.findAll(line).toList()
            if (timeMatches.isEmpty()) {
                val (content, voice) = vocalText(line.trim())
                val clean = content.replace(wordTimeTag, "").trim()
                plainBuffer += clean
                if (background != null && parsed.isNotEmpty() && clean.isNotEmpty()) {
                    val words = parseWords(content)
                    val previous = parsed.last()
                    parsed += LrcLine(
                        timeMs = words.firstOrNull()?.timeMs ?: previous.timeMs,
                        endMs = words.lastOrNull()?.endMs ?: previous.endMs,
                        text = clean,
                        words = words,
                        voice = voice ?: previous.voice,
                        isBackground = true,
                        vocalGroup = previous.vocalGroup,
                    )
                    sawWordTiming = sawWordTiming || words.isNotEmpty()
                }
                continue
            }

            sawTimestamp = true
            val lastTag = timeMatches.last()
            val (content, voice) = vocalText(line.substring(lastTag.range.last + 1).trim())

            // Enhanced LRC word timestamps inside the content.
            val words = parseWords(content)
            if (words.isNotEmpty()) sawWordTiming = true
            val cleanContent = content.replace(wordTimeTag, "").trim()
            plainBuffer += cleanContent

            // A line can have multiple timestamps (repeated chorus).
            for (tm in timeMatches) {
                val d = toMillis(tm.groupValues[1], tm.groupValues[2], tm.groupValues[3]) ?: continue
                parsed += LrcLine(
                    timeMs = d,
                    endMs = words.lastOrNull()?.endMs,
                    text = cleanContent,
                    words = words,
                    voice = voice ?: if (background != null) parsed.lastOrNull()?.voice else null,
                    isBackground = background != null,
                    vocalGroup = if (background != null) parsed.lastOrNull()?.vocalGroup else parsed.size,
                )
            }
        }

        val plainText = plainBuffer.filter { it.isNotEmpty() }.joinToString("\n")
        if (!sawTimestamp) return ParsedLyrics(false, false, emptyList(), plainText)

        // Providers can put [00:00.00] on every plain-text row: judge the source before offsets.
        val synced = hasUsableTiming(parsed)
        val sorted = parsed.withIndex().sortedWith(compareBy({ it.value.timeMs }, { it.index })).map { it.value }
        val timed = if (synced) pairTranslations(sorted) else sorted
        val alignedRomanization = alignSupplements(timed, romanization)
        val alignedRomanizationWords = alignSupplements(timed, romanizationWords)
        val alignedTranslation = alignSupplements(timed, translation)
        val alignedTranslationWords = alignSupplements(timed, translationWords)

        fun spelled(text: String?, words: List<SungWord>?): List<SungWord> =
            if (words != null && words.joinToString("") { it.text } == text) words else emptyList()

        val adjusted = if (offsetMs == 0L && alignedRomanization.isEmpty() && alignedTranslation.isEmpty()) {
            timed
        } else {
            timed.map { l ->
                val time = l.timeMs
                val roma = alignedRomanization[time]
                val trans = alignedTranslation[time] ?: l.translation
                LrcLine(
                    timeMs = shift(l.timeMs, offsetMs),
                    endMs = l.endMs?.let { shift(it, offsetMs) },
                    text = l.text,
                    voice = l.voice,
                    isBackground = l.isBackground,
                    vocalGroup = l.vocalGroup,
                    romanization = roma,
                    romanizationWords = shiftWords(spelled(roma, alignedRomanizationWords[time]), offsetMs),
                    translation = trans,
                    translationWords = shiftWords(spelled(trans, alignedTranslationWords[time]), offsetMs),
                    words = shiftWords(l.words, offsetMs),
                )
            }
        }
        return ParsedLyrics(synced, synced && sawWordTiming, adjusted, plainText)
    }

    /**
     * Older files may have centisecond line times alongside millisecond supplement times: resolve each
     * supplement to one nearest line, keeping exact matches when several compete for a line.
     */
    private fun <T> alignSupplements(lines: List<LrcLine>, supplements: Map<Long, T>): Map<Long, T> {
        val matched = HashMap<Long, Pair<Long, T>>()
        for ((key, value) in supplements) {
            var lo = 0
            var hi = lines.size
            while (lo < hi) {
                val mid = (lo + hi) shr 1
                if (lines[mid].timeMs < key) lo = mid + 1 else hi = mid
            }
            var nearest: Long? = null
            var distance = 11L
            for (index in intArrayOf(lo - 1, lo)) {
                if (index < 0 || index >= lines.size) continue
                val time = lines[index].timeMs
                val delta = abs(time - key)
                if (delta < distance) {
                    nearest = time
                    distance = delta
                }
            }
            if (nearest == null) continue
            val previous = matched[nearest]
            if (previous == null || distance < previous.first) matched[nearest] = distance to value
        }
        return matched.mapValues { it.value.second }
    }

    private fun shiftWords(words: List<SungWord>, offsetMs: Long): List<SungWord> {
        if (offsetMs == 0L || words.isEmpty()) return words
        return words.map { SungWord(shift(it.timeMs, offsetMs), it.endMs?.let { e -> shift(e, offsetMs) }, it.text) }
    }

    /** LRC offset: a positive value shifts the lyrics earlier. */
    private fun shift(ms: Long, offsetMs: Long): Long = (ms - offsetMs).coerceAtLeast(0L)

    private fun parseWords(content: String): List<SungWord> {
        val matches = wordTimeTag.findAll(content).toList()
        if (matches.isEmpty()) return emptyList()
        val words = ArrayList<SungWord>()
        for ((i, m) in matches.withIndex()) {
            val d = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: continue
            val start = m.range.last + 1
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else content.length
            val word = content.substring(start, end)
            if (word.isBlank()) {
                val previous = words.lastOrNull()
                if (previous != null) {
                    // A closing timestamp can come before the space between words.
                    words[words.size - 1] = SungWord(
                        previous.timeMs,
                        previous.endMs ?: if (d >= previous.timeMs) d else null,
                        previous.text + word,
                    )
                }
                continue
            }
            words += SungWord(d, null, word)
        }
        return words
    }

    /** Two lines at one moment, an original and its translation, become one line with a translation. */
    private fun pairTranslations(lines: List<LrcLine>): List<LrcLine> {
        fun sung(line: LrcLine) = !line.isBackground && line.text.isNotEmpty()
        fun sameVoice(a: LrcVoice?, b: LrcVoice?) = b == null || (a != null && a == b)
        val runs = ArrayList<Pair<Int, Boolean>>()
        var moments = 0
        var pairs = 0
        var start = 0
        while (start < lines.size) {
            var end = start + 1
            while (end < lines.size && lines[end].timeMs == lines[start].timeMs) end++
            val run = lines.subList(start, end)
            val pair = run.size == 2 && sung(run[0]) && sung(run[1]) && sameVoice(run[0].voice, run[1].voice)
            if (run.any(::sung)) moments++
            if (pair) pairs++
            runs += run.size to pair
            start = end
        }
        if (pairs < 2 || pairs * 2 <= moments) return lines
        val paired = ArrayList<LrcLine>()
        var index = 0
        for ((length, pair) in runs) {
            if (!pair) {
                paired.addAll(lines.subList(index, index + length))
            } else {
                val line = lines[index]
                val translation = lines[index + 1].text
                // A repeated line is the same words twice, not a translation.
                paired += if (translation == line.text) line else line.withTranslation(translation)
            }
            index += length
        }
        return paired
    }
}
