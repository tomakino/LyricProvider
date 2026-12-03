/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.qmprovider.xposed

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.util.Log
import androidx.core.content.ContextCompat
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClassOrNull
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.lyric.model.lyricMetadataOf
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import io.github.proify.lyricon.provider.ProviderLogo
import io.github.proify.qrckit.parser.QrcLyricResponse

object QQMusic : YukiBaseHooker() {

    const val TAG = "QQMusicProvider"

    private const val PKG_MAIN = "com.tencent.qqmusic"
    private const val PKG_PLAYER_SERVICE = "com.tencent.qqmusic:QQPlayerService"

    private const val ACTION_LYRIC_SETTINGS_CHANGED =
        "io.github.proify.lyricon.ACTION_SETTINGS_CHANGED"
    private const val PREF_NAME_QQMUSIC = QQMusicPreferenceSupport.PREF_NAME_QQMUSIC
    private const val KEY_DISPLAY_TRANS = QQMusicPreferenceSupport.KEY_DISPLAY_TRANS
    private const val KEY_DISPLAY_ROMA = QQMusicPreferenceSupport.KEY_DISPLAY_ROMA
    private const val MMKV_MULTI_PROCESS_MODE = 2

    private val mainProcessHook by lazy { MainProcessHook() }
    private val playerProcessHook by lazy { PlayerProcessHook() }

    override fun onHook() {
        val loader = hostClassLoader ?: return
        when (processName) {
            PKG_MAIN -> mainProcessHook.hook(loader)
            PKG_PLAYER_SERVICE -> playerProcessHook.hook(loader)
        }
    }

    /**
     * 同时监听传统 SharedPreferences 与新版 MMKV（`MMKVSpProxy`）布尔写入，
     * 通过去重器避免双写触发重复回调。
     */
    private fun hookPreferenceWrites(
        loader: ClassLoader,
        dedup: QQMusicPreferenceSupport.PreferenceChangeDeduplicator,
        onChanged: (key: String, value: Boolean) -> Unit
    ) {
        val spEditorClass = runCatching {
            $$"android.app.SharedPreferencesImpl$EditorImpl".toClassOrNull(loader)
        }.getOrNull()
        if (spEditorClass != null) {
            runCatching {
                spEditorClass.resolve()
                    .firstMethod {
                        name = "putBoolean"
                        parameters(String::class.java, Boolean::class.java)
                    }.hook {
                        after {
                            val rawKey = args[0] as? String
                            val value = args[1] as? Boolean ?: return@after
                            val key = QQMusicPreferenceSupport.normalizeKey(rawKey) ?: return@after
                            if (dedup.shouldDispatch(key, value)) {
                                onChanged(key, value)
                            }
                        }
                    }
            }.onFailure { e ->
                YLog.debug(tag = TAG, msg = "SharedPreferences putBoolean hook skipped: ${e.message}")
            }
        }

        val mmkvClass = runCatching {
            "com.tencent.mmkv.MMKV".toClassOrNull(loader)
        }.getOrNull()
        if (mmkvClass != null) {
            runCatching {
                mmkvClass.resolve()
                    .firstMethod {
                        name = "putBoolean"
                        parameters(String::class.java, Boolean::class.java)
                    }.hook {
                        after {
                            val rawKey = args[0] as? String
                            val value = args[1] as? Boolean ?: return@after
                            val key = QQMusicPreferenceSupport.normalizeKey(rawKey) ?: return@after
                            if (dedup.shouldDispatch(key, value)) {
                                onChanged(key, value)
                            }
                        }
                    }
            }.onFailure { e ->
                YLog.debug(tag = TAG, msg = "MMKV putBoolean hook skipped: ${e.message}")
            }
        }
    }

