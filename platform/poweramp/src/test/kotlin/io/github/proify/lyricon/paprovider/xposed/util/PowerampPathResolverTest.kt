/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PowerampPathResolverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolvesPowerampSafRelativePathWithFilesystemFallback() {
        val resolved = PowerampPathResolver.resolveCandidates("primary/Download/音悦/1990-肖斯塔.flac")
        assertFalse(resolved.isEmpty)
        assertFalse(resolved.preferFilesystemFirst)
        assertEquals("primary:Download/音悦/1990-肖斯塔.flac", resolved.safDocumentId)
        assertEquals("/storage/emulated/0/Download/音悦/1990-肖斯塔.flac", resolved.filesystemPath)
        assertNull(resolved.contentUri)
    }

    @Test
    fun resolvesExternalSdCardSafAndAbsolutePaths() {
        val safStyle = PowerampPathResolver.resolveCandidates("1A2B-3C4D/Music/test.mp3")
        assertEquals("1A2B-3C4D:Music/test.mp3", safStyle.safDocumentId)
        assertEquals("/storage/1A2B-3C4D/Music/test.mp3", safStyle.filesystemPath)
        assertFalse(safStyle.preferFilesystemFirst)

        val absStyle = PowerampPathResolver.resolveCandidates("/storage/1A2B-3C4D/Music/test.mp3")
        assertEquals("1A2B-3C4D:Music/test.mp3", absStyle.safDocumentId)
        assertEquals("/storage/1A2B-3C4D/Music/test.mp3", absStyle.filesystemPath)
        assertTrue(absStyle.preferFilesystemFirst)
    }

    @Test
    fun resolvesLegacyAbsolutePathsForUniBuild() {
        val emulated = PowerampPathResolver.resolveCandidates("/storage/emulated/0/Music/song.flac")
        assertTrue(emulated.preferFilesystemFirst)
        assertEquals("/storage/emulated/0/Music/song.flac", emulated.filesystemPath)
        assertEquals("primary:Music/song.flac", emulated.safDocumentId)

        val sdcard = PowerampPathResolver.resolveCandidates("/sdcard/Music/song.mp3")
        assertTrue(sdcard.preferFilesystemFirst)
        assertEquals("/sdcard/Music/song.mp3", sdcard.filesystemPath)
        assertEquals("primary:Music/song.mp3", sdcard.safDocumentId)

        val secondaryUser = PowerampPathResolver.resolveCandidates("/storage/emulated/10/Music/a.m4a")
        assertEquals("primary:Music/a.m4a", secondaryUser.safDocumentId)

        val mntSdcard = PowerampPathResolver.resolveCandidates("/mnt/sdcard/Download/song.flac")
        assertTrue(mntSdcard.preferFilesystemFirst)
        assertEquals("primary:Download/song.flac", mntSdcard.safDocumentId)
        assertEquals(
            "/storage/emulated/0/Download/song.flac",
            PowerampPathResolver.canonicalizeFilesystemPath("/mnt/sdcard/Download/song.flac")
        )

        val selfPrimary = PowerampPathResolver.resolveCandidates("/storage/self/primary/Music/song.flac")
        assertTrue(selfPrimary.preferFilesystemFirst)
        assertEquals("primary:Music/song.flac", selfPrimary.safDocumentId)
        assertEquals(
            "/storage/emulated/0/Music/song.flac",
            PowerampPathResolver.canonicalizeFilesystemPath("/storage/self/primary/Music/song.flac")
        )
        assertEquals(
            "/storage/emulated/0/Music/song.mp3",
            PowerampPathResolver.canonicalizeFilesystemPath("/sdcard/Music/song.mp3")
        )
    }

    @Test
    fun resolvesSafRelativePathsContainingColonsInDirectoryOrFilename() {
        val colonFile = PowerampPathResolver.resolveCandidates("primary/Music/Re:Zero - Stay Alive.flac")
        assertFalse(colonFile.isEmpty)
        assertEquals("primary:Music/Re:Zero - Stay Alive.flac", colonFile.safDocumentId)
        assertEquals("/storage/emulated/0/Music/Re:Zero - Stay Alive.flac", colonFile.filesystemPath)

        val colonDir = PowerampPathResolver.resolveCandidates("1A2B-3C4D/Anime: OST/01: Track.flac")
        assertEquals("1A2B-3C4D:Anime: OST/01: Track.flac", colonDir.safDocumentId)
        assertEquals("/storage/1A2B-3C4D/Anime: OST/01: Track.flac", colonDir.filesystemPath)
    }

    @Test
    fun resolvesAlreadyColonFormattedSafId() {
        val resolved = PowerampPathResolver.resolveCandidates("primary:Music/demo.flac")
        assertEquals("primary:Music/demo.flac", resolved.safDocumentId)
        assertEquals("/storage/emulated/0/Music/demo.flac", resolved.filesystemPath)
    }

    @Test
    fun resolvesFileUriWithPercentEncodingAndLiteralBrackets() {
        val encoded = PowerampPathResolver.resolveCandidates(
            "file:///storage/emulated/0/Music/My%20Song%20%231%20%5BHi-Res%5D.flac"
        )
        assertTrue(encoded.preferFilesystemFirst)
        assertEquals("/storage/emulated/0/Music/My Song #1 [Hi-Res].flac", encoded.filesystemPath)
        assertEquals("primary:Music/My Song #1 [Hi-Res].flac", encoded.safDocumentId)

        val literal = PowerampPathResolver.resolveCandidates(
            "file:///storage/emulated/0/Music/[Hi-Res] 中文歌.flac"
        )
        assertEquals("/storage/emulated/0/Music/[Hi-Res] 中文歌.flac", literal.filesystemPath)
    }

    @Test
    fun resolvesContentUriAndIgnoresHttpStreams() {
        val content = PowerampPathResolver.resolveCandidates(
            "content://com.android.externalstorage.documents/document/primary%3AMusic%2Fa.flac"
        )
        assertEquals(
            "content://com.android.externalstorage.documents/document/primary%3AMusic%2Fa.flac",
            content.contentUri
        )

        assertTrue(PowerampPathResolver.resolveCandidates("https://radio.example.com/live.aac").isEmpty)
        assertTrue(PowerampPathResolver.resolveCandidates("http://127.0.0.1:8080/a.mp3").isEmpty)
        assertTrue(PowerampPathResolver.resolveCandidates(null).isEmpty)
        assertTrue(PowerampPathResolver.resolveCandidates("   ").isEmpty)
    }

    @Test
    fun derivesSidecarLrcPathsSafely() {
        assertEquals(
            "primary/Download/音悦/..-adan.lrc",
            PowerampPathResolver.deriveSidecarLrcPath("primary/Download/音悦/..-adan.flac")
        )
        assertEquals(
            "primary/Music/Re:.lrc",
            PowerampPathResolver.deriveSidecarLrcPath("primary/Music/Re:.flac")
        )
        assertEquals(
            "primary:Re:.lrc",
            PowerampPathResolver.deriveSidecarLrcPath("primary:Re:.flac")
        )
        assertEquals(
            listOf("primary/Music/Re:Zero.lrc", "primary/Music/Re:Zero.LRC"),
            PowerampPathResolver.deriveSidecarLrcPaths("primary/Music/Re:Zero.flac")
        )
        assertEquals(
            "/storage/emulated/0/Music/foo.bar.lrc",
            PowerampPathResolver.deriveSidecarLrcPath("/storage/emulated/0/Music/foo.bar.mp3")
        )
        assertEquals(
            "/storage/emulated/0/Music/song 1.lrc",
            PowerampPathResolver.deriveSidecarLrcPath("file:///storage/emulated/0/Music/song%201.m4a")
        )
        assertNull(PowerampPathResolver.deriveSidecarLrcPath("/storage/emulated/0/Music/.hidden"))
        assertNull(PowerampPathResolver.deriveSidecarLrcPath("/storage/emulated/0/Music/already.lrc"))
        assertNull(PowerampPathResolver.deriveSidecarLrcPath("https://example.com/a.mp3"))
        assertNull(PowerampPathResolver.deriveSidecarLrcPath("content://media/external/audio/media/1"))
    }

    @Test
    fun buildsDirectFileCandidatePathsWithCanonicalFallbackForPrimaryAliases() {
        assertEquals(
            listOf("/sdcard/Music/song.flac", "/storage/emulated/0/Music/song.flac"),
            PowerampPathResolver.candidateFilesystemPaths("/sdcard/Music/song.flac")
        )
        assertEquals(
            listOf("/mnt/sdcard/Download/song.flac", "/storage/emulated/0/Download/song.flac"),
            PowerampPathResolver.candidateFilesystemPaths("/mnt/sdcard/Download/song.flac")
        )
        assertEquals(
            listOf("/storage/self/primary/Music/song.m4a", "/storage/emulated/0/Music/song.m4a"),
            PowerampPathResolver.candidateFilesystemPaths("/storage/self/primary/Music/song.m4a")
        )
        assertEquals(
            listOf("/storage/emulated/legacy/Music/song.m4a", "/storage/emulated/0/Music/song.m4a"),
            PowerampPathResolver.candidateFilesystemPaths("/storage/emulated/legacy/Music/song.m4a")
        )
        assertEquals(
            listOf("/storage/emulated/0/Music/song.flac"),
            PowerampPathResolver.candidateFilesystemPaths("/storage/emulated/0/Music/song.flac")
        )
        assertEquals(
            listOf("/storage/1A2B-3C4D/Music/song.flac"),
            PowerampPathResolver.candidateFilesystemPaths("/storage/1A2B-3C4D/Music/song.flac")
        )
        assertTrue(PowerampPathResolver.candidateFilesystemPaths("   ").isEmpty())
    }

    @Test
    fun fallsBackToCanonicalPrimaryRootInReadFileBytesAndOpenReadableFile() {
        val primaryRoot = tempFolder.newFolder("emulated0")
        val musicDir = File(primaryRoot, "Music").apply { mkdirs() }
        val lyricFile = File(musicDir, "demo.lrc")
        val expectedText = "[00:01.00]Hello Alias Fallback"
        lyricFile.writeText(expectedText, Charsets.UTF_8)

        for (aliasPath in listOf(
            "/sdcard/Music/demo.lrc",
            "/mnt/sdcard/Music/demo.lrc",
            "/storage/self/primary/Music/demo.lrc",
            "/storage/emulated/legacy/Music/demo.lrc"
        )) {
            val bytes = PowerampPathResolver.readFileBytes(
                path = aliasPath,
                maxBytes = 1024,
                primaryRoot = primaryRoot.absolutePath
            )
            assertEquals(expectedText, bytes?.toString(Charsets.UTF_8))

            val opened = PowerampPathResolver.openReadableFile(
                path = aliasPath,
                primaryRoot = primaryRoot.absolutePath
            ) { file -> file.readText(Charsets.UTF_8) }
            assertEquals(expectedText, opened)
        }

        // 超过 maxBytes 上限或 maxBytes <= 0 时拒绝读取
        assertNull(
            PowerampPathResolver.readFileBytes(
                path = "/sdcard/Music/demo.lrc",
                maxBytes = 4,
                primaryRoot = primaryRoot.absolutePath
            )
        )
        assertNull(
            PowerampPathResolver.readFileBytes(
                path = "/sdcard/Music/demo.lrc",
                maxBytes = 0,
                primaryRoot = primaryRoot.absolutePath
            )
        )
        assertNull(
            PowerampPathResolver.readFileBytes(
                path = "/sdcard/Music/demo.lrc",
                maxBytes = -1,
                primaryRoot = primaryRoot.absolutePath
            )
        )

        // opener 抛异常时安全返回 null，不向外抛出
        assertNull(
            PowerampPathResolver.openReadableFile<String>(
                path = "/sdcard/Music/demo.lrc",
                primaryRoot = primaryRoot.absolutePath
            ) { throw IllegalStateException("simulated open failure") }
        )

        // 不存在的文件返回 null
        assertNull(
            PowerampPathResolver.readFileBytes(
                path = "/sdcard/Music/missing.lrc",
                maxBytes = 1024,
                primaryRoot = primaryRoot.absolutePath
            )
        )
    }

    @Test
    fun deduplicatesAlreadyOpenedCanonicalFileOnNullReturnWhileStillFallingBackOnOpenException() {
        val root = tempFolder.newFolder("dedupRoot")
        val subDir = File(root, "sub").apply { mkdirs() }
        val targetFile = File(root, "track.m4a").apply { writeText("corrupt-or-valid") }
        val aliasEquivalentPath = File(subDir, "../track.m4a").path
        val canonicalPath = targetFile.canonicalPath

        // 同一底层文件在第一次正常打开但返回 null 时，不得重复调用 opener（避免对损坏文件跑两次 TagLib）
        var nullAttempts = 0
        val nullResult = PowerampPathResolver.openReadableCandidateFiles<String>(
            listOf(aliasEquivalentPath, canonicalPath)
        ) {
            nullAttempts++
            null
        }
        assertNull(nullResult)
        assertEquals(1, nullAttempts)

        // 同一底层文件在第一次打开阶段抛异常时，仍应回退到第二个规范路径并成功
        var throwThenSuccessAttempts = 0
        val recovered = PowerampPathResolver.openReadableCandidateFiles(
            listOf(aliasEquivalentPath, canonicalPath)
        ) { file ->
            throwThenSuccessAttempts++
            if (throwThenSuccessAttempts == 1) {
                throw SecurityException("simulated alias EACCES")
            }
            file.readText()
        }
        assertEquals("corrupt-or-valid", recovered)
        assertEquals(2, throwThenSuccessAttempts)

        // 指向不同文件的两个路径在第一个返回 null 时应继续尝试第二个
        val secondFile = File(root, "track2.m4a").apply { writeText("second-file") }
        var distinctAttempts = 0
        val secondResult = PowerampPathResolver.openReadableCandidateFiles(
            listOf(canonicalPath, secondFile.canonicalPath)
        ) { file ->
            distinctAttempts++
            if (file.canonicalPath == canonicalPath) null else file.readText()
        }
        assertEquals("second-file", secondResult)
        assertEquals(2, distinctAttempts)
    }
}
