/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package com.evergreenpro.mornyeprovider.xposed

import android.media.MediaMetadata

/** 从 Mornye 的 MediaSession 元数据取出的当前曲目。 */
data class TrackInfo(
    val id: String,
    val title: String?,
    val artist: String?,
    val durationMs: Long,
    /** 曲目的原始位置：绝对路径、`file://`、`content://`（SAF）或 `network://`。 */
    val source: String?,
    /** Mornye 为 SAF 歌曲准备的播放副本路径（可能为空）。 */
    val resolvedSource: String?,
) {
    /** 同一首歌的元数据重发（例如锁屏歌词改了标题）不应触发重新加载。 */
    val key: String get() = "$id|$source|$resolvedSource"

    companion object {
        fun from(metadata: MediaMetadata): TrackInfo? {
            val id = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
            if (id.isNullOrBlank()) return null
            return TrackInfo(
                id = id,
                title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
                source = metadata.getString(Constants.EXTRA_SOURCE)?.takeIf { it.isNotBlank() },
                resolvedSource = metadata.getString(Constants.EXTRA_RESOLVED_SOURCE)?.takeIf { it.isNotBlank() },
            )
        }
    }
}
