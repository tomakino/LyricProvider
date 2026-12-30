/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package com.evergreenpro.mornyeprovider.lyrics

import kotlin.math.abs

private const val MATCH_WINDOW_MS = 10L
private const val FALLBACK_LAST_LINE_MS = 5_000L

/**
 * Lays the romanization / translation [saved] (e.g. from the `.mlrc` next to the song) over the lyrics
 * [base] read from the audio file, line by line where their times agree within 10 ms. Whatever [base]
 * already has stays.
 */
fun overlaySupplements(base: ParsedLyrics, saved: ParsedLyrics): ParsedLyrics {
    if (saved.lines.none { !it.isBackground && (!it.romanization.isNullOrBlank() || !it.translation.isNullOrBlank()) }) return base
    var changed = false
    val lines = base.lines.map { line ->
        if (line.isBackground) return@map line
        val match = saved.lines.firstOrNull { !it.isBackground && abs(it.timeMs - line.timeMs) <= MATCH_WINDOW_MS }
            ?: return@map line
        val needsRoma = line.romanization.isNullOrBlank() && !match.romanization.isNullOrBlank()
        val needsTrans = line.translation.isNullOrBlank() && !match.translation.isNullOrBlank()
        if (!needsRoma && !needsTrans) return@map line
        changed = true
        line.copy(
            romanization = if (needsRoma) match.romanization else line.romanization,
            romanizationWords = if (needsRoma) match.romanizationWords else line.romanizationWords,
            translation = if (needsTrans) match.translation else line.translation,
            translationWords = if (needsTrans) match.translationWords else line.translationWords,
        )
    }
    return if (changed) ParsedLyrics(base.synced, base.wordSynced, lines, base.plainText) else base
}

/**
 * Gives every line and word an end time: a line ends with its last word, else where the next line of
 * the song starts, else at the song's end (or a few seconds after it starts). A word with no end ends
 * where the next word starts.
 */
fun withEndTimes(lines: List<LrcLine>, durationMs: Long): List<LrcLine> {
    fun fixWords(words: List<SungWord>, lineEnd: Long) = words.mapIndexed { i, w ->
        if (w.endMs != null && w.endMs > w.timeMs) w
        else w.copy(endMs = words.getOrNull(i + 1)?.timeMs?.takeIf { it > w.timeMs } ?: maxOf(lineEnd, w.timeMs))
    }
    return lines.mapIndexed { index, line ->
        val nextBegin = lines.drop(index + 1).firstOrNull { !it.isBackground && it.timeMs > line.timeMs }?.timeMs
        val lastWordEnd = line.words.lastOrNull()?.endMs?.takeIf { it > line.timeMs }
        val fallbackLast = if (durationMs > line.timeMs) minOf(durationMs, line.timeMs + FALLBACK_LAST_LINE_MS)
        else line.timeMs + FALLBACK_LAST_LINE_MS
        val end = line.endMs?.takeIf { it > line.timeMs } ?: lastWordEnd ?: nextBegin ?: fallbackLast
        line.copy(endMs = end, words = fixWords(line.words, end))
    }
}
