/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.qmprovider

import io.github.proify.lyricon.qmprovider.xposed.QQMusicPreferenceSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QQMusicPreferenceSupportTest {

    @Test
    fun normalizeKeyHandlesLegacyAndMmkvSpProxyKeys() {
        assertEquals(
            QQMusicPreferenceSupport.KEY_DISPLAY_TRANS,
            QQMusicPreferenceSupport.normalizeKey("showtranslyric")
        )
        assertEquals(
            QQMusicPreferenceSupport.KEY_DISPLAY_ROMA,
            QQMusicPreferenceSupport.normalizeKey("showromalyric")
        )
        assertEquals(
            QQMusicPreferenceSupport.KEY_DISPLAY_TRANS,
            QQMusicPreferenceSupport.normalizeKey("showtranslyric@QMusicSPMMKV@BOOLEAN")
        )
        assertEquals(
            QQMusicPreferenceSupport.KEY_DISPLAY_ROMA,
            QQMusicPreferenceSupport.normalizeKey("showromalyric@QMusicSPMMKV@BOOLEAN")
        )

        assertNull(QQMusicPreferenceSupport.normalizeKey("showtranslyric_v2"))
        assertNull(QQMusicPreferenceSupport.normalizeKey("playmode@QMusicSPMMKV@INT"))
        assertNull(QQMusicPreferenceSupport.normalizeKey(null))
        assertNull(QQMusicPreferenceSupport.normalizeKey(""))
    }

    @Test
    fun deduplicatorSuppressesDualWriteDuplicatesAndAllowsFlips() {
        val dedup = QQMusicPreferenceSupport.PreferenceChangeDeduplicator()
        val key = QQMusicPreferenceSupport.KEY_DISPLAY_TRANS

        assertTrue(dedup.shouldDispatch(key, true))
        assertFalse(dedup.shouldDispatch(key, true))
        assertTrue(dedup.shouldDispatch(key, false))
        assertFalse(dedup.shouldDispatch(key, false))

        dedup.recordObserved(key, true)
        assertFalse(dedup.shouldDispatch(key, true))
        assertTrue(dedup.shouldDispatch(key, false))
    }
}
