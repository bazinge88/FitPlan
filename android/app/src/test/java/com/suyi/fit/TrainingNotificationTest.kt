package com.suyi.fit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.MetricType
import com.suyi.fit.platform.Control
import com.suyi.fit.platform.TrainingNotifications
import com.suyi.fit.platform.controls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = FitApp::class)
class TrainingNotificationTest {
    private fun await(check: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            Thread.sleep(10)
        }
        fail("训练状态未按预期更新")
    }

    @Test
    fun restNeverLogsAndKeepsUndo() {
        assertEquals(listOf(Control.LONGER, Control.SKIP, Control.UNDO), controls(true, true, true))
        assertEquals(listOf(Control.SHORTER, Control.LONGER, Control.SKIP), controls(true, true, false))
        assertTrue(controls(false, false, false).isEmpty())
        assertEquals("结束休息", Control.SKIP.label)
    }

    @Test
    fun editedSetIsLoggedOnceThenUndoneAndMigratesChannel() {
        val app = ApplicationProvider.getApplicationContext<FitApp>()
        val vm = app.workout
        val manager = app.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)
        // 模拟 3.2.0 遗留低重要性渠道
        manager.createNotificationChannel(
            NotificationChannel(TrainingNotifications.LEGACY_CHANNEL_ID, "训练助手", NotificationManager.IMPORTANCE_LOW)
        )
        val settings = app.container.settingsRepository
        await { !vm.state.value.loading && vm.state.value.days.isNotEmpty() }
        val day = vm.state.value.days.first {
            val slot = it.blocks.first().slots.first()
            slot.metric == MetricType.WEIGHT_REPS && !slot.isCluster
        }
        vm.startDay(day.id)
        await { vm.state.value.execution != null }
        assertTrue(manager.activeNotifications.isEmpty())
        settings.update(settings.settings.value.copy(trainingNotification = true))
        app.notifications.updateInput(vm.state.value.execution!!, 18.5, 11, false, 8)
        fun action(name: String) = manager.activeNotifications.singleOrNull()?.notification?.actions
            ?.firstOrNull { it.title == name }?.actionIntent
        await { action("完成本组") != null }

        // 验证渠道已迁移至高优静音且锁屏公开、无超时自毁
        val migrated = manager.getNotificationChannel(TrainingNotifications.CHANNEL_ID)
        assertNotNull(migrated)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, migrated!!.importance)
        assertEquals(Notification.VISIBILITY_PUBLIC, migrated.lockscreenVisibility)
        assertNull(migrated.sound)
        assertNull(manager.getNotificationChannel(TrainingNotifications.LEGACY_CHANNEL_ID))

        val posted = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PUBLIC, posted.visibility)
        assertEquals(0L, posted.timeoutAfter)

        val log = action("完成本组")!!
        log.send()
        await { action("撤销上组") != null }
        assertEquals(11, vm.state.value.lastLogged?.reps)
        assertEquals(18.5, vm.state.value.lastLogged?.weightKg)
        val receipt = vm.state.value.undoReceipt
        log.send()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(receipt, vm.state.value.undoReceipt)
        action("撤销上组")!!.send()
        await { vm.state.value.undoReceipt == null && action("完成本组") != null }
        settings.update(settings.settings.value.copy(trainingNotification = false))
        await { manager.activeNotifications.isEmpty() }
    }

    @Test
    fun restNotificationShowsEndRestAndAdjustButtons() {
        val app = ApplicationProvider.getApplicationContext<FitApp>()
        val vm = app.workout
        val manager = app.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)
        val settings = app.container.settingsRepository
        await { !vm.state.value.loading && vm.state.value.days.isNotEmpty() }
        val day = vm.state.value.days.first { d ->
            d.blocks.any { b -> b.type == BlockType.STRAIGHT && b.slots.firstOrNull()?.let { it.metric == MetricType.WEIGHT_REPS && !it.isCluster } == true }
        }
        val straightBlock = day.blocks.first { b ->
            b.type == BlockType.STRAIGHT && b.slots.firstOrNull()?.let { it.metric == MetricType.WEIGHT_REPS && !it.isCluster } == true
        }
        settings.update(settings.settings.value.copy(trainingNotification = true))
        if (vm.state.value.execution != null) {
            vm.abortSession()
            await { vm.state.value.execution == null }
        }
        vm.startDay(day.id)
        await { vm.state.value.execution != null }
        if (vm.state.value.execution!!.currentBlock?.id != straightBlock.id) {
            vm.jumpToBlock(straightBlock.id)
            await { vm.state.value.execution?.currentBlock?.id == straightBlock.id }
        }
        fun action(name: String) = manager.activeNotifications.singleOrNull()?.notification?.actions
            ?.firstOrNull { it.title == name }?.actionIntent
        await { action("完成本组") != null }
        action("完成本组")!!.send()
        await { vm.state.value.execution?.rest != null && action("结束休息") != null && action("+15 秒") != null }
        action("结束休息")!!.send()
        await { vm.state.value.execution?.rest == null && action("完成本组") != null }
        vm.abortSession()
        settings.update(settings.settings.value.copy(trainingNotification = false))
    }
}
