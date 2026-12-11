package app.karin.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.karin.app.telegram.StoredChat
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
                onValueChange = controller::onApiId,
                label = { Text("api_id") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = controller.apiHash,
                onValueChange = controller::onApiHash,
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
                    onValueChange = controller::onPhone,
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
                    onValueChange = controller::onCode,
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
                    onValueChange = controller::onPassword,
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
                KeyValue("Chats chosen for memory", "${controller.selected.size} of ${controller.chats.size}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.loadChatList() }, enabled = !busy) { Text("Refresh chat list") }
                    Button(onClick = { controller.syncSelected() }, enabled = !busy && controller.selected.isNotEmpty()) {
                        Text("Sync chosen")
                    }
                }
                TextButton(onClick = { controller.forgetEverything() }) { Text("Forget account data") }
            }
            else -> SectionCard("State") { Hint(auth.step.name.lowercase()) }
        }

        auth.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        controller.notice?.let { Hint(it) }

        // The tab used to show inputs and a count and nothing about what the client was doing, which
        // made "is it broken or just quiet?" unanswerable. This says it in one place (D-084).
        SectionCard("What is happening") {
            KeyValue("TDLib", if (controller.supported) "linked" else "stub — not in this build")
            KeyValue("Session", auth.step.name.lowercase().replace('_', ' '))
            KeyValue("Connection", controller.engine.connection.collectAsState().value)
            KeyValue("Chats known", controller.chats.size.toString())
            KeyValue("In memory", controller.selected.size.toString())
            KeyValue("Messages stored", controller.messages.toString())
            KeyValue("Session on disk", "${controller.databaseMb} MB in td/db")
            auth.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            // What was actually read from disk. "Chats known: 0" used to mean either "you have no chats"
            // or "the file could not be decrypted", and those are not the same thing (D-086).
            controller.storeProblems.forEach { (file, why) ->
                Text("could not read $file — $why", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { controller.reloadStored() }) { Text("Re-read stored chats") }
                TextButton(onClick = { controller.logSnapshot() }) { Text("Write state to log") }
                TextButton(onClick = { controller.reconnect() }, enabled = controller.supported) {
                    Text("Restart TDLib (keeps the login)")
                }
            }
        }

        // The stored chats are shown even when the handshake has not finished: they are on disk, and
        // hiding them behind the auth step is what made a resumed session look like a wipe.
        if (controller.chats.isNotEmpty() || auth.step == AuthStep.READY) {
            val open = controller.openChat
            Column(Modifier.fillMaxWidth().weight(1f)) {
                if (open == null) ChatList(controller) else ChatDetail(controller, open)
            }
        } else {
            Text("Activity", style = MaterialTheme.typography.titleSmall)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(log.reversed()) { line -> Hint(line) }
            }
        }
    }
}

/**
 * The chat list. Choosing is the point: a conversation is either part of the assistant's memory or it
 * is not, and that decision belongs to the owner, not to a sync loop that hoovers up every group.
 */
@Composable
private fun ChatList(controller: TelegramController) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Chats (${controller.chats.size})", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.weight(1f))
            if (controller.selected.isNotEmpty()) {
                TextButton(onClick = { controller.clearSelection() }) {
                    Text("Clear selection", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (controller.chats.isEmpty()) {
            Hint(
                "Nothing stored on this phone yet. Tap “Refresh chat list” — it asks Telegram for your " +
                    "conversations' names only, without downloading a single message. If you had chats " +
                    "before, the “What is happening” card above says whether the file could be read.",
            )
        }
        LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(controller.chats) { chat ->
                val isSelected = chat.id in controller.selected
                Card(Modifier.fillMaxWidth().clickable { controller.open(chat) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = isSelected, onCheckedChange = { controller.toggleSelected(chat.id) })
                        // Warm = always in context (D-094); separate from "selected" so the owner can keep a
                        // conversation searchable without carrying it into every question.
                        Checkbox(
                            checked = chat.id in controller.warm,
                            onCheckedChange = { controller.toggleWarm(chat.id) },
                        )
                        Text("warm", style = MaterialTheme.typography.labelSmall)
                        Column(Modifier.weight(1f)) {
                            Text(chat.title.ifBlank { "chat ${chat.id}" }, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                chat.kind + " · " + chat.messageCount + " stored" +
                                    if (isSelected) " · in memory" else "",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        TextButton(onClick = { controller.open(chat) }) {
                            Text("Open", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

/**
 * One conversation: what is stored, a filter over it, and the two buttons that decide what is
 * fetched. Reading history never happens by itself — flood waits are real, and a chat that was never
 * asked for should stay untouched.
 */
@Composable
private fun ChatDetail(controller: TelegramController, chat: StoredChat) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { controller.closeChat() }) { Text("← Back") }
            Text(chat.title.ifBlank { "chat ${chat.id}" }, style = MaterialTheme.typography.titleSmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(
                checked = chat.id in controller.selected,
                onCheckedChange = { controller.toggleSelected(chat.id) },
            )
            Text(
                if (chat.id in controller.selected) "in memory (the model may read this)" else "not in memory",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
        OutlinedTextField(
            value = controller.chatQuery,
            onValueChange = controller::onChatQuery,
            label = { Text("Search this chat") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { controller.fetchNewest() }) { Text("Fetch newest") }
            TextButton(onClick = { controller.fetchOlder() }, enabled = !controller.loadingMore) {
                Text(if (controller.loadingMore) "loading…" else "Load older")
            }
        }
        Hint("${controller.openMessages.size} message(s) stored")
        LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items(controller.openMessages) { message ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(
                        java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US)
                            .format(java.util.Date(message.dateMs)),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(message.text, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
