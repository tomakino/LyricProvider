/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package com.evergreenpro.mornyeprovider.xposed

import android.content.Context
import com.evergreenpro.mornyeprovider.lyrics.LrcLine
import com.evergreenpro.mornyeprovider.lyrics.LrcVoice
import com.evergreenpro.mornyeprovider.lyrics.LyricsParser
import com.evergreenpro.mornyeprovider.lyrics.ParsedLyrics
import com.evergreenpro.mornyeprovider.lyrics.PinyinData
import com.evergreenpro.mornyeprovider.lyrics.SungWord
import com.evergreenpro.mornyeprovider.lyrics.lyricsNeedPinyin
import com.evergreenpro.mornyeprovider.lyrics.lyricsReaderScripts
import com.evergreenpro.mornyeprovider.lyrics.lyricsWithOfflineRomanization
import com.evergreenpro.mornyeprovider.lyrics.lyricsWithRomanizedMainLines
import com.evergreenpro.mornyeprovider.lyrics.overlaySupplements
import com.evergreenpro.mornyeprovider.lyrics.withEndTimes
import com.highcapable.yukihookapi.hook.log.YLog
import io.github.proify.amkit.ttmlparser.TtmlLyricsParser
import io.github.proify.amkit.ttmlparser.toSong
import io.github.proify.lyricon.lyric.model.LyricWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song
import java.util.Locale

/**
 * 把一首歌变成 Lyricon 的 [Song]：读歌词 → 解析 → **罗马音替换原文** → 转模型。
 * 解析与罗马音逻辑移植自 Mornye（见 lyrics 包）。
 */
internal class MornyeSongLoader(context: Context) {

    private companion object {
        const val TAG = "MornyeSongLoader"
        const val PINYIN_RESOURCE = "romanization/pinyin.bin"
    }

    private val files = LyricFiles(context)

    private val readerScripts by lazy {
        val locale = Locale.getDefault()
        lyricsReaderScripts(locale.language, locale.script)
    }

    /** 拼音数据打包在模块自己的资源里（来自 Mornye），只在中文歌词时才读。 */
    private val pinyin: PinyinData? by lazy {
        try {
            MornyeSongLoader::class.java.classLoader?.getResourceAsStream(PINYIN_RESOURCE)
                ?.use { PinyinData.decode(it.readBytes()) }
        } catch (e: Throwable) {
            YLog.error(tag = TAG, msg = "拼音数据加载失败", e = e)
            null
        }
    }

    fun load(track: TrackInfo): Song {
        val empty = Song(id = track.id, name = track.title, artist = track.artist, duration = track.durationMs)
        return try {
            val lyrics = readLyrics(track) ?: return empty
            song(track, show(lyrics, track))
        } catch (e: Throwable) {
            YLog.error(tag = TAG, msg = "歌词处理失败: ${track.title}", e = e)
            empty
        }
    }

    /** 带时间轴的歌词：先看歌曲内嵌的，再看 .mlrc、.lrc；.mlrc 里保存的注音/翻译叠上去。 */
    private fun readLyrics(track: TrackInfo): ParsedLyrics? {
        val raw = files.read(track)

        raw.embedded?.takeIf { LyricsParser.looksLikeTtml(it) }?.let { ttml ->
            fromTtml(track, ttml)?.let { return it }
        }

        val mlrc = raw.mlrc?.let { LyricsParser.parse(it) }
        val candidates = listOf(
            raw.embedded?.takeIf { !LyricsParser.looksLikeTtml(it) }?.let { LyricsParser.parse(it) },
            mlrc,
            raw.lrc?.let { LyricsParser.parse(it) },
        )
        val base = candidates.firstOrNull { it != null && it.synced && it.lines.isNotEmpty() }
        if (base == null) {
            YLog.debug(tag = TAG, msg = "没有带时间轴的歌词: ${track.title}")
            return null
        }
        return if (mlrc != null && mlrc !== base) overlaySupplements(base, mlrc) else base
    }