    private fun readMmkvBoolean(loader: ClassLoader?, key: String): Boolean? {
        if (loader == null) return null
        return runCatching {
            val mmkvClass = loader.loadClass("com.tencent.mmkv.MMKV")
            val mmkvWithId = mmkvClass.getMethod(
                "mmkvWithID",
                String::class.java,
                Int::class.javaPrimitiveType
            )
            val instance = mmkvWithId.invoke(null, PREF_NAME_QQMUSIC, MMKV_MULTI_PROCESS_MODE)
                ?: return null
            val containsKey = mmkvClass.getMethod("containsKey", String::class.java)
            val decodeBool = mmkvClass.getMethod(
                "decodeBool",
                String::class.java,
                Boolean::class.javaPrimitiveType
            )
            val mmkvKey = "$key${QQMusicPreferenceSupport.MMKV_BOOL_SUFFIX}"
            when {
                containsKey.invoke(instance, mmkvKey) as? Boolean == true ->
                    decodeBool.invoke(instance, mmkvKey, false) as? Boolean
                containsKey.invoke(instance, key) as? Boolean == true ->
                    decodeBool.invoke(instance, key, false) as? Boolean
                else -> null
            }
        }.getOrNull()
    }

    /**
     * 处理主进程逻辑：监听 QQ 音乐内部设置变更并广播
     */
    private class MainProcessHook {
        private val dedup = QQMusicPreferenceSupport.PreferenceChangeDeduplicator()

        fun hook(loader: ClassLoader) {
            YLog.debug("Hooking Main Process: SharedPreferences & MMKV interceptor")
            hookPreferenceWrites(loader, dedup) { key, value ->
                val intent = Intent(ACTION_LYRIC_SETTINGS_CHANGED).apply {
                    putExtra("setting_key", key)
                    putExtra("setting_value", value)
                    setPackage(hostApplication?.packageName)
                }
                hostApplication?.sendBroadcast(intent)
                Log.d(TAG, "Settings changed in main process: $key -> $value")
            }
        }
    }

    private class PlayerProcessHook : DownloadCallback {
        private var lyriconProvider: LyriconProvider? = null
        private var currentMediaId: String? = null
        private val dedup = QQMusicPreferenceSupport.PreferenceChangeDeduplicator()

        fun hook(loader: ClassLoader) {
            YLog.debug(tag = TAG, msg = "Hooking Player Process: MediaSession & Lyricon Provider")

            registerAppLifecycle(true) {
                onCreate {
                    DiskSongCache.initialize(this)
                    setupLyriconProvider(this)
                    registerSettingsReceiver(this)
                }
            }

            hookPreferenceWrites(loader, dedup) { key, value ->
                applyDisplaySetting(key, value)
            }

            "android.media.session.MediaSession".toClassOrNull(loader)
                ?.resolve()?.apply {
                    firstMethod {
                        name = "setPlaybackState"
                        parameters(PlaybackState::class.java)
                    }.hook {
                        after {
                            val state = (args[0] as? PlaybackState)
                            lyriconProvider?.player?.setPlaybackState(state)
                        }
                    }

                    // 监听歌曲切歌
                    firstMethod {
                        name = "setMetadata"
                        parameters(MediaMetadata::class.java)
                    }.hook {
                        after {
                            val metadata = args[0] as? MediaMetadata ?: return@after
                            val mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
                                ?: return@after

                            if (mediaId.isBlank() || mediaId == currentMediaId) return@after

                            currentMediaId = mediaId
                            MediaMetadataCache.save(metadata)
                            refreshActiveSong()
                        }
                    }
                }
        }

        private fun applyDisplaySetting(key: String, value: Boolean) {
            dedup.recordObserved(key, value)
            when (key) {
                KEY_DISPLAY_TRANS -> lyriconProvider?.player?.setDisplayTranslation(value)
                KEY_DISPLAY_ROMA -> lyriconProvider?.player?.setDisplayRoma(value)
            }
        }

        private fun registerSettingsReceiver(application: Application) {
            val filter = IntentFilter(ACTION_LYRIC_SETTINGS_CHANGED)

            ContextCompat.registerReceiver(application, object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val key = intent?.getStringExtra("setting_key") ?: return
                    val value = intent.getBooleanExtra("setting_value", false)
                    applyDisplaySetting(key, value)
                }
            }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }

