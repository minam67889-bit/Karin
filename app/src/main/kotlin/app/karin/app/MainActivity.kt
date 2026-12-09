package app.karin.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.karin.app.ui.HomeScreen
import app.karin.app.ui.LockScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as KarinApplication).graph
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                KarinRoot(graph)
            }
        }
    }
}

@Composable
fun KarinRoot(graph: AppGraph) {
    var unlocked by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    if (!unlocked) {
        LockScreen(
            errorMessage = error,
            onUnlock = {
                // Milestone 1: initialise the key hierarchy. The real path prompts for biometrics
                // and returns a KeyStatus (Keystore interactions are unverified — TR-01).
                val result = runCatching {
                    kotlinx.coroutines.runBlocking { graph.keyProvider.initialise(passphrase = null, requireBiometric = false) }
                }
                result.fold(
                    onSuccess = { unlocked = true; error = null },
                    onFailure = { error = it.message ?: "unlock failed" },
                )
            },
        )
    } else {
        HomeScreen(graph)
    }
}
