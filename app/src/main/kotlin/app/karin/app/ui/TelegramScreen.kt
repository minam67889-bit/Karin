package app.karin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.karin.app.telegram.StoredChat
import app.karin.app.telegram.StoredTelegramMessage
import app.karin.app.telegram.TelegramController
import app.karin.telegram.AuthStep
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Telegram, shaped like Telegram (D-095).
 *
 * The owner's complaint was exact: the tab was a form, a counter and a wall of diagnostics, and it did not
 * look like the thing it was talking to. A person who has used Telegram already knows how a chat list works,
 * so the list looks like a chat list, opening a chat shows bubbles, and the *only* additions are the ones the
 * assistant needs: a limit on how many chats are in memory, a warm toggle, and actions on a single message.
 *
 * What this screen will not do: pretend. Server-side flood waits, a stub TDLib build, and a session that is
 * still connecting each get one honest line instead of looking like an empty account.
 */

// ── palette ──────────────────────────────────────────────────────────────────
private val Ink = Color(0xFF0E1621)        // page
private val Panel = Color(0xFF17212B)      // rows, cards
private val PanelHigh = Color(0xFF1D2733)  // pressed / selected row
private val BubbleIn = Color(0xFF182533)
private val BubbleOut = Color(0xFF2B5278)
private val Accent = Color(0xFF64B5EF)
private val Muted = Color(0xFF7D8E9E)
private val Line = Color(0xFF24303D)

private val avatarColors = listOf(
    Color(0xFFE17076), Color(0xFF7BC862), Color(0xFFE5CA77), Color(0xFF65AADD),
    Color(0xFFA695E7), Color(0xFFEE7AAE), Color(0xFF6EC9CB), Color(0xFFFAA774),
)

private fun avatarColor(id: Long): Color =
    avatarColors[((id.hashCode().toLong() and 0xFFFFFFFFL) % avatarColors.size).toInt()]

private fun initials(title: String): String {
    val cleaned = title.trim().ifBlank { "?" }
    val words = cleaned.split(' ').filter { it.isNotBlank() }
    return if (words.size >= 2) {
        (words[0].take(1) + words[1].take(1)).uppercase()
    } else {
        cleaned.take(2).uppercase()
    }
}

private fun clock(ms: Long): String {
    if (ms <= 0) return ""
    val now = System.currentTimeMillis()
    val sameDay = ((now - ms) / 86_400_000L) < 1
    val pattern = if (sameDay) "HH:mm" else "dd MMM"
    return SimpleDateFormat(pattern, Locale.US).format(Date(ms))
}

private fun dayLabel(ms: Long): String = SimpleDateFormat("dd MMMM yyyy", Locale.US).format(Date(ms))

@Composable
fun TelegramScreen(controller: TelegramController) {
    val auth by controller.engine.auth.collectAsState()
    var detailsOpen by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Ink)) {
        when {
            !controller.supported -> Unsupported()
            controller.openChat != null -> Thread(controller)
            auth.step == AuthStep.READY || controller.chats.isNotEmpty() -> ChatList(controller) {
                detailsOpen = true
            }
            else -> SignIn(controller) { detailsOpen = true }
        }
        if (controller.actionMessage != null) MessageActions(controller)
        if (detailsOpen) {
            Details(controller) { detailsOpen = false }
        }
    }
}

