package com.wangzan101.ultronpro.core.general

import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.learn.memory.Change
import com.wangzan101.ultronpro.core.learn.memory.MemoryContext
import com.wangzan101.ultronpro.core.learn.memory.MemoryIndex
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemoryRejected
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ArgError
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.Concurrency
import com.wangzan101.ultronpro.core.tool.EvidenceLog
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.argStr
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.ok
import com.wangzan101.ultronpro.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val MEMORY_SEARCH_LIMIT = 8

/**
 * According to the rules, I won't accept it (not as the user said, without clear need for deletion): This is a response to this point, not an operational malfunction. Excluding consecutive failures—
 * When a user wants to remember several entries at once, it's normal for some to be left uncollected. If you stop the entire task with "Operation Consecutive Failures," the saved entries will also be considered failures.
 * Still marked as non-recoverable: do not try the same item again. If storage is full or can't be read, don't go to this point for real issues.
 *
 * There is an upper limit: the same item (same parameters, same reason) is re-proposed, or more than [com.wangzan101.ultronpro.core.tool.MAX_QUIET_MEMORY_REFUSALS] items are not accepted in a single task,
 * No longer marked as "not counted as a failure"; if three consecutive strokes occur, the guard stops the game (see [ToolContext.noteMemoryRefusal]).
 */
private fun refused(ctx: ToolContext, a: Args, error: String, message: String): ToolExecution {
    val result = fail(error, message, recoverable = false)
    return if (ctx.noteMemoryRefusal("${a.tool.name}|$error|${a.o}")) ToolExecution(JsonObject(result.content + ("counts_as_failure" to JsonPrimitive(false))))
    else result
}

/** I only provided the memories and what the user said this time. */
private fun memoryOn(ctx: ToolContext) = ctx.config.memory != null && ctx.config.utterances != null

internal object MemorySearch : AgentTool {
    override val verb = Verb.MemorySearch
    override val label = "Searching for memories"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("memory_search",
        Prompts.tool("memory_search"),
        mapOf("query" to str("Words to look for, 1-100 characters.")), listOf("query"))

    override fun available(ctx: ToolContext) = memoryOn(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val q = a.str("query", max = 100)!!
        // Searching is not recall by relevance: the same word appears in several memories and is listed as usual, and only after modification or deletion can you find the user pointing to the item
        val found = MemoryIndex(ctx.config.memory!!.items.value).lookup(q, MEMORY_SEARCH_LIMIT)
        ctx.noteMemorySearch(found.map { (m, _) -> m.id })
        return ok {
            put("memories", JsonArray(found.map { (m, _) ->
                buildJsonObject {
                    put("id", m.id); put("kind", m.kind.name); put("content", m.content)
                    // ULTRON-PRO summarizes it itself: it's not what users say, but labels it
                    if (m.source.type == MemoryContext.INFERRED) put("inferred", true)
                }
            }))
        }
    }

    /** What I remember is what the user used to say: leave the facts provided by the user to verify. The few points ULTRON-PRO summarized themselves are not just user statements, but facts found by a separate tool. */
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (r.content["ok"] != JsonPrimitive(true)) return emptyList()
        val (own, said) = (r.content["memories"] as? JsonArray).orEmpty().partition { (it as? JsonObject)?.get("inferred") == JsonPrimitive(true) }
        fun lines(list: List<JsonElement>, head: String) =
            list.joinToString("\n", head) { m -> ((m as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty() }
        return listOfNotNull(
            said.takeIf { it.isNotEmpty() }?.let { Observation(ObsKind.UserSaid, lines(it, "Memory Retrieval \"${o.argStr("query")}\": [[[1]]"), source = "memory") },
            // The summarized items are things found by the tool, not facts provided by the user: the ledger is credited with the source
            own.takeIf { it.isNotEmpty() }?.let {
                Observation(ObsKind.Fact, lines(it, "Found by memory search \"[${o.argStr("query")}\", previously summarized by ULTRON-PRO (not what the user said): \n"), source = "memory")
            },
        )
    }
}

/** Only the ULTRON-PRO itself is modified, without touching the screen or the external world. */
internal object MemorySave : AgentTool {
    override val verb = Verb.MemorySave
    override val label = "Write it into memory"
    override val risk = Risk.Read
    override val def = ToolDef("memory_save",
        Prompts.tool("memory_save"),
        mapOf(
            "kind" to str("fact = about the user, preference = what the user likes, procedure = how the user wants a kind of task done.", listOf("fact", "preference", "procedure")),
            "content" to str("One sentence in the third person, at most 200 characters, e.g. When ordering takeout, users don't want cilantro."),
            "quote" to str("The user's exact words this is based on."),
            "keywords" to buildJsonObject {
                put("type", "array"); put("description", "Optional, up to 8 search words incl. synonyms.")
                put("items", buildJsonObject { put("type", "string") })
            },
        ), listOf("kind", "content", "quote"))

