package dev.spacestation14.launcher

import android.app.Application
import dev.spacestation14.launcher.di.AppContainer

class SS14Application : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}