/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed.util

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.net.toUri
import com.highcapable.yukihookapi.hook.log.YLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Poweramp 曲目路径解析与多通道读取工具。
 *
 * 兼容以下所有 Poweramp 文件访问模式：
 * 1. SAF 相对路径：`primary/Music/a.flac`、`XXXX-XXXX/Music/a.flac` 或 `primary:Music/a.flac`
 * 2. 旧版文件访问模式 / `-uni` 构建绝对路径：`/storage/emulated/0/Music/a.flac`、`/sdcard/...`、`/storage/XXXX-XXXX/...`
 * 3. `file://` 与 `content://` URI
 * 4. 当 SAF 未授权或直接文件系统受限时，自动在 SAF、直读 File 与 MediaStore 之间回退
 */
object PowerampPathResolver {
    private const val TAG = "PowerampPathResolver"
    private const val DEFAULT_PRIMARY_ROOT = "/storage/emulated/0"
    @SuppressLint("SdCardPath")
    private val PRIMARY_ALIAS_PREFIXES = listOf(
        "/sdcard/",
        "/mnt/sdcard/",
        "/storage/self/primary/",
        "/storage/emulated/legacy/"
    )
    private val EMULATED_STORAGE_REGEX = Regex("^/storage/emulated/\\d+/(.+)$")
    private val EXTERNAL_VOLUME_REGEX = Regex("^/storage/([^/]+)/(.+)$")

    internal data class ResolvedPathCandidates(
        val contentUri: String? = null,
        val safDocumentId: String? = null,
        val filesystemPath: String? = null,
        val preferFilesystemFirst: Boolean = false
    ) {
        val isEmpty: Boolean
            get() = contentUri == null && safDocumentId == null && filesystemPath == null
    }

    /**
     * 解析原始 Poweramp 路径，生成 SAF Document ID、文件系统绝对路径与直接 URI 候选。
     */
    internal fun resolveCandidates(
        rawPath: String?,
        primaryStorageRoot: String = DEFAULT_PRIMARY_ROOT
    ): ResolvedPathCandidates {
        val input = rawPath?.trim().orEmpty()
        if (input.isEmpty()) return ResolvedPathCandidates()

        val lower = input.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return ResolvedPathCandidates()
        }

        if (lower.startsWith("content://")) {
            return ResolvedPathCandidates(contentUri = input)
        }

        if (lower.startsWith("file://")) {
            val decoded = decodeFileUriPath(input) ?: return ResolvedPathCandidates()
            return resolveAbsolutePath(decoded, primaryStorageRoot)
        }

        if (input.startsWith("/")) {
            return resolveAbsolutePath(input, primaryStorageRoot)
        }

