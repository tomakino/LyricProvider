/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/services/romanization/pinyin.dart
 */

package com.evergreenpro.mornyeprovider.lyrics

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/**
 * Hanyu Pinyin with tone marks, one syllable per character, read from Mornye's `pinyin.bin`: each
 * character's usual reading, and the phrases in which a character reads otherwise, matched longest first.
 */
class PinyinData private constructor(
    private val codes: IntArray,
    private val readingOf: IntArray,
    private val readingTable: List<String>,
    private val phrases: Map<String, String>,
    private val simplified: Map<Int, Int>,
    /** The length of the longest phrase starting with each character. */
    private val longestPhrase: Map<Int, Int>,
) {

    /** The usual reading of [rune], or null for a character not covered. */
    fun reading(rune: Int): String? {
        var low = 0
        var high = codes.size - 1
        while (low <= high) {
            val mid = (low + high) shr 1
            val code = codes[mid]
            when {
                code == rune -> return readingTable[readingOf[mid]]
                code < rune -> low = mid + 1
                else -> high = mid - 1
            }
        }
        val simple = simplified[rune] ?: return null
        return reading(simple)
    }

    /** The readings of [runes], a run of Han characters, one per character, with null for characters not covered. */
    fun readings(runes: IntArray): List<String?> {
        // The phrases are written in simplified characters.
        val simple = IntArray(runes.size) { simplified[runes[it]] ?: runes[it] }
        val result = arrayOfNulls<String>(runes.size)
        var i = 0
        while (i < runes.size) {
            var matched = 0
            val longest = longestPhrase[simple[i]] ?: 0
            val left = runes.size - i
            var length = if (left < longest) left else longest
            while (length >= 2) {
                val phrase = phrases[String(simple, i, length)]
                if (phrase != null) {
                    val syllables = phrase.split(" ")
                    for (k in 0 until length) result[i + k] = syllables[k]
                    matched = length
                    break
                }
                length--
            }
            if (matched == 0) {
                result[i] = reading(runes[i])
                matched = 1
            }
            i += matched
        }
        return result.toList()
    }

    companion object {
        private val MAGIC = byteArrayOf(0x4D, 0x50, 0x59, 0x32) // "MPY2"

        fun decode(gzipped: ByteArray): PinyinData {
            val raw = GZIPInputStream(ByteArrayInputStream(gzipped)).use { it.readBytes() }
            if (raw.size >= 4 && raw[0] == MAGIC[0] && raw[1] == MAGIC[1] && raw[2] == MAGIC[2] && raw[3] == MAGIC[3]) {
                return decodeV2(raw)
            }
            return parse(String(raw, Charsets.UTF_8))
        }

        private fun decodeV2(bytes: ByteArray): PinyinData {
            var offset = 4
            fun readUvar(): Int {
                var result = 0
                var shift = 0
                while (true) {
                    if (offset >= bytes.size) throw IllegalArgumentException("Truncated pinyin data")
                    val b = bytes[offset++].toInt() and 0xFF
                    result = result or ((b and 0x7F) shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                }
            }

            fun readSvar(): Int {
                val u = readUvar()
                return if (u and 1 == 0) (u shr 1) else -((u shr 1) + 1)
            }

            val readingCount = readUvar()
            val readingsByteLen = readUvar()
            if (offset + readingsByteLen > bytes.size) throw IllegalArgumentException("Truncated pinyin readings table")
            val readingsText = String(bytes, offset, readingsByteLen, Charsets.UTF_8)
            offset += readingsByteLen
            val readings = if (readingCount == 0) emptyList() else readingsText.split("\n")
            if (readings.size != readingCount) throw IllegalArgumentException("Corrupt pinyin readings table")

            val byCode = HashMap<Int, Int>()
            for (r in 0 until readingCount) {
                val count = readUvar()
                var cp = 0
                for (i in 0 until count) {
                    cp += readUvar()
                    byCode[cp] = r
                }
            }

            val phraseCount = readUvar()
            val phrases = HashMap<String, String>()
            val longest = HashMap<Int, Int>()
            var prevRunes = IntArray(0)
            for (p in 0 until phraseCount) {
                val header = readUvar()
                val shared = header shr 4
                var suffixLen = header and 0x0F
                if (suffixLen == 0x0F) suffixLen = readUvar()
                val runes = IntArray(shared + suffixLen)
                for (i in 0 until shared) runes[i] = prevRunes[i]
                for (i in 0 until suffixLen) runes[shared + i] = 0x4E00 + readSvar()
                prevRunes = runes

                val diffMask = readUvar()
                val syllables = Array(runes.size) { "" }
                for (i in runes.indices) {
                    val ri = if (diffMask and (1 shl i) != 0) readUvar() else (byCode[runes[i]] ?: -1)
                    if (ri < 0 || ri >= readings.size) throw IllegalArgumentException("Invalid pinyin reading index")
                    syllables[i] = readings[ri]
                }
                phrases[String(runes, 0, runes.size)] = syllables.joinToString(" ")
                val first = runes.first()
                if (runes.size > (longest[first] ?: 0)) longest[first] = runes.size
            }

            val simplifiedCount = readUvar()
            val simplified = HashMap<Int, Int>()
            var trad = 0
            for (i in 0 until simplifiedCount) {
                trad += readUvar()
                val simp = trad + readSvar()
                simplified[trad] = simp
            }
            return build(byCode, readings, phrases, simplified, longest)
        }

        /** The older text format, `mornye-pinyin 1`. */
        private fun parse(data: String): PinyinData {
            val lines = data.split("\n")
            if (lines.isEmpty() || lines.first() != "mornye-pinyin 1") throw IllegalArgumentException("Unknown pinyin data")
            val readings = ArrayList<String>()
            val byCode = HashMap<Int, Int>()
            val phrases = HashMap<String, String>()
            val simplified = HashMap<Int, Int>()
            val longest = HashMap<Int, Int>()
            var section = ""
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                if (line.startsWith("#")) {
                    section = line
                    continue
                }
                when (section) {
                    "#chars" -> {
                        val tab = line.indexOf('\t')
                        val index = readings.size
                        readings += line.substring(0, tab)
                        line.substring(tab + 1).codePoints().forEach { byCode[it] = index }
                    }
                    "#phrases" -> {
                        val tab = line.indexOf('\t')
                        val phrase = line.substring(0, tab)
                        phrases[phrase] = line.substring(tab + 1)
                        val runes = phrase.codePoints().toArray()
                        if (runes.size > (longest[runes.first()] ?: 0)) longest[runes.first()] = runes.size
                    }
                    "#simplified" -> {
                        val runes = line.codePoints().toArray()
                        var i = 0
                        while (i + 1 < runes.size) {
                            simplified[runes[i]] = runes[i + 1]
                            i += 2
                        }
                    }
                }
            }
            return build(byCode, readings, phrases, simplified, longest)
        }

        private fun build(
            byCode: Map<Int, Int>,
            readings: List<String>,
            phrases: Map<String, String>,
            simplified: Map<Int, Int>,
            longest: Map<Int, Int>,
        ): PinyinData {
            val codes = byCode.keys.sorted().toIntArray()
            val readingOf = IntArray(codes.size) { byCode.getValue(codes[it]) }
            return PinyinData(codes, readingOf, readings, phrases, simplified, longest)
        }
    }
}
