/*
 * Copyright 2026 Proify, Tomakino (LyricProvider integration pattern).
 * Portions adapted from LyricInfo's MiuiPlayerProvider.
 * Licensed under the Apache License, Version 2.0.
 * See the Xiaomi Music module's NOTICE for provenance.
 */

package io.github.proify.lyricon.xiaomimusicprovider.xposed

import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClass
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import io.github.proify.lyricon.xiaomimusicprovider.BuildConfig
import java.lang.ref.WeakReference

object XiaomiMusic : YukiBaseHooker() {
    const val TAG = "XiaomiMusicProvider"
    const val PACKAGE_NAME = "com.miui.player"

    private const val CONTROLLER = "com.tencent.qqmusiccommon.util.music.RemoteLyricController"
    private const val LYRIC = "com.lyricengine.base.Lyric"
    private const val CUSTOM_TITLE = "android.media.metadata.CUSTOM_FIELD_TITLE"

    private data class CapturedLyrics(val track: Track, val lyrics: HostLyrics)

    private val lock = Any()
    private var provider: LyriconProvider? = null
    private var session: MediaSession? = null
    private var track: Track? = null
    private var currentLyrics: HostLyrics? = null
    private var pendingLyrics: CapturedLyrics? = null
    private var lastLyricObject: WeakReference<Any>? = null
    private var lastTranslationObject: WeakReference<Any>? = null
    private var lastReadTime = 0L
    private var lastReadSucceeded = false

    override fun onHook() {
        val loader = hostClassLoader ?: return
        try {
            hookLyrics(loader)
            hookMediaSession(loader)
            YLog.info(tag = TAG, msg = "Xiaomi Music hooks installed in ${processName}")
        } catch (e: ReflectiveOperationException) {
            YLog.error(tag = TAG, msg = "Xiaomi Music hooks unavailable in ${processName}", e = e)
        }
    }

    private fun hookLyrics(loader: ClassLoader) {
        val lyricClass = LYRIC.toClass(loader)
        val controller = CONTROLLER.toClass(loader)
        val player = Class.forName(
            "com.tencent.qqmusiccommon.util.music.MusicPlayerHelper", false, loader
        )
        val songInfo = Class.forName("com.tencent.qqmusic.core.song.SongInfo", false, loader)
        val getPlayer = player.getMethod("getInstance")
        val getSong = player.getMethod("getCurSong")
        val getName = songInfo.getMethod("getName")
        val getSinger = songInfo.getMethod("getSinger")
        val getAlbum = songInfo.getMethod("getAlbum")
        val getMediaId = songInfo.getMethod("getMediaMid")

        fun capture(lyric: Any, translation: Any? = null) {
            try {
                val playerInstance = getPlayer.invoke(null) ?: return
                val song = getSong.invoke(playerInstance) ?: return
                val name = (getName.invoke(song) as String?)?.trim().orEmpty()
                if (name.isBlank()) {
                    YLog.warn(tag = TAG, msg = "Cannot associate lyrics with an unnamed host track")
                    return
                }
                captureLyrics(
                    lyric,
                    translation,
                    Track(
                        title = name,
                        artist = (getSinger.invoke(song) as String?)?.trim().orEmpty(),
                        album = (getAlbum.invoke(song) as String?)?.trim().orEmpty(),
                        id = (getMediaId.invoke(song) as String?)?.trim().orEmpty(),
                    )
                )
            } catch (error: ReflectiveOperationException) {
                YLog.error(tag = TAG, msg = "Cannot read the current Xiaomi Music track", e = error)
            }
        }

        try {
            controller.resolve().firstMethod {
                name = "onLoadSuc"
                parameters(lyricClass, lyricClass, lyricClass, Int::class.javaPrimitiveType!!)
            }.hook {
                after { args[0]?.let { lyric -> capture(lyric, args[1]) } }
            }
            YLog.info(tag = TAG, msg = "Using the Xiaomi Music lyric-loaded callback")
            return
        } catch (_: NoSuchMethodException) {
            YLog.info(tag = TAG, msg = "Using the legacy Xiaomi Music lyric callback")
        }

        controller.resolve().apply {
            firstMethod {
                name = "getLyricSentenceIndex"
                parameters(Long::class.javaPrimitiveType!!, lyricClass)
            }.hook {
                after {
                    args[1]?.let { lyric -> capture(lyric) }
                }
            }

            // Some versions dispatch the remote lyric callback only on the A2DP path.
            try {
                firstMethod {
                    name = "BluetoothA2DPConnected"
                    emptyParameters()
                }.hook {
                    after { result = true }
                }
            } catch (e: NoSuchMethodException) {
                YLog.warn(tag = TAG, msg = "A2DP lyric gate unavailable", e = e)
            }
        }
    }

