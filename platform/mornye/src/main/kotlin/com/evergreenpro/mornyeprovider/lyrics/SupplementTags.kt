/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/utils/lyric_supplement_tags.dart
 */

package com.evergreenpro.mornyeprovider.lyrics

import java.util.Base64

private val tagKinds = mapOf(
    "romanized" to "romaji",
    "romanized-words" to "romaji-words",
    "translated" to "translation",
    "translated-words" to "translation-words",
)

private val supplementRow = Regex(
    """^\[x-(romanized-words|romanized|translated-words|translated|romaji-words|romaji|translation-words|translation):(\d+):(.*)]$""",
    RegexOption.IGNORE_CASE,
)
private val wordTime = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")

/** One `[x-romanized:<ms>:...]` style row of a lyrics file. */
class SupplementTag(val kind: String, val key: Long?, val text: String?, val words: List<SungWord>)

/** The supplement a lyrics row carries, or null when it is another kind of row. */
fun readLyricSupplementTag(row: String): SupplementTag? {
    val match = supplementRow.matchEntire(row) ?: return null
    val written = match.groupValues[1].lowercase()
    val legacy = !tagKinds.containsKey(written)
    val kind = tagKinds[written] ?: written
    val key = match.groupValues[2].toLongOrNull()
    val value = match.groupValues[3]
    if (kind.endsWith("-words")) {
        return SupplementTag(kind, key, null, if (legacy) legacyWords(value) else decodeLyricWordsTag(value))
    }
    var text: String? = null
    if (legacy) {
        text = try {
            strictUtf8(Base64.getDecoder().decode(value)).trim()
        } catch (_: java.io.IOException) {
            null // optional damaged metadata must not hide the lyrics
        } catch (_: IllegalArgumentException) {
            null
        }
    } else {
        text = unescapeText(value).trim()
    }
    return SupplementTag(kind, key, text, emptyList())
}

fun decodeLyricWordsTag(value: String): List<SungWord> {
    val segments = ArrayList<Pair<Long, StringBuilder>>()
    val leading = StringBuilder()
    var i = 0
    while (i < value.length) {
        val text = if (segments.isEmpty()) leading else segments.last().second
        val char = value[i]
        if (char == '\\' && i + 1 < value.length) {
            text.append(unescaped(value[i + 1]))
            i += 2
            continue
        }
        val time = if (char == '<') wordTime.matchAt(value, i) else null
        if (time != null) {
            segments += milliseconds(time) to StringBuilder()
            i = time.range.last + 1
            continue
        }
        text.append(char)
        i++
    }
    if (leading.isNotEmpty()) return emptyList()
    class Draft(val start: Long, var end: Long?, val text: String)
    val words = ArrayList<Draft>()
    for ((time, buffer) in segments) {
        val text = buffer.toString()
        if (text.isEmpty()) {
            // A time with no word after it ends the word before it.
            if (words.isEmpty() || words.last().end != null) return emptyList()
            words.last().end = time
            continue
        }
        if (text.isBlank()) return emptyList()
        if (words.isNotEmpty()) {
            val previous = words.last()
            if (previous.start > time) return emptyList()
            previous.end = previous.end ?: time
        }
        words += Draft(time, null, text)
    }
    val timed = ArrayList<SungWord>()
    for (d in words) {
        if (d.end != null && d.end!! < d.start) return emptyList()
        timed += SungWord(d.start, d.end ?: d.start, d.text)
    }
    return timed
}

/** Older files wrote the words as base64 JSON; read it where org.json exists. */
private fun legacyWords(value: String): List<SungWord> {
    return try {
    val json = strictUtf8(Base64.getDecoder().decode(value)).trim()
    val array = org.json.JSONArray(json)
    val words = ArrayList<SungWord>()
    for (n in 0 until array.length()) {
        val item = array.getJSONObject(n)
        val text = item.getString("text")
        val start = item.getLong("startTimeMs")
        val end = item.getLong("endTimeMs")
        if (text.isBlank() || start < 0 || end < start || (words.isNotEmpty() && words.last().timeMs > start)) {
            return emptyList()
        }
        words += SungWord(start, end, text)
    }
    words
    } catch (_: Throwable) {
        emptyList()
    }
}

/** Like Dart's utf8.decode: damaged bytes are an error, not replacement characters. */
private fun strictUtf8(bytes: ByteArray): String =
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(bytes))
        .toString()

private fun milliseconds(time: MatchResult): Long {
    val fraction = time.groupValues[3].ifEmpty { "0" }
    val ms = when (fraction.length) {
        1 -> fraction.toLong() * 100
        2 -> fraction.toLong() * 10
        else -> fraction.toLong()
    }
    return (time.groupValues[1].toLong() * 60 + time.groupValues[2].toLong()) * 1000 + ms
}

private fun unescapeText(value: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < value.length) {
        if (value[i] == '\\' && i + 1 < value.length) {
            out.append(unescaped(value[i + 1]))
            i += 2
        } else {
            out.append(value[i])
            i++
        }
    }
    return out.toString()
}

private fun unescaped(char: Char): String = when (char) {
    'n' -> "\n"
    '\\', '<' -> char.toString()
    else -> "\\$char"
}
