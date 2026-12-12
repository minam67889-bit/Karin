package app.karin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.karin.app.AppSession

/**
 * Primary memory-first home screen:
 * - Prominent "What would you like to remember?" prompt
 * - Quick access to Record & Telegram
 * - People strip (from live cards/speakers/Telegram chats)
 * - Timeline & Memory Activity backed by real encrypted stores
 */
@Composable
fun HomeScreen(
    session: AppSession,
    onAsk: (String) -> Unit,
    onOpenRecord: () -> Unit,
    onOpenTelegram: () -> Unit,
    onOpenMemory: () -> Unit,
) {
    var prompt by remember { mutableStateOf("") }
    val cards = remember { session.cards.all() }
    val people = remember(cards) { cards.filter { it.kind.equals("PERSON", ignoreCase = true) } }
    val memories = remember { session.memoryPipeline.active() }
    val transcripts = remember { session.transcripts.list().take(5) }
    val telegramChats = remember { session.telegram.chats().take(6) }
    val telegramCount = remember { session.telegram.messages().size }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(KarinPalette.Obsidian),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Karin", style = MaterialTheme.typography.labelMedium, color = KarinPalette.Accent)
                Text(
                    "Your personal memory",
                    style = MaterialTheme.typography.headlineMedium,
                    color = KarinPalette.TextPrimary,
                )
            }
        }

        item {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                placeholder = { Text("What would you like to remember?", color = KarinPalette.TextMuted) },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = KarinPalette.SurfaceHigh,
                    unfocusedContainerColor = KarinPalette.Surface,
                    focusedBorderColor = KarinPalette.Accent,
                    unfocusedBorderColor = KarinPalette.Hairline,
                ),
                trailingIcon = {
                    if (prompt.isNotBlank()) {
                        Text(
                            "Ask",
                            color = KarinPalette.Accent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(end = 12.dp).clickable {
                                val q = prompt.trim()
                                prompt = ""
                                onAsk(q)
                            },
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                QuickActionCard(
                    title = "Record",
                    subtitle = "${transcripts.size} recent clips",
                    accent = KarinPalette.Rose,
                    onClick = onOpenRecord,
                    modifier = Modifier.weight(1f),
                )
                QuickActionCard(
                    title = "Telegram",
                    subtitle = "$telegramCount synced msgs",
                    accent = KarinPalette.Accent,
                    onClick = onOpenTelegram,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            SectionHeader("People", action = "View all", onAction = onOpenMemory)
            Spacer(Modifier.height(10.dp))
            val labels = (people.map { it.title } + telegramChats.map { it.title }).filter { it.isNotBlank() }.distinct().take(10)
            if (labels.isEmpty()) {
                EmptyHint("People you speak with on Telegram or in recordings appear here.")
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(labels) { name ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { onAsk("What do I remember about $name?") },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(KarinPalette.SurfaceHigh)
                                    .border(1.dp, KarinPalette.Hairline, CircleShape),
                            ) {
                                Text(name.take(1).uppercase(), color = KarinPalette.Accent, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = KarinPalette.TextSecondary)
                        }
                    }
                }
            }
        }

        item {
            SectionHeader("Timeline", action = "Memory", onAction = onOpenMemory)
            Spacer(Modifier.height(10.dp))
            val items = memories.take(4)
            if (items.isEmpty() && cards.isEmpty()) {
                EmptyHint("Events, decisions, and promises extracted from your conversations appear in chronological order.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items.forEach { m ->
                        MemoryRowCard(badge = m.kind, text = m.claim, meta = m.sourceKind)
                    }
                    if (items.isEmpty()) {
                        cards.take(4).forEach { c ->
                            MemoryRowCard(badge = c.kind, text = c.title, meta = c.source)
                        }
                    }
                }
            }
        }

        item {
            SectionHeader("Memory Activity")
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = KarinPalette.Surface,
                modifier = Modifier.fillMaxWidth().border(1.dp, KarinPalette.Hairline, RoundedCornerShape(18.dp)),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Conversations indexed: ${telegramChats.size} chats · $telegramCount messages", color = KarinPalette.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                    Text("Voice transcripts: ${session.transcripts.list().size}", color = KarinPalette.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                    Text("Long-term memories: ${memories.size + cards.size}", color = KarinPalette.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                    val conflicts = session.memoryPipeline.conflicts().size
                    if (conflicts > 0) {
                        Text("$conflicts contradiction(s) awaiting review", color = KarinPalette.PromiseAmber, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionCard(title: String, subtitle: String, accent: androidx.compose.ui.graphics.Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = KarinPalette.Surface,
        modifier = modifier.border(1.dp, KarinPalette.Hairline, RoundedCornerShape(18.dp)).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = KarinPalette.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = KarinPalette.TextSecondary)
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = KarinPalette.TextPrimary)
        if (action != null && onAction != null) {
            Text(action, style = MaterialTheme.typography.labelMedium, color = KarinPalette.Accent, modifier = Modifier.clickable(onClick = onAction))
        }
    }
}

@Composable
private fun MemoryRowCard(badge: String, text: String, meta: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = KarinPalette.Surface,
        modifier = Modifier.fillMaxWidth().border(1.dp, KarinPalette.Hairline, RoundedCornerShape(16.dp)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("$badge · $meta", style = MaterialTheme.typography.labelMedium, color = KarinPalette.Accent)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = KarinPalette.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = KarinPalette.Surface,
        modifier = Modifier.fillMaxWidth().border(1.dp, KarinPalette.Hairline, RoundedCornerShape(16.dp)),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = KarinPalette.TextMuted, modifier = Modifier.padding(16.dp))
    }
}
