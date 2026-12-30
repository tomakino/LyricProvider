/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed.util

import android.content.Context
import com.highcapable.yukihookapi.hook.log.YLog
import com.kyant.taglib.TagLib
import io.github.proify.lrckit.EnhanceLrcParser
import io.github.proify.lyricon.lyric.model.RichLyricLine
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.regex.Pattern

/**
 * 本地歌词提取与解析工具：
 * - 从音频文件内嵌标签（TagLib）读取全格式歌词字段（ID3v2 USLT/TXXX、Vorbis LYRICS/UNSYNCEDLYRICS、MP4 ©lyr / `----:<namespace>:` 等）
 * - 支持同名旁路 `.lrc` 文件读取与 UTF-8 / UTF-16 / GB18030 编码自动识别
 * - 基于 `:common:codec:lrckit` 的 [EnhanceLrcParser] 解析逐行与逐字歌词，并补充同时间轴双语翻译提取
 */
object PowerampLyricExtractor {
    private const val TAG = "PowerampLyricExtractor"
    private const val MAX_SIDECAR_LRC_BYTES = 1024 * 1024 // 1 MB

    /** MP4/M4A iTunes 等自由格式原子前缀，如 `----:com.apple.iTunes:UNSYNCEDLYRICS` */
    private val MP4_FREEFORM_PREFIX = Regex("^----:[^:]*:")

    /** Mp3tag / Foobar2000 等工具写入 UNSYNCEDLYRICS 时的语言前缀，如 `xxx||`、`eng||`、`chi|desc|` */
    private val UNSYNCED_LANG_PREFIX = Regex("^[a-zA-Z]{2,3}\\|[^|\\r\\n]*\\|")

    /** 超过 3 位的小数时间标签截断为 3 位毫秒：`[00:12.3456]` / `[00:12,3456]` -> `[00:12.345]` */
    private val LONG_FRACTION_TIME_TAG = Regex("""([\[<])(\d{1,3}:\d{2})[.,](\d{3})\d+([\]>])""")

    /** 逗号毫秒分隔符归一化：`[00:12,34]` / `<00:12,34>` -> `[00:12.34]` / `<00:12.34>` */
    private val COMMA_TIME_TAG = Regex("""([\[<])(\d{1,3}:\d{2}),(\d{1,3})([\]>])""")

    /** 行首连续行时间标签 */
    private val LINE_PREFIX = Pattern.compile("""^(?:\[\d{1,3}[ :.]\d{2}(?:[ :.]\d{1,3})?])+""")

    /** 单个行时间标签 */
    private val LINE_TAG = Pattern.compile("""\[(\d{1,3})[ :.](\d{2})(?:[ :.](\d{1,3}))?]""")

    /** 逐字时间标签（用于提取翻译纯文本时剥离） */
    private val WORD_TAG = Pattern.compile(
        """<\d{1,3}[ :.]\d{2}(?:[ :.]\d{1,3})?>|\[\d{1,3}[ :.]\d{2}(?:[ :.]\d{1,3})?]"""
    )

    /** LRC 元数据标签 */
    private val META_TAG = Pattern.compile("""^\[(\w+)\s*:\s*(.*)]$""")

    private val GB18030_CHARSET: Charset? = runCatching { Charset.forName("GB18030") }.getOrNull()

    /**
     * 依次尝试读取并解析曲目的本地歌词：
     * 1. 音频文件内嵌歌词标签（TagLib，`readPictures = false`）
     * 2. 同目录同名 `.lrc` 旁路歌词文件
     */
    fun loadLocalLyrics(
        context: Context,
        rawPath: String?,
        durationMs: Long
    ): List<RichLyricLine>? {
        if (rawPath.isNullOrBlank()) return null

        val embedded = readEmbeddedLyrics(context, rawPath, durationMs)
        if (!embedded.isNullOrEmpty()) {
            return embedded
        }

        for (sidecarPath in PowerampPathResolver.deriveSidecarLrcPaths(rawPath)) {
            val sidecarBytes = PowerampPathResolver.readBytes(context, sidecarPath, MAX_SIDECAR_LRC_BYTES)
                ?: continue
            val sidecarText = decodeLyricBytes(sidecarBytes)
            val sidecarLines = parseLrc(sidecarText, durationMs)
            if (sidecarLines.isNotEmpty()) {
                YLog.debug(tag = TAG, msg = "Loaded sidecar LRC (${sidecarLines.size} lines) from $sidecarPath")
                return sidecarLines
            }
        }
        return null
    }

