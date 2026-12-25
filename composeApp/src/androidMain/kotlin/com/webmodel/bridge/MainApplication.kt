package com.webmodel.bridge

import android.app.Application
import com.webmodel.bridge.store.AndroidContextHolder

class MainApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidContextHolder.init(this)
    }
}
