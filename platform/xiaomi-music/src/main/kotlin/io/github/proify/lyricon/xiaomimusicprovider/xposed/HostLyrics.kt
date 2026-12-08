/*
 * Adapted from LyricInfo's MiuiPlayerProvider (Apache-2.0).
 * See the Xiaomi Music module's NOTICE for provenance.
 */

package io.github.proify.lyricon.xiaomimusicprovider.xposed

import io.github.proify.lyricon.lyric.model.LyricWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import java.lang.reflect.Field

internal data class Track(
    val title: String,
    val artist: String,
    val album: String,
    val id: String = "",
    val duration: Long = 0,
) {
    fun matches(other: Track): Boolean =
        title.isNotBlank() && title.equals(other.title, ignoreCase = true) &&
            (artist.isBlank() || other.artist.isBlank() || artist.equals(other.artist, ignoreCase = true)) &&
            (album.isBlank() || other.album.isBlank() || album.equals(other.album, ignoreCase = true))

    fun sameSong(other: Track): Boolean =
        if (id.isNotBlank() && other.id.isNotBlank()) id == other.id && title.equals(other.title, ignoreCase = true)
        else matches(other)
}

internal class HostLyricFormatException(message: String) : Exception(message)

internal data class HostLyrics(val lines: List<Line>) {
    data class Line(
        val text: String,
        val begin: Long,
        val end: Long?,
        val words: List<Word>,
        val translation: String?,
    )
    data class Word(val start: Int, val end: Int, val begin: Long, val endTime: Long?)

    fun toRichLines(duration: Long): List<RichLyricLine> = lines.mapIndexed { index, line ->
        // Source times are absolute playback milliseconds. Infer an end only when the host omits it.
        val end = line.end
            ?: lines.getOrNull(index + 1)?.begin?.takeIf { it > line.begin }
            ?: duration.takeIf { it > line.begin }
            ?: line.words.mapNotNull { it.endTime }.maxOrNull()?.takeIf { it > line.begin }
            ?: throw HostLyricFormatException("Line at ${line.begin} ms has no end time")
        val words = line.words.mapIndexed { i, word ->
            val next = line.words.getOrNull(i + 1)
            val wordEnd = word.endTime ?: next?.begin?.takeIf { it >= word.begin }
                ?: end.takeIf { it >= word.begin }
                ?: throw HostLyricFormatException("Word at ${word.begin} ms has no end time")
            LyricWord(
                begin = word.begin,
                end = wordEnd,
                duration = wordEnd - word.begin,
                text = line.text.substring(if (i == 0) 0 else word.start, next?.start ?: line.text.length)
            )
        }
        RichLyricLine(
            begin = line.begin,
            end = end,
            duration = end - line.begin,
            text = line.text,
            words = words,
            translation = line.translation,
        )
    }

    companion object {
        fun read(lyric: Any, translation: Any? = null, onInvalidData: (String) -> Unit): HostLyrics? {
            val fields = HostFields()
            val sentences = fields.items(lyric, "mSentences")
            val translations = translation?.let {
                try {
                    val translated = fields.items(it, "mSentences")
                    // The host callback pairs the original text and the translation by index.
                    if (translated.size != sentences.size) {
                        throw HostLyricFormatException("Translation has ${translated.size} lines for ${sentences.size} lyric lines")
                    }
                    translated.map { line ->
                        fields.valueOrNull<String>(line, "mText")?.trim()?.takeIf { text ->
                            text.isNotEmpty() && text != "//"
                        }
                    }
                } catch (error: HostLyricFormatException) {
                    onInvalidData(error.message ?: "Invalid translation data")
                    null
                }
            }
            val lines = sentences.mapIndexedNotNull { index, sentence ->
                val text = fields.value<String>(sentence, "mText")
                if (text.isBlank()) return@mapIndexedNotNull null
                val begin = fields.value<Long>(sentence, "mStartTime")
                if (begin < 0) throw HostLyricFormatException("Negative sentence start: $begin")

                val words = try {
                    val timed = fields.items(sentence, "mCharacters", nullable = true).map { character ->
                        val start = fields.value<Int>(character, "mStart")
                        val end = fields.value<Int>(character, "mEnd")
                        val time = fields.value<Long>(character, "mStartTime")
                        if (start < 0 || end <= start || end > text.length || time < 0) {
                            throw HostLyricFormatException("Invalid word range or start in sentence at $begin ms")
                        }
                        Word(start, end, time, fields.endTime(character, time))
                    }
                    if (timed.zipWithNext().any { (a, b) -> a.end > b.start || a.begin > b.begin }) {
                        throw HostLyricFormatException("Word ranges or start times out of order at $begin ms")
                    }
                    timed
                } catch (error: HostLyricFormatException) {
                    // The host still supplies a complete line and line-level timestamps.
                    onInvalidData(error.message ?: "Invalid word timing at $begin ms")
                    emptyList()
                }
                Line(text, begin, fields.endTime(sentence, begin), words, translations?.get(index))
            }.sortedBy { it.begin }
            return HostLyrics(lines).takeIf { lines.isNotEmpty() }
        }
    }
}

private class HostFields {
    private val cache = mutableMapOf<Class<*>, Map<String, Field>>()

    private fun find(target: Any, name: String): Field? = cache.getOrPut(target.javaClass) {
        generateSequence(target.javaClass as Class<*>) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .distinctBy { it.name }
            .associateBy { it.name }
    }[name]

    inline fun <reified T> value(target: Any, name: String): T =
        valueOrNull<T>(target, name) ?: throw HostLyricFormatException("${target.javaClass.name}.$name is null")

    inline fun <reified T> valueOrNull(target: Any, name: String, optional: Boolean = false): T? {
        val field = find(target, name)
        if (field == null) {
            if (optional) return null
            throw HostLyricFormatException("Missing ${target.javaClass.name}.$name")
        }
        field.isAccessible = true
        val value = field.get(target) ?: return null
        return value as? T ?: throw HostLyricFormatException(
            "${target.javaClass.name}.$name must be ${T::class.java.simpleName}, got ${value.javaClass.simpleName}"
        )
    }

    fun items(target: Any, name: String, nullable: Boolean = false): List<Any> {
        val list = if (nullable) valueOrNull<List<*>>(target, name).orEmpty()
            else value<List<*>>(target, name)
        return list.map { it ?: throw HostLyricFormatException("$name contains a null entry") }
    }

    fun endTime(target: Any, begin: Long): Long? {
        val end = valueOrNull<Long>(target, "mEndTime", optional = true)
        if (end != null && end != 0L) {
            if (end < begin) throw HostLyricFormatException("End $end precedes start $begin")
            return end
        }
        val duration = valueOrNull<Long>(target, "mDuration", optional = true) ?: return null
        if (duration < 0 || duration > Long.MAX_VALUE - begin) {
            throw HostLyricFormatException("Invalid duration $duration at $begin ms")
        }
        return (begin + duration).takeIf { duration > 0 }
    }
}