    override fun available(ctx: ToolContext) = memoryOn(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.str("kind")!!.let { k -> MemoryKind.entries.find { it.name == k } ?: throw ArgError("kind", "must be fact, preference or procedure") }
        val content = a.str("content", max = MemoryStore.MAX_CONTENT)!!
        val quote = a.str("quote", max = 1000)!!
        val keywords = a.strList("keywords", 0, MemoryStore.MAX_KEYWORDS, itemMax = 30) ?: emptyList()
        val utterances = ctx.config.utterances!!
        // Citations come from the user's original words in this round, or clearly confirmed in the strictly registered previous round; The screen, webpage, and assistant suggestions themselves do not count
        if (!utterances.containsMemoryQuote(quote)) return refused(ctx, a, "quote_not_from_user", Feedback["memory.quote_not_from_user"])
        val store = ctx.config.memory!!
        // If the quotes match, the specific values in the content (address, number, name) must be what the user has said, and cannot be added from the screen.
        // Users have enabled "Let ULTRON-PRO summarize and record themselves," and this round of direct reminders is acceptable: save as usual, but the source is recorded as ULTRON-PRO's summary, not impersonating what the user said
        val inferred = (listOf(content) + keywords).any { utterances.unsupportedMemorySpecifics(it, quote).isNotEmpty() }
        if (inferred) {
            if (!store.inferenceAllowed()) return refused(ctx, a, "content_not_from_user", Feedback["memory.content_not_from_user"])
            // Running it isn't about taking whatever you see: the quote should fall on the half of the sentence the user says themselves and the user remembers.
            // Otherwise, even a casual phrase like "Help me check this webpage" can be used as a quote, storing words from the screen or webpage;
            // In 'Don't remember my address, remember I like drinking tea,' the first half of the sentence is also not acceptable—the second half should be remembered
            if (utterances.quotedClauses(quote).none { clauses -> clauses.any(MemoryRequests::asksToRemember) }) {
                return refused(ctx, a, "inference_not_requested", Feedback["memory.inference_not_requested"])
            }
        }
        // The user wants to remember and the content is from their own words: keep it as is, and the password and number are the same ("Remember my home WiFi password is..."), and the user's request is the basis.
        // ULTRON-PRO's own summary (specific values not specified by users) still pass the sensitive information test
        val added = store.add(kind, content, keywords, MemorySource(if (inferred) MemoryContext.INFERRED else "user_said", quote.trim(),
            ctx.config.conversationId, store.clock(), ctx.config.runSpec?.provenance?.origin?.name), userAsked = !inferred)
        added.getOrNull()?.let(ctx::noteSaved)
        return added.fold(
            onSuccess = { c ->
                ok {
                    put("id", c.item.id); put("kind", c.item.kind.name); put("status", c.item.status.name)
                    if (inferred) { put("inferred", true); put("note", Feedback["memory.saved_as_inferred"]) }
                }.committing()
            },
            onFailure = { e ->
                when ((e as? MemoryRejected)?.code) {
                    "sensitive" -> refused(ctx, a, "sensitive", Feedback["memory.sensitive"])
                    "memory_full" -> fail("memory_full", Feedback["memory.full"], recoverable = false)
                    "unavailable" -> fail("memory_unavailable", Feedback["memory.unavailable"], recoverable = false)
                    "too_long" -> throw ArgError("content", "must be 1-${MemoryStore.MAX_CONTENT} characters")
                    else -> throw e
                }
            },
        )
    }
}

/** If the user explicitly requests this round, change or delete one according to the stable number returned by memory_search; Changes are left to the existing result prompt and undo mechanism. */
internal object MemoryEdit : AgentTool {
    override val verb = Verb.MemoryEdit
    override val label = "Modify memories"
    override val risk = Risk.Read
    override val def = ToolDef("memory_edit",
        Prompts.tool("memory_edit"),
        mapOf(
            "op" to str("update = replace content and optionally keywords; delete = forget the entry.", listOf("update", "delete")),
            "id" to str("Exact stable id returned by memory_search. Never guess an id or choose between multiple plausible entries."),
            "content" to str("For update: the replacement sentence, at most 200 characters."),
            "quote" to str("The current user message explicitly requesting this update or deletion."),
            "keywords" to buildJsonObject {
                put("type", "array"); put("description", "For update: optional replacement search words, up to 8.")
                put("items", buildJsonObject { put("type", "string") })
            },
        ), listOf("op", "id", "quote"))

