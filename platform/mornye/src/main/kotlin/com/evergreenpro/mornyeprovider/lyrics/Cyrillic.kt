/*
 * Ported to Kotlin from Mornye (https://github.com/mornyeapp/Mornye), (c) its authors,
 * LGPL-3.0, used and adapted with the permission of its author (Zars).
 * Original: lib/services/romanization/cyrillic.dart
 */

package com.evergreenpro.mornyeprovider.lyrics

/*
 * Cyrillic romanization, with one standard per language: Russian BGN/PCGN (no soft/hard sign marks),
 * Ukrainian national system 2010, Belarusian BGN/PCGN, Bulgarian Streamlined System 2009, Serbian Latin,
 * Macedonian digraph system, Kyrgyz BGN/PCGN. Letters a language does not use take the Russian value.
 */

enum class CyrillicLanguage { RUSSIAN, UKRAINIAN, BELARUSIAN, BULGARIAN, SERBIAN, MACEDONIAN, KYRGYZ }

private fun count(text: String, letters: String): Int = text.count { letters.indexOf(it) >= 0 }

/** The language of the Cyrillic in [text], one song's lyrics, from the letters only some languages use. */
fun guessCyrillicLanguage(text: String): CyrillicLanguage {
    val lower = text.lowercase()
    val serbian = count(lower, "ђћ")
    val macedonian = count(lower, "ѓќѕ")
    if (macedonian > serbian) return CyrillicLanguage.MACEDONIAN
    if (serbian > 0 || count(lower, "јљњџ") > 0) return CyrillicLanguage.SERBIAN
    if (count(lower, "ў") > 0) return CyrillicLanguage.BELARUSIAN
    val ukrainian = count(lower, "їєґ")
    val i = count(lower, "і")
    val russian = count(lower, "ыэё")
    if (ukrainian > 0 || (i > 0 && russian == 0)) return CyrillicLanguage.UKRAINIAN
    if (i > 0) return CyrillicLanguage.BELARUSIAN
    if (count(lower, "әғқұһ") == 0 && count(lower, "ңөү") > 0) return CyrillicLanguage.KYRGYZ
    // Bulgarian writes ъ inside words and has no ы, э or ё.
    if (russian == 0 && Regex("ъ[а-я]").findAll(lower).count() >= 2) return CyrillicLanguage.BULGARIAN
    return CyrillicLanguage.RUSSIAN
}

private val russianMap: Map<Char, String> = mapOf(
    'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo",
    'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
    'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
    'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch",
    'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
    // Letters of other languages.
    'і' to "i", 'ї' to "yi", 'є' to "ye", 'ґ' to "g", 'ў' to "w", 'ђ' to "đ", 'ј' to "j",
    'љ' to "lj", 'њ' to "nj", 'ћ' to "ć", 'џ' to "dž", 'ѓ' to "gj", 'ѕ' to "dz",
    'ќ' to "kj", 'ң' to "ng", 'ө' to "ö", 'ү' to "ü", 'ә' to "ä", 'ғ' to "gh", 'қ' to "q",
    'ұ' to "u", 'һ' to "h",
)

private val ukrainianMap = mapOf('г' to "h", 'и' to "y", 'х' to "kh")
private val belarusianMap = mapOf('г' to "h", 'ў' to "w", 'х' to "kh")
private val bulgarianMap = mapOf('х' to "h", 'щ' to "sht", 'ъ' to "a", 'ь' to "y")
private val serbianMap = mapOf(
    // Where Serbian Latin differs from the Russian values.
    'ж' to "ž", 'х' to "h", 'ц' to "c", 'ч' to "č", 'ш' to "š", 'ђ' to "đ", 'ћ' to "ć",
    'џ' to "dž", 'ј' to "j", 'љ' to "lj", 'њ' to "nj",
)
private val macedonianMap = mapOf('х' to "h", 'ц' to "c", 'џ' to "dj", 'ѓ' to "gj", 'ќ' to "kj")
private val kyrgyzMap = mapOf('ж' to "j")

