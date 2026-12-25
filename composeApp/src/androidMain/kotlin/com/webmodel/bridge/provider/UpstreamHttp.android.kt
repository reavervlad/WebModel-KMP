package com.webmodel.bridge.provider

import com.webmodel.bridge.provider.jvm.JvmUpstreamHttpClient

actual fun createUpstreamHttpClient(): UpstreamHttpClient = JvmUpstreamHttpClient()
