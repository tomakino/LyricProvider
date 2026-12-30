/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/services/romanization/indic.dart
 */

package com.evergreenpro.mornyeprovider.lyrics

/*
 * Hindi (Devanagari) and Punjabi (Gurmukhi) in the plain spelling lyrics are usually romanized with: no
 * diacritics, doubled letters for long vowels inside a word (aa, ee, oo) and single ones at its end
 * (mera, kudi), ch and chh, sh, and nasal vowels as n. The vowel each consonant carries is dropped where
 * Hindi and Punjabi drop it in speech: at the end of a word, and between two consonants that have vowels
 * around them (कमल kamal, समझना samajhna).
 */

private class IndicScript(
    /** The first code point of the block. */
    val base: Int,
    val consonants: Map<Int, String>,
    /** What a nukta makes of a consonant. */
    val nukta: Map<Int, String>,
    /** Independent vowels; an empty value is a bare vowel carrier. */
    val vowels: Map<Int, String>,
    val signs: Map<Int, String>,
    val virama: Int,
    val nasals: Set<Int>,
    val visarga: Int,
    /** Punjabi's addak, which doubles the next consonant. */
    val gemination: Int? = null,
    /** Other characters with a fixed value, such as digits and symbols. */
    val extra: Map<Int, String> = emptyMap(),
) {
    val nuktaSign: Int get() = base + 0x3C
}

private fun table(base: Int, spec: String): Map<Int, String> {
    val values = HashMap<Int, String>()
    for (entry in spec.split(" ")) {
        val (offset, value) = entry.split("=")
        values[base + offset.toInt(16)] = if (value == "-") "" else value
    }
    return values
}

private fun digits(zero: Int): Map<Int, String> = (0 until 10).associate { (zero + it) to "$it" }

private val devanagari = IndicScript(
    base = 0x900,
    consonants = table(
        0x900,
        "15=k 16=kh 17=g 18=gh 19=ng 1A=ch 1B=chh 1C=j 1D=jh 1E=ny 1F=t 20=th " +
                "21=d 22=dh 23=n 24=t 25=th 26=d 27=dh 28=n 29=n 2A=p 2B=ph 2C=b " +
                "2D=bh 2E=m 2F=y 30=r 31=r 32=l 33=l 34=l 35=v 36=sh 37=sh 38=s 39=h " +
                "58=q 59=kh 5A=gh 5B=z 5C=d 5D=dh 5E=f 5F=y"
    ),
    nukta = table(0x900, "15=q 16=kh 17=gh 1C=z 21=d 22=dh 2B=f 2F=y"),
    vowels = table(
        0x900,
        "04=e 05=a 06=aa 07=i 08=ee 09=u 0A=oo 0B=ri 0C=li 0D=e 0E=e 0F=e " +
                "10=ai 11=o 12=o 13=o 14=au 60=ri 61=li 72=a"
    ),
    signs = table(
        0x900,
        "3E=aa 3F=i 40=ee 41=u 42=oo 43=ri 44=ri 45=e 46=e 47=e 48=ai 49=o " +
                "4A=o 4B=o 4C=au 62=li 63=li"
    ),
    virama = 0x94D,
    nasals = setOf(0x901, 0x902),
    visarga = 0x903,
    extra = digits(0x966) + mapOf(0x93D to "", 0x950 to "om", 0x964 to ".", 0x965 to "."),
)

private val gurmukhi = IndicScript(
    base = 0xA00,
    consonants = table(
        0xA00,
        "15=k 16=kh 17=g 18=gh 19=ng 1A=ch 1B=chh 1C=j 1D=jh 1E=ny 1F=t 20=th " +
                "21=d 22=dh 23=n 24=t 25=th 26=d 27=dh 28=n 2A=p 2B=ph 2C=b 2D=bh " +
                "2E=m 2F=y 30=r 32=l 33=l 35=v 36=sh 38=s 39=h 59=kh 5A=gh 5B=z 5C=d " +
                "5E=f"
    ),
    nukta = table(0xA00, "16=kh 17=gh 1C=z 2B=f 32=l 38=sh"),
    vowels = table(0xA00, "05=a 06=aa 07=i 08=ee 09=u 0A=oo 0F=e 10=ai 13=o 14=au 72=- 73=-"),
    signs = table(0xA00, "3E=aa 3F=i 40=ee 41=u 42=oo 47=e 48=ai 4B=o 4C=au"),
    virama = 0xA4D,
    nasals = setOf(0xA01, 0xA02, 0xA70),
    visarga = 0xA03,
    gemination = 0xA71,
    extra = digits(0xA66) + mapOf(0xA74 to "ik onkar", 0xA75 to "y"),
)

fun isDevanagari(unit: Int): Boolean = unit in 0x900..0x97F || unit in 0xA8E0..0xA8FF

fun isGurmukhi(unit: Int): Boolean = unit in 0xA00..0xA7F

/** One syllable: its consonants, its vowel and the marks after it. */
private class IndicUnit {
    /** Code unit index of each consonant of [onset]. */
    val onsetAt = ArrayList<Int>()
    val onset = ArrayList<String>()

