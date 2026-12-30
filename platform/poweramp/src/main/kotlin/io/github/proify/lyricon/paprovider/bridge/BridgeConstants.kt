/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.bridge

import com.highcapable.yukihookapi.hook.xposed.channel.data.ChannelData

object BridgeConstants {

    const val ACTION_SETTING_CHANGED: String =
        "io.github.proify.lyricon.paprovider.bridge.ACTION_SETTING_CHANGED"

    val CHANNEL_ENABLE_TRANSLATION: ChannelData<Boolean> =
        ChannelData("io.github.proify.lyricon.paprovider.bridge.ENABLE_TRANSLATION")

    val CHANNEL_ENABLE_NET_SEARCH: ChannelData<Boolean> =
        ChannelData("io.github.proify.lyricon.paprovider.bridge.ENABLE_NET_SEARCH")
}