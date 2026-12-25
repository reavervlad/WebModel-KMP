package com.webmodel.bridge

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.webmodel.bridge.app.AppInfo
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.app.DoctorResult
import com.webmodel.bridge.app.ServerUiState
import com.webmodel.bridge.browser.BrowserAutomationHost
import com.webmodel.bridge.browser.PlaywrightEngine
import com.webmodel.bridge.ui.App
import com.webmodel.bridge.ui.Screen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.awt.Rectangle
import java.awt.Robot
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.imageio.ImageIO

/**
 * Desktop entry point. Mirrors the original web-model-bridge CLI:
 *
 *   webmodel-bridge -p 8080 --host 0.0.0.0 --auth-token mysecret
 *   webmodel-bridge --doctor          run environment checks and exit
 *   webmodel-bridge --server-only     run headless without the GUI
 *   webmodel-bridge --shots <dir>     capture dashboard screenshots (docs/CI)
 */
fun main(args: Array<String>) {
    var port: Int? = null
    var host: String? = null
    var authToken: String? = null
    var serverOnly = false
    var doctor = false
    var verbose = false
    var shotsDir: String? = null

    var i = 0
    while (i < args.size) {
        when (val a = args[i]) {
            "-p", "--port" -> port = args.getOrNull(++i)?.toIntOrNull()
            "--host" -> host = args.getOrNull(++i)
            "--auth-token" -> authToken = args.getOrNull(++i)
            "--server-only", "--no-gui" -> serverOnly = true
            "--doctor" -> doctor = true
            "--shots" -> shotsDir = args.getOrNull(++i)
            "-v", "--verbose" -> verbose = true
            "--version" -> {
                println("web-model-bridge-kmp ${AppInfo.version}")
                return
            }
            "-h", "--help" -> {
                printUsage()
                return
            }
            else -> {
                println("Unknown option: $a")
                printUsage()
                kotlin.system.exitProcess(1)
            }
        }
        i++
    }

    val controller = BridgeController()

    // Expose the Playwright engine to the MCP browser tools (both GUI and
    // --server-only modes; automation works headless via
    // -Dwebmodel.browser.headless=1).
    BrowserAutomationHost.automation = PlaywrightEngine

    if (doctor) {
        printDoctor(controller.runDoctor())
        return
    }

    if (shotsDir != null) {
        runScreenshotSession(controller, shotsDir!!, port, host)
        return
    }

    // CLI overrides (mirrors the original: CLI > config file > defaults)
    if (port != null || host != null || authToken != null) {
        controller.updateSettings { s ->
            s.copy(
                port = port ?: s.port,
                host = host ?: s.host,
                authToken = authToken ?: s.authToken,
            )
        }
    }

    if (serverOnly) {
        println()
        println("  web-model-bridge (KMP) ${AppInfo.version}")
        println("  ─────────────────────")
        // Explicit --server-only always starts the bridge (CLI flags win).
        controller.startServer(preferredPort = port, hostOverride = host)
        runBlocking {
            launch {
                var lastMcp: ServerUiState = ServerUiState.Stopped
                controller.mcpState.collect { state ->
                    if (state != lastMcp) {
                        lastMcp = state
                        when (state) {
                            is ServerUiState.Running ->
                                println("  ✓ MCP server listening on http://${state.host}:${state.port}/mcp")
                            is ServerUiState.Failed ->
                                println("  ⚠ MCP server: ${state.message}")
                            ServerUiState.Stopped -> {}
                        }
                    }
                }
            }
            controller.serverState.collect { state ->
                when (state) {
                    is ServerUiState.Running -> {
                        println("  ✓ Bridge listening on http://${state.host}:${state.port}")
                        println("    OpenAI base URL:     http://${state.host}:${state.port}/v1")
                        println("    Anthropic base URL:  http://${state.host}:${state.port}")
                        println("    (headless mode — press Ctrl+C to stop)")
                    }
                    is ServerUiState.Failed -> {
                        println("  ✗ ${state.message}")
                        kotlin.system.exitProcess(1)
                    }
                    else -> {}
                }
            }
        }
        return
    }

    application {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (controller.state.value.settings.autoStart) {
                controller.startServer()
            }
        }

        Window(
            onCloseRequest = {
                controller.dispose()
                exitApplication()
            },
            title = "WebModel Bridge",
            state = rememberWindowState(width = 1150.dp, height = 780.dp),
        ) {
            App(controller)
        }
    }
}

/**
 * Screenshot session for docs/CI: opens the real dashboard, generates real
 * traffic through the running server, then captures each screen with
 * java.awt.Robot (run under Xvfb or any X display).
 */