    private fun hookMediaSession(loader: ClassLoader) {
        "android.media.session.MediaSession".toClass(loader).resolve().apply {
            firstMethod {
                name = "setMetadata"
                parameters(MediaMetadata::class.java)
            }.hook {
                after {
                    val source = instance as? MediaSession ?: return@after
                    updateTrack(source, args[0] as? MediaMetadata)
                }
            }

            firstMethod {
                name = "setPlaybackState"
                parameters(PlaybackState::class.java)
            }.hook {
                after {
                    synchronized(lock) {
                        if (instance === session) {
                            provider?.player?.setPlaybackState(args[0] as? PlaybackState)
                        }
                    }
                }
            }

            firstMethod {
                name = "release"
                emptyParameters()
            }.hook {
                after {
                    synchronized(lock) {
                        if (instance === session) {
                            session = null
                            clearTrack()
                        }
                    }
                }
            }
        }
    }

    private fun updateTrack(source: MediaSession, metadata: MediaMetadata?) = synchronized(lock) {
        val next = metadata?.toTrack()
        if (next == null) {
            if (source === session) clearTrack()
            return@synchronized
        }

        val oldSession = session
        if (oldSession !== source && oldSession?.isActive == true && !source.isActive) {
            return@synchronized
        }
        val old = track
        val hadProvider = provider != null
        if (provider != null && oldSession === source && old == next) return@synchronized

        val sameTrack = oldSession === source && old?.sameSong(next) == true
        if (!sameTrack) {
            lastLyricObject = null
            currentLyrics = pendingLyrics?.takeIf { next.sameSong(it.track) }?.lyrics
            pendingLyrics = null
        }
        session = source
        track = next
        if (provider == null) {
            val application = hostApplication ?: return@synchronized
            provider = LyriconFactory.createProvider(
                context = application,
                providerPackageName = BuildConfig.APPLICATION_ID,
                playerPackageName = PACKAGE_NAME,
            ).apply {
                player.setDisplayTranslation(true)
                register()
            }
        }
        publish()
        if (!hadProvider || oldSession !== source || old == null) {
            provider?.player?.setPlaybackState(source.controller.playbackState)
        }
    }

    private fun clearTrack() {
        track = null
        currentLyrics = null
        pendingLyrics = null
        lastLyricObject = null
        lastTranslationObject = null
        provider?.player?.setSong(null)
        provider?.player?.setPlaybackState(null)
    }

    private fun captureLyrics(lyric: Any, translation: Any?, sourceTrack: Track) = synchronized(lock) {
        val now = SystemClock.elapsedRealtime()
        val sameObject = lastLyricObject?.get() === lyric &&
            (if (translation == null) lastTranslationObject == null else lastTranslationObject?.get() === translation)
        if (sameObject && (lastReadSucceeded || now - lastReadTime < 1_000)) return@synchronized
        lastLyricObject = WeakReference(lyric)
        lastTranslationObject = translation?.let { WeakReference(it) }
        lastReadTime = now
        lastReadSucceeded = false
        val captured = try {
            HostLyrics.read(lyric, translation) { issue -> YLog.warn(tag = TAG, msg = issue) }
        } catch (e: HostLyricFormatException) {
            if (!sameObject) YLog.error(tag = TAG, msg = "Invalid Xiaomi Music lyric data", e = e)
            return@synchronized
        } catch (e: IllegalAccessException) {
            if (!sameObject) YLog.error(tag = TAG, msg = "Cannot access Xiaomi Music lyric fields", e = e)
            return@synchronized
        } ?: return@synchronized

        lastReadSucceeded = true
        val playing = track
        if (playing != null && playing.sameSong(sourceTrack)) {
            if (currentLyrics != captured) {
                currentLyrics = captured
                publish()
            }
        } else {
            pendingLyrics = CapturedLyrics(sourceTrack, captured)
        }
    }

    private fun publish() {
        val current = track ?: return
        val lines = try {
            currentLyrics?.toRichLines(current.duration).orEmpty()
        } catch (e: HostLyricFormatException) {
            YLog.error(tag = TAG, msg = "Cannot publish Xiaomi Music lyric timing", e = e)
            currentLyrics = null
            emptyList()
        }
        val player = provider?.player ?: return
        player.setSong(
            Song(
                id = current.id.ifBlank { "${current.title}|${current.artist}|${current.album}" },
                name = current.title,
                artist = current.artist,
                duration = current.duration,
                lyrics = lines,
            )
        )
        val translationCount = lines.count { it.translation != null }
        YLog.debug(tag = TAG, msg = "Published ${lines.size} lyric lines, with translations on $translationCount lines")
    }

    private fun MediaMetadata.toTrack(): Track? {
        val title = getString(CUSTOM_TITLE)?.trim().orEmpty()
            .ifEmpty { getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty() }
        if (title.isEmpty()) return null
        val artist = getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim().orEmpty()
            .ifEmpty { getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty() }
        return Track(
            title = title,
            artist = artist,
            album = getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty(),
            id = getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.trim().orEmpty(),
            duration = getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
        )
    }
}
