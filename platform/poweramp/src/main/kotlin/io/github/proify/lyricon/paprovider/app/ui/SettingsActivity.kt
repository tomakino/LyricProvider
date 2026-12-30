/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.lyricon.paprovider.app.ui

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.highcapable.yukihookapi.YukiHook
import com.highcapable.yukihookapi.hook.factory.dataChannel
import com.highcapable.yukihookapi.hook.factory.preferences
import com.highcapable.yukihookapi.hook.log.YLog
import com.highcapable.yukihookapi.hook.xposed.channel.data.ChannelData
import com.highcapable.yukihookapi.hook.xposed.preference.YukiHookPreferences
import io.github.proify.lyricon.paprovider.R
import io.github.proify.lyricon.paprovider.bridge.BridgeConstants
import io.github.proify.lyricon.paprovider.bridge.Configs
import io.github.proify.lyricon.paprovider.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private val xposedScope by lazy {
        resources.getStringArray(R.array.xposed_scope)
    }

    private val channels by lazy {
        xposedScope.map { dataChannel(it) }
    }

    private lateinit var binding: ActivitySettingsBinding
    private var isUpdatingUi = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initViews()
        YukiHook.Status.observeFrameworkService(lifecycle) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    syncSwitchStates()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        syncSwitchStates()
    }

    private fun initViews() {
        setSupportActionBar(binding.toolbar)
        syncSwitchStates()

        binding.switchTranslation.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            YLog.debug("[设置] 翻译显示 -> $isChecked")
            if (savePreference { put(Configs.ENABLE_TRANSLATION, isChecked) }) {
                notifySettingChanged(BridgeConstants.CHANNEL_ENABLE_TRANSLATION, isChecked)
            } else {
                syncSwitchStates()
            }
        }

        binding.switchNetSearch.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            YLog.debug("[设置] 云端搜索 -> $isChecked")
            if (savePreference { put(Configs.ENABLE_NET_SEARCH, isChecked) }) {
                notifySettingChanged(BridgeConstants.CHANNEL_ENABLE_NET_SEARCH, isChecked)
            } else {
                syncSwitchStates()
            }
        }
    }

    private fun syncSwitchStates() {
        isUpdatingUi = true
        try {
            val prefs = runCatching { preferences() }.getOrNull()
            val prefsAvailable = prefs?.isAvailable == true && prefs.isWritable
            binding.cardPrefsUnavailable.visibility = if (prefsAvailable) View.GONE else View.VISIBLE
            binding.switchTranslation.isEnabled = prefsAvailable
            binding.switchNetSearch.isEnabled = prefsAvailable
            binding.switchTranslation.isChecked = if (prefsAvailable) {
                runCatching {
                    prefs.get(Configs.ENABLE_TRANSLATION)
                }.getOrDefault(Configs.ENABLE_TRANSLATION.value)
            } else {
                Configs.ENABLE_TRANSLATION.value
            }
            binding.switchNetSearch.isChecked = if (prefsAvailable) {
                runCatching {
                    prefs.get(Configs.ENABLE_NET_SEARCH)
                }.getOrDefault(Configs.ENABLE_NET_SEARCH.value)
            } else {
                Configs.ENABLE_NET_SEARCH.value
            }
        } finally {
            isUpdatingUi = false
        }
    }

    private inline fun savePreference(
        block: YukiHookPreferences.Editor.() -> Unit
    ): Boolean = runCatching {
        val prefs = preferences()
        if (!prefs.isWritable) {
            YLog.warn("Remote preferences are not writable yet; skipping save")
            false
        } else {
            val committed = prefs.edit().let { editor ->
                editor.block()
                editor.commit()
            }
            if (!committed) {
                YLog.warn("Remote preferences commit returned false")
            }
            committed
        }
    }.onFailure { e ->
        YLog.error("Failed to save module preference", e)
    }.getOrDefault(false)

    private fun <T> notifySettingChanged(key: ChannelData<T>, value: T) {
        channels.forEach { channel ->
            runCatching {
                channel.put(key, value)
            }.onFailure { e ->
                YLog.error("Failed to notify settings changed", e)
            }
        }
    }
}
