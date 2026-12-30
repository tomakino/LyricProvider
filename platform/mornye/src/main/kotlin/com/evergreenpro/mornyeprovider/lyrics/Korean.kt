/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/services/romanization/korean.dart
 */

package com.evergreenpro.mornyeprovider.lyrics

/*
 * Revised Romanization of Korean (2000), as the words are pronounced: liaison, nasalization,
 * lateralization, aspiration and palatalization between the syllables of one word. Tensing, which the
 * system does not write, and the insertion of ㄴ, which needs the word's meaning, are left out.
 */

// Consonants, numbered as the initials of a syllable.
private const val G = 0
private const val KK = 1
private const val N = 2
private const val D = 3
private const val R = 5
private const val M = 6
private const val B = 7
private const val S = 9
private const val SS = 10
private const val IEUNG = 11
private const val J = 12
private const val CH = 14
private const val K = 15
private const val T = 16
private const val P = 17
private const val H = 18

private val initials = "g,kk,n,d,tt,r,m,b,pp,s,ss,,j,jj,ch,k,t,p,h".split(",")
private val vowels = "a,ae,ya,yae,eo,e,yeo,ye,o,wa,wae,oe,yo,u,wo,we,wi,yu,eu,ui,i".split(",")
private const val VOWEL_I = 20

/** The consonants of each final, as initials; ㅇ stands for "ng". */
private val finalsTable: List<List<Int>> = listOf(
    listOf(), listOf(G), listOf(KK), listOf(G, S), listOf(N), listOf(N, J), listOf(N, H), listOf(D),
    listOf(R), listOf(R, G), listOf(R, M), listOf(R, B), listOf(R, S), listOf(R, T), listOf(R, P),
    listOf(R, H), listOf(M), listOf(B), listOf(B, S), listOf(S), listOf(SS), listOf(IEUNG), listOf(J),
    listOf(CH), listOf(K), listOf(T), listOf(P), listOf(H),
)

/** The sound a final keeps before a consonant or at the end of a word. */
private fun soundOf(finals: List<Int>): String {
    if (finals.isEmpty()) return ""
    if (finals.size == 2) {
        val (first, second) = finals
        if (first == R) {
            return when (second) {
                G -> "k"
                M -> "m"
                P -> "p"
                else -> "l"
            }
        }
        if (first == B) return "p"
        if (first == G) return "k"
        return "n"
    }
    return when (finals.single()) {
        G, KK, K -> "k"
        N -> "n"
        R -> "l"
        M -> "m"
        B, P -> "p"
        IEUNG -> "ng"
        else -> "t"
    }
}

private val nasal = mapOf("k" to "ng", "t" to "n", "p" to "m")
private val aspirated = mapOf(G to K, KK to K, D to T, S to T, J to CH, B to P)

private class Syllable(var initial: Int, val vowel: Int, finals: List<Int>) {
    val finals: MutableList<Int> = finals.toMutableList()
    var sound: String = ""
}

private fun isSyllable(unit: Int) = unit in 0xAC00..0xD7A3

/**
 * Writes the romanization of the Hangul in [text] from [start] to [end] into [out], one entry per UTF-16
 * code unit: each syllable gets its own part, so the parts of a word timed syllable by syllable still
 * read as the word is pronounced.
 */
fun romanizeHangul(text: String, start: Int, end: Int, out: Array<String>) {
    var i = start
    while (i < end) {
        val unit = text[i].code
        if (!isSyllable(unit)) {
            out[i] = jamo(unit) ?: out[i]
            i++
            continue
        }
        var wordEnd = i
        while (wordEnd < end && isSyllable(text[wordEnd].code)) wordEnd++
        val word = (i until wordEnd).map { k ->
            val code = text[k].code - 0xAC00
            Syllable(code / 588, code % 588 / 28, finalsTable[code % 28])
        }
        for (k in 0 until word.size - 1) join(word[k], word[k + 1])
        word.last().sound = soundOf(word.last().finals)
        for (k in word.indices) {
            val syllable = word[k]
            val initial = if (syllable.initial == R && k > 0 && word[k - 1].sound == "l") "l" else initials[syllable.initial]
            out[i + k] = "$initial${vowels[syllable.vowel]}${syllable.sound}"
        }
        i = wordEnd
    }
}

/** Applies the sound changes between [a]'s final and [b]'s initial, and settles the sound of [a]'s final. */
private fun join(a: Syllable, b: Syllable) {
    val finals = a.finals
    if (finals.isEmpty()) return
    if (b.initial == IEUNG) {
        if (finals.size == 1 && finals.first() == IEUNG) {
            a.sound = "ng"
            return
        }
        if (finals.last() == H) finals.removeAt(finals.size - 1)
        if (finals.isNotEmpty()) {
            var moved = finals.removeAt(finals.size - 1)
            if (b.vowel == VOWEL_I) {
                if (moved == D) moved = J
                if (moved == T) moved = CH
            }
            b.initial = moved
        }
        a.sound = soundOf(finals)
        return
    }
    if (b.initial == H) {
        val asp = aspirated[finals.last()]
        if (asp != null) {
            finals.removeAt(finals.size - 1)
            // ㄷ and ㅌ before 이 soften to ㅊ, as in 닫히다.
            b.initial = if (asp == T && b.vowel == VOWEL_I) CH else asp
        } else if (finals.last() == H) {
            finals.removeAt(finals.size - 1)
        }
        a.sound = soundOf(finals)
        return
    }
    if (finals.last() == H) {
        finals.removeAt(finals.size - 1)
        when (b.initial) {
            G -> b.initial = K
            D -> b.initial = T
            J -> b.initial = CH
            S -> b.initial = SS
            N -> if (finals.isEmpty()) finals.add(N)
            else -> if (finals.isEmpty()) finals.add(D)
        }
    }
    var sound = soundOf(finals)
    when (b.initial) {
        R -> {
            if (nasal.containsKey(sound)) {
                sound = nasal.getValue(sound)
                b.initial = N
            } else if (sound == "m" || sound == "ng") {
                b.initial = N
            } else if (sound == "n") {
                sound = "l"
            }
        }
        N -> {
            sound = nasal[sound] ?: sound
            if (sound == "l") b.initial = R
        }
        M -> sound = nasal[sound] ?: sound
    }
    a.sound = sound
}

private val compatibilityConsonants =
    "g,kk,gs,n,nj,nh,d,tt,r,lg,lm,lb,ls,lt,lp,lh,m,b,pp,bs,s,ss,,j,jj,ch,k,t,p,h".split(",")

/** A lone jamo, as in ㅋㅋ or ㅠㅠ. */
private fun jamo(unit: Int): String? = when (unit) {
    in 0x3131..0x314E -> compatibilityConsonants[unit - 0x3131]
    in 0x314F..0x3163 -> vowels[unit - 0x314F]
    in 0x1100..0x1112 -> initials[unit - 0x1100]
    in 0x1161..0x1175 -> vowels[unit - 0x1161]
    in 0x11A8..0x11C2 -> soundOf(finalsTable[unit - 0x11A7])
    else -> null
}
