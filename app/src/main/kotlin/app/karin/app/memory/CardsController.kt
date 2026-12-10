package app.karin.app.memory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.karin.app.AppSession
import app.karin.common.Ulid

/** Capture and recall with no model involved — the part of the app that works on day one. */
class CardsController(private val session: AppSession) {

    var query by mutableStateOf("")
        private set
    var cards by mutableStateOf(session.cards.all())
        private set

    val visible: List<Card> get() = if (query.isBlank()) cards else session.cards.search(query)

    fun search(text: String) { query = text }

    fun refresh() { cards = session.cards.all() }

    fun add(kind: String, title: String, body: String, core: Boolean, tags: List<String> = emptyList()) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        session.cards.save(
            Card(
                id = Ulid.at(now), kind = kind, title = trimmed, body = body.trim(),
                core = core, tags = tags, createdAt = now, updatedAt = now,
            ),
        )
        refresh()
    }

    fun toggleCore(card: Card) {
        session.cards.save(card.copy(core = !card.core, updatedAt = System.currentTimeMillis()))
        refresh()
    }

    fun delete(card: Card) {
        session.cards.delete(card.id)
        refresh()
    }

    val coreCount: Int get() = cards.count { it.core }
}
