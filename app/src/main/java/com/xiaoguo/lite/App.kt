// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import android.app.Application
import android.os.Build
import com.xiaoguo.lite.api.playback.AndroidPlaybackProfile
import com.xiaoguo.lite.api.playback.UpstreamVideoTab
import com.xiaoguo.lite.api.service.AppSource
import com.xiaoguo.lite.api.util.Config
import java.security.SecureRandom
import java.util.Locale

/** Two languages only: Chinese when the device is Chinese, English otherwise. */
fun t(en: String, zh: String): String = if (Locale.getDefault().language == "zh") zh else en

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        val prefs = getSharedPreferences("installation", MODE_PRIVATE)
        val deviceId = prefs.getString("device_id", null) ?: run {
            val number = (SecureRandom().nextLong()
                .ushr(1) % 9_000_000_000_000_000L) + 1_000_000_000_000_000L
            number.toString().also { prefs.edit().putString("device_id", it).apply() }
        }
        val hardware = AndroidPlaybackProfile.Hardware(Build.MODEL, Build.BRAND, Build.MANUFACTURER)
        AndroidPlaybackProfile.setCurrentHardware(hardware)
        val config = assets.open("upstream.json").bufferedReader().use { it.readText() }
        Config.initialize(config, cacheDir.resolve("media").absolutePath, deviceId, hardware)
        AppSource.initializePlaybackIdentityStorage(noBackupFilesDir, hardware)
        if (Build.VERSION.SDK_INT >= 28 && getProcessName() == packageName) UpstreamVideoTab.engine =
            WebViewTabEngine(this)
    }
}
