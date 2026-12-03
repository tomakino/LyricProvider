/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

@file:Suppress("SpellCheckingInspection")

package io.github.proify.qrckit.parser

import io.github.proify.qrckit.decrypt.QrcDecrypter
import io.github.proify.qrckit.parser.model.ParsedLyric
import java.util.regex.Pattern

/**
 * QQ 音乐歌词响应。
 * @property musicId 歌曲 ID。
 * @property rawXml 原始响应 XML。
 */
data class QrcLyricResponse(
    val musicId: String,
    val rawXml: String
) {

    /** 解密后的主歌词、翻译与罗马音文本。 */
    val parsedLyric: ParsedLyric by lazy {
        val lyrics = decodeTrackContent(extractTagContent(rawXml, "content"))
        val trans = decodeTrackContent(extractTagContent(rawXml, "contentts"))
        val roma = decodeTrackContent(extractTagContent(rawXml, "contentroma"))

        ParsedLyric(
            lyrics,
            trans,
            roma
        )
    }

    /**
     * 提取指定标签的内容。先以闭合标签定界，避免自闭合空标签跨标签吞并下一节点的 CDATA；
     * 若标签内部存在 CDATA 区块则拼接所有 CDATA 内容，否则返回标签内纯文本。
     */
    private fun extractTagContent(xml: String, tagName: String): String? {
        if (xml.isBlank()) return null
        return runCatching {
            val tagPattern = Pattern.compile(
                "<$tagName\\b(?:[^/>]|/(?!>))*>(.*?)</$tagName>",
                Pattern.DOTALL
            )
            val tagMatcher = tagPattern.matcher(xml)
            if (!tagMatcher.find()) return null

            val inner = tagMatcher.group(1) ?: return null
            val cdataMatcher = CDATA_PATTERN.matcher(inner)
            if (cdataMatcher.find()) {
                val sb = StringBuilder(inner.length)
                do {
                    sb.append(cdataMatcher.group(1).orEmpty())
                } while (cdataMatcher.find())
                sb.toString().trim().takeIf { it.isNotEmpty() }
            } else {
                inner.trim().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    internal companion object {
        private val CDATA_PATTERN: Pattern = Pattern.compile("<!\\[CDATA\\[(.*?)]]>", Pattern.DOTALL)

        internal fun decodeTrackContent(rawContent: String?): String? {
            val trimmed = rawContent?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (isHexCiphertext(trimmed)) {
                QrcDecrypter.decrypt(trimmed)?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                trimmed
            }
        }

        private fun isHexCiphertext(text: String): Boolean {
            if (text.length < 16 || (text.length and 1) != 0) return false
            for (i in 0 until text.length) {
                val c = text[i]
                val isHex = (c in '0'..'9') || (c in 'a'..'f') || (c in 'A'..'F')
                if (!isHex) return false
            }
            return true
        }
    }
}
