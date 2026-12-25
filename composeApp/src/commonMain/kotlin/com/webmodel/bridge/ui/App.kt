package com.webmodel.bridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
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
            AppBackground {
                CaptureScreen(controller, captureTarget!!) { controller.cancelCapture() }
            }
        }
        return
    }

    WebModelTheme {
        AppBackground {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth > 840.dp
                val selected = remember { mutableStateOf(initialScreen) }

                if (screenDriver != null) {
                    val driven by screenDriver.collectAsState()
                    androidx.compose.runtime.LaunchedEffect(driven) { selected.value = driven }
                }

                val screen = selected.value
                val content: @Composable () -> Unit = {
                    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp)) {
                        TopBar(serverState)
                        Spacer(Modifier.height(14.dp))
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
                    Row(Modifier.fillMaxSize()) {
                        NavRail(screen) { selected.value = it }
                        Column(Modifier.weight(1f)) { content() }
                    }
                } else {
                    Scaffold(
                        containerColor = Color.Transparent,
                        bottomBar = {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .background(AppStyle.Bg1.copy(alpha = 0.92f))
                                    .border(1.dp, AppStyle.StrokeSoft),
                            ) {
                                NavigationBar(containerColor = Color.Transparent) {
                                    Screen.entries.forEach { s ->
                                        NavigationBarItem(
                                            selected = screen == s,
                                            onClick = { selected.value = s },
                                            icon = { Icon(s.icon, contentDescription = s.label) },
                                            label = { Text(s.label, style = MaterialTheme.typography.labelSmall) },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = AppStyle.Cyan,
                                                selectedTextColor = AppStyle.Cyan,
                                                unselectedIconColor = AppStyle.TextDim,
                                                unselectedTextColor = AppStyle.TextDim,
                                                indicatorColor = AppStyle.Indigo.copy(alpha = 0.35f),
                                            ),
                                        )
                                    }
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
}

/** Desktop/tablet rail: pill items with gradient selection. */
@Composable
private fun NavRail(selected: Screen, onSelect: (Screen) -> Unit) {
    Column(
        Modifier
            .width(104.dp)
            .fillMaxSize()
            .padding(end = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        Screen.entries.forEach { s ->
            val isSelected = selected == s
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(AppStyle.CornerSmall)
                    .background(
                        if (isSelected) {
                            Brush.horizontalGradient(
                                listOf(AppStyle.Indigo.copy(alpha = 0.26f), AppStyle.Cyan.copy(alpha = 0.14f)),
                            )
                        } else {
                            Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                        },
                    )
                    .border(
                        1.dp,
                        if (isSelected) AppStyle.Indigo.copy(alpha = 0.55f) else Color.Transparent,
                        AppStyle.CornerSmall,
                    )
                    .clickable { onSelect(s) }
                    .padding(horizontal = 12.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 22.dp)
                        .clip(AppStyle.Pill)
                        .background(
                            if (isSelected) {
                                AppStyle.Gradient
                            } else {
                                Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            },
                        ),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    s.icon,
                    contentDescription = s.label,
                    tint = if (isSelected) AppStyle.Cyan else AppStyle.TextDim,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    s.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) AppStyle.TextHi else AppStyle.TextDim,
                )
            }
        }
    }
}

/** Brand row: gradient logo tile, title, version pill and server status. */
@Composable
private fun TopBar(serverState: ServerUiState) {
    val running = serverState is ServerUiState.Running
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(AppStyle.Gradient),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Bridge, contentDescription = null, tint = Color.White)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                "WebModel Bridge",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = AppStyle.TextHi,
            )
            Text(
                when (serverState) {
                    is ServerUiState.Running -> "listening on ${serverState.host}:${serverState.port}"
                    is ServerUiState.Failed -> "failed — ${serverState.message}"
                    ServerUiState.Stopped -> "server stopped"
                },
                style = MaterialTheme.typography.bodySmall,
                color = AppStyle.TextMid,
            )
        }
        Spacer(Modifier.weight(1f))
        Pill(
            if (running) "RUNNING" else "STOPPED",
            if (running) AppStyle.Success else AppStyle.TextDim,
            filled = running,
        )
    }
}
