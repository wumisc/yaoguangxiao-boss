package com.wumisc.skipper.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.LocalView
import com.wumisc.skipper.graph
import com.wumisc.skipper.ui.theme.SkipperTheme
import androidx.core.view.WindowCompat
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = graph.settings
        setContent {
            val state by settings.state.collectAsState()
            val dark = when (state.themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            SkipperTheme(dark = dark) {
                val view = LocalView.current
                if (!view.isInEditMode) {
                    SideEffect {
                        val activity = view.context as? Activity ?: return@SideEffect
                        val controller = WindowCompat.getInsetsController(activity.window, view)
                        controller.isAppearanceLightStatusBars = !dark
                        controller.isAppearanceLightNavigationBars = !dark
                        // 手动选深色/浅色时系统 values-night 不一定会跟着变，这里同步窗口底色，
                        // 避免「深色主题 + 浅色启动窗口」在状态栏边缘露白。
                        activity.window.setBackgroundDrawable(
                            ColorDrawable(if (dark) Color.BLACK else Color.WHITE),
                        )
                    }
                }
                AppRoot(versionName = versionName)
            }
        }
    }

    private val versionName: String by lazy {
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "0.4.1-m16"
    }
}