private fun runScreenshotSession(
    controller: BridgeController,
    dir: String,
    port: Int?,
    host: String?,
) {
    val outDir = File(dir).apply { mkdirs() }
    val driver = MutableStateFlow(Screen.Dashboard)

    application {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            controller.startServer(preferredPort = port, hostOverride = host)

            // Wait for the server, then push real requests through the full
            // stack so the Metrics screen shows genuine recorded data.
            var bound: ServerUiState.Running? = null
            repeat(100) {
                val s = controller.serverState.value
                if (s is ServerUiState.Running) {
                    bound = s
                } else {
                    delay(200)
                }
            }
            val running = bound
            if (running != null) {
                fireRealTraffic(running.host, running.port)
            }

            // Seed demo accounts so the multi-account UI shows real content.
            if (running != null) {
                val demoToken = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZW1vIn0.sig"
                controller.saveCapturedAccount(
                    providerId = "glm-web",
                    credentials = mapOf("chatglm_refresh_token" to demoToken),
                    cookies = mapOf(
                        "chatglm_refresh_token" to "rt_demo_0123456789",
                        "chatglm_session" to "sess_demo_0123456789",
                    ),
                    userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/148.0 Safari/537.36",
                    label = "Work",
                )
                controller.saveCapturedAccount(
                    providerId = "glm-web",
                    credentials = mapOf("chatglm_refresh_token" to "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZW1vMiJ9.sig"),
                    cookies = mapOf("chatglm_refresh_token" to "rt_demo_9876543210"),
                    userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/148.0 Safari/537.36",
                    label = "Personal",
                )
                controller.setAccountSettings("glm-web", com.webmodel.bridge.provider.AccountStrategy.LEAST_USED, 2, 0)
            }

            val robot = Robot()
            val shots = listOf(
                "dashboard" to Screen.Dashboard,
                "providers" to Screen.Providers,
                "models" to Screen.Models,
                "metrics" to Screen.Metrics,
                "settings" to Screen.Settings,
            )
            delay(1500) // initial render settle
            for ((name, screen) in shots) {
                driver.value = screen
                delay(1600) // let the screen settle before capture
                val img = robot.createScreenCapture(Rectangle(0, 0, 1150, 780))
                val target = File(outDir, "shot-$name.png")
                ImageIO.write(img, "png", target)
                println("screenshot saved: ${target.absolutePath}")
            }

            // Embedded-browser capture flow: shows the capture UI with the
            // manual fallback (no Chromium download in screenshot runs).
            System.setProperty("webmodel.capture.disable", "1")
            controller.startCapture("glm-web")
            driver.value = Screen.Providers // any screen; CaptureScreen takes over
            // The capture UI shows its status + manual fallback (no runtime
            // download in screenshot runs).
            delay(6000)
            val img = robot.createScreenCapture(Rectangle(0, 0, 1150, 780))
            ImageIO.write(img, "png", File(outDir, "shot-capture.png"))
            println("screenshot saved: ${File(outDir, "shot-capture.png").absolutePath}")
            kotlin.system.exitProcess(0)
        }

        Window(
            onCloseRequest = { kotlin.system.exitProcess(0) },
            title = "WebModel Bridge",
            // Undecorated: no WM runs under Xvfb, so title-bar insets would
            // leave an unpainted strip showing the root-window stipple.
            undecorated = true,
            state = rememberWindowState(width = 1150.dp, height = 780.dp, position = WindowPosition(0.dp, 0.dp)),
        ) {
            App(controller, screenDriver = driver)
        }
    }
}

/** Real end-to-end requests through the bridge (records genuine metrics). */
private suspend fun fireRealTraffic(host: String, port: Int) {
    val calls = listOf(
        """{"model":"deepseek-web/deepseek-v4.1-flash","messages":[{"role":"user","content":"Resume the bridge architecture in one line"}]}""",
        """{"model":"deepseek-web/deepseek-v4.1-flash","messages":[{"role":"user","content":"Which providers are active?"}]}""",
        """{"model":"glm-web/glm-5.4","messages":[{"role":"user","content":"Write a haiku about bridges"}]}""",
        """{"model":"glm-web/glm-5.4","messages":[{"role":"user","content":"Explain OpenAI-compatible APIs"}],"stream":true}""",
        """{"model":"deepseek-web/deepseek-v4.1-flash","messages":[{"role":"user","content":"List today's models"}],"stream":true}""",
    )
    val anthropicCall =
        """{"model":"deepseek-web/deepseek-v4.1-flash","max_tokens":128,"messages":[{"role":"user","content":"Say hi in three words"}],"stream":true}"""

    val paths = listOf("/v1/chat/completions", "/v1/chat/completions", "/v1/chat/completions", "/v1/chat/completions", "/v1/chat/completions")

    calls.forEachIndexed { idx, body ->
        runCatching {
            val conn = URL("http://$host:$port${paths[idx]}").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.encodeToByteArray()) }
            conn.inputStream.bufferedReader().readText()
            conn.disconnect()
        }
        delay(150)
    }
    runCatching {
        val conn = URL("http://$host:$port/v1/messages").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(anthropicCall.encodeToByteArray()) }
        conn.inputStream.bufferedReader().readText()
        conn.disconnect()
    }
    delay(300)
}

private fun printUsage() {
    println(
        """
        web-model-bridge (KMP) — bridge AI models through OpenAI/Anthropic-compatible APIs

        Usage: webmodel-bridge [options]

        Options:
          -p, --port <port>        listen port (default 3456)
          --host <host>            bind address (default 127.0.0.1)
          --auth-token <token>     require Bearer token for API access
          --server-only            run headless without the GUI
          --doctor                 run environment checks and exit
          --shots <dir>            capture dashboard screenshots and exit
          -v, --verbose            verbose logging
          --version                print version
          -h, --help               show this help
        """.trimIndent(),
    )
}

private fun printDoctor(results: List<DoctorResult>) {
    println()
    println("  web-model-bridge doctor")
    println("  ─────────────────")
    println()
    var hasFailure = false
    for (r in results) {
        val icon = when (r.status) {
            "ok" -> "✓"
            "warn" -> "⚠"
            else -> "✗"
        }
        println("  $icon ${r.name}: ${r.message}")
        if (r.fix != null) {
            println("    Fix: ${r.fix}")
            hasFailure = true
        }
    }
    println()
    println(if (hasFailure) "  Some issues found. Fix them and try again." else "  All checks passed! Ready to run.")
    println()
}
