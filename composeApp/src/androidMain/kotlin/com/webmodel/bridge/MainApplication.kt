package com.webmodel.bridge

import android.app.Application
import com.webmodel.bridge.app.AndroidPlatform

class MainApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidPlatform.init(this)
    }
}
