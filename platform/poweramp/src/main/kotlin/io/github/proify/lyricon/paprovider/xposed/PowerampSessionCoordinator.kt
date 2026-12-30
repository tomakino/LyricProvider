/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed

import io.github.proify.lyricon.lyric.model.Song
import java.util.concurrent.atomic.AtomicLong

/**
 * 抽象的 Lyricon 播放器下发接口，便于将 [PowerAmp] 的状态协调与启动回放逻辑独立进行单元测试。
 */
internal interface PowerampPlayerSink<P> {
    fun setDisplayTranslation(enabled: Boolean)
    fun setPlaybackState(state: P?)
    fun setSong(song: Song)
}

/**
 * 管理 Poweramp Hook 的核心状态协调逻辑：
 * - 启动阶段若 `MediaSession.setPlaybackState` 先于 `setupLyriconProvider` 到达，则在 `register()` 之前回放最新播放状态
 * - 通过 `dispatchLock -> stateLock` 严格锁序与单调版本号序列化播放器下发，避免并发 `setPlaybackState` 乱序或旧曲目协程覆盖新曲目
 * - 在后台粘性广播到达且播放未激活时挂起曲目 Intent，待播放激活后补发
 * - 原子协调本地歌词加载完成态与运行期开启云端搜索开关，消除竞态漏搜或重复触发
 */