    /** Index of the vowel sign or independent vowel, or of the consonant carrying the inherent vowel. */
    var vowelAt = -1
    var vowel: String? = null
    var halant = false
    var nasal = false
    var geminated = false
    var inherent = false
    var keepInherent = true
}

/** Writes the romanization of the Devanagari in [text] from [start] to [end] into [out], one entry per UTF-16 code unit. */
fun romanizeDevanagari(text: String, start: Int, end: Int, out: Array<String>) =
    romanizeIndic(devanagari, text, start, end, out)

/** Writes the romanization of the Gurmukhi in [text] from [start] to [end] into [out], one entry per UTF-16 code unit. */
fun romanizeGurmukhi(text: String, start: Int, end: Int, out: Array<String>) =
    romanizeIndic(gurmukhi, text, start, end, out)

private val labials = setOf("p", "ph", "b", "bh", "m", "f")

private fun romanizeIndic(script: IndicScript, text: String, start: Int, end: Int, out: Array<String>) {
    val units = ArrayList<IndicUnit>()
    val nasals = ArrayList<Int>()
    val geminations = ArrayList<Int>()
    var current: IndicUnit? = null
    for (i in start until end) {
        val c = text[i].code
        out[i] = ""
        val consonant = script.consonants[c]
        if (consonant != null) {
            if (current == null || !current.halant) {
                current = IndicUnit().also { it.inherent = true }
                units += current
            }
            current.halant = false
            current.onset += consonant
            current.onsetAt += i
            current.vowelAt = i
            continue
        }
        if (c == script.nuktaSign) {
            if (current != null && current.onset.isNotEmpty()) {
                val base = text[current.onsetAt.last()].code
                val value = script.nukta[base]
                if (value != null) current.onset[current.onset.size - 1] = value
            }
            continue
        }
        val sign = script.signs[c]
        if (sign != null && current != null) {
            current.vowel = sign
            current.vowelAt = i
            current.inherent = false
            current.halant = false
            continue
        }
        val vowel = script.vowels[c]
        if (vowel != null) {
            current = IndicUnit().also {
                it.vowel = vowel
                it.vowelAt = i
            }
            units += current
            continue
        }
        if (c == script.virama) {
            current?.halant = true
            current?.inherent = false
            continue
        }
        if (c in script.nasals) {
            current?.nasal = true
            // Its sound depends on the consonant after it.
            nasals += i
            continue
        }
        if (c == script.visarga) {
            out[i] = "h"
            continue
        }
        if (c == script.gemination) {
            current?.geminated = true
            geminations += i
            continue
        }
        val fixed = script.extra[c]
        if (fixed != null) out[i] = fixed
        current = null
    }

    dropInherentVowels(units)

    // The first letters of the consonant after index [at].
    fun nextConsonant(at: Int): String? {
        for (unit in units) {
            for (k in unit.onsetAt.indices) {
                if (unit.onsetAt[k] > at) return unit.onset[k]
            }
            if (unit.vowelAt > at && unit.onset.isEmpty()) return null
        }
        return null
    }

    for ((u, unit) in units.withIndex()) {
        for (k in unit.onset.indices) out[unit.onsetAt[k]] = unit.onset[k]
        var vowel = if (unit.inherent) (if (unit.keepInherent) "a" else "") else unit.vowel
        if (vowel == null || unit.vowelAt < 0) continue
        // Long vowels end a word short, as lyrics spell mera and kudi.
        if (u == units.size - 1 && units.size > 1) {
            vowel = when (vowel) {
                "aa" -> "a"
                "ee" -> "i"
                "oo" -> "u"
                else -> vowel
            }
        }
        val at = unit.vowelAt
        out[at] = if (unit.inherent) "${out[at]}$vowel" else vowel
    }

    for (at in nasals) out[at] = if (nextConsonant(at) in labials) "m" else "n"
    for (at in geminations) {
        val next = nextConsonant(at)
        out[at] = if (next == null || next.isEmpty()) "" else next.substring(0, 1)
    }
}

/**
 * Clears [IndicUnit.keepInherent] where speech drops the inherent vowel: at the end of a word after a single
 * consonant, and in a consonant between two vowels, scanning from the end of the word. A vowel stays where
 * dropping it would join three consonants (ज़िंदगी zindagi).
 */
private fun dropInherentVowels(units: List<IndicUnit>) {
    if (units.size < 2) return
    val last = units.last()
    val beforeLast = units[units.size - 2]
    if (last.inherent && last.onset.size == 1 && !last.nasal &&
        // Sanskrit words such as priya keep it after i.
        !(last.onset.single() == "y" && (beforeLast.vowel == "i" || beforeLast.vowel == "ee"))
    ) {
        last.keepInherent = false
    }
    fun voiced(unit: IndicUnit) = !unit.halant && (!unit.inherent || unit.keepInherent)
    for (k in units.size - 2 downTo 1) {
        val unit = units[k]
        val next = units[k + 1]
        if (unit.inherent && unit.onset.size == 1 && !unit.nasal && !unit.geminated &&
            voiced(units[k - 1]) && !units[k - 1].nasal && !units[k - 1].geminated &&
            next.onset.size == 1 && voiced(next)
        ) {
            unit.keepInherent = false
        }
    }
}
