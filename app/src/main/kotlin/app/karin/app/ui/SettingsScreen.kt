package app.karin.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.karin.app.AppGraph
import app.karin.app.AppSession
import app.karin.app.model.ModelsController

/** Consolidates Models and Diagnostics/Status under a single clean Settings tab. */
@Composable
fun SettingsScreen(
    graph: AppGraph,
    session: AppSession,
    models: ModelsController,
    modelCount: Int,
    loadedModelId: String?,
    onRefreshAll: () -> Unit,
) {
    var page by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = page, containerColor = KarinPalette.Obsidian, contentColor = KarinPalette.Accent) {
            Tab(selected = page == 0, onClick = { page = 0 }, text = { Text("Models & AI") })
            Tab(selected = page == 1, onClick = { page = 1 }, text = { Text("System & Logs") })
        }
        when (page) {
            0 -> ModelsScreen(models)
            else -> StatusScreen(graph, session, modelCount, loadedModelId, onRefreshAll)
        }
    }
}
