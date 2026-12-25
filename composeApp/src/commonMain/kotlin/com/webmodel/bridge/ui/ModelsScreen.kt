package com.webmodel.bridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.core.CatalogModel

/** Live /v1/models view — models served by active providers. */
@Composable
fun ModelsScreen(controller: BridgeController) {
    val state by controller.state.collectAsState()
    var models by remember { mutableStateOf<List<CatalogModel>>(emptyList()) }

    LaunchedEffect(state.providers) {
        models = controller.registry.allModels()
    }

    Column {
        SectionHeader("Served models")
        Text(
            "${models.size} models exposed on /v1/models",
            style = MaterialTheme.typography.bodySmall,
            color = AppStyle.TextMid,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(models, key = { "${it.providerId}/${it.id}" }) { m ->
                GlassCard(contentPadding = PaddingValues(13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.id,
                                style = MaterialTheme.typography.titleSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = AppStyle.TextHi,
                            )
                            Text(
                                m.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = AppStyle.TextMid,
                            )
                        }
                        Pill(m.providerId, AppStyle.Indigo)
                        Spacer(Modifier.width(6.dp))
                        Pill("ctx ${m.contextWindow / 1000}K", AppStyle.Cyan, dot = false)
                        Spacer(Modifier.width(6.dp))
                        Pill("out ${m.maxOutput / 1000}K", AppStyle.Violet, dot = false)
                    }
                }
            }
        }
    }
}
