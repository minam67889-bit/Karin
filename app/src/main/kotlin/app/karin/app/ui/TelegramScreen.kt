package app.karin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.karin.app.telegram.TelegramController
import app.karin.telegram.AuthStep

/**
 * Real Telegram sync (TDLib), not an export import: the owner signs in, the client talks MTProto,
 * and messages land in the encrypted store.
 *
 * The screen is honest about the one thing it cannot do: when libtdjson is not linked (the stub
 * build), it says so at the top and disables the flow, instead of showing an empty chat list that
 * looks like an empty account.
 */
@Composable
fun TelegramScreen(controller: TelegramController) {
    val auth by controller.engine.auth.collectAsState()
    val log by controller.engine.log.collectAsState()
    val busy by controller.engine.busy.collectAsState()

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!controller.supported) {
            SectionCard("Not available in this build") {
                Text(
                    "libtdjson.so is missing, so the Telegram client is a stub. " +
                        "Run the TDLib workflow and rebuild; nothing here will pretend to sync.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        SectionCard("App credentials") {
            Hint("From my.telegram.org → API development tools. Stored encrypted on this phone, never in the APK.")
            OutlinedTextField(
                value = controller.apiId,
                onValueChange = controller::setApiId,
                label = { Text("api_id") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = controller.apiHash,
                onValueChange = controller::setApiHash,
                label = { Text("api_hash") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { controller.connect() },
                enabled = controller.supported && controller.apiId.isNotBlank() && controller.apiHash.length >= 16,
            ) { Text("Start TDLib") }
        }

        // ── the step TDLib is waiting for ────────────────────────────────────────
        when (auth.step) {
            AuthStep.NEED_PHONE -> SectionCard("Sign in") {
                Hint(auth.prompt ?: "")
                OutlinedTextField(
                    value = controller.phone,
                    onValueChange = controller::setPhone,
                    label = { Text("+98…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { controller.submitPhone() }, enabled = controller.phone.length > 6) {
                    Text("Send code")
                }
            }
            AuthStep.NEED_CODE -> SectionCard("Login code") {
                Hint(auth.prompt ?: "")
                OutlinedTextField(
                    value = controller.code,
                    onValueChange = controller::setCode,
                    label = { Text("code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { controller.submitCode() }, enabled = controller.code.isNotBlank()) {
                    Text("Submit code")
                }
            }
            AuthStep.NEED_PASSWORD -> SectionCard("Two-step password") {
                Hint(auth.prompt ?: "")
                OutlinedTextField(
                    value = controller.password,
                    onValueChange = controller::setPassword,
                    label = { Text("password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { controller.submitPassword() }, enabled = controller.password.isNotBlank()) {
                    Text("Submit password")
                }
            }
            AuthStep.READY -> SectionCard("Logged in") {
                KeyValue("Stored messages", controller.messages.toString())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.sync() }, enabled = !busy) { Text("Sync recent") }
                    TextButton(onClick = { controller.refresh() }) { Text("Refresh") }
                }
                TextButton(onClick = { controller.forgetEverything() }) { Text("Forget account data") }
            }
            else -> SectionCard("State") { Hint(auth.step.name.lowercase()) }
        }

        auth.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        SectionCard("Chats") {
            if (controller.chats.isEmpty()) {
                Hint("No chats stored yet.")
            } else {
                KeyValue("Chats stored", controller.chats.size.toString())
            }
        }

        Text("Activity", style = MaterialTheme.typography.titleSmall)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(log.reversed()) { line -> Hint(line) }
        }
    }
}