    private val SYNCED_LYRIC_KEYS = arrayOf(
        "SYNCEDLYRICS",
        "SYNCED LYRICS",
        "SYNCED_LYRICS",
        "LYRICS_SYNCED",
        "SYNCHRONIZEDLYRICS",
        "SYNCHRONIZED LYRICS",
        "SYNCHRONIZED_LYRICS",
        "SYNCHRONISEDLYRICS",
        "SYNCHRONISED LYRICS",
        "SYNCHRONISED_LYRICS",
        "WM/LYRICS_SYNCHRONISED",
        "WM/LYRICS_SYNCHRONIZED",
        "SYLT"
    )

    private val UNSYNCED_LYRIC_KEYS = arrayOf(
        "UNSYNCEDLYRICS",
        "UNSYNCED LYRICS",
        "UNSYNCED_LYRICS",
        "LYRICS_UNSYNCED",
        "UNSYNCHRONIZEDLYRICS",
        "UNSYNCHRONIZED LYRICS",
        "UNSYNCHRONIZED_LYRICS",
        "UNSYNCHRONISEDLYRICS",
        "UNSYNCHRONISED LYRICS",
        "UNSYNCHRONISED_LYRICS",
        "WM/LYRICS_UNSYNCHRONISED",
        "WM/LYRICS_UNSYNCHRONIZED",
        "USLT",
        "LYRIC"
    )

    private val GENERAL_LYRIC_KEYS = arrayOf(
        "LYRICS",
        "©LYR",
        "WM/LYRICS"
    )

    private fun readEmbeddedLyrics(
        context: Context,
        rawPath: String,
        durationMs: Long
    ): List<RichLyricLine>? {
        val result = PowerampPathResolver.withReadableFileDescriptor(context, rawPath) { pfd ->
            val metadata = try {
                // 先触发 TagLib 静态初始化（加载 libtaglib.so），避免加载失败时泄漏已 detach 的原生 FD
                val tagLib = TagLib
                tagLib.getMetadata(pfd.dup().detachFd(), readPictures = false)
            } catch (t: Throwable) {
                YLog.error(tag = TAG, msg = "TagLib failed to read metadata for $rawPath", e = t)
                null
            } ?: return@withReadableFileDescriptor null

            val candidates = extractLyricCandidates(metadata.propertyMap)
            for (candidate in candidates) {
                val parsed = parseLrc(candidate, durationMs)
                if (parsed.isNotEmpty()) {
                    return@withReadableFileDescriptor EmbeddedReadOutcome(parsed)
                }
            }
            // 成功读取标签但无有效时间轴歌词，不再对同一文件重复走回退通道
            EmbeddedReadOutcome(emptyList())
        }
        return result?.lines?.takeIf { it.isNotEmpty() }
    }

    private class EmbeddedReadOutcome(val lines: List<RichLyricLine>)

    /**
     * 判断 TagLib `propertyMap` 中的键是否属于歌词字段，并返回优先级（数值越小优先级越高；不匹配返回 null）。
     * 显式排除 `LYRICIST` 等作词人字段。
     */
    internal fun lyricTagPriority(rawKey: String): Int? {
        val trimmed = rawKey.trim().uppercase(Locale.ROOT)
        if (trimmed.isEmpty() || trimmed.contains("LYRICIST")) return null

        val key = when {
            trimmed.startsWith("TXXX:") -> trimmed.removePrefix("TXXX:")
            else -> MP4_FREEFORM_PREFIX.replaceFirst(trimmed, "")
        }.trim()
        if (key.isEmpty()) return null

        return when {
            matchesAnyTagKey(key, SYNCED_LYRIC_KEYS) -> 0
            matchesAnyTagKey(key, UNSYNCED_LYRIC_KEYS) -> 2
            matchesAnyTagKey(key, GENERAL_LYRIC_KEYS) -> 1
            else -> null
        }
    }

    private fun matchesAnyTagKey(key: String, bases: Array<String>): Boolean {
        for (base in bases) {
            if (key == base) return true
            if (key.length > base.length && key.startsWith(base)) {
                val next = key[base.length]
                if (next == ':' || next == '-' || next == '_') return true
            }
        }
        return false
    }

