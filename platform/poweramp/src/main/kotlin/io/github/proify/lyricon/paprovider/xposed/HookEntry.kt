/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.xposed

import com.highcapable.yukihookapi.YukiHook
import com.highcapable.yukihookapi.annotation.xposed.YukiHookLibXposedEntry
import com.highcapable.yukihookapi.hook.xposed.YukiHookXposedModule
import io.github.proify.lyricon.paprovider.BuildConfig

@YukiHookLibXposedEntry(
    minApiVersion = 101,
    targetApiVersion = 102,
    scope = ["com.maxmpz.audioplayer"],
    staticScope = true
)
open class HookEntry : YukiHookXposedModule {

    override fun onHook() {
        YukiHook.encase {
            loadApp(name = "com.maxmpz.audioplayer", PowerAmp)
        }
    }

    override fun onInit() {
        super.onInit()
        YukiHook.configure {
            debug = BuildConfig.DEBUG
            logging {
                tag = Constants.LOG_TAG
            }
        }
    }
}