    /** Mornye 的做法：离线罗马音补全没有注音的行，然后让罗马音作为主行。 */
    private fun show(lyrics: ParsedLyrics, track: TrackInfo): ParsedLyrics {
        val data = if (lyricsNeedPinyin(lyrics, readerScripts)) pinyin else null
        val romanized = lyricsWithOfflineRomanization(lyrics, data, readerScripts)
        // romanizeUntimed：已保存但没有逐字时间的注音也照样替换原文
        val main = lyricsWithRomanizedMainLines(romanized, romanizeUntimed = true)
        return ParsedLyrics(main.synced, main.wordSynced, withEndTimes(main.lines, track.durationMs), main.plainText)
    }

    // ---- TTML（交给 amkit）→ 转成同一种中间表示 ----

    private fun fromTtml(track: TrackInfo, ttml: String): ParsedLyrics? = try {
        val rich = TtmlLyricsParser().parse(ttml)
            .toSong(id = track.id, name = track.title, artist = track.artist, durationMs = track.durationMs)
            .lyrics.orEmpty()
        val lines = ArrayList<LrcLine>()
        for ((group, line) in rich.withIndex()) {
            val voice = if (line.isAlignedRight) LrcVoice("v3", 2, true) else null
            lines += LrcLine(
                timeMs = line.begin,
                endMs = line.end,
                text = line.text.orEmpty(),
                words = line.words.orEmpty().map { SungWord(it.begin, it.end, it.text.orEmpty()) },
                romanization = line.roma?.takeIf { it.isNotBlank() },
                translation = line.translation?.takeIf { it.isNotBlank() },
                voice = voice,
                vocalGroup = group,
            )
            val secondary = line.secondary?.takeIf { it.isNotBlank() }
            if (secondary != null) {
                lines += LrcLine(
                    timeMs = line.begin,
                    endMs = line.end,
                    text = secondary,
                    words = line.secondaryWords.orEmpty().map { SungWord(it.begin, it.end, it.text.orEmpty()) },
                    voice = voice,
                    isBackground = true,
                    vocalGroup = group,
                )
            }
        }
        if (lines.isEmpty()) null else ParsedLyrics(true, lines.any { it.words.isNotEmpty() }, lines, lines.joinToString("\n") { it.text })
    } catch (e: Throwable) {
        YLog.error(tag = TAG, msg = "TTML 解析失败", e = e)
        null
    }

    // ---- 转 Lyricon 模型 ----

    private fun song(track: TrackInfo, lyrics: ParsedLyrics): Song {
        val mains = ArrayList<RichLyricLine>()
        val byGroup = HashMap<Int, RichLyricLine>()
        for (line in lyrics.lines) {
            val target = if (line.isBackground) line.vocalGroup?.let { byGroup[it] } else null
            if (target != null) {
                // 背景和声：作为主行的副行（secondary）
                target.secondary = listOfNotNull(target.secondary, line.text).joinToString(" ")
                target.secondaryWords = (target.secondaryWords.orEmpty() + line.words.map { it.toLyricWord() }).toMutableList()
                continue
            }
            val rich = line.toRichLine()
            mains += rich
            line.vocalGroup?.let { byGroup.putIfAbsent(it, rich) }
        }
        return Song(
            id = track.id,
            name = track.title,
            artist = track.artist,
            duration = if (track.durationMs <= 0) mains.lastOrNull()?.end ?: 0L else track.durationMs,
            lyrics = mains,
        )
    }

    private fun LrcLine.toRichLine(): RichLyricLine {
        val row = this
        val lineEnd = row.endMs ?: row.timeMs
        return RichLyricLine().apply {
            begin = row.timeMs
            end = lineEnd
            duration = (lineEnd - row.timeMs).coerceAtLeast(0L)
            text = row.text
            words = row.words.takeIf { it.isNotEmpty() }?.map { it.toLyricWord() }
            translation = row.translation
            isAlignedRight = row.voice?.isGroup == true
        }
    }

    private fun SungWord.toLyricWord(): LyricWord {
        val wordEnd = endMs ?: timeMs
        return LyricWord(begin = timeMs, end = wordEnd, duration = (wordEnd - timeMs).coerceAtLeast(0L), text = text)
    }
}
