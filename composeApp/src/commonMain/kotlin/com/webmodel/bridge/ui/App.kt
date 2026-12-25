package com.webmodel.bridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.app.ServerUiState

enum class Screen(val label: String, val icon: ImageVector) {
    Dashboard("Dashboard", AppIcons.Bridge),
    Providers("Providers", AppIcons.List),
    Models("Models", AppIcons.Star),
    Metrics("Metrics", AppIcons.Chart),
    Settings("Settings", AppIcons.Sliders),
}

/**
 * Dashboard shell: bottom navigation on phones, navigation rail on
 * tablets/desktop. Replaces the original web dashboard with a native UI.
 *
 * [screenDriver] lets automation (screenshot tool) drive navigation.
 */
@Composable
fun App(
    controller: BridgeController,
    initialScreen: Screen = Screen.Dashboard,
    screenDriver: kotlinx.coroutines.flow.StateFlow<Screen>? = null,
) {
    val serverState by controller.serverState.collectAsState()

    // Embedded-browser login capture takes over the whole shell until the
    // session is saved or cancelled.
    val captureTarget by controller.captureTarget.collectAsState()
    if (captureTarget != null) {
        WebModelTheme {
            CaptureScreen(controller, captureTarget!!) { controller.cancelCapture() }
        }
        return
    }

    WebModelTheme {
        BoxWithConstraints {
            val wide = maxWidth > 840.dp
            val selected = remember { mutableStateOf(initialScreen) }

            if (screenDriver != null) {
                val driven by screenDriver.collectAsState()
                androidx.compose.runtime.LaunchedEffect(driven) { selected.value = driven }
            }


            val screen = selected.value
            val content: @Composable () -> Unit = {
                Column(Modifier.fillMaxSize().padding(20.dp)) {
                    Header(serverState)
                    when (screen) {
                        Screen.Dashboard -> DashboardScreen(controller)
                        Screen.Providers -> ProvidersScreen(controller)
                        Screen.Models -> ModelsScreen(controller)
                        Screen.Metrics -> MetricsScreen(controller)
                        Screen.Settings -> SettingsScreen(controller)
                    }
                }
            }

            if (wide) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    NavigationRail {
                        Screen.entries.forEach { s ->
                            NavigationRailItem(
                                selected = screen == s,
                                onClick = { selected.value = s },
                                icon = { Icon(s.icon, contentDescription = s.label) },
                                label = { Text(s.label) },
                            )
                        }
                    }
                    Column(Modifier.weight(1f)) { content() }
                }
            } else {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        NavigationBar {
                            Screen.entries.forEach { s ->
                                NavigationBarItem(
                                    selected = screen == s,
                                    onClick = { selected.value = s },
                                    icon = { Icon(s.icon, contentDescription = s.label) },
                                    label = { Text(s.label) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) { content() }
                }
            }
        }
    }
}

@Composable
private fun Header(serverState: ServerUiState) {
    val running = serverState is ServerUiState.Running
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                "WebModel Bridge",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = androidx.compose.ui.graphics.Color(0xFFE9F1FA),
            )
            Spacer(Modifier.width(10.dp))
            StatusDot(running)
            Spacer(Modifier.width(8.dp))
            Text(
                when (serverState) {
                    is ServerUiState.Running -> "listening on ${serverState.host}:${serverState.port}"
                    is ServerUiState.Failed -> "failed — ${serverState.message}"
                    ServerUiState.Stopped -> "stopped"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
