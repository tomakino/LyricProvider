/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.qmprovider.xposed

import java.util.concurrent.ConcurrentHashMap

/**
 * QQ 音乐翻译/罗马音显示开关兼容层。
 *
 * 老版本直接写入 `qqmusicplayer.xml`（键名为 `showtranslyric` / `showromalyric`），
 * 新版本（如 20.9.5.8）经 `MMKVSpProxy` 迁移至 MMKV，并以
 * `<key>@QMusicSPMMKV@BOOLEAN` 形式写入 `com.tencent.mmkv.MMKV`。
 */
internal object QQMusicPreferenceSupport {
    const val PREF_NAME_QQMUSIC = "qqmusicplayer"
    const val KEY_DISPLAY_TRANS = "showtranslyric"
    const val KEY_DISPLAY_ROMA = "showromalyric"
    const val MMKV_BOOL_SUFFIX = "@QMusicSPMMKV@BOOLEAN"

    // 对齐 QQ 音乐 20.9.5.8 (`servicenew/m.a0()` / `m.Z()`) 默认开关状态
    const val DEFAULT_DISPLAY_TRANS = true
    const val DEFAULT_DISPLAY_ROMA = false

    fun normalizeKey(rawKey: String?): String? {
        if (rawKey.isNullOrEmpty()) return null
        return when {
            rawKey == KEY_DISPLAY_TRANS || rawKey.startsWith("$KEY_DISPLAY_TRANS@") -> KEY_DISPLAY_TRANS
            rawKey == KEY_DISPLAY_ROMA || rawKey.startsWith("$KEY_DISPLAY_ROMA@") -> KEY_DISPLAY_ROMA
            else -> null
        }
    }

    /**
     * 抑制 `MMKVSpProxy` 开启双写时 MMKV 与 XML SP 连续触发造成的重复广播或重复下发。
     */
    class PreferenceChangeDeduplicator {
        private val lastValues = ConcurrentHashMap<String, Boolean>()

        fun shouldDispatch(key: String, value: Boolean): Boolean {
            val previous = lastValues.put(key, value)
            return previous != value
        }

        fun recordObserved(key: String, value: Boolean) {
            lastValues[key] = value
        }
    }
}
