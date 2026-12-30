/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package com.evergreenpro.mornyeprovider.xposed

import android.content.Context
import android.media.MediaMetadata
import android.media.session.PlaybackState
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.extension.classOf
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClass
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import io.github.proify.lyricon.provider.ProviderLogo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Mornye（Flutter 播放器）的 Lyricon 适配。
 *
 * Mornye 的歌词逻辑在 Dart 里，无法直接 hook；但它通过 audio_service 把歌曲路径放进了
 * 系统 MediaSession 的元数据（`source`），所以这里：
 * 1. hook `MediaSession.setMetadata / setPlaybackState` 拿到当前曲目与播放进度；
 * 2. 在 Mornye 进程内直接读歌曲里的歌词（以及 `.mlrc` / `.lrc`）；
 * 3. 有罗马音就用罗马音替换原文，再交给 Lyricon。
 */
class MornyeHooker : YukiBaseHooker() {

    private companion object {
        const val TAG = "MornyeHooker"
    }

    private var provider: LyriconProvider? = null
    private var loader: MornyeSongLoader? = null
    private var loadJob: Job? = null
    private var currentKey: String? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onHook() {
        registerAppLifecycle(true) {
            onCreate { initProvider(this) }
            onTerminate {
                provider?.unregister()
                scope.cancel()
            }
        }
        hookMediaSession()
    }

    private fun initProvider(context: Context) {
        loader = MornyeSongLoader(context)
        provider = LyriconFactory.createProvider(
            context = context,
            providerPackageName = Constants.PROVIDER_PACKAGE_NAME,
            playerPackageName = context.packageName,
            logo = ProviderLogo.fromSvg(Constants.ICON)
        ).apply {
            player.setDisplayTranslation(true)
            register()
        }
        YLog.debug(tag = TAG, msg = "Provider 初始化完成: ${context.packageName}")
    }

    private fun hookMediaSession() {
        "android.media.session.MediaSession".toClass().resolve().apply {
            firstMethod {
                name = "setPlaybackState"
                parameters(classOf<PlaybackState>())
            }.hook {
                after {
                    val state = args[0] as? PlaybackState ?: return@after
                    provider?.player?.setPlaybackState(state)
                }
            }

            firstMethod {
                name = "setMetadata"
                parameters("android.media.MediaMetadata")
            }.hook {
                after {
                    val metadata = args[0] as? MediaMetadata ?: return@after
                    onMetadata(metadata)
                }
            }
        }
    }

    private fun onMetadata(metadata: MediaMetadata) {
        val track = TrackInfo.from(metadata) ?: return
        if (track.key == currentKey) return
        currentKey = track.key

        YLog.debug(tag = TAG, msg = "曲目变更: ${track.title} - ${track.artist} (${track.source})")

        // 先放一个没有歌词的占位，立刻清掉上一首的歌词
        provider?.player?.setSong(Song(id = track.id, name = track.title, artist = track.artist, duration = track.durationMs))

        val songLoader = loader ?: return
        loadJob?.cancel()
        loadJob = scope.launch {
            val song = songLoader.load(track)
            // 加载期间已经切歌就丢弃
            if (currentKey == track.key) provider?.player?.setSong(song)
        }
    }
}
