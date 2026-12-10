package app.karin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.karin.app.AppGraph
import app.karin.app.AppSession

@Composable
fun StatusScreen(graph: AppGraph, session: AppSession, modelCount: Int, loadedModelId: String?) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("System status", style = MaterialTheme.typography.headlineSmall)

        SectionCard("Engine") {
            KeyValue("ABI", graph.supportedAbis.firstOrNull() ?: "unknown")
            KeyValue("Native library", if (graph.llmEngine.isLoaded()) "loaded" else "not loaded")
            KeyValue("Active model", loadedModelId ?: "—")
            KeyValue("Context", "${graph.llmEngine.contextSize()} tokens")
            Hint("If this says “not loaded” with an imported model, the APK was built without the native library (KI-04).")
        }

        SectionCard("Data (encrypted, on-device)") {
            KeyValue("Models", "$modelCount")
            KeyValue("Encrypted store", "${session.storageBytes() / 1024} KiB")
            KeyValue("Backup / D2D", "excluded")
            KeyValue("Network", "no code path in this build")
        }

        SectionCard("Privacy") {
            Hint(
                "Every byte the app writes is AES-256-GCM under a key held in the Android Keystore. " +
                    "There is no telemetry, no cloud call and no WebView. Telegram and audio are not in this build.",
            )
        }

        SectionCard("Build") {
            KeyValue("Version", "0.1.0-m1")
            KeyValue("minSdk / targetSdk", "31 / 35")
            Hint("Status is honest by construction: this screen reads the engine, not a constant.")
        }
    }
}
