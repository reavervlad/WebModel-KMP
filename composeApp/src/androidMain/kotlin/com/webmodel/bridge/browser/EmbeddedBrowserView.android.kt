package com.webmodel.bridge.browser

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Android embedded browser: the system WebView. Cookies are read through
 * the platform CookieManager (includes HttpOnly cookies), localStorage via
 * evaluateJavascript.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun EmbeddedBrowserView(session: CaptureSession, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        url?.let { session.urlChanged(it) }
                        session.markBrowserLoading("Browser ready — log in to continue")
                        attachProbes(this@apply, session)
                    }
                }
                loadUrl(session.plan.loginUrl)
            }
        },
        onRelease = { it.stopLoading(); it.destroy() },
    )

    DisposableEffect(Unit) {
        onDispose { session.stop() }
    }
}

private fun attachProbes(webView: WebView, session: CaptureSession) {
    session.probes.value = object : CaptureProbes {
        override suspend fun cookies(domains: List<String>): Map<String, String> {
            val cm = CookieManager.getInstance()
            cm.flush()
            val out = mutableMapOf<String, String>()
            for (domain in domains) {
                val host = domain.removePrefix(".")
                val raw = cm.getCookie("https://$host/") ?: cm.getCookie("https://$host") ?: continue
                for (seg in raw.split(';')) {
                    val idx = seg.indexOf('=')
                    if (idx <= 0) continue
                    val name = seg.substring(0, idx).trim()
                    val value = seg.substring(idx + 1).trim()
                    if (name.isNotEmpty()) out[name] = value
                }
            }
            return out
        }

        override suspend fun localStorage(key: String): String? =
            suspendCancellableCoroutine { cont ->
                webView.evaluateJavascript(
                    "localStorage.getItem('${key.replace("'", "\\'")}')",
                ) { value ->
                    // evaluateJavascript returns JSON-encoded values.
                    val stripped = value?.trim()
                        ?.removeSurrounding("\"")
                        ?.takeIf { it != "null" && it != "undefined" }
                    if (cont.isActive) cont.resume(stripped)
                }
            }

        override suspend fun userAgent(): String? = webView.settings.userAgentString
    }
    session.startPolling()
}
