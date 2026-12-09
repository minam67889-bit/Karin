package app.karin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.karin.R
import app.karin.app.AppGraph

@Composable
fun HomeScreen(graph: AppGraph) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(context.getString(R.string.home_title), style = MaterialTheme.typography.headlineLarge)
        Text(context.getString(R.string.home_build), style = MaterialTheme.typography.bodySmall)

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(context.getString(R.string.status_title), style = MaterialTheme.typography.titleMedium)
                Text("ABI: ${graph.supportedAbis.firstOrNull() ?: "unknown"} (arm64 required)")
                Text("Native engine: ${if (graph.llmEngine.isLoaded()) "loaded" else "not loaded"}")
                Text("Models installed: ${graph.llmEngine.installed().size}")
                Text("Vector index: ${graph.vectorIndex.stats().count} items")
            }
        }

        Card {
            Column(Modifier.padding(16.dp)) {
                Text(context.getString(R.string.home_empty), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
