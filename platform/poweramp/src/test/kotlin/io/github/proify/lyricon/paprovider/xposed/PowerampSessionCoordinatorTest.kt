/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed

import android.media.session.PlaybackState
import io.github.proify.lyricon.lyric.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PowerampSessionCoordinatorTest {

    private class RecordingSink : PowerampPlayerSink<Int> {
        val events = CopyOnWriteArrayList<String>()
        val playbackStates = CopyOnWriteArrayList<Int?>()
        val songs = CopyOnWriteArrayList<Song>()

        override fun setDisplayTranslation(enabled: Boolean) {
            events += "translation:$enabled"
        }

        override fun setPlaybackState(state: Int?) {
            events += "state:$state"
            playbackStates += state
        }

        override fun setSong(song: Song) {
            events += "song:${song.id}"
            songs += song
        }
    }

    private fun newCoordinator(): PowerampSessionCoordinator<Int, String> =
        PowerampSessionCoordinator(
            initialTranslationEnabled = false,
            initialNetSearchEnabled = false,
            isActivePlayback = { state -> state != null && isActivePlaybackState(state) }
        )

    @Test
    fun replaysEarlyPlaybackStateBeforeRegisterWhenStateArrivesBeforeProviderSetup() {
        val coordinator = newCoordinator()
        val sink = RecordingSink()

        // MediaSession.setPlaybackState 在 setupLyriconProvider 之前触发
        assertNull(coordinator.onPlaybackStateChanged(PlaybackState.STATE_PAUSED))
        assertNull(coordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING))

        val attached = coordinator.attachProvider(
            newSink = sink,
            initialTranslationEnabled = true,
            initialNetSearchEnabled = false
        ) {
            sink.events += "register"
        }

        assertTrue(attached)
        assertEquals(
            listOf(
                "translation:true",
                "state:${PlaybackState.STATE_PLAYING}",
                "register"
            ),
            sink.events
        )
        // 重复绑定被忽略
        assertFalse(
            coordinator.attachProvider(sink, initialTranslationEnabled = false, initialNetSearchEnabled = true) {
                sink.events += "duplicate-register"
            }
        )
    }

    @Test
    fun doesNotReplayNullPlaybackStateBeforeRegisterAndForwardsNullAfterAttach() {
        val coordinator = newCoordinator()
        val sink = RecordingSink()

        coordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING)
        coordinator.onPlaybackStateChanged(null)

        coordinator.attachProvider(
            newSink = sink,
            initialTranslationEnabled = false,
            initialNetSearchEnabled = false
        ) {
            sink.events += "register"
        }
        assertEquals(listOf("translation:false", "register"), sink.events)

        // 绑定之后收到 null 状态应正常转发
        coordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING)
        coordinator.onPlaybackStateChanged(null)
        assertEquals(
            listOf("translation:false", "register", "state:${PlaybackState.STATE_PLAYING}", "state:null"),
            sink.events
        )
    }

    @Test
    fun deliversConcurrentPlaybackUpdateStrictlyAfterRegisterInOrder() {
        val coordinator = newCoordinator()
        val sink = RecordingSink()
        val enteredRegister = CountDownLatch(1)
        val allowRegisterFinish = CountDownLatch(1)
        val concurrentDone = CountDownLatch(1)

        // 启动前已有 PLAYING
        coordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING)

        val concurrentThread = Thread {
            assertTrue(enteredRegister.await(3, TimeUnit.SECONDS))
            // register() 期间并发来了更新的 PAUSED 状态
            val pending = coordinator.onPlaybackStateChanged(PlaybackState.STATE_PAUSED)
            assertNull(pending)
            concurrentDone.countDown()
        }
        concurrentThread.start()

        coordinator.attachProvider(
            newSink = sink,
            initialTranslationEnabled = true,
            initialNetSearchEnabled = false
        ) {
            sink.events += "register"
            enteredRegister.countDown()
            // 稍等片刻让并发线程先更新 stateLock 中的版本号并等待 dispatchLock
            Thread.sleep(50)
            allowRegisterFinish.countDown()
        }

        assertTrue(allowRegisterFinish.await(3, TimeUnit.SECONDS))
        assertTrue(concurrentDone.await(3, TimeUnit.SECONDS))
        concurrentThread.join(3000)

        assertEquals(
            listOf(
                "translation:true",
                "state:${PlaybackState.STATE_PLAYING}",
                "register",
                "state:${PlaybackState.STATE_PAUSED}"
            ),
            sink.events
        )
    }

    @Test
    fun handlesStickyBroadcastDeferralAndImmediateActiveStartup() {
        // 1. 启动时未激活 -> 粘性广播挂起，直至 PLAYING 到达时补发
        val deferredCoordinator = newCoordinator()
        assertFalse(
            deferredCoordinator.onTrackBroadcast("track-sticky", isSticky = true) { "copy:$it" }
        )
        // PAUSED 仍不触发
        assertNull(deferredCoordinator.onPlaybackStateChanged(PlaybackState.STATE_PAUSED))
        // PLAYING 触发补发且只触发一次
        assertEquals("copy:track-sticky", deferredCoordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING))
        assertNull(deferredCoordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING))

        // 2. 非粘性广播在暂停态直接处理并清除旧挂起意图
        val nonStickyCoordinator = newCoordinator()
        assertFalse(
            nonStickyCoordinator.onTrackBroadcast("old-sticky", isSticky = true) { it }
        )
        assertTrue(
            nonStickyCoordinator.onTrackBroadcast("new-track", isSticky = false) { it }
        )
        assertNull(nonStickyCoordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING))

        // 3. 启动前已收到 PLAYING -> 粘性广播立即处理
        val alreadyPlayingCoordinator = newCoordinator()
        alreadyPlayingCoordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING)
        assertTrue(
            alreadyPlayingCoordinator.onTrackBroadcast("active-sticky", isSticky = true) { it }
        )
    }

    @Test
    fun blocksStaleGenerationSongFromOverwritingNewerTrack() {
        val coordinator = newCoordinator()
        val sink = RecordingSink()
        coordinator.attachProvider(sink, initialTranslationEnabled = false, initialNetSearchEnabled = false) {}

        val trackA = TrackMetadata("1", "Song A", "Artist A", "Album A", 180_000L, "/a.m4a")
        val trackB = TrackMetadata("2", "Song B", "Artist B", "Album B", 200_000L, "/b.m4a")

        val genA = coordinator.beginTrackChange(trackA)
        assertNotNull(genA)
        // 重复相同曲目被去重
        assertNull(coordinator.beginTrackChange(trackA))
        assertTrue(coordinator.dispatchSong(Song(id = "1", name = "Song A"), genA!!))

        val genB = coordinator.beginTrackChange(trackB)
        assertNotNull(genB)
        assertTrue(coordinator.dispatchSong(Song(id = "2", name = "Song B"), genB!!))

        // 旧协程迟到下发应被拦截
        assertFalse(coordinator.dispatchSong(Song(id = "1", name = "Song A with lyrics"), genA))
        assertEquals(listOf("1", "2"), sink.songs.map { it.id })
    }

    @Test
    fun eliminatesRaceBetweenLocalLoadCompletionAndEnablingNetSearch() {
        val coordinator = newCoordinator()
        val track = TrackMetadata("10", "Demo", "Artist", "Album", 120_000L, "/demo.m4a")

        // 场景 A：本地加载尚未完成时开启云端搜索 -> 不重复启动，交由本地加载结束时直接续跑
        val gen1 = coordinator.beginTrackChange(track)!!
        assertNull(coordinator.updateNetSearchEnabled(true))
        assertTrue(coordinator.onLocalLyricsResolved(gen1, hasLyrics = false))
        // 已在云端搜索占位中，再次触发开关不重复发请求
        assertNull(coordinator.updateNetSearchEnabled(true))
        // 若本次搜索失败释放占位后，重新开关可再次触发
        assertFalse(coordinator.onNetSearchFinished(gen1, hasLyrics = false))
        assertEquals(track to gen1, coordinator.updateNetSearchEnabled(true))
        // 成功找到歌词后，再触发开关不再搜索
        assertTrue(coordinator.onNetSearchFinished(gen1, hasLyrics = true))
        assertNull(coordinator.updateNetSearchEnabled(true))

        // 场景 B：本地加载完成且当时开关为关 -> 随后用户打开开关立即返回当前曲目与 generation
        val track2 = TrackMetadata("11", "Demo 2", "Artist", "Album", 120_000L, "/demo2.m4a")
        coordinator.updateNetSearchEnabled(false)
        val gen2 = coordinator.beginTrackChange(track2)!!
        assertFalse(coordinator.onLocalLyricsResolved(gen2, hasLyrics = false))
        assertEquals(track2 to gen2, coordinator.updateNetSearchEnabled(true))
    }

    @Test
    fun releaseClearsStateAndStopsFurtherDispatch() {
        val coordinator = newCoordinator()
        val sink = RecordingSink()
        coordinator.attachProvider(sink, initialTranslationEnabled = true, initialNetSearchEnabled = false) {}

        val track = TrackMetadata("20", "Song", "Artist", "Album", 100_000L, "/s.flac")
        val gen = coordinator.beginTrackChange(track)!!
        assertTrue(coordinator.dispatchSong(Song(id = "20", name = "Song"), gen))

        val previous = coordinator.release()
        assertEquals(sink, previous)
        val countAfterRelease = sink.events.size

        assertFalse(coordinator.dispatchSong(Song(id = "20", name = "Late Song"), gen))
        coordinator.onPlaybackStateChanged(PlaybackState.STATE_PLAYING)
        coordinator.updateTranslationEnabled(false)
        assertEquals(countAfterRelease, sink.events.size)
    }
}