    private class ScoredLyricEntry(
        val priority: Int,
        val isPrefixedKey: Boolean,
        val sortKey: String,
        val values: Array<String>
    )

    /**
     * 按优先级提取 `propertyMap` 中所有非空歌词候选文本。
     * 同优先级内按标准键优先于 `TXXX:` / `----:` 扩展键、再按键名稳定排序，避免 `HashMap` 顺序漂移；
     * 若同一标签下存在多条单行值（如按行拆分的 Vorbis Comment），自动拼接为完整歌词文本；
     * 若包含多条多行歌词（如多语种 USLT），则按优先级保留为独立候选。
     */
    internal fun extractLyricCandidates(propertyMap: Map<String, Array<String>>): List<String> {
        return propertyMap.entries
            .mapNotNull { (key, values) ->
                val priority = lyricTagPriority(key) ?: return@mapNotNull null
                val normalized = key.trim().uppercase(Locale.ROOT)
                val isPrefixed = normalized.startsWith("TXXX:") ||
                    MP4_FREEFORM_PREFIX.containsMatchIn(normalized)
                ScoredLyricEntry(priority, isPrefixed, normalized, values)
            }
            .sortedWith(
                compareBy<ScoredLyricEntry> { it.priority }
                    .thenBy { it.isPrefixedKey }
                    .thenBy { it.sortKey }
            )
            .flatMap { entry ->
                val nonBlank = entry.values.filter { it.isNotBlank() }
                if (nonBlank.size > 1 && nonBlank.all { !it.contains('\n') && !it.contains('\r') }) {
                    listOf(nonBlank.joinToString("\n"))
                } else {
                    nonBlank
                }
            }
    }

    /**
     * 自动识别字节编码并解码歌词文本（UTF-8 BOM / UTF-16LE / UTF-16BE / 严格 UTF-8 / GB18030）。
     */
    internal fun decodeLyricBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""

