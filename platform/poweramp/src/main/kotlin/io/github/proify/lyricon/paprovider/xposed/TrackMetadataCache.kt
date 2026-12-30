/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed

import android.content.Intent
import android.os.Bundle

object TrackMetadataCache {
    private const val MAX_CACHE_SIZE = 32
    private const val EXTRA_TRACK = "track"

    private val map = object : LinkedHashMap<String, TrackMetadata>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackMetadata>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }

    /**
     * 从 Poweramp `TRACK_CHANGED` 广播中提取并缓存曲目元数据。
     * 优先读取标准 `track` Bundle，缺失时回退至顶层 extras。
     */
    fun saveFromIntent(intent: Intent): TrackMetadata? {
        @Suppress("DEPRECATION")
        val bundle = intent.getBundleExtra(EXTRA_TRACK) ?: intent.extras ?: return null
        return save(bundle)
    }

    fun save(metadata: Bundle): TrackMetadata? {
        val data = parseTrackMetadata { key -> metadata.rawValue(key) } ?: return null
        synchronized(map) {
            map[data.id] = data
        }
        return data
    }

    fun get(id: String): TrackMetadata? = synchronized(map) { map[id] }

    fun clear() = synchronized(map) { map.clear() }
}

internal fun parseTrackMetadata(getter: (String) -> Any?): TrackMetadata? {
    val realId = bundleLong(getter("realId"), -1L)
    val id = bundleLong(getter("id"), -1L)
    // Poweramp 数据库曲目 ID 恒为正整数；0 (NO_ID) / -2 (RAW_TRACK_ID) 等哨兵值不具备跨文件唯一性
    val resolvedId = when {
        realId > 0L -> realId
        id > 0L -> id
        else -> -1L
    }

    val title = (getter("title") as? CharSequence)?.toString()
    val artist = (getter("artist") as? CharSequence)?.toString()
    val album = (getter("album") as? CharSequence)?.toString()
    val path = (getter("path") as? CharSequence)?.toString()

    // Poweramp 在不同版本下 durMs 可能是 Int（官方 PowerampAPI.Track.DURATION_MS 为 int），
    // 直接 Bundle.getLong("durMs") 会触发类型不匹配并返回 0。
    val durationMs = bundleLong(getter("durMs"), 0L).let { ms ->
        if (ms > 0L) ms else (bundleLong(getter("dur"), 0L).coerceAtLeast(0L) * 1000L)
    }

    if (resolvedId <= 0L && path.isNullOrBlank() && title.isNullOrBlank()) {
        return null
    }

    val stableId = when {
        resolvedId > 0L -> resolvedId.toString()
        !path.isNullOrBlank() -> path
        else -> "${title.orEmpty()}|${artist.orEmpty()}|${album.orEmpty()}"
    }

    return TrackMetadata(
        id = stableId,
        title = title,
        artist = artist,
        album = album,
        duration = durationMs,
        path = path
    )
}

internal fun bundleLong(value: Any?, fallback: Long): Long = when (value) {
    is Number -> value.toLong()
    is String -> value.trim().toLongOrNull() ?: fallback
    else -> fallback
}

@Suppress("DEPRECATION")
private fun Bundle.rawValue(key: String): Any? = get(key)

data class TrackMetadata(
    val id: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val duration: Long,
    val path: String?,
)
