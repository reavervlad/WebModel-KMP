package com.webmodel.bridge.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import dev.datlag.kcef.KCEF
import dev.datlag.kcef.KCEFBrowser
import dev.datlag.kcef.KCEFCookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.cef.browser.CefRendering
import java.io.File

/**
 * Desktop embedded browser: Chromium via KCEF (a JCEF wrapper). The
 * Chromium runtime (~300 MB) is downloaded into ~/.webmodel/kcef on first
 * use; the capture session surfaces download progress, and init failures
 * fall back to the manual-paste flow instead of breaking the screen.
 */
@Composable
actual fun EmbeddedBrowserView(session: CaptureSession, modifier: Modifier) {
    var browser by remember { mutableStateOf<KCEFBrowser?>(null) }

    LaunchedEffect(Unit) {
        // Screenshot/CI runs set this to skip the runtime download entirely.
        if (System.getProperty("webmodel.capture.disable") == "1") {
            session.markFailed("Embedded browser disabled in this run — use manual paste")
            return@LaunchedEffect
        }
        var initError: String? = null
        withContext(Dispatchers.IO) {
            KCEF.init(
                builder = {
                    installDir(File(System.getProperty("user.home"), ".webmodel/kcef"))
                    progress {
                        onLocating { session.markBrowserLoading("Locating browser runtime…") }
                        onDownloading { session.markDownloading(it.toInt()) }
                        onExtracting { session.markBrowserLoading("Extracting browser runtime…") }
                        onInstall { session.markBrowserLoading("Installing browser runtime…") }
                        onInitializing { session.markBrowserLoading("Starting browser…") }
                        onInitialized { }
                    }
                },
                onError = { error ->
                    initError = error?.message ?: "Failed to initialize the embedded browser"
                },
            )
        }
        if (initError != null) {
            session.markFailed(initError!!)
            return@LaunchedEffect
        }
        try {
            val client = KCEF.newClientBlocking()
            val b = client.createBrowser(session.plan.loginUrl, CefRendering.DEFAULT, false)
            browser = b
            attachProbes(b, session)
            session.markBrowserLoading("Browser ready — log in to continue")
        } catch (err: Throwable) {
            session.markFailed(err.message ?: "Failed to create the embedded browser")
        }
    }

    val b = browser
    if (b != null) {
        SwingPanel(
            factory = { b.uiComponent },
            modifier = modifier,
        )
    }

    DisposableEffect(Unit) {
        onDispose { session.stop() }
    }
}

private fun attachProbes(browser: KCEFBrowser, session: CaptureSession) {
    session.probes.value = object : CaptureProbes {
        override suspend fun cookies(domains: List<String>): Map<String, String> {
            val out = mutableMapOf<String, String>()
            for (domain in domains) {
                val host = domain.removePrefix(".")
                // getCookiesWhile waits for CEF's async cookie visitor so the
                // jar is fully populated before we return.
                KCEFCookieManager.instance.getCookiesWhile(
                    url = "https://$host",
                    includeHttpOnly = true,
                ).forEach { cookie ->
                    out[cookie.name] = cookie.value ?: ""
                }
            }
            return out
        }

        override suspend fun localStorage(key: String): String? =
            browser.evaluateJavaScript(
                "(function(){ try { return localStorage.getItem('${key.replace("'", "\\'")}'); } catch(e) { return null; } })()",
            )?.removeSurrounding("\"")
                ?.takeIf { it != "null" && it != "undefined" }

        override suspend fun userAgent(): String? =
            browser.evaluateJavaScript("navigator.userAgent")
                ?.removeSurrounding("\"")
    }
    session.startPolling()
}
