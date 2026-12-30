/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackMetadataCacheTest {

    @Test
    fun parsesIntDurMsFromPowerampApi() {
        val raw = mapOf<String, Any?>(
            "id" to 101L,
            "realId" to 42L,
            "title" to "1990",
            "artist" to "肖斯塔",
            "album" to "Album",
            "durMs" to 257590, // PowerampAPI.Track.DURATION_MS is Int
            "path" to "primary/Download/音悦/1990-肖斯塔.flac"
        )

        val parsed = parseTrackMetadata { raw[it] }
        assertNotNull(parsed)
        assertEquals("42", parsed!!.id)
        assertEquals("1990", parsed.title)
        assertEquals("肖斯塔", parsed.artist)
        assertEquals("Album", parsed.album)
        assertEquals(257_590L, parsed.duration)
        assertEquals("primary/Download/音悦/1990-肖斯塔.flac", parsed.path)
    }

    @Test
    fun fallsBackToSecondsDurWhenDurMsMissing() {
        val raw = mapOf<String, Any?>(
            "id" to 7L,
            "title" to "Song",
            "dur" to 215,
            "path" to "/storage/emulated/0/Music/song.mp3"
        )

        val parsed = parseTrackMetadata { raw[it] }
        assertNotNull(parsed)
        assertEquals(215_000L, parsed!!.duration)
        assertEquals("7", parsed.id)
    }

    @Test
    fun supportsRawTrackIdAndPathFallbackWithoutCollision() {
        val rawFileA = mapOf<String, Any?>(
            "id" to -2L, // PowerampAPI.RAW_TRACK_ID
            "title" to "File A",
            "path" to "/storage/emulated/0/Download/a.flac"
        )
        val rawFileB = mapOf<String, Any?>(
            "id" to -2L,
            "title" to "File B",
            "path" to "/storage/emulated/0/Download/b.flac"
        )
        val parsedA = parseTrackMetadata { rawFileA[it] }
        val parsedB = parseTrackMetadata { rawFileB[it] }
        assertNotNull(parsedA)
        assertNotNull(parsedB)
        assertEquals("/storage/emulated/0/Download/a.flac", parsedA!!.id)
        assertEquals("/storage/emulated/0/Download/b.flac", parsedB!!.id)
        assertNotEquals(parsedA.id, parsedB.id)

        val idMissingTrack = mapOf<String, Any?>(
            "title" to "Stream",
            "artist" to "Radio",
            "path" to "https://example.com/stream.mp3"
        )
        val parsedFallback = parseTrackMetadata { idMissingTrack[it] }
        assertNotNull(parsedFallback)
        assertEquals("https://example.com/stream.mp3", parsedFallback!!.id)
    }

    @Test
    fun distinguishesActivePlaybackStatesFromPausedAndStopped() {
        assertTrue(isActivePlaybackState(PlaybackState.STATE_PLAYING))
        assertTrue(isActivePlaybackState(PlaybackState.STATE_BUFFERING))
        assertTrue(isActivePlaybackState(PlaybackState.STATE_FAST_FORWARDING))
        assertTrue(isActivePlaybackState(PlaybackState.STATE_REWINDING))
        assertTrue(isActivePlaybackState(PlaybackState.STATE_SKIPPING_TO_NEXT))
        assertTrue(isActivePlaybackState(PlaybackState.STATE_SKIPPING_TO_PREVIOUS))

        assertFalse(isActivePlaybackState(PlaybackState.STATE_PAUSED))
        assertFalse(isActivePlaybackState(PlaybackState.STATE_STOPPED))
        assertFalse(isActivePlaybackState(PlaybackState.STATE_NONE))
        assertFalse(isActivePlaybackState(PlaybackState.STATE_ERROR))
    }

    @Test
    fun returnsNullWhenMetadataCompletelyEmpty() {
        assertNull(parseTrackMetadata { null })
    }

    @Test
    fun equalityMatchesIdenticalTracksAcrossDistinctPayloads() {
        val first = parseTrackMetadata { key ->
            mapOf(
                "realId" to 99L,
                "title" to "Demo",
                "artist" to "Artist",
                "album" to "Album",
                "durMs" to 180_000,
                "path" to "primary/Music/demo.flac"
            )[key]
        }
        val second = parseTrackMetadata { key ->
            mapOf(
                "realId" to 99L,
                "title" to "Demo",
                "artist" to "Artist",
                "album" to "Album",
                "durMs" to 180_000L,
                "path" to "primary/Music/demo.flac"
            )[key]
        }

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
    }
}
