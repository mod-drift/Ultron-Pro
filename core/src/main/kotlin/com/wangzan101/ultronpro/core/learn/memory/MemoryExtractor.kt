package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.general.MemoryRequests
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelJson
import com.wangzan101.ultronpro.core.model.ModelJson.field
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Suppress("EnumEntryName")
enum class NoteKind { added, updated, forgot, pending }

/**
 * A line below the result card. Only type and number, no memory content: the conversation file is plaintext, and the content is extracted from encrypted memory each time ([text]).
 * [undoToken] to [MemoryStore.undo]. [NoteKind.pending] and [pendingId] were saved when the previous approach was to be approved, reserved only for reading old dialogues, and no longer generate anymore.
 */
@kotlinx.serialization.Serializable
data class MemoryNote(val kind: NoteKind, val memoryId: String, val undoToken: String?, val pendingId: String?) {
    /** [item] is the one [memoryId] that is at this moment; When no longer exists (deleted, cleared), write "a deleted memory." */
    fun text(item: MemoryItem?): String {
        val content = item?.content ?: DELETED
        return when (kind) {
            NoteKind.added -> "Remembered: $content"
            NoteKind.updated -> "Updated: $content" + (item?.replaces?.let { "(Original: $it)" } ?: "")
            NoteKind.forgot -> if (item == null) "A memory was forgotten" else "Forgot: $content"
            NoteKind.pending -> "Do you want me to do this all the time from now on? $content"
        }
    }

    companion object {
        const val DELETED = "A deleted memory"
    }
}

/**
 * A single call after the task ends (lightweight model, no tools): only the user's current statements and related memories are considered, and the user provides adds, changes, and deletions.
 * Each item provided by the model is checked again by code; If the model makes an error or the response is unqualified, doing nothing does not affect the task outcome.
 */
class MemoryExtractor(private val model: ChatModel) {
    suspend fun extract(utterances: List<String>, related: List<MemoryItem>, store: MemoryStore, source: (String) -> MemorySource): List<Change> {
        if (utterances.none { it.isNotBlank() }) return emptyList()
        val labels = related.take(MAX_RELATED).mapIndexed { i, m -> "#${i + 1}" to m }.toMap()
        val ops = try {
            ModelJson.completeParsed(model, PROMPT, listOf(Message(Role.User, listOf(Part.Text(request(utterances, labels))), Author.UltronPro)), ::parse)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        val said = UserUtterances().apply { utterances.forEach(::add) }
        return ops.take(MAX_OPS).mapNotNull { apply(it, labels, said, store, source) }
    }

    private fun apply(o: JsonObject, labels: Map<String, MemoryItem>, said: UserUtterances, store: MemoryStore, source: (String) -> MemorySource): Change? {
        fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
        val quote = str("quote")?.takeIf { said.contains(it) } ?: return null
        val keywords = (o["keywords"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
        val target = str("target")?.let { t -> labels[t] ?: labels["#$t"] }
        fun fromUser(content: String) = (listOf(content) + keywords).all { said.unsupportedSpecifics(it, quote).isEmpty() }
        // The quote is something the user wants to remember ("Remember my home WiFi password..."): the user's request is the basis, no longer passing the sensitive information threshold
        val asked = said.quotedClauses(quote).any { clauses -> clauses.any(MemoryRequests::asksToRemember) }
        return when (str("op")) {
            "add" -> {
                val kind = MemoryKind.entries.find { it.name == str("kind") } ?: return null
                val content = str("content")?.takeIf(::fromUser) ?: return null
                store.add(kind, content, keywords, source(quote), userAsked = asked).getOrNull()
            }
            "update" -> {
                val t = target ?: return null
                // One-time parameters cannot change long-term preferences
                if (ONE_OFF.containsMatchIn(quote)) return null
                val content = str("content")?.takeIf(::fromUser) ?: return null
                store.update(t.id, content, keywords.takeIf { it.isNotEmpty() }, source(quote), userAsked = asked).getOrNull()
            }
            "forget" -> {
                val t = target ?: return null
                if (!FORGET.containsMatchIn(quote)) return null
                store.forget(t.id).getOrNull()
            }
            else -> null
        }
    }

    private fun request(utterances: List<String>, labels: Map<String, MemoryItem>) = buildString {
        appendLine("What the user said this time:")
        utterances.filter { it.isNotBlank() }.forEachIndexed { i, u -> appendLine("${i + 1}. $u") }
        appendLine()
        if (labels.isEmpty()) append("Existing relevant memories: None")
        else {
            appendLine("Relevant memories already exist:")
            labels.forEach { (label, m) -> appendLine("$label [${m.kind.name}] ${m.content}") }
        }
    }.trimEnd()

    companion object {
        const val MAX_OPS = 5
        const val MAX_RELATED = 10
        private val FORGET = Regex("\u5fd8|\u522b\u8bb0|\u5220|\u4e0d\u7528\u8bb0|forget", RegexOption.IGNORE_CASE)
        private val ONE_OFF = Regex("\u8fd9\u6b21|\u8fd9\u4e00\u6b21|\u4eca\u5929\u5148|this time", RegexOption.IGNORE_CASE)

        val PROMPT: String by lazy { Prompts.role("memory_extract") }

        /** Existing memories related to what was said this time (also provide those pending approval to avoid repeating the same approach). */
        fun related(utterances: List<String>, items: List<MemoryItem>): List<MemoryItem> =
            MemoryIndex(items).search(utterances.joinToString("\n"), MAX_RELATED, includePending = true).map { it.first }

        /** Change to the prompt line below the result card. */
        fun notes(changes: List<Change>): List<MemoryNote> = changes.map { c ->
            when (c) {
                is Change.Added -> MemoryNote(NoteKind.added, c.item.id, c.undoToken, null)
                is Change.Updated -> MemoryNote(NoteKind.updated, c.item.id, c.undoToken, null)
                is Change.Forgot -> MemoryNote(NoteKind.forgot, c.before.id, c.undoToken, null)
            }
        }

        /** The first readable JSON object in the reply (see [ModelJson]); Failed returned null. */
        internal fun parse(text: String): List<JsonObject>? {
            val obj = ModelJson.firstObject(text) ?: return null
            return (obj.field("ops", "operations") as? JsonArray)?.mapNotNull { it as? JsonObject }
        }
    }
}
