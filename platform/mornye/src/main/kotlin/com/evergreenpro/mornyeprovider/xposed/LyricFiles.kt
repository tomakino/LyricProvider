/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package com.evergreenpro.mornyeprovider.xposed

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.highcapable.yukihookapi.hook.log.YLog
import com.kyant.taglib.TagLib
import java.io.File
import java.io.InputStream

/**
 * 读取 Mornye 正在播放的歌曲的歌词原文。
 *
 * 模块运行在 Mornye 进程内，所以能直接打开 Mornye 已有权限的 `content://` 文档。
 * 顺序与 Mornye 一致：歌曲文件内嵌歌词 → `.mlrc`（Mornye 自己的歌词文件）→ `.lrc`。
 */
internal class LyricFiles(private val context: Context) {

    class Raw(val embedded: String?, val mlrc: String?, val lrc: String?)

    private companion object {
        const val TAG = "LyricFiles"
        const val MAX_SIDECAR_BYTES = 8 * 1024 * 1024
        val LYRIC_KEY = Regex("^(SYNCED|UNSYNCED)?LYRICS(:.*)?$", RegexOption.IGNORE_CASE)
    }

    fun read(track: TrackInfo): Raw {
        val locations = listOfNotNull(track.resolvedSource, track.source)
            .filter { !it.startsWith("network://") }
            .distinct()
        val originals = listOfNotNull(track.source, track.resolvedSource)
            .filter { !it.startsWith("network://") }
            .distinct()

        val embedded = locations.firstNotNullOfOrNull { readEmbedded(it) }
        val mlrc = originals.firstNotNullOfOrNull { readSidecar(it, "mlrc") }
        val lrc = originals.firstNotNullOfOrNull { readSidecar(it, "lrc") }
        return Raw(embedded, mlrc, lrc)
    }

    // ---- 内嵌歌词 ----

    private fun openFd(location: String): ParcelFileDescriptor? = try {
        when {
            location.startsWith("content://") ->
                context.contentResolver.openFileDescriptor(Uri.parse(location), "r")

            location.startsWith("file://") ->
                Uri.parse(location).path?.let {
                    ParcelFileDescriptor.open(File(it), ParcelFileDescriptor.MODE_READ_ONLY)
                }

            location.startsWith("/") ->
                ParcelFileDescriptor.open(File(location), ParcelFileDescriptor.MODE_READ_ONLY)

            else -> null
        }
    } catch (e: Exception) {
        YLog.debug(tag = TAG, msg = "无法打开 $location: ${e.message}")
        null
    }

    private fun readEmbedded(location: String): String? = try {
        openFd(location)?.use { pfd ->
            val metadata = TagLib.getMetadata(pfd.dup().detachFd()) ?: return@use null
            pickLyrics(metadata.propertyMap.entries.map { it.key to it.value.firstOrNull() })
        }
    } catch (e: Throwable) {
        YLog.error(tag = TAG, msg = "TagLib 读取失败: $location", e = e)
        null
    }

    /** SYNCEDLYRICS 优先，其次 LYRICS / UNSYNCEDLYRICS；同级取内容最长的。 */
    private fun pickLyrics(properties: List<Pair<String, String?>>): String? {
        val candidates = properties
            .filter { (key, value) -> LYRIC_KEY.matches(key) && !value.isNullOrBlank() }
            .map { (key, value) -> key.uppercase() to value!! }
        if (candidates.isEmpty()) return null
        val timed = candidates.filter { (_, v) -> TIME_TAG.containsMatchIn(v) || v.contains("<tt") }
        val pool = timed.ifEmpty { candidates }
        return (pool.firstOrNull { (k, _) -> k.startsWith("SYNCED") } ?: pool.maxByOrNull { it.second.length })?.second
    }

    // ---- 旁路文件 ----

    private fun readSidecar(location: String, extension: String): String? = try {
        val stream: InputStream? = when {
            location.startsWith("content://") ->
                siblingUri(Uri.parse(location), extension)?.let { context.contentResolver.openInputStream(it) }

            location.startsWith("file://") ->
                Uri.parse(location).path?.let { File(swapExtension(it, extension)).takeIf(File::isFile)?.inputStream() }

            location.startsWith("/") ->
                File(swapExtension(location, extension)).takeIf(File::isFile)?.inputStream()

            else -> null
        }
        stream?.use { readCapped(it) }
    } catch (e: Exception) {
        YLog.debug(tag = TAG, msg = "没有 .$extension: ${e.message}")
        null
    }

    private fun readCapped(input: InputStream): String? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > MAX_SIDECAR_BYTES) return null
        }
        return String(out.toByteArray(), Charsets.UTF_8).removePrefix("\uFEFF").takeIf { it.isNotBlank() }
    }

    /** 同目录同名、扩展名不同的文档（需要 Mornye 已持有该目录树的权限）。 */
    private fun siblingUri(uri: Uri, extension: String): Uri? {
        if (!DocumentsContract.isDocumentUri(context, uri)) return null
        val siblingId = swapExtension(DocumentsContract.getDocumentId(uri), extension)
        return if (DocumentsContract.isTreeUri(uri)) {
            DocumentsContract.buildDocumentUriUsingTree(uri, siblingId)
        } else {
            DocumentsContract.buildDocumentUri(uri.authority, siblingId)
        }
    }

    private fun swapExtension(path: String, extension: String): String {
        val slash = maxOf(path.lastIndexOf('/'), path.lastIndexOf(':'))
        val dot = path.lastIndexOf('.')
        val base = if (dot > slash) path.substring(0, dot) else path
        return "$base.$extension"
    }

    private val TIME_TAG = Regex("""\[\d{1,3}:\d{1,2}""")
}
