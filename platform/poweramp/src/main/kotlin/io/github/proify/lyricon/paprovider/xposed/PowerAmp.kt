/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.session.PlaybackState
import androidx.core.content.ContextCompat
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.extension.classOf
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClass
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.paprovider.bridge.BridgeConstants
import io.github.proify.lyricon.paprovider.bridge.Configs
import io.github.proify.lyricon.paprovider.xposed.util.PowerampLyricExtractor
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import io.github.proify.lyricon.provider.ProviderLogo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

object PowerAmp : YukiBaseHooker() {
    private const val TAG = "PowerAmpProvider"
    private const val ACTION_TRACK_CHANGED = "com.maxmpz.audioplayer.TRACK_CHANGED"

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val initLock = Any()
    private val jobLock = Any()

    private val coordinator = PowerampSessionCoordinator<PlaybackState, Intent>(
        initialTranslationEnabled = Configs.ENABLE_TRANSLATION.value,
        initialNetSearchEnabled = Configs.ENABLE_NET_SEARCH.value,
        isActivePlayback = { state -> state != null && isActivePlaybackState(state.state) }
    )

    @Volatile
    private var hostContextRef: WeakReference<Context>? = null

    @Volatile
    private var provider: LyriconProvider? = null
    private var trackReceiver: BroadcastReceiver? = null
    private var trackLoadJob: Job? = null
    private var dataChannelInitialized: Boolean = false

    override fun onHook() {
        withApplicationReady { application ->
            initializeIfNeeded(application)
        }
        registerAppLifecycle(true) {
            onTerminate { release() }
        }
        hookMediaSession()
    }

    private fun initializeIfNeeded(application: Context) {
        synchronized(initLock) {
            if (provider != null) return
            hostContextRef = WeakReference(application)
            provider = setupLyriconProvider(application)
            if (!dataChannelInitialized) {
                initDataChannel()
                dataChannelInitialized = true
            }
            setupBroadcastReceiver(application)
        }
    }

    private fun initDataChannel() {
        dataChannel.wait(BridgeConstants.CHANNEL_ENABLE_TRANSLATION) { enabled ->
            YLog.info(tag = TAG, msg = "Translation setting updated via channel: $enabled")
            coordinator.updateTranslationEnabled(enabled)
        }
        dataChannel.wait(BridgeConstants.CHANNEL_ENABLE_NET_SEARCH) { enabled ->
            YLog.info(tag = TAG, msg = "Net search setting updated via channel: $enabled")
            coordinator.updateNetSearchEnabled(enabled)?.let { (metadata, generation) ->
                launchNetSearch(metadata, generation)
            }
        }
        dataChannel.wait(key = BridgeConstants.ACTION_SETTING_CHANGED) {
            YLog.info(tag = TAG, msg = "Settings changed signal received")
            val (translation, netSearch) = readSettingsFromPreferences()
            coordinator.applySettings(translation, netSearch)?.let { (metadata, generation) ->
                launchNetSearch(metadata, generation)
            }
        }
    }

    private fun setupLyriconProvider(context: Context): LyriconProvider {
        val (translationEnabled, netSearchEnabled) = readSettingsFromPreferences()
        val created = LyriconFactory.createProvider(
            context = context,
            providerPackageName = Constants.PROVIDER_PACKAGE_NAME,
            playerPackageName = context.packageName,
            logo = ProviderLogo.fromSvg(Constants.ICON),
            processName = processName
        )
        val sink = object : PowerampPlayerSink<PlaybackState> {
            override fun setDisplayTranslation(enabled: Boolean) {
                created.player.setDisplayTranslation(enabled)
            }

            override fun setPlaybackState(state: PlaybackState?) {
                created.player.setPlaybackState(state)
            }

            override fun setSong(song: Song) {
                created.player.setSong(song)
            }
        }
        coordinator.attachProvider(
            newSink = sink,
            initialTranslationEnabled = translationEnabled,
            initialNetSearchEnabled = netSearchEnabled
        ) {
            created.register()
        }
        YLog.debug(
            tag = TAG,
            msg = "LyriconProvider initialized: translationEnabled=$translationEnabled, netSearchEnabled=$netSearchEnabled"
        )
        return created
    }

