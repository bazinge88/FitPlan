package com.suyi.fit

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 冷启动冒烟：真实拉起 Application + MainActivity + Compose 根节点。
 * 覆盖主题解析、DI 装配、Room 打开、首帧组合。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = FitApp::class)
class AppSmokeTest {

    @Test
    fun appLaunchesAndRendersRoot() {
        val app = ApplicationProvider.getApplicationContext<FitApp>()
        assertNotNull(app.container)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertNotNull(controller.get())

        controller.pause().stop().destroy()
    }
}
