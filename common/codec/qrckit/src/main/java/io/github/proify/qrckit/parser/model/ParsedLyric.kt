/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.qrckit.parser.model

import io.github.proify.extensions.findClosest
import io.github.proify.lrckit.LrcParser
import io.github.proify.lyricon.lyric.model.LyricLine
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.qrckit.parser.QrcParser
import kotlinx.serialization.Serializable

/**
 * QRC 响应解密后的歌词文本。
 * @property lyricsRaw 主歌词文本。
 * @property translationRaw 翻译文本。
 * @property romaRaw 罗马音文本。
 */
@Serializable
data class ParsedLyric(
    val lyricsRaw: String? = null,
    val translationRaw: String? = null,
    val romaRaw: String? = null
) {
    /** 合并翻译与罗马音后的富歌词行；翻译或罗马音为 `//` 或空白时置空。 */
    val richLyricLines: List<RichLyricLine> by lazy {
        if (lyricsRaw.isNullOrBlank()) return@lazy emptyList()

        val sourceLines = parseLines(lyricsRaw)
        if (sourceLines.isEmpty()) return@lazy emptyList()

        val transIndex = parseLines(translationRaw).filter { !it.text.isNullOrBlank() }
        val romaIndex = parseLines(romaRaw).filter { !it.text.isNullOrBlank() }

        sourceLines.map { line ->
            RichLyricLine(
                begin = line.begin,
                end = line.end,
                duration = line.duration,
                text = line.text,
                translation = transIndex.findClosest(line.begin, 100)
                    ?.text?.trim()?.takeUnless {
                        it.isEmpty() || it == "//"
                    },
                roma = romaIndex.findClosest(line.begin, 100)
                    ?.text?.trim()?.takeUnless {
                        it.isEmpty() || it == "//"
                    },
                words = line.words
            )
        }
    }

    /** 统一支持 QRC XML、纯 QRC 文本与标准 LRC 三种格式。 */
    private fun parseLines(raw: String?): List<LyricLine> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { QrcParser.parseXml(raw).firstOrNull()?.lines }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: runCatching { QrcParser.parseLyric(raw).second }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
            ?: LrcParser.parse(raw).lines
    }
}