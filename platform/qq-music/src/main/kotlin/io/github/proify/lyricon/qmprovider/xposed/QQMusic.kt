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
import com.highcapable.yukihookapi.extension.kavaref.toClass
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
    private const val ACTION_QUERY_SETTINGS =
        "io.github.proify.lyricon.ACTION_QUERY_SETTINGS"
    private const val PREF_NAME_QQMUSIC = "qqmusicplayer"
    private const val KEY_DISPLAY_TRANS = "showtranslyric"
    private const val KEY_DISPLAY_ROMA = "showromalyric"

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
     * 处理主进程逻辑：监听 QQ 音乐内部设置变更并广播；同时承担「读取默认显示设置」的职责。
     *
     * 为什么读取要放在主进程：QQ 音乐的 `qqmusicplayer` 偏好由 `MMKVSpProxy` 托管，
     * 其 `getInt/getBoolean` 在 MMKV 缺键时会回落到系统 SharedPreferences 并把值写回。
     * 如果 provider 在播放器进程（`com.tencent.qqmusic:QQPlayerService`）用 MODE_PRIVATE
     * 抢先打开同一个文件，框架会在该进程缓存一份 `SharedPreferencesImpl`，
     * 之后主进程写入的新值会被播放器进程的陈旧缓存覆盖 —— 表现为设置页勾选不生效、
     * 重启后音质回滚（Issue #153）。主进程是这些偏好的真正所有者，在主进程读不会引入
     * 这份跨进程陈旧缓存。
     */
    private class MainProcessHook {
        fun hook(loader: ClassLoader) {
            YLog.debug("Hooking Main Process: SharedPreferences interceptor")

            $$"android.app.SharedPreferencesImpl$EditorImpl".toClass(loader)
                .resolve()
                .firstMethod {
                    name = "putBoolean"
                    parameters(String::class.java, Boolean::class.java)
                }.hook {
                    after {
                        val key = args[0] as String
                        val value = args[1] as Boolean

                        if (key == KEY_DISPLAY_TRANS || key == KEY_DISPLAY_ROMA) {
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

            // 播放器进程启动后会发 ACTION_QUERY_SETTINGS 索取当前值，这里读到再回播，
            // 这样播放器进程永远不需要自己打开 qqmusicplayer 偏好文件。
            ContextCompat.registerReceiver(
                hostApplication ?: return,
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        val ctx = context ?: return
                        val prefs = ctx.getSharedPreferences(
                            PREF_NAME_QQMUSIC,
                            Context.MODE_PRIVATE
                        )
                        for (key in arrayOf(KEY_DISPLAY_TRANS, KEY_DISPLAY_ROMA)) {
                            ctx.sendBroadcast(
                                Intent(ACTION_LYRIC_SETTINGS_CHANGED).apply {
                                    putExtra("setting_key", key)
                                    putExtra("setting_value", prefs.getBoolean(key, false))
                                    setPackage(ctx.packageName)
                                }
                            )
                        }
                    }
                },
                IntentFilter(ACTION_QUERY_SETTINGS),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private class PlayerProcessHook : DownloadCallback {
        private var lyriconProvider: LyriconProvider? = null
        private var currentMediaId: String? = null

        fun hook(loader: ClassLoader) {
            YLog.debug(tag = TAG, msg = "Hooking Player Process: MediaSession & Lyricon Provider")

            registerAppLifecycle(true) {
                onCreate {
                    DiskSongCache.initialize(this)
                    setupLyriconProvider(this)
                    registerSettingsReceiver(this)
                }
            }

            "android.media.session.MediaSession".toClass(loader)
                .resolve().apply {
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

        private fun registerSettingsReceiver(application: Application) {
            val filter = IntentFilter(ACTION_LYRIC_SETTINGS_CHANGED)

            ContextCompat.registerReceiver(application, object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val key = intent?.getStringExtra("setting_key") ?: return
                    val value = intent.getBooleanExtra("setting_value", false)

                    when (key) {
                        KEY_DISPLAY_TRANS -> lyriconProvider?.player?.setDisplayTranslation(value)
                        KEY_DISPLAY_ROMA -> lyriconProvider?.player?.setDisplayRoma(value)
                    }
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

            // 注意：不要在这里 getSharedPreferences(PREF_NAME_QQMUSIC)。
            // 播放器进程一旦打开该文件，框架会在本进程缓存一份 SharedPreferencesImpl，
            // 导致主进程对 qqmusicplayer 的写入被本进程的陈旧缓存覆盖
            // （音质设置页勾选不生效 / 重启后回滚，Issue #153）。
            // 初始显示设置改为向主进程索取，见 MainProcessHook 里的 ACTION_QUERY_SETTINGS 处理。
            provider.register()
            this.lyriconProvider = provider

            application.sendBroadcast(
                Intent(ACTION_QUERY_SETTINGS).apply {
                    setPackage(application.packageName)
                }
            )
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