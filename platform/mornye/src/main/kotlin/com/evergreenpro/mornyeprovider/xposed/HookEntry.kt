/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package com.evergreenpro.mornyeprovider.xposed

import com.highcapable.yukihookapi.YukiHook
import com.highcapable.yukihookapi.annotation.xposed.YukiHookLibXposedEntry
import com.highcapable.yukihookapi.hook.xposed.YukiHookXposedModule

@YukiHookLibXposedEntry(
    targetApiVersion = 101,
    scope = ["com.zarz.mornye", "com.zarz.mornye.debug", "com.evergreenpro.mornyenext"],
    staticScope = true
)
/** Xposed 模块入口。 */
open class HookEntry : YukiHookXposedModule {

    override fun onHook() {
        YukiHook.encase {
            loadApp(Constants.MORNYE_PACKAGE_NAME, MornyeHooker())
            loadApp(Constants.MORNYE_DEBUG_PACKAGE_NAME, MornyeHooker())
            loadApp(Constants.MORNYE_NEXT_PACKAGE_NAME, MornyeHooker())
        }
    }

    override fun onInit() {
        super.onInit()
        YukiHook.configure {
            logging { tag = Constants.LOG_TAG }
        }
    }
}
