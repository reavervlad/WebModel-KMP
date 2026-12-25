package com.webmodel.bridge

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.app.DoctorResult
import com.webmodel.bridge.ui.App
import kotlinx.coroutines.runBlocking

/**
 * Desktop entry point. Mirrors the original web-model-bridge CLI:
 *
 *   webmodel-bridge -p 8080 --host 0.0.0.0 --auth-token mysecret
 *   webmodel-bridge --doctor          run environment checks and exit
 *   webmodel-bridge --server-only     run headless without the GUI
 */
fun main(args: Array<String>) {
    var port: Int? = null
    var host: String? = null
    var authToken: String? = null
    var serverOnly = false
    var doctor = false
    var verbose = false

    var i = 0
    while (i < args.size) {
        when (val a = args[i]) {
            "-p", "--port" -> port = args.getOrNull(++i)?.toIntOrNull()
            "--host" -> host = args.getOrNull(++i)
            "--auth-token" -> authToken = args.getOrNull(++i)
            "--server-only", "--no-gui" -> serverOnly = true
            "--doctor" -> doctor = true
            "-v", "--verbose" -> verbose = true
            "--version" -> {
                println("web-model-bridge-kmp 1.0.0")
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

    if (doctor) {
        printDoctor(controller.runDoctor())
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
        println("  web-model-bridge (KMP)")
        println("  ─────────────────────")
        // Explicit --server-only always starts the bridge (CLI flags win).
        controller.startServer(preferredPort = port, hostOverride = host)
        runBlocking {
            controller.serverState.collect { state ->
                when (state) {
                    is com.webmodel.bridge.app.ServerUiState.Running -> {
                        println("  ✓ Bridge listening on http://${state.host}:${state.port}")
                        println("    OpenAI base URL:     http://${state.host}:${state.port}/v1")
                        println("    Anthropic base URL:  http://${state.host}:${state.port}")
                        println("    (headless mode — press Ctrl+C to stop)")
                    }
                    is com.webmodel.bridge.app.ServerUiState.Failed -> {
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
