package com.suyi.fit

import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.suyi.fit.ui.AppRoot
import com.suyi.fit.ui.theme.FitTheme

class MainActivity : ComponentActivity() {
    private val openTraining = androidx.compose.runtime.mutableStateOf(false)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.action == OPEN_TRAINING) openTraining.value = true
    }

    companion object {
        const val OPEN_TRAINING = "com.suyi.fit.OPEN_TRAINING"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as FitApp).container
        openTraining.value = intent.action == OPEN_TRAINING
        setContent {
            FitTheme {
                AppRoot(container, openTraining.value) { openTraining.value = false }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        requestMaxRefreshRate()
    }

    /**
     * 高刷屏（如 OnePlus 11 的 120Hz LTPO）适配：
     * 向 WindowManager 申请当前分辨率下的最高刷新率。系统仍可按内容动态降频，
     * 因此不会因为常驻 120Hz 而牺牲待机功耗。
     */
    private fun requestMaxRefreshRate() {
        // 纯提示能力：在某些模拟/测试环境拿不到 Display，忽略即可，不影响启动。
        runCatching {
            val currentDisplay: Display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val currentMode = currentDisplay.mode
            val maxRefreshRate = currentDisplay.supportedModes
                .asSequence()
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxOfOrNull { it.refreshRate } ?: return@runCatching
            if (window.attributes.preferredRefreshRate != maxRefreshRate) {
                window.attributes = window.attributes.apply { preferredRefreshRate = maxRefreshRate }
            }
        }
    }
}
