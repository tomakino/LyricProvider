/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.highcapable.yukihookapi.hook.log.YLog

/**
 * SAF URI 解析工具。
 */
object SafUriResolver {
    private const val TAG = "SafUriResolver"
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /**
     * 根据标准的 SAF Document ID 还原所有匹配的具备持久化读权限的候选 Uri，
     * 按授权目录路径长度降序排列（最具体的目录优先）。
     *
     * @param context 上下文
     * @param standardDocumentId 标准的 SAF ID，例如 "primary:Music/Jay/暗号.flac"
     */
    fun resolveCandidateUris(context: Context, standardDocumentId: String): List<Uri> {
        val parsedInput = splitDocumentId(standardDocumentId) ?: run {
            YLog.warn(tag = TAG, msg = "Invalid SAF Document ID format: $standardDocumentId")
            return emptyList()
        }

        val persistedPermissions = runCatching {
            context.contentResolver.persistedUriPermissions
        }.getOrElse { e ->
            YLog.error(tag = TAG, msg = "Failed to query persisted URI permissions", e = e)
            return emptyList()
        }

        val matches = mutableListOf<Pair<Int, Uri>>()

        for (permission in persistedPermissions) {
            if (!permission.isReadPermission) continue

            val treeUri = permission.uri
            if (EXTERNAL_STORAGE_AUTHORITY != treeUri.authority) continue
            if (!DocumentsContract.isTreeUri(treeUri)) continue

            val treeDocumentId = runCatching {
                DocumentsContract.getTreeDocumentId(treeUri)
            }.getOrNull() ?: continue

            val matched = matchTreeDocumentId(treeDocumentId, parsedInput) ?: continue
            val fileUri = runCatching {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, matched.documentId)
            }.getOrNull() ?: continue

            matches += matched.specificity to fileUri
        }

        val ordered = matches
            .sortedByDescending { it.first }
            .map { it.second }
            .distinct()

        if (ordered.isEmpty()) {
            YLog.debug(tag = TAG, msg = "No matching persisted SAF permission for ID: $standardDocumentId")
        }
        return ordered
    }

    /**
     * 根据标准的 SAF Document ID 还原最匹配的具备权限的 Uri。
     *
     * @param context 上下文
     * @param standardDocumentId 标准的 SAF ID，例如 "primary:Music/Jay/暗号.flac"
     * @return 还原后的 Uri，若无匹配权限则返回 null
     */
    fun resolveToUri(context: Context, standardDocumentId: String): Uri? =
        resolveCandidateUris(context, standardDocumentId).firstOrNull()

    internal data class ParsedDocumentId(
        val volume: String,
        val relativePath: String
    )

    internal data class TreeMatch(
        val documentId: String,
        val specificity: Int
    )

    internal fun splitDocumentId(documentId: String): ParsedDocumentId? {
        val trimmed = documentId.trim()
        val colonIndex = trimmed.indexOf(':')
        if (colonIndex <= 0) return null

        val volume = trimmed.substring(0, colonIndex)
        if (volume.contains('/')) return null

        val relative = trimmed.substring(colonIndex + 1).trimStart('/').trimEnd('/')
        return ParsedDocumentId(volume, relative)
    }

    /**
     * 判断目标 Document ID 是否严格位于授权目录 Tree ID 之下（避免 `primary:Music` 误匹配 `primary:Music2/a.flac`）。
     * 匹配时保留授权 Tree ID 的卷名大小写，构造与系统一致的最终 Document ID。
     */
    internal fun matchTreeDocumentId(
        treeDocumentId: String,
        input: ParsedDocumentId
    ): TreeMatch? {
        val tree = splitDocumentId(treeDocumentId) ?: return null
        if (!input.volume.equals(tree.volume, ignoreCase = true)) return null

        val isInsideTree = when {
            tree.relativePath.isEmpty() -> true
            input.relativePath == tree.relativePath -> true
            input.relativePath.startsWith("${tree.relativePath}/") -> true
            else -> false
        }
        if (!isInsideTree) return null

        val canonicalId = "${tree.volume}:${input.relativePath}"
        return TreeMatch(documentId = canonicalId, specificity = tree.relativePath.length)
    }
}
