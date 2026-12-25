package com.webmodel.bridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.store.AndroidContextHolder
import com.webmodel.bridge.ui.App

class MainActivity : ComponentActivity() {

    private lateinit var controller: BridgeController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidContextHolder.init(this)
        controller = BridgeController()

        if (controller.state.value.settings.autoStart) {
            controller.startServer()
        }

        setContent {
            App(controller)
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            controller.stopServer()
        }
        super.onDestroy()
    }
}