        private fun setupLyriconProvider(application: Application) {
            val provider = LyriconFactory.createProvider(
                context = application,
                providerPackageName = Constants.PROVIDER_PACKAGE_NAME,
                playerPackageName = PKG_MAIN,
                logo = ProviderLogo.fromSvg(Constants.ICON)
            )

            // 初始化显示设置（兼容传统 XML SP、MMKVSpProxy 及未显式落盘时的 QQ 音乐默认值）
            val prefs = runCatching {
                application.getSharedPreferences(PREF_NAME_QQMUSIC, Context.MODE_PRIVATE)
            }.getOrNull()
            val isDisplayTranslation = resolveInitialBoolean(
                prefs = prefs,
                loader = hostClassLoader ?: application.classLoader,
                key = KEY_DISPLAY_TRANS,
                defaultValue = QQMusicPreferenceSupport.DEFAULT_DISPLAY_TRANS
            )
            val isDisplayRoma = resolveInitialBoolean(
                prefs = prefs,
                loader = hostClassLoader ?: application.classLoader,
                key = KEY_DISPLAY_ROMA,
                defaultValue = QQMusicPreferenceSupport.DEFAULT_DISPLAY_ROMA
            )

            dedup.recordObserved(KEY_DISPLAY_TRANS, isDisplayTranslation)
            dedup.recordObserved(KEY_DISPLAY_ROMA, isDisplayRoma)

            provider.player.apply {
                setDisplayTranslation(isDisplayTranslation)
                setDisplayRoma(isDisplayRoma)
                YLog.debug(
                    tag = TAG,
                    msg = "Initial display settings: trans -> $isDisplayTranslation, roma -> $isDisplayRoma"
                )
            }

            provider.register()
            this.lyriconProvider = provider
        }

        private fun resolveInitialBoolean(
            prefs: android.content.SharedPreferences?,
            loader: ClassLoader?,
            key: String,
            defaultValue: Boolean
        ): Boolean {
            val fromPrefs = runCatching {
                if (prefs != null && prefs.contains(key)) {
                    prefs.getBoolean(key, defaultValue)
                } else {
                    null
                }
            }.getOrNull()
            return fromPrefs ?: readMmkvBoolean(loader, key) ?: defaultValue
        }

        // --- 歌曲数据处理 ---

        private fun refreshActiveSong() {
            val mediaId = currentMediaId ?: return

            if (DiskSongCache.isCached(mediaId)) {
                updateLyriconSong(DiskSongCache.get(mediaId))
            } else {
                updateSongWithPlaceholder(mediaId)
            }

            DownloadManager.download(mediaId, this)
        }

        private fun updateSongWithPlaceholder(mediaId: String) {
            val metadata = MediaMetadataCache.get(mediaId)

            updateLyriconSong(
                Song(
                    id = mediaId,
                    name = metadata?.title,
                    artist = metadata?.artist,
                    metadata = lyricMetadataOf("placeholder" to "true")
                )
            )
        }

        private fun updateLyriconSong(song: Song?) {
            lyriconProvider?.player?.setSong(song)
        }

        override fun onDownloadFinished(response: QrcLyricResponse) {
            val song = response.toLyriconSong()
            DiskSongCache.put(song)

            if (response.musicId == currentMediaId) {
                updateLyriconSong(song)
            }
        }

        override fun onDownloadFailed(id: String, e: Exception) {
            YLog.error(tag = TAG, msg = "Lyric download failed for $id", e = e)
        }

        private fun QrcLyricResponse.toLyriconSong(): Song {
            val cachedMetadata = MediaMetadataCache.get(musicId)
            val lyrics = parsedLyric.richLyricLines.removeInvalidTranslation()
            return Song(
                id = musicId,
                name = cachedMetadata?.title,
                artist = cachedMetadata?.artist,
                duration = cachedMetadata?.duration ?: 0,
                lyrics = lyrics
            )
        }

        fun List<RichLyricLine>.removeInvalidTranslation() = apply {
            forEach { if (it.translation?.trim() == "//") it.translation = null }
        }
    }
}