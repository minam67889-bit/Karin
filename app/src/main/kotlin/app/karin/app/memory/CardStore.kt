package app.karin.app.memory

import app.karin.app.store.EncryptedJson
import app.karin.common.Bilingual
import app.karin.common.FarsiNormalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * Typed cards — the "trunk" of the memory tree (IVA's model, adopted in D-057): notes, people,
 * decisions and ideas, each with a type the user chose and an optional "core" flag meaning
 * "always in the prompt".
 *
 * Everything here works with **no model at all**, which is the point: capture and recall should not
 * be hostage to llama.cpp compiling.
 */
@Serializable
data class Card(
    val id: String,
    val kind: String,          // NOTE | PERSON | DECISION | IDEA | FACT
    val title: String,
    val body: String = "",
    val core: Boolean = false,
    val tags: List<String> = emptyList(),
    val createdAt: Long,
    val updatedAt: Long,
    val source: String = "manual",
)

class CardStore(private val store: EncryptedJson) {
    private val serializer = ListSerializer(Card.serializer())
    private val name = "cards.json"

    fun all(): List<Card> = store.read(name, serializer, emptyList()).sortedByDescending { it.updatedAt }

    fun save(card: Card) {
        val next = all().filterNot { it.id == card.id } + card
        store.write(name, serializer, next)
    }

    fun delete(id: String) = store.write(name, serializer, all().filterNot { it.id == id })

    /** Core cards, bounded so the system prompt stays small. */
    fun coreCards(maxChars: Int = 1_200): List<Card> {
        var used = 0
        return all().filter { it.core }.sortedByDescending { it.updatedAt }.takeWhile {
            used += it.title.length + it.body.length + 8
            used <= maxChars
        }
    }

    /**
     * Keyword search that respects how Persian is actually typed: ي/ی, ك/ک, Arabic digits and
     * ZWNJ are normalised on both sides before comparison, otherwise "می‌روم" and "ميروم" never meet.
     * Persian and English are searched with the same tokenizer, so a mixed card is found from either
     * language (D-062).
     */
    fun search(query: String): List<Card> {
        val terms = Bilingual.searchTokens(query, minLength = 2, limit = 12)
        if (terms.isEmpty()) return all()
        return all().map { card ->
            val haystack = FarsiNormalizer.normalize("${card.title} ${card.body} ${card.kind} ${card.tags.joinToString(" ")}")
            val hits = terms.count { haystack.contains(it) }
            card to hits
        }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Card, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .map { it.first }
    }
}