// ── sign in ──────────────────────────────────────────────────────────────────
@Composable
private fun SignIn(controller: TelegramController, onDetails: () -> Unit) {
    val auth by controller.engine.auth.collectAsState()
    val busy by controller.engine.busy.collectAsState()
    var showCredentials by remember { mutableStateOf(controller.apiId.isBlank() || controller.apiHash.length < 16) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(Accent),
            contentAlignment = Alignment.Center,
        ) {
            Text("Karin", color = Ink, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text("Sign in to Telegram", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Text(
            "Karin signs in as your own client — no export file, nothing uploaded. " +
                "It reads only the chats you choose to keep in memory.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )

        when (auth.step) {
            AuthStep.NEED_PHONE, AuthStep.NEED_PARAMETERS, AuthStep.CLOSED, AuthStep.OTHER -> {
                OutlinedTextField(
                    value = controller.phone,
                    onValueChange = controller::onPhone,
                    label = { Text("Phone number") },
                    placeholder = { Text("+98…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { if (showCredentials) controller.connect() else controller.submitPhone() },
                    enabled = !busy && controller.phone.length > 6 && controller.apiId.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (auth.step == AuthStep.NEED_PHONE) "Send code" else "Start the client") }
            }
            AuthStep.NEED_CODE -> {
                Text("We sent a code to Telegram, not by SMS.", style = MaterialTheme.typography.bodySmall, color = Muted)
                OutlinedTextField(
                    value = controller.code,
                    onValueChange = controller::onCode,
                    label = { Text("Code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { controller.submitCode() },
                    enabled = !busy && controller.code.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Confirm") }
            }
            AuthStep.NEED_PASSWORD -> {
                Text("Two-step verification is on for this account.", style = MaterialTheme.typography.bodySmall, color = Muted)
                OutlinedTextField(
                    value = controller.password,
                    onValueChange = controller::onPassword,
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { controller.submitPassword() },
                    enabled = !busy && controller.password.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Unlock") }
            }
            else -> {
                Text("Starting…", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                Text(auth.prompt ?: auth.step.name.lowercase(), style = MaterialTheme.typography.bodySmall, color = Muted)
            }
        }

        auth.error?.let { Text(it, color = Color(0xFFE17076), style = MaterialTheme.typography.bodySmall) }
        controller.notice?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }

        if (showCredentials) {
            Text(
                "App credentials from my.telegram.org — typed once, stored encrypted on this phone. " +
                    "They are never in the APK and never shareable between installs.",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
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
        } else {
            TextButton(onClick = { showCredentials = true }) { Text("App credentials", color = Accent) }
        }

        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onDetails) { Text("Diagnostics", color = Muted, style = MaterialTheme.typography.labelSmall) }
    }
}

// ── chat list ────────────────────────────────────────────────────────────────
@Composable
private fun ChatList(controller: TelegramController, onDetails: () -> Unit) {
    val auth by controller.engine.auth.collectAsState()
    val busy by controller.engine.busy.collectAsState()
    val connection by controller.engine.connection.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Telegram", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text(
                    "${controller.selected.size} of ${TelegramController.MAX_MEMORY_CHATS} in memory · " +
                        "${controller.messages} lines · " +
                        if (auth.step == AuthStep.READY) connection else auth.step.name.lowercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                )
            }
            TextButton(onClick = { controller.toggleSelectMode() }) {
                Text(if (controller.selectMode) "Done" else "Select", color = Accent)
            }
        }

        OutlinedTextField(
            value = controller.listQuery,
            onValueChange = controller::onListQuery,
            placeholder = { Text("Search chats") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )

        if (controller.notice != null) {
            Text(
                controller.notice!!,
                style = MaterialTheme.typography.labelSmall,
                color = Accent,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }

        if (controller.visibleChats.isEmpty()) {
            EmptyList(controller, busy)
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(controller.visibleChats, key = { it.id }) { chat ->
                    ChatRow(
                        chat = chat,
                        preview = controller.previews[chat.id].orEmpty(),
                        inMemory = chat.id in controller.selected,
                        warm = chat.id in controller.warm,
                        selectMode = controller.selectMode,
                        onOpen = {
                            if (controller.selectMode) controller.toggleSelected(chat.id) else controller.open(chat)
                        },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { controller.loadChatList() }, enabled = !busy) {
                Text("Refresh list", color = Muted, style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDetails) {
                Text("Diagnostics", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
            Button(
                onClick = { controller.syncSelected() },
                enabled = !busy && controller.selected.isNotEmpty(),
            ) { Text(if (busy) "Syncing…" else "Sync") }
        }
    }
}

@Composable
private fun ChatRow(
    chat: StoredChat,
    preview: String,
    inMemory: Boolean,
    warm: Boolean,
    selectMode: Boolean,
    onOpen: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (inMemory && !selectMode) PanelHigh else Color.Transparent)
            .clickable(onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(chat.title, chat.id)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    chat.title.ifBlank { "chat ${chat.id}" },
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (warm) {
                    Spacer(Modifier.size(6.dp))
                    Text("warm", style = MaterialTheme.typography.labelSmall, color = Accent)
                }
            }
            Text(
                preview.ifBlank {
                    if (chat.messageCount > 0) "${chat.messageCount} stored lines" else "not fetched yet"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                maxLines = 1,
            )
        }
        Spacer(Modifier.size(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(clock(chat.newestMessageMs), style = MaterialTheme.typography.labelSmall, color = Muted)
            if (selectMode) {
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.size(18.dp).clip(CircleShape)
                        .background(if (inMemory) Accent else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (inMemory) "✓" else "",
                        color = Ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else if (inMemory) {
                Spacer(Modifier.height(6.dp))
                Text("memory", style = MaterialTheme.typography.labelSmall, color = Accent)
            }
        }
    }
}

@Composable
private fun Avatar(title: String, seed: Long, size: Int = 46) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(avatarColor(seed)),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials(title), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (size / 3).sp)
    }
}

@Composable
private fun EmptyList(controller: TelegramController, busy: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Nothing here yet", style = MaterialTheme.typography.titleMedium, color = Color.White)
        Text(
            if (busy) "Starting the client — the list appears as soon as Telegram answers."
            else "Refreshing asks Telegram for your conversation names, not a single message. " +
                "If you had chats before, Diagnostics says whether the file on disk could be read.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
    }
}

// ── one conversation ─────────────────────────────────────────────────────────
@Composable
private fun Thread(controller: TelegramController) {
    val chat = controller.openChat ?: return
    val inMemory = chat.id in controller.selected
    val warm = chat.id in controller.warm
    var showSearch by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(Panel).padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { controller.closeChat() }) { Text("‹", fontSize = 26.sp, color = Accent) }
            Avatar(chat.title, chat.id, size = 38)
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    chat.title.ifBlank { "chat ${chat.id}" },
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Text(
                    buildString {
                        append("${controller.openMessages.size} lines stored")
                        append(if (inMemory) " · in memory" else " · not in memory")
                        if (warm) append(" · warm")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Muted,
                    maxLines = 1,
                )
            }
            TextButton(onClick = { showSearch = !showSearch }) {
                Text("Search", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
        }

        if (showSearch) {
            OutlinedTextField(
                value = controller.chatQuery,
                onValueChange = controller::onChatQuery,
                placeholder = { Text("Search in this chat") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = { controller.toggleSelected(chat.id) }) {
                Text(if (inMemory) "Remove from memory" else "Add to memory", color = Accent, style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = { controller.toggleWarm(chat.id) }) {
                Text(if (warm) "Warm ✓" else "Keep warm", color = if (warm) Accent else Muted, style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { controller.summarise() }) {
                Text("Summarise", color = Accent, style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = { controller.draftReply() }) {
                Text("Reply", color = Accent, style = MaterialTheme.typography.labelSmall)
            }
        }

        if (controller.openMessages.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("No messages on this phone yet", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(
                    "Fetching is per chat and never automatic: Telegram asks clients to wait, and a chat " +
                        "nobody asked for should stay untouched.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                )
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                itemsIndexed(controller.openMessages, key = { _, message -> message.id }) { index, message ->
                    val previous = controller.openMessages.getOrNull(index - 1)
                    val newDay = previous == null || dayLabel(previous.dateMs) != dayLabel(message.dateMs)
                    if (newDay) DaySeparator(message.dateMs)
                    Bubble(message) { controller.openActions(message) }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { controller.fetchOlder() }, enabled = !controller.loadingMore) {
                Text(if (controller.loadingMore) "loading…" else "Older", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = { controller.fetchNewest() }) { Text("Fetch newest") }
        }
    }
}

@Composable
private fun DaySeparator(ms: Long) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center) {
        Text(
            dayLabel(ms),
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Panel).padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun Bubble(message: StoredTelegramMessage, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .widthIn(max = 300.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 14.dp, topEnd = 14.dp,
                        bottomStart = if (message.outgoing) 14.dp else 4.dp,
                        bottomEnd = if (message.outgoing) 4.dp else 14.dp,
                    ),
                )
                .background(if (message.outgoing) BubbleOut else BubbleIn)
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            Text(message.text, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(
                clock(message.dateMs),
                style = MaterialTheme.typography.labelSmall,
                color = if (message.outgoing) Color(0xFFB9D6F0) else Muted,
                modifier = Modifier.align(Alignment.End).padding(top = 2.dp),
            )
        }
    }
}

// ── one message ──────────────────────────────────────────────────────────────
/**
 * The point of the whole redesign: the owner can put a finger on one message in one chat and have the
 * assistant work on *that*, instead of asking it to guess which conversation they meant.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActions(controller: TelegramController) {
    val message = controller.actionMessage ?: return
    val clipboard = LocalClipboardManager.current

    ModalBottomSheet(onDismissRequest = { controller.closeActions() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text("Message", style = MaterialTheme.typography.labelMedium, color = Muted)
            Text(
                message.text.take(280),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            Text(
                "The assistant receives this message with two lines either side, from " +
                    "«${controller.openChat?.title ?: "this chat"}».",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { controller.askAbout(message) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Ask the assistant about this") }
            TextButton(
                onClick = { controller.draftReply() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Draft a reply in my voice", color = Accent) }
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(message.text))
                    controller.closeActions()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy text", color = Muted) }
            Spacer(Modifier.height(12.dp))
        }
    }
}

// ── diagnostics, collapsed ───────────────────────────────────────────────────
/**
 * Everything the old screen showed all the time, behind one word. The facts did not get less useful; they
 * stopped competing with the chat list for attention.
 */
@Composable
private fun Details(controller: TelegramController, onClose: () -> Unit) {
    val auth by controller.engine.auth.collectAsState()
    val log by controller.engine.log.collectAsState()
    val connection by controller.engine.connection.collectAsState()
    val busy by controller.engine.busy.collectAsState()

    Column(Modifier.fillMaxSize().background(Ink).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Telegram diagnostics", style = MaterialTheme.typography.titleMedium, color = Color.White)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = Accent) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            KeyValue("TDLib", if (controller.supported) "linked" else "stub — not in this build")
            KeyValue("Session", auth.step.name.lowercase().replace('_', ' '))
            KeyValue("Connection", connection)
            KeyValue("Chats known", controller.chats.size.toString())
            KeyValue("In memory", "${controller.selected.size} / ${TelegramController.MAX_MEMORY_CHATS}")
            KeyValue("Warm", controller.warm.size.toString())
            KeyValue("Messages stored", controller.messages.toString())
            KeyValue("Session on disk", "${controller.databaseMb} MB in td/db")
            auth.error?.let { Text(it, color = Color(0xFFE17076), style = MaterialTheme.typography.bodySmall) }
            controller.storeProblems.forEach { (file, why) ->
                Text("could not read $file — $why", color = Color(0xFFE17076), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { controller.reloadStored() }) { Text("Re-read", color = Muted) }
                TextButton(onClick = { controller.logSnapshot() }) { Text("Log state", color = Muted) }
                TextButton(onClick = { controller.reconnect() }, enabled = controller.supported) {
                    Text("Restart TDLib", color = Muted)
                }
            }
            TextButton(onClick = { controller.forgetEverything() }) {
                Text("Forget account data", color = Color(0xFFE17076))
            }
            Spacer(Modifier.height(6.dp))
            Text("Activity", style = MaterialTheme.typography.labelMedium, color = Color.White)
            if (busy) Text("working…", style = MaterialTheme.typography.labelSmall, color = Accent)
            log.takeLast(60).reversed().forEach { line ->
                Text(line, style = MaterialTheme.typography.labelSmall, color = Muted)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Unsupported() {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Telegram is not in this build", style = MaterialTheme.typography.titleMedium, color = Color.White)
        Text(
            "libtdjson.so is missing, so the client is a stub. Run the TDLib workflow and rebuild; " +
                "this screen will not pretend to sync.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFFE17076),
        )
    }
}
