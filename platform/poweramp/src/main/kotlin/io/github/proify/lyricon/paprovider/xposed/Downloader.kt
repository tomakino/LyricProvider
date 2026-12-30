/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed

import io.github.proify.cloudlyric.CloudLyrics
import io.github.proify.cloudlyric.ProviderLyrics
import io.github.proify.cloudlyric.SearchOptions
import io.github.proify.cloudlyric.provider.LyricsConfig
import io.github.proify.cloudlyric.provider.lrclib.LrcLibProvider
import io.github.proify.cloudlyric.provider.qq.QQMusicProvider
import io.github.proify.extensions.isChinese
import java.util.Locale

object Downloader {

    val cloudLyrics: CloudLyrics by lazy {
        CloudLyrics(LyricsConfig.ALL_PROVIDERS)
    }

    suspend fun search(block: SearchOptions.() -> Unit): List<ProviderLyrics> {
        val preferredProviderId = if (Locale.getDefault().isChinese()) {
            QQMusicProvider.ID
        } else {
            LrcLibProvider.ID
        }
        return cloudLyrics.search {
            prefer(score = 10) { it.provider.id == preferredProviderId }
            block()
        }
    }
}
