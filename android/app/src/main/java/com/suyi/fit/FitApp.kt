package com.suyi.fit

import android.app.Application
import com.suyi.fit.di.AppContainer

class FitApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.bootstrap()
    }
}
