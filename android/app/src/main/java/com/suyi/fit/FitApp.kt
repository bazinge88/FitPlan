package com.suyi.fit

import android.app.Application
import com.suyi.fit.di.AppContainer

class FitApp : Application() {

    lateinit var container: AppContainer
        private set

    // 通知和 Activity 必须共用训练游标和写锁。
    val workout by lazy { com.suyi.fit.ui.workout.WorkoutViewModel(container) }
    val notifications by lazy { com.suyi.fit.platform.TrainingNotifications(this, workout) }

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.bootstrap()
        notifications.start()
    }
}