internal class PowerampSessionCoordinator<P, I>(
    initialTranslationEnabled: Boolean,
    initialNetSearchEnabled: Boolean,
    private val isActivePlayback: (P?) -> Boolean
) {
    private val dispatchLock = Any()
    private val stateLock = Any()
    private val trackGeneration = AtomicLong(0L)

    private var sink: PowerampPlayerSink<P>? = null
    private var lastPlaybackState: P? = null
    private var playbackStateVersion: Long = 0L
    private var lastDispatchedPlaybackVersion: Long = 0L

    private var pendingTrackIntent: I? = null
    private var currentMetadata: TrackMetadata? = null
    private var currentTrackHasLyrics: Boolean = false
    private var localLoadFinishedForGeneration: Long = -1L
    private var netSearchInFlightForGeneration: Long = -1L

    @Volatile
    var translationEnabled: Boolean = initialTranslationEnabled
        private set

    @Volatile
    var netSearchEnabled: Boolean = initialNetSearchEnabled
        private set

    /**
     * 绑定新创建的 [PowerampPlayerSink]，应用初始配置、回放启动前已缓存的播放状态，并执行注册。
     * 若已有绑定实例则返回 `false`。
     */
    fun attachProvider(
        newSink: PowerampPlayerSink<P>,
        initialTranslationEnabled: Boolean,
        initialNetSearchEnabled: Boolean,
        registerProvider: () -> Unit
    ): Boolean {
        synchronized(dispatchLock) {
            val initialState: P?
            synchronized(stateLock) {
                if (sink != null) return false
                translationEnabled = initialTranslationEnabled
                netSearchEnabled = initialNetSearchEnabled
                initialState = lastPlaybackState
                lastDispatchedPlaybackVersion = playbackStateVersion
                sink = newSink
            }
            newSink.setDisplayTranslation(initialTranslationEnabled)
            if (initialState != null) {
                newSink.setPlaybackState(initialState)
            }
            registerProvider()
            return true
        }
    }

    /**
     * 记录最新播放状态并按版本号序列化下发至已绑定的播放器；
     * 若播放刚变为激活态且存在挂起的粘性曲目 Intent，则返回该 Intent 供调用方立即处理。
     */
    fun onPlaybackStateChanged(state: P?): I? {
        val pending: I?
        synchronized(stateLock) {
            lastPlaybackState = state
            playbackStateVersion++
            pending = if (isActivePlayback(state)) {
                pendingTrackIntent?.also { pendingTrackIntent = null }
            } else {
                null
            }
        }
        synchronized(dispatchLock) {
            val toDispatch = synchronized(stateLock) {
                val activeSink = sink ?: return@synchronized null
                if (lastDispatchedPlaybackVersion == playbackStateVersion) {
                    return@synchronized null
                }
                lastDispatchedPlaybackVersion = playbackStateVersion
                activeSink to lastPlaybackState
            }
            toDispatch?.let { (activeSink, latestState) ->
                activeSink.setPlaybackState(latestState)
            }
        }
        return pending
    }

    /**
     * 决定是否立即处理收到的 `TRACK_CHANGED` 广播；
     * 若为初始粘性广播且当前播放未激活，则复制并暂存 Intent 返回 `false`。
     */
    fun onTrackBroadcast(intent: I, isSticky: Boolean, copyIntent: (I) -> I): Boolean {
        return synchronized(stateLock) {
            if (isSticky && !isActivePlayback(lastPlaybackState)) {
                pendingTrackIntent = copyIntent(intent)
                false
            } else {
                pendingTrackIntent = null
                true
            }
        }
    }

    /**
     * 开始处理一次曲目切换；若与当前曲目完全相同返回 `null`，否则递增并返回新的 generation。
     */
    fun beginTrackChange(metadata: TrackMetadata): Long? {
        return synchronized(stateLock) {
            if (currentMetadata == metadata) return null
            currentMetadata = metadata
            currentTrackHasLyrics = false
            localLoadFinishedForGeneration = -1L
            netSearchInFlightForGeneration = -1L
            trackGeneration.incrementAndGet()
        }
    }

    fun isCurrentGeneration(generation: Long): Boolean = trackGeneration.get() == generation

    /**
     * 在 `dispatchLock` 保护下验证 generation 后下发曲目，防止旧曲目异步任务覆盖新曲目。
     */
    fun dispatchSong(song: Song, generation: Long): Boolean {
        synchronized(dispatchLock) {
            val activeSink = synchronized(stateLock) {
                if (trackGeneration.get() != generation) return false
                sink
            } ?: return false
            activeSink.setSong(song)
            return true
        }
    }

    /**
     * 标记本地歌词加载阶段完成。
     * @return 当本地无歌词、当前开启云端搜索且尚未在搜索同一代曲目时返回 `true`（并原子占位）。
     */
    fun onLocalLyricsResolved(generation: Long, hasLyrics: Boolean): Boolean {
        return synchronized(stateLock) {
            if (trackGeneration.get() != generation) return false
            localLoadFinishedForGeneration = generation
            if (hasLyrics) {
                currentTrackHasLyrics = true
                return false
            }
            if (!netSearchEnabled || netSearchInFlightForGeneration == generation) {
                return false
            }
            netSearchInFlightForGeneration = generation
            true
        }
    }

    /**
     * 标记云端搜索阶段结束并释放占位；
     * @return 当 `hasLyrics == true` 且仍为当前 generation 时返回 `true`。
     */
    fun onNetSearchFinished(generation: Long, hasLyrics: Boolean): Boolean {
        return synchronized(stateLock) {
            if (netSearchInFlightForGeneration == generation) {
                netSearchInFlightForGeneration = -1L
            }
            if (trackGeneration.get() != generation) return false
            if (hasLyrics) {
                currentTrackHasLyrics = true
                true
            } else {
                false
            }
        }
    }

    fun updateTranslationEnabled(enabled: Boolean) {
        synchronized(dispatchLock) {
            val activeSink = synchronized(stateLock) {
                translationEnabled = enabled
                sink
            }
            activeSink?.setDisplayTranslation(enabled)
        }
    }

    /**
     * 更新云端搜索开关。若开启时当前曲目已完成本地读取且无本地歌词、且尚未处于云端搜索中，
     * 则原子占位并返回 `(metadata, generation)` 供调用方立即触发云端搜索。
     */
    fun updateNetSearchEnabled(enabled: Boolean): Pair<TrackMetadata, Long>? {
        return synchronized(stateLock) {
            netSearchEnabled = enabled
            if (!enabled) return null
            val active = currentMetadata ?: return null
            val generation = trackGeneration.get()
            if (currentTrackHasLyrics) return null
            if (localLoadFinishedForGeneration != generation) return null
            if (netSearchInFlightForGeneration == generation) return null
            netSearchInFlightForGeneration = generation
            active to generation
        }
    }

    fun applySettings(translation: Boolean, netSearch: Boolean): Pair<TrackMetadata, Long>? {
        updateTranslationEnabled(translation)
        return updateNetSearchEnabled(netSearch)
    }

    /**
     * 释放所有协调状态与绑定引用；等待在途下发完成后再返回，确保后续不再向已销毁的 Provider 下发。
     */
    fun release(): PowerampPlayerSink<P>? {
        synchronized(dispatchLock) {
            synchronized(stateLock) {
                trackGeneration.incrementAndGet()
                pendingTrackIntent = null
                currentMetadata = null
                currentTrackHasLyrics = false
                localLoadFinishedForGeneration = -1L
                netSearchInFlightForGeneration = -1L
                lastPlaybackState = null
                playbackStateVersion = 0L
                lastDispatchedPlaybackVersion = 0L
                val previous = sink
                sink = null
                return previous
            }
        }
    }
}
