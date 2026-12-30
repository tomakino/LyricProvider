/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafUriResolverTest {

    @Test
    fun matchesDirectoryAndRejectsPrefixCollision() {
        val inside = SafUriResolver.splitDocumentId("primary:Music/Jay/暗号.flac")!!
        val match = SafUriResolver.matchTreeDocumentId("primary:Music", inside)
        assertNotNull(match)
        assertEquals("primary:Music/Jay/暗号.flac", match!!.documentId)
        assertEquals("Music".length, match.specificity)

        // 边界测试：primary:Music 不得误匹配 primary:Music2/song.flac
        val sibling = SafUriResolver.splitDocumentId("primary:Music2/song.flac")!!
        assertNull(SafUriResolver.matchTreeDocumentId("primary:Music", sibling))
    }

    @Test
    fun handlesTrailingSlashAndRootVolumeGrant() {
        val input = SafUriResolver.splitDocumentId("primary:Download/音悦/1990-肖斯塔.flac")!!

        val trailingSlashMatch = SafUriResolver.matchTreeDocumentId("primary:Download/音悦/", input)
        assertNotNull(trailingSlashMatch)
        assertEquals("primary:Download/音悦/1990-肖斯塔.flac", trailingSlashMatch!!.documentId)

        val rootMatch = SafUriResolver.matchTreeDocumentId("primary:", input)
        assertNotNull(rootMatch)
        assertEquals(0, rootMatch!!.specificity)
        assertTrue(trailingSlashMatch.specificity > rootMatch.specificity)
    }

    @Test
    fun preservesGrantedVolumeCasingAndRejectsOtherVolumes() {
        val sdInput = SafUriResolver.splitDocumentId("1A2B-3C4D:Music/test.flac")!!
        val match = SafUriResolver.matchTreeDocumentId("1a2b-3c4d:Music", sdInput)
        assertNotNull(match)
        assertEquals("1a2b-3c4d:Music/test.flac", match!!.documentId)

        assertNull(SafUriResolver.matchTreeDocumentId("primary:Music", sdInput))
    }

    @Test
    fun rejectsMalformedDocumentIdsAndPreservesColonsInFilenames() {
        assertNull(SafUriResolver.splitDocumentId(""))
        assertNull(SafUriResolver.splitDocumentId("primary/Music/a.flac"))
        assertNull(SafUriResolver.splitDocumentId("primary/Music/Re:Zero.flac"))
        assertNull(SafUriResolver.splitDocumentId(":Music/a.flac"))

        val withColon = SafUriResolver.splitDocumentId("primary:Music/Re:Zero - Stay Alive.flac")
        assertNotNull(withColon)
        assertEquals("primary", withColon!!.volume)
        assertEquals("Music/Re:Zero - Stay Alive.flac", withColon.relativePath)

        val match = SafUriResolver.matchTreeDocumentId("primary:Music", withColon)
        assertNotNull(match)
        assertEquals("primary:Music/Re:Zero - Stay Alive.flac", match!!.documentId)
    }
}