    private fun readSettingsFromPreferences(): Pair<Boolean, Boolean> {
        val translation = runCatching {
            preferences.get(Configs.ENABLE_TRANSLATION)
        }.getOrDefault(Configs.ENABLE_TRANSLATION.value)
        val netSearch = runCatching {
            preferences.get(Configs.ENABLE_NET_SEARCH)
        }.getOrDefault(Configs.ENABLE_NET_SEARCH.value)
        return translation to netSearch
    }

    private fun setupBroadcastReceiver(context: Context) {
        val filter = IntentFilter(ACTION_TRACK_CHANGED)
        trackReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != ACTION_TRACK_CHANGED) return

                val shouldHandle = coordinator.onTrackBroadcast(
                    intent = intent,
                    isSticky = isInitialStickyBroadcast,
                    copyIntent = { Intent(it) }
                )
                if (!shouldHandle) {
                    YLog.debug(tag = TAG, msg = "Sticky broadcast deferred while playback is inactive")
                    return
                }
                handleTrackChange(intent)
            }
        }.also {
            ContextCompat.registerReceiver(context, it, filter, ContextCompat.RECEIVER_EXPORTED)
        }
    }

    private fun hookMediaSession() {
        "android.media.session.MediaSession".toClass()
            .resolve()
            .apply {
                firstMethod {
                    name = "setPlaybackState"
                    parameters(classOf<PlaybackState>())
                }.hook {
                    after {
                        val state = firstArg().getOrNull<PlaybackState>()
                        val pending = coordinator.onPlaybackStateChanged(state)

                        if (pending != null) {
                            YLog.debug(
                                tag = TAG,
                                msg = "Playback became active, processing deferred sticky track intent"
                            )
                            handleTrackChange(pending)
                        }
                    }
                }
            }
    }

    /**
     * 处理轨道变化逻辑。
     */
    private fun handleTrackChange(intent: Intent) {
        val metadata = TrackMetadataCache.saveFromIntent(intent) ?: return
        val generation = coordinator.beginTrackChange(metadata) ?: return
        cancelActiveLoadJob()

        // 无论本地路径是否可读，先立即发送基础歌曲信息以清除上一首歌词残留
        updateSong(
            Song(
                id = metadata.id,
                name = metadata.title,
                artist = metadata.artist,
                duration = metadata.duration
            ),
            generation
        )

        val appContext = hostContextRef?.get() ?: hostApplication ?: return
        launchTrackJob(generation) {
            loadLyricsForTrack(appContext, metadata, generation)
        }
    }

    private fun launchNetSearch(metadata: TrackMetadata, generation: Long) {
        launchTrackJob(generation) {
            searchOnlineLyrics(metadata, generation)
        }
    }

    private fun cancelActiveLoadJob() {
        synchronized(jobLock) {
            trackLoadJob?.cancel()
            trackLoadJob = null
        }
    }

    private fun launchTrackJob(generation: Long, block: suspend () -> Unit) {
        synchronized(jobLock) {
            if (!coordinator.isCurrentGeneration(generation)) return
            trackLoadJob?.cancel()
            trackLoadJob = scope.launch { block() }
        }
    }

    /**
     * 在 IO 线程依次加载本地内嵌/旁路歌词，失败时按配置回退至云端搜索。
     */
    private suspend fun loadLyricsForTrack(
        context: Context,
        metadata: TrackMetadata,
        generation: Long
    ) {
        val localLyrics = PowerampLyricExtractor.loadLocalLyrics(
            context = context,
            rawPath = metadata.path,
            durationMs = metadata.duration
        )

        if (!coordinator.isCurrentGeneration(generation)) return

        if (!localLyrics.isNullOrEmpty()) {
            val resolvedDuration = if (metadata.duration > 0L) {
                metadata.duration
            } else {
                localLyrics.lastOrNull()?.end ?: 0L
            }
            val song = Song(
                id = metadata.id,
                name = metadata.title,
                artist = metadata.artist,
                duration = resolvedDuration,
                lyrics = localLyrics
            )
            coordinator.onLocalLyricsResolved(generation, hasLyrics = true)
            if (updateSong(song, generation)) {
                YLog.info(
                    tag = TAG,
                    msg = "Local lyric loaded for: ${metadata.title} (${localLyrics.size} lines)"
                )
            }
            return
        }

        val shouldSearchOnline = coordinator.onLocalLyricsResolved(generation, hasLyrics = false)
        if (!shouldSearchOnline) {
            if (!coordinator.netSearchEnabled) {
                YLog.debug(tag = TAG, msg = "Local lyric not found and net search is disabled")
            }
            return
        }

        searchOnlineLyrics(metadata, generation)
    }

    private suspend fun searchOnlineLyrics(
        metadata: TrackMetadata,
        generation: Long
    ) {
        var appliedLyrics = false
        try {
            if (metadata.title.isNullOrBlank()) {
                YLog.debug(tag = TAG, msg = "Skipping net search: track title is blank")
                return
            }

            YLog.debug(
                tag = TAG,
                msg = "Local lyric not found, triggering net search for: ${metadata.title}"
            )

            val response = try {
                Downloader.search {
                    trackName = metadata.title
                    artistName = metadata.artist
                    albumName = metadata.album
                    perProviderLimit = 5
                    maxTotalResults = 1
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                YLog.error(
                    tag = TAG,
                    msg = "Online lyric download failed for: ${metadata.title}",
                    e = e
                )
                return
            }

            if (!coordinator.isCurrentGeneration(generation)) return

            val richLyrics = response.firstOrNull()?.lyrics?.rich
            if (richLyrics.isNullOrEmpty()) {
                YLog.debug(tag = TAG, msg = "Online lyric not found for: ${metadata.title}")
                return
            }

            val resolvedDuration = if (metadata.duration > 0L) {
                metadata.duration
            } else {
                richLyrics.lastOrNull()?.end ?: 0L
            }
            val song = Song(
                id = metadata.id,
                name = metadata.title,
                artist = metadata.artist,
                duration = resolvedDuration,
                lyrics = richLyrics
            )
            if (coordinator.onNetSearchFinished(generation, hasLyrics = true)) {
                appliedLyrics = true
                if (updateSong(song, generation)) {
                    YLog.info(tag = TAG, msg = "Online lyric applied for: ${metadata.title}")
                }
            }
        } finally {
            if (!appliedLyrics) {
                coordinator.onNetSearchFinished(generation, hasLyrics = false)
            }
        }
    }

    /**
     * 向歌词提供者更新当前歌曲信息。
     */
    private fun updateSong(song: Song, generation: Long): Boolean {
        val dispatched = coordinator.dispatchSong(song, generation)
        if (dispatched) {
            YLog.debug(
                tag = TAG,
                msg = "Updating song: id=${song.id}, title=${song.name}, lines=${song.lyrics?.size ?: 0}"
            )
        }
        return dispatched
    }

    private fun release() {
        val receiverToUnregister: BroadcastReceiver?
        val contextToUse: Context?
        val providerToDestroy: LyriconProvider?

        synchronized(initLock) {
            cancelActiveLoadJob()
            scope.coroutineContext.cancelChildren()

            receiverToUnregister = trackReceiver
            trackReceiver = null
            contextToUse = hostContextRef?.get() ?: hostApplication
            hostContextRef = null

            providerToDestroy = provider
            provider = null
        }

        coordinator.release()

        receiverToUnregister?.let { receiver ->
            runCatching { contextToUse?.unregisterReceiver(receiver) }
        }
        TrackMetadataCache.clear()
        providerToDestroy?.destroy()
        YLog.info(tag = TAG, msg = "PowerAmp provider released")
    }
}

/**
 * 判断播放状态是否处于主动播放/切歌状态（排除 PAUSED / STOPPED / NONE / ERROR，
 * 避免后台复活后仅初始化暂停态 MediaSession 就提前触发粘性广播歌词加载）。
 */
internal fun isActivePlaybackState(stateCode: Int): Boolean = when (stateCode) {
    PlaybackState.STATE_PLAYING,
    PlaybackState.STATE_BUFFERING,
    PlaybackState.STATE_FAST_FORWARDING,
    PlaybackState.STATE_REWINDING,
    PlaybackState.STATE_SKIPPING_TO_NEXT,
    PlaybackState.STATE_SKIPPING_TO_PREVIOUS -> true
    else -> false
}