        // Poweramp SAF 格式：primary/Music/song.flac 或 XXXX-XXXX/Music/song.flac，或已是 primary:Music/song.flac
        val safDocId = formatSafDocumentId(input) ?: return ResolvedPathCandidates()
        val fsPath = safDocumentIdToFilesystemPath(safDocId, primaryStorageRoot)
        return ResolvedPathCandidates(
            safDocumentId = safDocId,
            filesystemPath = fsPath,
            preferFilesystemFirst = false
        )
    }

    /**
     * 派生同名旁路 `.lrc` 歌词文件路径（支持 SAF 相对路径、绝对路径与 `file://` URI）。
     */
    internal fun deriveSidecarLrcPath(rawPath: String?): String? {
        val input = rawPath?.trim().orEmpty()
        if (input.isEmpty()) return null

        val lower = input.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("content://")) {
            return null
        }

        val normalized = if (lower.startsWith("file://")) {
            decodeFileUriPath(input) ?: return null
        } else {
            input
        }

        val lastSlash = normalized.lastIndexOf('/')
        val nameStart = if (lastSlash >= 0) {
            lastSlash + 1
        } else {
            val firstColon = normalized.indexOf(':')
            if (firstColon >= 0) firstColon + 1 else 0
        }
        if (nameStart >= normalized.length) return null

        val fileName = normalized.substring(nameStart)
        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex <= 0) return null

        val ext = fileName.substring(dotIndex + 1)
        if (ext.equals("lrc", ignoreCase = true)) return null

        return normalized.substring(0, nameStart) + fileName.substring(0, dotIndex + 1) + "lrc"
    }

    internal fun deriveSidecarLrcPaths(rawPath: String?): List<String> {
        val lowerPath = deriveSidecarLrcPath(rawPath) ?: return emptyList()
        val upperPath = lowerPath.removeSuffix("lrc") + "LRC"
        return listOf(lowerPath, upperPath)
    }

    internal fun formatSafDocumentId(path: String): String? {
        val input = path.trim()
        if (input.isEmpty() || input.startsWith("/")) return null

        val colonIndex = input.indexOf(':')
        val slashIndex = input.indexOf('/')
        // 仅当 ':' 出现在任何 '/' 之前时，才视为已标准化的 SAF Document ID，
        // 避免误切包含 ':' 的目录或文件名（例如 primary/Music/Re:Zero.flac）
        if (colonIndex > 0 && (slashIndex == -1 || colonIndex < slashIndex)) {
            val volumeId = input.substring(0, colonIndex)
            val relativePath = input.substring(colonIndex + 1).trimStart('/')
            return if (volumeId.isNotEmpty() && relativePath.isNotEmpty()) {
                "$volumeId:$relativePath"
            } else {
                null
            }
        }

        if (slashIndex <= 0) return null

        val volumeId = input.substring(0, slashIndex)
        val relativePath = input.substring(slashIndex + 1).trimStart('/')
        return if (volumeId.isNotEmpty() && relativePath.isNotEmpty()) {
            "$volumeId:$relativePath"
        } else {
            null
        }
    }

    @SuppressLint("SdCardPath")
    internal fun filesystemPathToSafDocumentId(
        absPath: String,
        primaryStorageRoot: String = DEFAULT_PRIMARY_ROOT
    ): String? {
        val normalized = absPath.trim()
        if (!normalized.startsWith("/")) return null

        val cleanPrimaryRoot = primaryStorageRoot.trimEnd('/', '\\')
        if (cleanPrimaryRoot.isNotEmpty() && normalized.startsWith("$cleanPrimaryRoot/")) {
            val rel = normalized.substring(cleanPrimaryRoot.length + 1).trimStart('/')
            if (rel.isNotEmpty()) return "primary:$rel"
        }

        EMULATED_STORAGE_REGEX.matchEntire(normalized)?.let { match ->
            val rel = match.groupValues[1].trimStart('/')
            if (rel.isNotEmpty()) return "primary:$rel"
        }

        for (prefix in PRIMARY_ALIAS_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                val rel = normalized.removePrefix(prefix).trimStart('/')
                if (rel.isNotEmpty()) return "primary:$rel"
            }
        }

        EXTERNAL_VOLUME_REGEX.matchEntire(normalized)?.let { match ->
            val volume = match.groupValues[1]
            val rel = match.groupValues[2].trimStart('/')
            if (volume != "emulated" && volume != "self" && rel.isNotEmpty()) {
                return "$volume:$rel"
            }
        }

        return null
    }

    /**
     * 将 `/sdcard/...`、`/mnt/sdcard/...`、`/storage/self/primary/...` 等主存储别名归一化为规范路径，
     * 以匹配 `MediaStore.Audio.Media.DATA` 及真实主存储路径。
     */
    @SuppressLint("SdCardPath")
    internal fun canonicalizeFilesystemPath(
        absPath: String,
        primaryStorageRoot: String = DEFAULT_PRIMARY_ROOT
    ): String {
        val normalized = absPath.trim()
        val cleanPrimaryRoot = primaryStorageRoot.trimEnd('/', '\\')
        if (cleanPrimaryRoot.isEmpty()) return normalized

        for (prefix in PRIMARY_ALIAS_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                val rel = normalized.removePrefix(prefix).trimStart('/')
                if (rel.isNotEmpty()) return "$cleanPrimaryRoot/$rel"
            }
        }
        return normalized
    }

    /**
     * 生成直接文件访问的候选路径列表：优先尝试原始路径，
     * 若属于主存储别名路径（`/sdcard/...` 等）则追加规范化路径作为回退。
     */
    internal fun candidateFilesystemPaths(
        absPath: String,
        primaryStorageRoot: String = DEFAULT_PRIMARY_ROOT
    ): List<String> {
        val raw = absPath.trim()
        if (raw.isEmpty()) return emptyList()
        val canonical = canonicalizeFilesystemPath(raw, primaryStorageRoot)
        return if (canonical != raw) listOf(raw, canonical) else listOf(raw)
    }

    internal fun safDocumentIdToFilesystemPath(
        documentId: String,
        primaryStorageRoot: String = DEFAULT_PRIMARY_ROOT
    ): String? {
        val parsed = SafUriResolver.splitDocumentId(documentId) ?: return null
        if (parsed.relativePath.isEmpty()) return null

        val cleanPrimaryRoot = primaryStorageRoot.trimEnd('/', '\\')
        return if (parsed.volume.equals("primary", ignoreCase = true)) {
            "$cleanPrimaryRoot/${parsed.relativePath}"
        } else {
            "/storage/${parsed.volume}/${parsed.relativePath}"
        }
    }

    internal fun decodeFileUriPath(fileUri: String): String? {
        val withoutScheme = fileUri.substring("file://".length)
        val raw = if (withoutScheme.startsWith("localhost/", ignoreCase = true)) {
            withoutScheme.substring("localhost".length)
        } else {
            withoutScheme
        }
        val queryIdx = raw.indexOf('?')
        val fragIdx = raw.indexOf('#')
        val endIdx = listOf(queryIdx, fragIdx).filter { it >= 0 }.minOrNull() ?: raw.length
        val pathPart = raw.substring(0, endIdx)
        if (!pathPart.startsWith("/")) return null
        return percentDecodeUtf8(pathPart)
    }

    internal fun percentDecodeUtf8(input: String): String {
        if (!input.contains('%')) return input
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val bytes = ch.toString().toByteArray(Charsets.UTF_8)
            out.write(bytes)
            i++
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun resolveAbsolutePath(
        absPath: String,
        primaryStorageRoot: String
    ): ResolvedPathCandidates {
        return ResolvedPathCandidates(
            safDocumentId = filesystemPathToSafDocumentId(absPath, primaryStorageRoot),
            filesystemPath = absPath,
            preferFilesystemFirst = true
        )
    }

    /**
     * 通过多通道（SAF / 直读 File / MediaStore）依次尝试打开只读 [ParcelFileDescriptor] 并执行读取。
     * 一旦某个通道返回非空结果即停止。
     */
    fun <T> withReadableFileDescriptor(
        context: Context,
        rawPath: String?,
        block: (ParcelFileDescriptor) -> T?
    ): T? {
        val primaryRoot = runCatching {
            Environment.getExternalStorageDirectory().absolutePath
        }.getOrDefault(DEFAULT_PRIMARY_ROOT)

        val candidates = resolveCandidates(rawPath, primaryRoot)
        if (candidates.isEmpty) return null

        candidates.contentUri?.let { uriStr ->
            openContentUriPfd(context, uriStr.toUri(), block)?.let { return it }
        }

        if (candidates.preferFilesystemFirst) {
            candidates.filesystemPath?.let { path ->
                openFilePfd(path, primaryRoot, block)?.let { return it }
            }
            candidates.safDocumentId?.let { docId ->
                openSafPfd(context, docId, block)?.let { return it }
            }
        } else {
            candidates.safDocumentId?.let { docId ->
                openSafPfd(context, docId, block)?.let { return it }
            }
            candidates.filesystemPath?.let { path ->
                openFilePfd(path, primaryRoot, block)?.let { return it }
            }
        }

        candidates.filesystemPath?.let { path ->
            queryMediaStoreAudioUri(context, path, primaryRoot)?.let { mediaUri ->
                openContentUriPfd(context, mediaUri, block)?.let { return it }
            }
        }

        return null
    }

    /**
     * 通过多通道读取指定路径的字节内容（带最大字节数上限，用于读取旁路 `.lrc` 文件）。
     */
    fun readBytes(context: Context, rawPath: String?, maxBytes: Int): ByteArray? {
        val primaryRoot = runCatching {
            Environment.getExternalStorageDirectory().absolutePath
        }.getOrDefault(DEFAULT_PRIMARY_ROOT)

        val candidates = resolveCandidates(rawPath, primaryRoot)
        if (candidates.isEmpty) return null

        candidates.contentUri?.let { uriStr ->
            readContentUriBytes(context, uriStr.toUri(), maxBytes)?.let { return it }
        }

        if (candidates.preferFilesystemFirst) {
            candidates.filesystemPath?.let { path ->
                readFileBytes(path, maxBytes, primaryRoot)?.let { return it }
            }
            candidates.safDocumentId?.let { docId ->
                readSafBytes(context, docId, maxBytes)?.let { return it }
            }
        } else {
            candidates.safDocumentId?.let { docId ->
                readSafBytes(context, docId, maxBytes)?.let { return it }
            }
            candidates.filesystemPath?.let { path ->
                readFileBytes(path, maxBytes, primaryRoot)?.let { return it }
            }
        }

        return null
    }

    private fun <T> openSafPfd(
        context: Context,
        documentId: String,
        block: (ParcelFileDescriptor) -> T?
    ): T? {
        for (uri in SafUriResolver.resolveCandidateUris(context, documentId)) {
            openContentUriPfd(context, uri, block)?.let { return it }
        }
        return null
    }

    private fun <T> openContentUriPfd(
        context: Context,
        uri: Uri,
        block: (ParcelFileDescriptor) -> T?
    ): T? = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            block(pfd)
        }
    } catch (e: Throwable) {
        YLog.debug(tag = TAG, msg = "Unable to open descriptor for $uri: ${e.message}")
        null
    }

    internal fun <T> openReadableFile(
        path: String,
        primaryRoot: String = DEFAULT_PRIMARY_ROOT,
        opener: (File) -> T?
    ): T? = openReadableCandidateFiles(candidateFilesystemPaths(path, primaryRoot), opener)

    internal fun <T> openReadableCandidateFiles(
        candidatePaths: List<String>,
        opener: (File) -> T?
    ): T? {
        val openedCanonicalPaths = HashSet<String>(candidatePaths.size)
        for (candidatePath in candidatePaths) {
            val file = File(candidatePath)
            if (!file.isFile || !file.canRead()) continue
            val canonical = runCatching { file.canonicalPath }.getOrNull()
            if (canonical != null && canonical in openedCanonicalPaths) continue
            val result = try {
                val value = opener(file)
                // 仅当 opener 正常返回（而非打开阶段抛异常）时记录 canonicalPath：
                // 这样别名路径若因权限/FUSE 抛异常仍可回退到规范路径，
                // 而同一底层损坏文件返回 null 时不会重复执行一次 TagLib 解析。
                if (canonical != null) {
                    openedCanonicalPaths += canonical
                }
                value
            } catch (e: Throwable) {
                runCatching {
                    YLog.debug(tag = TAG, msg = "Unable to open file directly $candidatePath: ${e.message}")
                }
                null
            }
            if (result != null) return result
        }
        return null
    }

    private fun <T> openFilePfd(
        path: String,
        primaryRoot: String,
        block: (ParcelFileDescriptor) -> T?
    ): T? = openReadableFile(path, primaryRoot) { file ->
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            block(pfd)
        }
    }

    private fun readSafBytes(context: Context, documentId: String, maxBytes: Int): ByteArray? {
        for (uri in SafUriResolver.resolveCandidateUris(context, documentId)) {
            readContentUriBytes(context, uri, maxBytes)?.let { return it }
        }
        return null
    }

    private fun readContentUriBytes(context: Context, uri: Uri, maxBytes: Int): ByteArray? = try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            readBounded(stream, maxBytes)
        }
    } catch (_: Throwable) {
        null
    }

    internal fun readFileBytes(
        path: String,
        maxBytes: Int,
        primaryRoot: String = DEFAULT_PRIMARY_ROOT
    ): ByteArray? {
        if (maxBytes <= 0) return null
        val inspectedCanonicalPaths = HashSet<String>(2)
        for (candidatePath in candidateFilesystemPaths(path, primaryRoot)) {
            val file = File(candidatePath)
            if (!file.isFile || !file.canRead()) continue
            val canonical = runCatching { file.canonicalPath }.getOrNull()
            if (canonical != null && canonical in inspectedCanonicalPaths) continue
            if (file.length() > maxBytes) {
                if (canonical != null) inspectedCanonicalPaths += canonical
                continue
            }
            val bytes = try {
                val read = file.inputStream().use { stream -> readBounded(stream, maxBytes) }
                if (canonical != null) inspectedCanonicalPaths += canonical
                read
            } catch (_: Throwable) {
                null
            }
            if (bytes != null) return bytes
        }
        return null
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray().takeIf { it.isNotEmpty() }
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStoreAudioUri(
        context: Context,
        absPath: String,
        primaryRoot: String
    ): Uri? {
        val pathsToTry = candidateFilesystemPaths(absPath, primaryRoot).asReversed()
        for (candidatePath in pathsToTry) {
            val uri = try {
                val projection = arrayOf(MediaStore.Audio.Media._ID)
                val selection = "${MediaStore.Audio.Media.DATA} = ?"
                val selectionArgs = arrayOf(candidatePath)
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(0)
                        ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    } else {
                        null
                    }
                }
            } catch (_: Throwable) {
                null
            }
            if (uri != null) return uri
        }
        return null
    }
}
