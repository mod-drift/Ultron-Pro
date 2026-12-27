package com.wangzan101.ultronpro.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * OpenAI Chat Completions compatible endpoints (DeepSeek/Qwen/Kimi/GLM/OpenRouter/local services, etc.). Differences are only placed in [capabilities].
 *
 * Different schools place their thinking content differently: `reasoning_content`, `reasoning`, or `content` is a block array, and the thinking is in `thinking` blocks.
 * Write down the received thoughts from which address and location ([[ReasoningVia], where [Part.Thinking.opaque]]), and return the request with the tool to its original location:
 * Some providers require the tool to think before and after the call and then return it, refusing to send it back. Only send messages received from this address; don't send reflections from other sources
 * (Service providers who do not recognize this field will not receive it.) [reasoningField] is the thinking field specified in the model list (`reasoning_content` or 
 * `reasoning`): Clearly written thoughts with unknown origins (the history preserved in the old version) are also transmitted as they are.
 * When Thinking Intensity is selected, another `reasoning_effort`; If the service provider does not specify the tier in the list, the value will not be received here.
 *
 * Reply to the upper limit only when the model data specifies the upper limit; if noted, use the server's default. Different interpretations of it vary
 * (The o series only recognizes `max_completion_tokens`; some providers have their own limits.) When the caller executes only one tool call per round ([[SingleToolCall])
 * Requests with tools `parallel_tool_calls: false` are not recognized by many unofficial service providers. These optional fields ([[OPTIONAL_FIELDS]) Server returns 400 (or 422, e.g., Mistral does not accept redundant fields)
 * Remove the name when called and resend it; this model will not be added after that (see [withoutRejectedFields]), so the request will not fail because of them.
 * When given [promptCacheKey] (the conversation's session number), it sends `prompt_cache_key`, and OpenAI routes requests from the same conversation to a single location to hit the prompt cache;
 * This is also an optional field; if you don't recognize the service provider, remove it from the photo.
 */
class OpenAiCompatModel(
    baseUrl: String,
    private val apiKey: String?,
    private val model: String,
    override val capabilities: Capabilities,
    private val http: OkHttpClient,
    reasoningField: String? = null,
    /** Each request is accompanied by a header (client ID, session number required by the service provider, etc., see [ClientHeaders]); The head of the Key is added by the adapter itself. */
    private val headers: Map<String, String> = emptyMap(),
    /** User-selected thinking intensity (`reasoning_effort`); null does not issue. */
    private val reasoningEffort: String? = null,
    private val keySupplier: (() -> String?)? = null,
    /** Each key result is submitted to the key pool for accounting: rejected (429/401/403) with HTTP status code, and a successful notification (see [KeyLedger]). */
    private val keyLedger: KeyLedger? = null,
    /** Conversation session number that triggers `prompt_cache_key`; null does not issue. */
    private val promptCacheKey: String? = null,
) : StreamingChatModel {
    override val name: String get() = model
    private val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
    private val declaredVia = ReasoningVia.ofField(reasoningField)
    private val json = Json { ignoreUnknownKeys = true }
    private val maxTokens = OutputLimit.known(capabilities)
    /** Optional fields rejected by the server ([OPTIONAL_FIELDS]), and will not be sent afterward. Each task builds a model, possibly using several coroutines simultaneously. */
    private val rejectedFields: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /**
     * The non-stream reply from this endpoint recognizes "to call the tool" (`finishReason: tool_calls`) but fails to provide [`tool_calls`
     * (Non-streaming channel conversion for compatible endpoints in AgentScope Platform has a defect). After placement, all requests go through streaming, and the stream channel is complete.
     */
    private val streamForToolCalls = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun resolveKey(): String? = keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey

    private companion object {
        val MARKABLE_ROLES = setOf("system", "user", "tool")
        val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }
        /** The last SSE: only after receiving it is the end of the story. */
        const val STREAM_DONE = "[DONE]"
        const val MAX_TOKENS = "max_tokens"
        const val PARALLEL_TOOL_CALLS = "parallel_tool_calls"
        const val PROMPT_CACHE_KEY = "prompt_cache_key"
        /** Fields that can be used without being published, and can be removed when the server does not recognize them. */
        val OPTIONAL_FIELDS = listOf(MAX_TOKENS, PARALLEL_TOOL_CALLS, PROMPT_CACHE_KEY)
    }

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        // This endpoint acknowledges "to call the tool" but does not provide tool_calls (see [streamForToolCalls]): the streaming channel is complete,
        // Resend it once using streaming, and change all requests to streaming, so that this non-stream request is not wasted afterward.
        if (streamForToolCalls.get()) return completeStreaming(system, messages, tools) {}
        val reply = completeOnce(system, messages, tools)
        if (reply.stopReason == StopReason.ToolUse && reply.parts.none { it is Part.ToolCall }) {
            streamForToolCalls.set(true)
            return completeStreaming(system, messages, tools) {}
        }
        return reply
    }

    /** One non-stream request; The reply actually means reading the SSE stream before sparring. */
    private suspend fun completeOnce(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        val single = SingleToolCall.active()
        val response = requestWithKeyRotation(::resolveKey, keyLedger, ::mapError) { key ->
            withoutRejectedFields(tools, single) { omit -> HttpSupport.execute(http, request(system, messages, tools, stream = false, omit = omit, single = single, key = key)) }
        }
        val (status, retryAfter, text) = response
        if (status !in 200..299) throw mapError(status, retryAfter, text)
        // Some compatible endpoints do not follow OpenAI's defaults: even without streaming, SSE still returns (common for custom services on local and local networks). Read by stream before sparring; don't treat `data:` as bad JSON.
        if (!looksLikeEvents(text)) return parse(text)
        val stream = OpenAiStream({}, ::parseUsage, ::thinking)
        response.replay(eventsOf(text), stream::accept)
        return stream.finish()
    }

    override suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply {
        var stream = OpenAiStream(onText, ::parseUsage, ::thinking)
        val single = SingleToolCall.active()
        val response = requestWithKeyRotation(::resolveKey, keyLedger, ::mapError) { key ->
            withoutRejectedFields(tools, single) { omit ->
                stream = OpenAiStream(onText, ::parseUsage, ::thinking)
                var raw = HttpSupport.stream(http, request(system, messages, tools, stream = true, omit = omit, single = single, key = key), stream::accept)
                if (raw.status == 400 && raw.body.contains("stream_options")) {
                    // Some compatible endpoints can stream generate but do not have a usage option.
                    stream = OpenAiStream(onText, ::parseUsage, ::thinking)
                    raw = HttpSupport.stream(http, request(system, messages, tools, stream = true, includeUsage = false, omit = omit, single = single, key = key), stream::accept)
                }
                raw
            }
        }
        val (status, retryAfter, text) = response
        if (status !in 200..299) {
            // Compatible endpoints that do not support streaming can still complete tasks using the original interface; But due to the lack of tool_calls in non-streaming, stream-based endpoints have been switched instead
            // If neither option works, just report an error and don't resend back and forth between the two
            if (status == 400 && text.contains("stream", ignoreCase = true) && !streamForToolCalls.get()) {
                return complete(system, messages, tools).also {
                    it.parts.filterIsInstance<Part.Text>().joinToString("") { part -> part.text }.takeIf(String::isNotEmpty)?.let(onText)
                }
            }
            throw mapError(status, retryAfter, text)
        }
        if (text.isNotEmpty()) return parse(text).also { reply ->
            reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.takeIf(String::isNotEmpty)?.let(onText)
        }
        return stream.finish()
    }

    /**
     * Issue once; This time, when the optional field ([OPTIONAL_FIELDS]) is returned by the server with 400 or 422 (not recognizing this field, or the number exceeds the model's limit),
     * Remove it before sending it; no subsequent requests will be included, just follow the server's default. Each field can be accessed at most once. [send] Received the field that was not sent this time.
     */
    private suspend fun withoutRejectedFields(
        tools: List<ToolSpec>, single: Boolean, send: suspend (omit: Set<String>) -> RawResponse,
    ): RawResponse {
        val sent = OPTIONAL_FIELDS.filter { field ->
            when (field) {
                MAX_TOKENS -> maxTokens != null
                PARALLEL_TOOL_CALLS -> single && tools.isNotEmpty()
                PROMPT_CACHE_KEY -> promptCacheKey != null
                else -> false
            }
        }
        while (true) {
            val omit = rejectedFields.toSet()
            val response = send(omit)
            if (response.status != 400 && response.status != 422) return response
            val named = sent.firstOrNull { it !in omit && response.body.contains(it) } ?: return response
            rejectedFields += named
        }
    }

    private suspend fun request(
        system: String, messages: List<Message>, tools: List<ToolSpec>, stream: Boolean, includeUsage: Boolean = true,
        omit: Set<String>, single: Boolean, key: String? = resolveKey(),
    ): Request {
        val payload = buildJsonObject {
            put("model", model)
            if (MAX_TOKENS !in omit) maxTokens?.let { put(MAX_TOKENS, it) }
            reasoningEffort?.let { put("reasoning_effort", it) }
            // Thinking only returns in requests with tools (think continuously as tool calls proceed step by step); Toolless bypass calls are not required
            val replayReasoning = tools.isNotEmpty()
            // Uncached messages that change at the end each time do not participate in tagging: moved cache tags fall before them
            val stable = messages.size - messages.takeLastWhile { it.uncached }.size
            val wire = listOf(buildJsonObject { put("role", "system"); put("content", system) }) +
                messages.take(stable).flatMap { serialize(it, replayReasoning) }
            val tail = messages.drop(stable).flatMap { serialize(it, replayReasoning) }
            put("messages", JsonArray((if (capabilities.promptCaching == PromptCaching.Explicit) withCacheMarks(wire) else wire) + tail))
            if (tools.isNotEmpty()) putJsonArray("tools") { tools.forEach { add(toolJson(it)) } }
            if (single && tools.isNotEmpty() && PARALLEL_TOOL_CALLS !in omit) put(PARALLEL_TOOL_CALLS, false)
            if (PROMPT_CACHE_KEY !in omit) promptCacheKey?.let { put(PROMPT_CACHE_KEY, it) }
            if (stream) {
                put("stream", true)
                if (includeUsage) putJsonObject("stream_options") { put("include_usage", true) }
            } else {
                // Specify not streaming: omit this item, and some compatible endpoints default to SSE by default
                put("stream", false)
            }
        }
        return Request.Builder().url(endpoint)
            .withHeaders(headers)
            .header("Accept", if (stream) "text/event-stream" else "application/json")
            .apply { if (!key.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $key") }
            .postInference(InferenceProtocol.Chat, payload)
            .build()
    }

    /**
     * Explicit cache: Mark on the system prompt (always the same), then on the last message you can tag (cache the entire conversation up to this point,
     * If the start of the next request matches it, it will be accessed from the cache). The server searches back from the marker to the same beginning, so earlier messages cannot be rewritten.
     * If the content is a string, replace it with a block of text and label it; Assistant messages (which may only be tool calls) are not marked.
     */
    private fun withCacheMarks(wire: List<JsonObject>): List<JsonObject> {
        val last = wire.indexOfLast { (it["role"] as? JsonPrimitive)?.contentOrNull in MARKABLE_ROLES && it["content"] !is JsonNull }
        return wire.mapIndexed { i, m -> if (i == 0 || i == last) marked(m) else m }
    }

    private fun marked(m: JsonObject): JsonObject {
        val blocks = when (val c = m["content"]) {
            is JsonPrimitive -> listOf(buildJsonObject { put("type", "text"); put("text", c.content) })
            is JsonArray -> c.map { it.jsonObject }
            else -> return m
        }
        if (blocks.isEmpty()) return m
        val withMark = blocks.dropLast(1) + JsonObject(blocks.last() + ("cache_control" to EPHEMERAL))
        return JsonObject(m + ("content" to JsonArray(withMark)))
    }

    private fun mapError(status: Int, retryAfter: String?, body: String): ModelError = ModelHttp.openAiError(status, retryAfter, body, model)

    private fun toolJson(t: ToolSpec): JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", t.name)
            put("description", t.description)
            put("parameters", try { json.parseToJsonElement(t.parametersJsonSchema) } catch (e: Exception) {
                throw IllegalArgumentException("The parameter schema of tool ${t.name} is not valid JSON", e)
            })
        }
    }

    /** An internal message may expand into multiple online messages (tool results occupy one each, images can only contain user messages). */
    private fun serialize(m: Message, replayReasoning: Boolean): List<JsonObject> {
        if (m.role == Role.Assistant) return listOf(assistantJson(m, replayReasoning))
        val out = mutableListOf<JsonObject>()
        m.parts.filterIsInstance<Part.ToolResult>().forEach { r ->
            out += buildJsonObject {
                put("role", "tool"); put("tool_call_id", r.callId); put("content", r.content)
            }
        }
        val rest = m.parts.filter { it is Part.Text || it is Part.Image }
        if (rest.isNotEmpty()) {
            val role = if (m.role == Role.System) "system" else "user"
            val hasImage = rest.any { it is Part.Image } && capabilities.vision
            out += buildJsonObject {
                put("role", role)
                if (!hasImage) {
                    put("content", rest.joinToString("\n") { textOf(it) })
                } else {
                    putJsonArray("content") {
                        rest.forEach { p ->
                            add(buildJsonObject {
                                if (p is Part.Image) {
                                    put("type", "image_url")
                                    putJsonObject("image_url") { put("url", "data:${p.mime};base64,${p.pngBase64}") }
                                } else {
                                    put("type", "text"); put("text", textOf(p))
                                }
                            })
                        }
                    }
                }
            }
        }
        return out
    }

    private fun textOf(p: Part): String = when (p) {
        is Part.Text -> p.text
        is Part.Image -> "[screenshot omitted: the current model cannot see images]"
        else -> ""
    }

    /** A thought from the received message: Record this address and the location where it was received, and recognize it when playback. */
    private fun thinking(text: String, via: ReasoningVia) = Part.Thinking(text, via.tag(endpoint))

    /** Thoughts and where to return messages that can be sent back to this address in this assistant message: receive from here by location; Fields of unknown origin listed in a list; None of them are null. */
    private fun replayable(m: Message): Pair<String, ReasoningVia>? {
        val parts = m.parts.filterIsInstance<Part.Thinking>()
        val own = parts.mapNotNull { p -> ReasoningVia.of(p.opaque, endpoint)?.let { p.text to it } }
        if (own.isNotEmpty()) return own.joinToString("") { it.first } to own.first().second
        val declared = declaredVia ?: return null
        val untagged = parts.filter { it.opaque == null }.joinToString("") { it.text }
        return if (untagged.isEmpty()) null else untagged to declared
    }

    private fun assistantJson(m: Message, replayReasoning: Boolean): JsonObject {
        val text = m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
        val calls = m.parts.filterIsInstance<Part.ToolCall>()
        val replay = if (replayReasoning) replayable(m) else null
        return buildJsonObject {
            put("role", "assistant")
            when {
                // The one that divides the block should put the entire strip back as is: the thinking block first, the text block behind
                replay?.second == ReasoningVia.ThinkingChunks -> putJsonArray("content") {
                    addJsonObject {
                        put("type", "thinking")
                        putJsonArray("thinking") { addJsonObject { put("type", "text"); put("text", replay.first) } }
                    }
                    if (text.isNotEmpty()) addJsonObject { put("type", "text"); put("text", text) }
                }
                text.isEmpty() && calls.isNotEmpty() -> put("content", JsonNull)
                else -> put("content", text)
            }
            replay?.second?.field?.let { put(it, replay.first) }
            if (calls.isNotEmpty()) putJsonArray("tool_calls") {
                calls.forEach { c ->
                    add(buildJsonObject {
                        put("id", c.id); put("type", "function")
                        putJsonObject("function") { put("name", c.name); put("arguments", ToolArgs.wire(c.argsJson)) }
                    })
                }
            }
        }
    }

    /** Is the entire response SSE (`data: …` individual items) or a single JSON? */
    private fun looksLikeEvents(body: String): Boolean {
        val head = body.trimStart()
        return head.startsWith("data:") || head.startsWith("event:")
    }

    /** Break down the entire SSE response into individual events; The content has been collected; if the end mark is missing, add one and treat it as normal speech. */
    private fun eventsOf(body: String): List<String> {
        val out = mutableListOf<String>()
        val framer = SseFramer()
        body.lineSequence().forEach { line -> framer.feed(line)?.let { out += it } }
        framer.flush()?.let { out += it }
        if (out.lastOrNull() != STREAM_DONE) out += STREAM_DONE
        return out
    }

    private fun parse(text: String): ModelReply {
        try {
            val root = json.parseToJsonElement(text).jsonObject
            val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw ModelError.BadResponse("Missing choices")
            val msg = choice["message"]?.jsonObject ?: throw ModelError.BadResponse("Missing message")
            val parts = mutableListOf<Part>()
            ReasoningVia.fields.firstNotNullOfOrNull { via ->
                (msg[via.field!!] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { it to via }
            }?.let { (t, via) -> parts += thinking(t, via) }
            // Some compatible endpoints (AgentScope Platform) use the camelCase field for non-streaming responses: the body is in `stringContent`,
            // `content` gives an empty string (not null), so click 'Empty and replace with the next one'
            val content = when (val c = msg["content"]) {
                is JsonPrimitive -> c.takeIf { !it.contentOrNull.isNullOrEmpty() } ?: msg["stringContent"]
                else -> c ?: msg["stringContent"]
            }
            when (content) {
                is JsonArray -> {
                    val chunks = ContentChunks.of(content)
                    if (chunks.thinking.isNotEmpty() && parts.isEmpty()) parts += thinking(chunks.thinking, ReasoningVia.ThinkingChunks)
                    if (chunks.text.isNotEmpty()) parts += Part.Text(chunks.text)
                }
                is JsonPrimitive -> content.contentOrNull?.takeIf { it.isNotEmpty() }?.let { parts += Part.Text(it) }
                else -> {}
            }
            ((msg["tool_calls"] ?: msg["toolCalls"]) as? JsonArray)?.forEach { el ->
                val c = el.jsonObject
                val fn = c["function"]!!.jsonObject
                parts += Part.ToolCall(
                    c["id"]!!.jsonPrimitive.content,
                    fn["name"]!!.jsonPrimitive.content,
                    // Some adapters give empty strings to tools without parameters: treat them as `{}`; otherwise, the caller will fail to parse them using JSON
                    fn["arguments"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "{}",
                )
            }
            // Same as above: Recognize `finish_reason`, also recognize camelCase's `finishReason`
            val finish = ((choice["finish_reason"] ?: choice["finishReason"]) as? JsonPrimitive)?.contentOrNull
            Refusal.check(finish == Refusal.CHAT_FINISH || !(msg["refusal"] as? JsonPrimitive)?.contentOrNull.isNullOrEmpty())
            val stop = when (finish) {
                "stop" -> StopReason.EndTurn
                "tool_calls", "function_call" -> StopReason.ToolUse
                "length" -> StopReason.MaxTokens
                else -> if (parts.any { it is Part.ToolCall }) StopReason.ToolUse else StopReason.Other
            }
            // Some models will directly spit the tool call tag into the main text: first restore it as a call; if it can't be restored, peel it off. Don't hand garbled text to the interface (see LeakedToolMarkup).
            return LeakedToolMarkup.repair(ModelReply(parts, stop, parseUsage(root["usage"])))
        } catch (e: ModelError) {
            throw e
        } catch (e: Exception) {
            throw ModelError.BadResponse(e.message.orEmpty().take(200), e)
        }
    }

    private fun parseUsage(el: JsonElement?): Usage? {
        val u = el as? JsonObject ?: return null
        // snake_case is OpenAI's notation, and camelCase (non-stream replies like AgentScope Platform) are recognized together
        fun int(o: JsonObject?, vararg keys: String): Int? =
            keys.firstNotNullOfOrNull { k -> (o?.get(k) as? JsonPrimitive)?.intOrNull }
        // Compatible interfaces have two types of hit field names; Value based on whether the field exists
        val hit = int(u, "prompt_cache_hit_tokens")
        val miss = int(u, "prompt_cache_miss_tokens")
        val inT = int(u, "prompt_tokens", "promptTokens") ?: if (hit != null && miss != null) hit + miss else return null
        val outT = int(u, "completion_tokens", "completionTokens") ?: 0
        val detail = int(u["prompt_tokens_details"] as? JsonObject ?: u["promptTokensDetails"] as? JsonObject, "cached_tokens", "cachedTokens")
        val cached = maxOf(detail ?: 0, hit ?: 0).coerceAtMost(inT)
        // completion_tokens Includes thinking; Some service providers report separately in completion_tokens_details.reasoning_tokens
        val reasoning = (int(u["completion_tokens_details"] as? JsonObject ?: u["completionTokensDetails"] as? JsonObject, "reasoning_tokens", "reasoningTokens") ?: 0).coerceIn(0, outT)
        return Usage(inT, outT, cached, reasoning, cacheReported = detail != null || hit != null)
    }
}

/** The delta in Chat Completions can split the name and parameters of the same tool into multiple frames. */
private class OpenAiStream(
    private val onText: (String) -> Unit,
    private val usageOf: (JsonElement?) -> Usage?,
    private val thinkingOf: (String, ReasoningVia) -> Part.Thinking,
) {
    private data class Call(val id: StringBuilder = StringBuilder(), val name: StringBuilder = StringBuilder(),
        val args: StringBuilder = StringBuilder())

    private val json = Json { ignoreUnknownKeys = true }
    private val visible = StringBuilder()
    private val thinking = StringBuilder()
    private var thinkingVia: ReasoningVia? = null
    private val calls = sortedMapOf<Int, Call>()
    private var usage: Usage? = null
    private var reason: String? = null
    private var done = false
    private var chunks = 0
    private var refused = false

    fun accept(data: String): Boolean {
        if (data == "[DONE]") { done = true; return true }
        val root = try { json.parseToJsonElement(data).jsonObject }
        catch (e: Exception) { throw ModelError.BadResponse("Streaming responses are not valid JSON", e, inStream = true) }
        // Some service stream requests return 200 when the error starts and require retry and backup based on the error type
        ModelHttp.streamError(root)?.let { throw it }
        chunks++
        usageOf(root["usage"])?.let { usage = it }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
        (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotEmpty)?.let { reason = it }
        val delta = choice["delta"] as? JsonObject ?: return false
        if (!(delta["refusal"] as? JsonPrimitive)?.contentOrNull.isNullOrEmpty()) refused = true
        ReasoningVia.fields.forEach { via ->
            (delta[via.field!!] as? JsonPrimitive)?.contentOrNull?.let { appendThinking(it, via) }
        }
        when (val content = delta["content"]) {
            is JsonArray -> {
                val chunks = ContentChunks.of(content)
                if (chunks.thinking.isNotEmpty()) appendThinking(chunks.thinking, ReasoningVia.ThinkingChunks)
                appendVisible(chunks.text)
            }
            is JsonPrimitive -> content.contentOrNull?.let(::appendVisible)
            else -> {}
        }
        (delta["tool_calls"] as? JsonArray)?.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val index = (obj["index"] as? JsonPrimitive)?.intOrNull ?: return@forEach
            val call = calls.getOrPut(index, ::Call)
            (obj["id"] as? JsonPrimitive)?.contentOrNull?.let { call.id.append(it) }
            val fn = obj["function"] as? JsonObject
            (fn?.get("name") as? JsonPrimitive)?.contentOrNull?.let { call.name.append(it) }
            (fn?.get("arguments") as? JsonPrimitive)?.contentOrNull?.let { call.args.append(it) }
        }
        return done
    }

    /** In one reply, I only remember the location of the first reply (the same store won't change locations; If both fields are given, only one copy is recorded). */
    private fun appendThinking(t: String, via: ReasoningVia) {
        if (t.isEmpty()) return
        if (thinkingVia == null) thinkingVia = via
        if (via == thinkingVia) thinking.append(t)
    }

    private fun appendVisible(t: String) {
        if (t.isEmpty()) return
        visible.append(t)
        // Preview it first: when the model spits tool call marks into the main text, don't let users watch the garbled text flow
        onText(LeakedToolMarkup.stripMarkup(visible.toString()))
    }

    fun finish(): ModelReply {
        // Received finish_reason Even if the reply is complete: some compatible endpoints do not send [DONE]. Neither connection was interrupted midway
        if (!done && reason == null) throw ModelError.StreamCut()
        if (chunks == 0) throw ModelError.BadResponse("Stream response contains no content", inStream = true)
        Refusal.check(refused || reason == Refusal.CHAT_FINISH)
        val parts = buildList<Part> {
            thinkingVia?.takeIf { thinking.isNotEmpty() }?.let { add(thinkingOf(thinking.toString(), it)) }
            if (visible.isNotEmpty()) add(Part.Text(visible.toString()))
            calls.values.forEach { c ->
                if (c.name.isEmpty() || c.id.isEmpty()) throw ModelError.BadResponse("The tool call flow is missing a name or number", inStream = true)
                add(Part.ToolCall(c.id.toString(), c.name.toString(), c.args.toString().ifEmpty { "{}" }))
            }
        }
        val stop = when (reason) {
            "stop" -> StopReason.EndTurn
            "tool_calls", "function_call" -> StopReason.ToolUse
            "length" -> StopReason.MaxTokens
            else -> if (calls.isNotEmpty()) StopReason.ToolUse else StopReason.Other
        }
        return LeakedToolMarkup.repair(ModelReply(parts, stop, usage))
    }
}

/**
 * Where to place the compatibility interface's thinking: [field] is the field name in the assistant message; [ThinkingChunks] is `content` as a block array, thinking inside `thinking` blocks.
 * Entries in [Part.Thinking.opaque] are `{"endpoint":…,"via":…}`.
 */
internal enum class ReasoningVia(val wire: String, val field: String?) {
    ReasoningContent("reasoning_content", "reasoning_content"),
    Reasoning("reasoning", "reasoning"),
    ThinkingChunks("thinking_chunks", null);

    fun tag(endpoint: String): String = buildJsonObject { put("endpoint", endpoint); put("via", wire) }.toString()

    companion object {
        /** The types placed in the message field are identified in this order (both are given as `reasoning_content`). */
        val fields = listOf(ReasoningContent, Reasoning)

        fun ofField(name: String?): ReasoningVia? = fields.firstOrNull { it.field == name }

        /** [opaque] is the position given when a thought is received from [endpoint]; Those from elsewhere that are unrecognizable are null. */
        fun of(opaque: String?, endpoint: String): ReasoningVia? {
            val o = opaque?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return null
            if ((o["endpoint"] as? JsonPrimitive)?.contentOrNull != endpoint) return null
            val via = (o["via"] as? JsonPrimitive)?.contentOrNull
            return entries.firstOrNull { it.wire == via }
        }
    }
}

/** When `content` is a block array: `text` block forms an answer, `thinking` block (which contains another `text` block) forms thinking. No other pieces are recognized. */
private class ContentChunks(val text: String, val thinking: String) {
    companion object {
        fun of(content: JsonArray): ContentChunks {
            val text = StringBuilder()
            val thinking = StringBuilder()
            content.forEach { el ->
                val c = el as? JsonObject ?: return@forEach
                when ((c["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text" -> (c["text"] as? JsonPrimitive)?.contentOrNull?.let(text::append)
                    "thinking" -> when (val t = c["thinking"]) {
                        is JsonArray -> t.forEach { inner ->
                            ((inner as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.let(thinking::append)
                        }
                        is JsonPrimitive -> t.contentOrNull?.let(thinking::append)
                        else -> {}
                    }
                }
            }
            return ContentChunks(text.toString(), thinking.toString())
        }
    }
}
