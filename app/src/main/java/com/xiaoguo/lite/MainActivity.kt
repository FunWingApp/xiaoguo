// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import android.app.UiModeManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel

/** Survives configuration changes so lists and the open show are not lost. */
class Session : ViewModel() {
    val browser = Browser()
    var watch by mutableStateOf<Watch?>(null)
    var serial by mutableIntStateOf(0)

    fun play(target: Watch) {
        watch = target; serial++
    }
}

class MainActivity : ComponentActivity() {
    private val session: Session by viewModels()
    private var receiver: TvReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val tv =
            (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        if (tv) receiver = TvReceiver(applicationContext) { session.play(it) }
        else requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setContent {
            LiteTheme {
                val saved = rememberSaveableStateHolder()
                val watch = session.watch
                // key(): a show sent from the phone replaces whatever is playing.
                if (watch != null) key(session.serial) {
                    PlayerScreen(watch, tv) {
                        session.watch = null
                    }
                }
                else saved.SaveableStateProvider("home") {
                    Box(Modifier.windowInsetsPadding(steadyInsets())) {
                        if (tv) TvApp(session.browser, session::play) else PhoneApp(
                            session.browser,
                            session::play
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart(); receiver?.start()
    }

    override fun onStop() {
        receiver?.stop(); super.onStop()
    }
}