private val overridesFor: Map<CyrillicLanguage, Map<Char, String>> = mapOf(
    CyrillicLanguage.RUSSIAN to emptyMap(),
    CyrillicLanguage.UKRAINIAN to ukrainianMap,
    CyrillicLanguage.BELARUSIAN to belarusianMap,
    CyrillicLanguage.BULGARIAN to bulgarianMap,
    CyrillicLanguage.SERBIAN to serbianMap,
    CyrillicLanguage.MACEDONIAN to macedonianMap,
    CyrillicLanguage.KYRGYZ to kyrgyzMap,
)

private const val CYRILLIC_VOWELS = "аеёиоуыэюяіїєәөүұ"
private const val APOSTROPHES = "'’ʼ"

fun isCyrillic(unit: Int): Boolean = unit in 0x400..0x52F

/** Whether the character at [index] is an apostrophe inside a Cyrillic word (Ukrainian, Belarusian). */
fun isCyrillicApostrophe(text: String, index: Int): Boolean =
    APOSTROPHES.indexOf(text[index]) >= 0 && index > 0 && index + 1 < text.length &&
            isCyrillic(text[index - 1].code) && isCyrillic(text[index + 1].code)

/** Writes the romanization of the Cyrillic word in [text] from [start] to [end] into [out], one entry per UTF-16 code unit. */
fun romanizeCyrillic(text: String, start: Int, end: Int, out: Array<String>, language: CyrillicLanguage) {
    val overrides = overridesFor.getValue(language)
    for (i in start until end) {
        val char = text[i]
        val lower = char.lowercaseChar()
        if (APOSTROPHES.indexOf(char) >= 0) {
            out[i] = ""
            continue
        }
        val previous = if (i > start) text[i - 1].lowercaseChar() else null
        val next = if (i + 1 < end) text[i + 1].lowercaseChar() else null
        val value = letter(lower, language, previous, next) ?: overrides[lower] ?: russianMap[lower] ?: continue
        out[i] = cased(char, lower, value, text, i, start, end)
    }
}

private val ukrainianForms = mapOf(
    'є' to ("ye" to "ie"), 'ї' to ("yi" to "i"), 'й' to ("y" to "i"), 'ю' to ("yu" to "iu"), 'я' to ("ya" to "ia"),
)
private val belarusianForms = mapOf(
    'е' to ("ye" to "ie"), 'ё' to ("yo" to "io"), 'ю' to ("yu" to "iu"), 'я' to ("ya" to "ia"),
)

/** The letters whose value depends on their place in the word. */
private fun letter(letter: Char, language: CyrillicLanguage, previous: Char?, next: Char?): String? {
    val initial = previous == null
    val afterVowel = previous != null && CYRILLIC_VOWELS.indexOf(previous) >= 0
    val afterSign = previous == 'ъ' || previous == 'ь'
    val afterApostrophe = previous != null && APOSTROPHES.indexOf(previous) >= 0
    when (language) {
        CyrillicLanguage.RUSSIAN, CyrillicLanguage.KYRGYZ -> {
            if (letter == 'е') {
                return if (initial || afterVowel || afterSign || previous == 'й') "ye" else "e"
            }
            if (letter == 'ё' && previous != null && "жчшщ".indexOf(previous) >= 0) return "o"
        }
        CyrillicLanguage.UKRAINIAN -> {
            // Initial forms only at the start of a word.
            val form = ukrainianForms[letter]
            if (form != null) return if (initial) form.first else form.second
            if (letter == 'г' && previous == 'з') return "gh"
        }
        CyrillicLanguage.BELARUSIAN -> {
            val form = belarusianForms[letter]
            if (form != null) {
                return if (initial || afterVowel || afterSign || afterApostrophe || previous == 'й' || previous == 'ў') form.first
                else form.second
            }
        }
        CyrillicLanguage.BULGARIAN -> if (letter == 'я' && previous == 'и' && next == null) return "a"
        CyrillicLanguage.SERBIAN, CyrillicLanguage.MACEDONIAN -> {}
    }
    return null
}

/** [value] in the case of [char]: capitalized for a capital, all capitals when the word around it is written in capitals. */
private fun cased(char: Char, lower: Char, value: String, text: String, index: Int, start: Int, end: Int): String {
    if (char == lower || value.isEmpty()) return value
    fun upper(at: Int) = at >= start && at < end && text[at] != text[at].lowercaseChar()
    if (upper(index - 1) || upper(index + 1)) return value.uppercase()
    return value.substring(0, 1).uppercase() + value.substring(1)
}
