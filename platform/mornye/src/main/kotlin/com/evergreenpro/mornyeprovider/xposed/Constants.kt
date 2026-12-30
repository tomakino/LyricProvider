/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package com.evergreenpro.mornyeprovider.xposed

/** 模块常量。 */
object Constants {
    const val PROVIDER_PACKAGE_NAME: String = "com.evergreenpro.mornyeprovider"

    /** Mornye 正式版与 debug 版（applicationIdSuffix = ".debug"）。 */
    const val MORNYE_PACKAGE_NAME: String = "com.zarz.mornye"
    const val MORNYE_DEBUG_PACKAGE_NAME: String = "com.zarz.mornye.debug"
    const val MORNYE_NEXT_PACKAGE_NAME: String = "com.evergreenpro.mornyenext"

    const val LOG_TAG: String = "MornyeProvider"

    /** audio_service 把 Dart `MediaItem.extras` 原样放进 MediaMetadata，这两个 key 来自 Mornye。 */
    const val EXTRA_SOURCE: String = "source"
    const val EXTRA_RESOLVED_SOURCE: String = "resolvedSource"

    /** Mornye 的标志（来自 Mornye 仓库 logo.svg 的路径）；想换颜色改 stroke。 */
    const val ICON: String =
        "<svg viewBox=\"20 18 60 60\" width=\"64\" height=\"64\" xmlns=\"http://www.w3.org/2000/svg\">" +
                "<path d=\"M50 27V68M38 57L50 69L62 57M35 36V46M65 36V46\" fill=\"none\" stroke=\"#2AA7A3\" " +
                "stroke-width=\"7\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/></svg>"
}
