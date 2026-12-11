/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.qrckit.parser

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** QQ 音乐歌词下载器。 */
object QrcDownloader {

    /** 歌词接口地址。 */
    private const val LYRIC_URL = "https://c.y.qq.com/qqmusic/fcgi-bin/lyric_download.fcg"
    private const val MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"

    /** 默认请求 User-Agent。 */
    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    /** 搜索接口地址。 */
    private const val SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp"

    /** 搜索结果里的 songid。 */
    private val SONG_ID_PATTERN = Regex("\"songid\"\\s*:\\s*(\\d+)")

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /**
     * 按歌名与歌手搜索曲目 ID。
     * @param title 歌名。
     * @param artist 歌手，可为 null。
     * @return 首个匹配的 songid；搜索失败时为 null。
     */
    @Throws(Exception::class)
    fun searchMusicId(title: String, artist: String?, userAgent: String = DEFAULT_USER_AGENT): String? {
        val query = listOfNotNull(title.trim(), artist?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" ")
        if (query.isBlank()) return null

        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URI.create(
            SEARCH_URL + "?format=json&n=5&cr=1&p=1&w=" + encoded
        ).toURL()

        val conn = url.openConnection() as HttpURLConnection

        return try {
            conn.apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Referer", "https://y.qq.com/")
            }

            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            SONG_ID_PATTERN.find(body)?.groupValues?.get(1)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 下载歌词响应。优先请求经典 `lyric_download.fcg`，失败或结果为空时回退至新版 `musicu.fcg`。
     * @param musicId 歌曲 ID。
     * @param userAgent 请求 User-Agent。
     * @return 原始歌词响应。
     * @throws Exception 网络请求失败或 HTTP 状态非 200 且回退亦未获取到有效歌词。
     */
    @Throws(Exception::class)
    fun download(
        musicId: String,
        userAgent: String = DEFAULT_USER_AGENT
    ): QrcLyricResponse {
        var primaryError: Exception? = null
        val primary = try {
            downloadFromFcg(musicId, userAgent)
        } catch (e: Exception) {
            primaryError = e
            null
        }

        if (primary != null && !primary.parsedLyric.lyricsRaw.isNullOrBlank()) {
            return primary
        }

        val fallback = runCatching { downloadFromMusicu(musicId, userAgent) }.getOrNull()
        if (fallback != null && !fallback.parsedLyric.lyricsRaw.isNullOrBlank()) {
            return fallback
        }

        if (primaryError != null) throw primaryError
        return primary ?: throw IllegalStateException("未获取到有效歌词: $musicId")
    }

    private fun downloadFromFcg(musicId: String, userAgent: String): QrcLyricResponse {
        val params = mapOf(
            "version" to "15",
            "miniversion" to "100",
            "lrctype" to "4",
            "musicid" to musicId
        )

        val postData = params.entries.joinToString("&") { (k, v) ->
            "${k}=${URLEncoder.encode(v, "UTF-8")}"
        }

        val url = URI.create(LYRIC_URL).toURL()
        val conn = url.openConnection() as HttpURLConnection

        return try {
            conn.apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Referer", "https://y.qq.com/")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }

            conn.outputStream.use { it.write(postData.toByteArray(StandardCharsets.UTF_8)) }

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                QrcLyricResponse(musicId, raw)
            } else {
                throw IllegalStateException("HTTP 请求失败: ${conn.responseCode}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFromMusicu(musicId: String, userAgent: String): QrcLyricResponse? {
        val songId = musicId.trim().toLongOrNull() ?: return null
        val payload = MusicuLyricRequest(
            comm = MusicuComm(ct = "19", cv = "1859", uin = "0"),
            req = MusicuModuleCall(
                module = "music.musichallSong.PlayLyricInfo",
                method = "GetPlayLyricInfo",
                param = MusicuPlayLyricParam(songID = songId)
            )
        )
        val body = jsonParser.encodeToString(payload)
        val url = URI.create(MUSICU_URL).toURL()
        val conn = url.openConnection() as HttpURLConnection

        return try {
            conn.apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Referer", "https://y.qq.com/")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null

            val rawJson = conn.inputStream.bufferedReader().use { it.readText() }
            val parsed = jsonParser.decodeFromString<MusicuLyricResponse>(rawJson)
            val data = parsed.req?.data ?: return null
            if (data.lyric.isNullOrBlank()) return null

            val syntheticXml = buildString {
                append("<lyric>")
                append("<content>").append(wrapCData(data.lyric)).append("</content>")
                append("<contentts>").append(wrapCData(data.trans.orEmpty())).append("</contentts>")
                append("<contentroma>").append(wrapCData(data.roma.orEmpty())).append("</contentroma>")
                append("</lyric>")
            }
            QrcLyricResponse(musicId, syntheticXml)
        } finally {
            conn.disconnect()
        }
    }

    private fun wrapCData(value: String): String =
        "<![CDATA[${value.replace("]]>", "]]]]><![CDATA[>")}]]>"

    @Serializable
    private data class MusicuLyricRequest(
        val comm: MusicuComm,
        val req: MusicuModuleCall
    )

    @Serializable
    private data class MusicuComm(
        val ct: String,
        val cv: String,
        val uin: String
    )

    @Serializable
    private data class MusicuModuleCall(
        val module: String,
        val method: String,
        val param: MusicuPlayLyricParam
    )

    @Serializable
    private data class MusicuPlayLyricParam(
        val songID: Long,
        val trans: Int = 1,
        val roma: Int = 1,
        val qrc: Int = 1,
        val crypt: Int = 1,
        val ct: Int = 19,
        val cv: Int = 1859,
        val lrc_t: Int = 0,
        val qrc_t: Int = 0,
        val roma_t: Int = 0,
        val trans_t: Int = 0,
        val type: Int = 0
    )

    @Serializable
    private data class MusicuLyricResponse(
        val req: MusicuReqWrapper? = null
    )

    @Serializable
    private data class MusicuReqWrapper(
        val data: MusicuLyricData? = null
    )

    @Serializable
    private data class MusicuLyricData(
        val lyric: String? = null,
        val trans: String? = null,
        val roma: String? = null
    )
}