        // UTF-8 BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        // UTF-16LE BOM
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte()
        ) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        // UTF-16BE BOM
        if (bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()
        ) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (strictUtf8 != null) return strictUtf8

        GB18030_CHARSET?.let { charset ->
            return String(bytes, charset)
        }
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * 解析 LRC / 增强逐字 LRC 文本，支持：
     * - BOM、Mp3tag `xxx||` 语言前缀、逗号毫秒分隔符 `[00:12,34]`
     * - 增强逐字时间标签（委托 `:common:codec:lrckit` 的 [EnhanceLrcParser]）
     * - 同时间戳双语翻译行提取到 [RichLyricLine.translation]（过滤 `//` 占位符及重复文本）
     * - 同时间戳空白行不遮蔽有效歌词，同时保留独立空白间奏行用于结束时间推导
     */
    internal fun parseLrc(raw: String?, durationMs: Long = 0L): List<RichLyricLine> {
        val cleaned = normalizeRawLyric(raw) ?: return emptyList()

        val metaLines = mutableListOf<String>()
        var offsetMs: Long? = null
        val primaryByTime = LinkedHashMap<Long, TimedEntry>()

        cleaned.lineSequence().forEach { source ->
            val trimmedStart = source.trimStart { it.isWhitespace() || it == '\uFEFF' }
            if (!trimmedStart.startsWith("[")) return@forEach

            val prefixMatcher = LINE_PREFIX.matcher(trimmedStart)
            if (!prefixMatcher.find()) {
                val metaMatcher = META_TAG.matcher(trimmedStart.trimEnd())
                if (metaMatcher.matches()) {
                    val key = metaMatcher.group(1)
                    val value = metaMatcher.group(2)?.trim().orEmpty()
                    if (key.equals("offset", ignoreCase = true)) {
                        if (offsetMs == null) {
                            offsetMs = value.toLongOrNull() ?: 0L
                            metaLines += "[offset:$offsetMs]"
                        }
                    } else {
                        metaLines += trimmedStart.trimEnd()
                    }
                }
                return@forEach
            }

            val prefix = trimmedStart.substring(prefixMatcher.start(), prefixMatcher.end())
            val body = trimmedStart.substring(prefixMatcher.end()).trimStart()
            val plainText = stripWordTags(body)
            val tags = extractTimeTags(prefix)
            val isMultiTag = tags.size > 1

            for ((tagText, timeMs) in tags) {
                val existing = primaryByTime[timeMs]
                if (existing == null) {
                    primaryByTime[timeMs] = TimedEntry(
                        rawTimeMs = timeMs,
                        tagText = tagText,
                        body = body,
                        plainText = plainText,
                        isMultiTag = isMultiTag
                    )
                } else if (existing.plainText.isBlank() && plainText.isNotBlank()) {
                    // 同一时间点先有空白行后有正文时，用正文替换空白行
                    primaryByTime[timeMs] = TimedEntry(
                        rawTimeMs = timeMs,
                        tagText = tagText,
                        body = body,
                        plainText = plainText,
                        isMultiTag = isMultiTag,
                        translation = existing.translation
                    )
                } else if (
                    plainText.isNotBlank() &&
                    plainText != "//" &&
                    plainText != existing.plainText &&
                    existing.translation == null
                ) {
                    existing.translation = plainText
                }
            }
        }

        if (primaryByTime.isEmpty()) return emptyList()

        val effectiveOffset = offsetMs ?: 0L
        val primaryLrc = buildString {
            metaLines.forEach {
                append(it)
                append('\n')
            }
            primaryByTime.values.forEach { entry ->
                append(entry.tagText)
                append(if (entry.isMultiTag) entry.plainText else entry.body)
                append('\n')
            }
        }

        // 与 EnhanceLrcParser 的 distinctBy { begin } 保持严格一致：
        // 只有首个占据偏移后时间戳的条目，才贡献其自身对应的翻译，避免负 offset 截断至 0ms 时跨行串译。
        val seenBegins = HashSet<Long>(primaryByTime.size)
        val translationsByBegin = HashMap<Long, String>()
        for (entry in primaryByTime.values) {
            val adjusted = (entry.rawTimeMs + effectiveOffset).coerceAtLeast(0L)
            if (seenBegins.add(adjusted)) {
                entry.translation?.let { translationsByBegin[adjusted] = it }
            }
        }

        val parsedLines = EnhanceLrcParser.parse(primaryLrc, durationMs).lines
            .filter { !it.text.isNullOrBlank() }

        return parsedLines.map { line ->
            RichLyricLine(
                begin = line.begin,
                end = line.end,
                duration = line.duration,
                text = line.text,
                words = line.words,
                isAlignedRight = line.isAlignedRight,
                translation = translationsByBegin[line.begin],
                metadata = line.metadata
            )
        }
    }

    internal fun normalizeRawLyric(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var text = raw.replace("\u0000", "").trimStart { it.isWhitespace() || it == '\uFEFF' }
        if (UNSYNCED_LANG_PREFIX.containsMatchIn(text)) {
            text = UNSYNCED_LANG_PREFIX.replaceFirst(text, "")
                .trimStart { it.isWhitespace() || it == '\uFEFF' }
        }
        if (text.isBlank()) return null
        text = LONG_FRACTION_TIME_TAG.replace(text, "$1$2.$3$4")
        return COMMA_TIME_TAG.replace(text, "$1$2.$3$4")
    }

    private fun stripWordTags(body: String): String {
        return WORD_TAG.matcher(body).replaceAll("").trim()
    }

    private fun extractTimeTags(prefix: String): List<Pair<String, Long>> {
        val matcher = LINE_TAG.matcher(prefix)
        val result = mutableListOf<Pair<String, Long>>()
        while (matcher.find()) {
            val tag = matcher.group(0)
            val ms = toMs(matcher.group(1), matcher.group(2), matcher.group(3))
            result += tag to ms
        }
        return result
    }

    private fun toMs(minute: String?, second: String?, fraction: String?): Long {
        val m = minute?.toLongOrNull() ?: 0L
        val s = second?.toLongOrNull() ?: 0L
        val ms = when (fraction?.length) {
            1 -> (fraction.toLongOrNull() ?: 0L) * 100
            2 -> (fraction.toLongOrNull() ?: 0L) * 10
            3 -> fraction.toLongOrNull() ?: 0L
            else -> 0L
        }
        return m * 60_000L + s * 1_000L + ms
    }

    private data class TimedEntry(
        val rawTimeMs: Long,
        val tagText: String,
        val body: String,
        val plainText: String,
        val isMultiTag: Boolean,
        var translation: String? = null
    )
}