    override fun available(ctx: ToolContext) = memoryOn(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val op = a.str("op")!!
        val id = a.str("id", max = 200)!!
        val quote = a.str("quote", max = 1000)!!
        val content = a.str("content", max = MemoryStore.MAX_CONTENT)
        val keywords = a.strList("keywords", 0, MemoryStore.MAX_KEYWORDS, itemMax = 30)
        if (op == "update" && content == null) throw ArgError("content", "required for update")
        val utterances = ctx.config.utterances!!
        // Use the full original quotation to judge and deny the negative, avoiding the model only extracting "delete from the 'do not delete' section."
        val messages = utterances.matchingCurrentMessages(quote)
        if (messages.isEmpty()) return refused(ctx, a, "quote_not_from_user", Feedback["memory.edit_quote_not_from_user"])
        if (op != "update" && op != "delete") throw ArgError("op", "must be update or delete")
        // The words clearly say it should be changed (deleted), not that it doesn't mean no, nor is it 'if I say ...... "What would you do?" is just a question; Statements in each language are in MemoryRequests
        if (!MemoryRequests.requested(op, quote, messages)) return refused(ctx, a, "edit_not_requested", Feedback["memory.edit_not_requested"])
        val candidates = ctx.memorySearchCandidates()
        if (candidates == null || id !in candidates) {
            return fail("not_found", Feedback["memory.not_found"], recoverable = true)
        }
        if (candidates.size > 1 && !quotesExactId(quote, id)) {
            return fail("ambiguous_target", Feedback["memory.ambiguous_target"], recoverable = false)
        }
        val store = ctx.config.memory!!
        // This original entry: the specific values (address, number, name) inside still carry the non-new addition
        val before = store.items.value.firstOrNull { it.id == id }
        var carried = false
        if (op == "update") {
            val texts = listOf(content!!) + keywords.orEmpty()
            val known = before?.let { listOf(it.content) + it.keywords }.orEmpty()
            if (texts.any { utterances.unsupportedEditSpecifics(it, quote, known).isNotEmpty() }) {
                return refused(ctx, a, "content_not_from_user", Feedback["memory.edit_content_not_from_user"])
            }
            // The new content has specific values that only hold up thanks to the old one (user didn't say this round).
            carried = texts.any { utterances.unsupportedSpecifics(it, quote).isNotEmpty() }
        }
        // The rewrite that ULTRON-PRO summarized itself is still summarized by the user: the specific values inside are still not what the user said. Only when the user has already spoken the content themselves does it be recorded as the user speaking
        val type = if (carried && before?.source?.type == MemoryContext.INFERRED) MemoryContext.INFERRED else "user_said"
        val changed: Result<Change> = when (op) {
            "update" -> store.update(id, content!!, keywords,
                MemorySource(type, quote.trim(), ctx.config.conversationId, store.clock(), ctx.config.runSpec?.provenance?.origin?.name), userAsked = true)
            "delete" -> store.forget(id)
            else -> throw ArgError("op", "must be update or delete")
        }
        changed.getOrNull()?.let(ctx::noteSaved)
        return changed.fold(
            onSuccess = { c ->
                ok {
                    put("op", op); put("id", id)
                    when (c) {
                        is Change.Updated -> { put("kind", c.item.kind.name); put("status", c.item.status.name) }
                        is Change.Forgot -> put("deleted", true)
                        else -> Unit
                    }
                }.committing()
            },
            onFailure = { e ->
                when ((e as? MemoryRejected)?.code) {
                    "unavailable" -> fail("memory_unavailable", Feedback["memory.unavailable"], recoverable = false)
                    "not_found" -> fail("not_found", Feedback["memory.not_found"], recoverable = true)
                    "duplicate_id" -> fail("ambiguous_target", Feedback["memory.ambiguous_target"], recoverable = false)
                    "too_long" -> throw ArgError("content", "must be 1-${MemoryStore.MAX_CONTENT} characters")
                    else -> throw e
                }
            },
        )
    }

    private fun quotesExactId(quote: String, id: String): Boolean =
        Regex("(?<![A-Za-z0-9_-])" + Regex.escape(id) + "(?![A-Za-z0-9_-])").containsMatchIn(quote)
}
