package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import com.wangzan101.ultronpro.core.net.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * I'm asking for it. Bearer Earmark。[fresh] For real, the last one was rejected.(HTTP 401),We need to change it first.;I can't get rid of it. [ModelError]。
 * No token.(Local services)Yes null。[refreshable] For fakes.(Fixed API Key)No more retrying after rejection。
 */
interface BearerToken {
    val refreshable: Boolean get() = false
    suspend fun get(fresh: Boolean): String?

    companion object {
        /** Fixed API Key。 */
        fun fixed(key: String?): BearerToken = object : BearerToken {
            override suspend fun get(fresh: Boolean): String? = key
        }
    }
}

/** OpenAI Responses Visible speed slot;If not selected, it is up to the service to decide。 */
enum class OpenAiServiceTier(val requestValue: String) {
    Fast("priority"),
    Ultrafast("ultrafast"),
}

/**
 * OpenAI Responses Interface(`POST {base}/responses`),Fluid、Do not save the server dialogue(`store:false`):Every time you put the context in your face,
 * `input` In the array.,System Punctuation `instructions`,The system message from the conversation is changed to developer Message(system No service for message entry)。
 * The tool is... function Tools(`strict:false`,UltronPro Parameters for the schema Do not write in strict mode);And it's done. `function_call_output` Return to the model。
 * Think strength and speed are distributed only separately when users choose `reasoning.effort`、`service_tier`。It's not going to get warm.;Response limit(`max_output_tokens`)
 * Only when the model indicates the ceiling.([OutputLimit.known]),ChatGPT The course of the meal is not taken.,No, I'm fine.。
 *
 * The thought of the reasoning model:Requesting Encryption for Thinking(`include: reasoning.encrypted_content`),As always, there is the first tool called in this round
 * [Part.ToolCall.opaque] Lee.,Put back the tool to the front on playback,The model goes on to the next step.;The round of text answers does not need to be continued.,Not available。
 * The service says no. `include` And then you'll drop it and send it again.。
 * When only one tool is called per round of caller([SingleToolCall]),Request with tools `parallel_tool_calls: false`;Service Return 400 When I called it in.
 * Get rid of it and send it back.,This model is not going to be there.([parallelRejected])。
 * Yes. [promptCacheKey](Dialogue session number [ModelSession.id])Time `prompt_cache_key`:OpenAI Press the beginning of the hint and this key to link the request to the same location.,
 * The system hints and tools are the same for all users.,The same conversation is on different machines without keys.,Cache almost missing.;Service Return 400 When you order it, you'll be off and off.、Not after that.。
 *
 * Only received. `response.completed`(or `response.incomplete`)It's a success.;The flow is cut off as a network failure.(It's gonna try again.)。
 * [chatGptPlan] It's for the user for real. ChatGPT Packages:HTTP 429 It's the maximum.、403 It's the account number that doesn't work like this.,I don't even try again.。
 * [accountLogin] It's a log-in with another account.(Like xAI)The name of the family.:HTTP 403 The subscription slots are not available on this interface.([ModelError.AccountPlanNotAllowed])。
 */
class ResponsesModel(
    baseUrl: String,
    private val token: BearerToken,
    private val model: String,
    override val capabilities: Capabilities,
    private val http: OkHttpClient,
    private val chatGptPlan: Boolean = false,
    /** Every request is heady.(See [ClientHeaders]);The head of the token is added by the adaptor.。 */
    private val headers: Map<String, String> = emptyMap(),
    /** null Use service default;The service always reports the error when it rejects the selected slot,Try again without changing the gear.。 */
    private val reasoningEffort: String? = null,
    private val accountLogin: String? = null,
    private val serviceTier: OpenAiServiceTier? = null,
    /** Fixed API Key That way.:Every time I ask for a key pool, I ask you to take one.;null Organisation [token](Subscriptions to login、Account Login)。 */
    private val keySupplier: (() -> String?)? = null,
    /** Every key is accounted for in the key pool.:Rejected(429/401/403)Take it. HTTP Status Code,I'll call it in.(See [KeyLedger])。 */
    private val keyLedger: KeyLedger? = null,
    /** The attacks. `prompt_cache_key` Dialogue session;null No, I'm fine.。 */
    private val promptCacheKey: String? = null,
) : StreamingChatModel {
    override val name: String get() = model
    private val endpoint = baseUrl.trim().trimEnd('/') + "/responses"
    private val json = Json { ignoreUnknownKeys = true }
    private val maxOutputTokens = if (chatGptPlan) null else OutputLimit.known(capabilities)
    /** Service turned down. `parallel_tool_calls`:Not after that.。 */
    @Volatile private var parallelRejected = false
    /** Service turned down. `prompt_cache_key`:Not after that.。 */
    @Volatile private var cacheKeyRejected = false

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        completeStreaming(system, messages, tools) {}

    override suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply {
        var includeReasoning = true
        var fresh = false
        val single = SingleToolCall.active() && tools.isNotEmpty()
        val supplier = keySupplier
        while (true) {
            var stream = ResponsesStream(onText, ::errorOf)
            val serial = single && !parallelRejected
            val cacheKey = promptCacheKey?.takeUnless { cacheKeyRejected }
            val bearer = token.get(fresh)
            val (status, retryAfter, text) = if (supplier == null) {
                HttpSupport.stream(http, request(bearer, system, messages, tools, includeReasoning, serial, cacheKey), stream::accept)
            } else {
                // Fixed Key:We'll sort it out by the adapter himself.(401 It's the key that's been turned down.,Insufficient balance、The model doesn't have the right to wait.),
                // Only truth./It's the only way to change the pool account for the next re-issue.,Same thing as the other dialogue adapters.
                requestWithKeyRotation({ supplier.invoke()?.takeIf { it.isNotBlank() } ?: bearer }, keyLedger,
                    { status, retryAfter, text -> httpError(status, retryAfter, text, errorBody(text)) }) { key ->
                    stream = ResponsesStream(onText, ::errorOf)
                    HttpSupport.stream(http, request(key, system, messages, tools, includeReasoning, serial, cacheKey), stream::accept)
                }
            }
            if (status in 200..299) {
                if (text.isNotEmpty()) return stream.fromBody(text).also { reply ->
                    reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.takeIf(String::isNotEmpty)?.let(onText)
                }
                return stream.finish()
            }
            val err = errorBody(text)
            when {
                // Fixed Key It's... 401 It's the key that's been turned down.,I've changed the next one up there.;There's no other key to get here.,You're always reporting wrong.
                status == 401 && token.refreshable && !fresh -> fresh = true
                status == 400 && includeReasoning && (err?.param == "include" || text.contains("reasoning.encrypted_content")) ->
                    includeReasoning = false
                status == 400 && serial && (err?.param == PARALLEL_TOOL_CALLS || text.contains(PARALLEL_TOOL_CALLS)) ->
                    parallelRejected = true
                status == 400 && cacheKey != null && (err?.param == PROMPT_CACHE_KEY || text.contains(PROMPT_CACHE_KEY)) ->
                    cacheKeyRejected = true
                else -> throw httpError(status, retryAfter, text, err)
            }
        }
    }

    internal fun body(
        system: String, messages: List<Message>, tools: List<ToolSpec>, includeReasoning: Boolean = true, serial: Boolean = false,
        cacheKey: String? = null,
    ): JsonObject =
        buildJsonObject {
            put("model", model)
            if (system.isNotEmpty()) put("instructions", system)
            put("input", JsonArray(messages.flatMap(::serialize)))
            if (tools.isNotEmpty()) putJsonArray("tools") { tools.forEach { add(toolJson(it)) } }
            if (serial && tools.isNotEmpty()) put(PARALLEL_TOOL_CALLS, false)
            put("store", false)
            put("stream", true)
            cacheKey?.let { put(PROMPT_CACHE_KEY, it) }
            maxOutputTokens?.let { put("max_output_tokens", it) }
            reasoningEffort?.let { effort -> putJsonObject("reasoning") { put("effort", effort) } }
            serviceTier?.let { put("service_tier", it.requestValue) }
            if (includeReasoning) putJsonArray("include") { add(ENCRYPTED_REASONING) }
        }

    private suspend fun request(
        bearer: String?, system: String, messages: List<Message>, tools: List<ToolSpec>, includeReasoning: Boolean, serial: Boolean,
        cacheKey: String?,
    ): Request =
        Request.Builder().url(endpoint)
            .withHeaders(headers)
            .apply { if (!bearer.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $bearer") }
            .header("Accept", "text/event-stream")
            .postInference(InferenceProtocol.Responses, body(system, messages, tools, includeReasoning, serial, cacheKey)) {
                if (chatGptPlan || endpoint.toHttpUrlOrNull()?.host == "api.openai.com") "openai" else "openai_compatible"
            }
            .build()

    private fun toolJson(t: ToolSpec): JsonObject = buildJsonObject {
        put("type", "function")
        put("name", t.name)
        put("description", t.description)
        put("parameters", try { json.parseToJsonElement(t.parametersJsonSchema) } catch (e: Exception) {
            throw IllegalArgumentException("Tools ${t.name} Parameters for the schema It's not legal. JSON", e)
        })
        put("strict", false)
    }

    /** One internal message goes into a few. `input` Entry:If you're an assistant,、Think.、Tool Call;The results of the tool are one in each.;Text and picture synthesize a message。 */
    private fun serialize(m: Message): List<JsonObject> {
        if (m.role == Role.Assistant) return assistantItems(m)
        val out = mutableListOf<JsonObject>()
        m.parts.filterIsInstance<Part.ToolResult>().forEach { r ->
            out += buildJsonObject { put("type", "function_call_output"); put("call_id", r.callId); put("output", r.content) }
        }
        val rest = m.parts.filter { it is Part.Text || it is Part.Image }
        if (rest.isNotEmpty()) out += buildJsonObject {
            put("type", "message")
            put("role", if (m.role == Role.System) "developer" else "user")
            putJsonArray("content") {
                rest.forEach { p ->
                    addJsonObject {
                        if (p is Part.Image && capabilities.vision) {
                            put("type", "input_image"); put("image_url", "data:${p.mime};base64,${p.pngBase64}")
                        } else {
                            put("type", "input_text"); put("text", if (p is Part.Text) p.text else IMAGE_OMITTED)
                        }
                    }
                }
            }
        }
        return out
    }

    private fun assistantItems(m: Message): List<JsonObject> {
        val calls = m.parts.filterIsInstance<Part.ToolCall>()
        val reasoning = calls.mapNotNull { it.opaque }.flatMap { o ->
            runCatching { json.parseToJsonElement(o) as? JsonArray }.getOrNull().orEmpty().filterIsInstance<JsonObject>()
        }
        val text = m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
        return buildList {
            addAll(reasoning)
            if (text.isNotEmpty()) add(buildJsonObject {
                put("type", "message"); put("role", "assistant")
                putJsonArray("content") { addJsonObject { put("type", "output_text"); put("text", text) } }
            })
            calls.forEach { c ->
                add(buildJsonObject { put("type", "function_call"); put("call_id", c.id); put("name", c.name); put("arguments", ToolArgs.wire(c.argsJson)) })
            }
        }
    }

    internal data class ErrorBody(val code: String?, val message: String, val param: String?)

    private fun errorBody(text: String): ErrorBody? {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val e = root["error"] as? JsonObject
        if (e != null) return ErrorBody(e.str("code") ?: e.str("type"), e.str("message").orEmpty(), e.str("param"))
        return root.str("detail")?.let { ErrorBody(null, it, null) }
    }

    /** In the stream. `response.failed` / `error`,and HTTP From the contents of the error `error.code`。The code that you can't recognize is null。 */
    private fun errorOf(code: String?, message: String, param: String?): ModelError? {
        if (serviceTier != null && param == "service_tier") {
            return ModelError.ServiceTierRejected(ModelAccessErrors.clip(message))
        }
        return when (code) {
            "subscription_sharing_usage_limit_exceeded" -> ModelError.ChatGptLimitReached()
            "subscription_sharing_user_not_eligible" -> ModelError.ChatGptNotEligible(message.take(200))
            // Service is not available at once:Keep Login,Try again later.
            "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable" -> ModelError.Server(503)
            "subscription_sharing_unsupported_capability" -> ModelError.BadResponse("The service does not support the request ${param ?: "Something"}")
            "subscription_sharing_route_not_supported" -> ModelError.BadResponse("The service does not support this interface")
            "subscription_sharing_invalid_user", "chatpass_v2_scope_not_authorized", "chatpass_v2_invalid_authorization_context" ->
                ModelError.Auth()
            "context_length_exceeded" -> ModelError.ContextTooLong()
            "insufficient_quota" -> ModelError.QuotaExceeded()
            "rate_limit_exceeded" -> if (chatGptPlan) ModelError.ChatGptLimitReached() else ModelError.RateLimited(null)
            "model_not_found" -> ModelError.ModelNotFound(model, ModelAccessErrors.clip(message))
            in Refusal.ERROR_CODES -> ModelError.ContentRefused()
            "server_error" -> ModelError.Server(500)
            else -> null
        }
    }

    private fun httpError(status: Int, retryAfter: String?, body: String, err: ErrorBody?): ModelError =
        err?.let { errorOf(it.code, it.message, it.param) }
            // The account login has been checked.:No miscodes recognized. 403 It's not enough.,Not as a... Key No, or a model didn't work.
            ?: (if (status == 403 && accountLogin != null) ModelError.AccountPlanNotAllowed(accountLogin, err?.message.orEmpty().take(200)) else null)
            ?: ModelHttp.reasoningEffortRejected(status, body)
            ?: ModelAccessErrors.of(status, body, model) ?: when {
            status == 401 -> ModelError.Auth()
            status == 403 -> if (chatGptPlan) ModelError.ChatGptNotEligible(err?.message.orEmpty().take(200)) else ModelError.Auth()
            status == 429 -> if (chatGptPlan) ModelError.ChatGptLimitReached() else ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter))
            status == 402 -> ModelError.QuotaExceeded()
            ModelHttp.contextTooLong(status, body) -> ModelError.ContextTooLong()
            status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
            else -> ModelHttp.fallback(status, body)
        }

    private companion object {
        const val ENCRYPTED_REASONING = "reasoning.encrypted_content"
        const val PARALLEL_TOOL_CALLS = "parallel_tool_calls"
        const val PROMPT_CACHE_KEY = "prompt_cache_key"
        const val IMAGE_OMITTED = "[screenshot omitted: the current model cannot see images]"
    }
}


/**
 * Read it. Responses Events flow:`response.output_text.delta` Text by Paragraph,`response.output_item.done` It's one of the ones that's done.
 * (Message、Tool Call、Think.),`response.completed` / `response.incomplete` End,`response.failed` / `error` It's a failure.。
 */
private class ResponsesStream(
    private val onText: (String) -> Unit,
    private val errorOf: (String?, String, String?) -> ModelError?,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val visible = StringBuilder()
    private val items = mutableListOf<JsonObject>()
    private var final: JsonObject? = null
    private var incomplete = false

    fun accept(data: String): Boolean {
        if (data == "[DONE]") return false
        val root = json.jsonObjectOrNull(data)
            ?: throw ModelError.BadResponse("Fluent response is not legal. JSON", inStream = true)
        when (root.str("type")) {
            "response.output_text.delta" -> root.str("delta")?.takeIf { it.isNotEmpty() }?.let {
                visible.append(it)
                onText(visible.toString())
            }
            "response.output_item.done" -> (root["item"] as? JsonObject)?.let { items += it }
            "response.completed" -> final = root["response"] as? JsonObject ?: JsonObject(emptyMap())
            "response.incomplete" -> {
                final = root["response"] as? JsonObject ?: JsonObject(emptyMap())
                incomplete = true
            }
            "response.failed" -> throw failure((root["response"] as? JsonObject)?.get("error") as? JsonObject)
            "error" -> throw failure(root["error"] as? JsonObject ?: root)
        }
        return final != null
    }

    private fun failure(e: JsonObject?): ModelError {
        val code = e?.str("code")
        val message = e?.str("message").orEmpty()
        return errorOf(code, message, e?.str("param")) ?: ModelError.BadResponse(listOfNotNull(code, message.take(200)).joinToString(" "))
    }

    /** The service didn't turn back in the flow.、It's all right. response Object。 */
    fun fromBody(text: String): ModelReply {
        val root = json.jsonObjectOrNull(text)
            ?: throw ModelError.BadResponse("Returning content is not legal JSON")
        (root["error"] as? JsonObject)?.let { throw failure(it) }
        final = root
        incomplete = root.str("status") == "incomplete"
        return finish(streamed = false)
    }

    /** [streamed]:It's from the flow of events.(I can't read the question in the flow.,See [ModelError.BadResponse.inStream]),It's not the whole thing.。 */
    fun finish(streamed: Boolean = true): ModelReply {
        // Not yet. response.completed / response.incomplete It's the connection that's been cut off.
        val response = final ?: throw ModelError.StreamCut()
        val output = items.ifEmpty { (response["output"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty() }
        val reasoning = mutableListOf<JsonObject>()
        val thinking = StringBuilder()
        val text = StringBuilder()
        var refusal = false
        val calls = mutableListOf<Part.ToolCall>()
        output.forEach { item ->
            when (item.str("type")) {
                "reasoning" -> {
                    (item["summary"] as? JsonArray)?.forEach { s -> (s as? JsonObject)?.str("text")?.let(thinking::append) }
                    // Playback:Remove meaningful numbering and status only at service end,Leave behind the encrypted thinking.
                    if (item["encrypted_content"] != null) reasoning += JsonObject(item - "id" - "status")
                }
                "message" -> (item["content"] as? JsonArray)?.forEach { c ->
                    val o = c as? JsonObject ?: return@forEach
                    when (o.str("type")) {
                        "output_text" -> o.str("text")?.let(text::append)
                        "refusal" -> refusal = true
                    }
                }
                "function_call" -> {
                    val id = item.str("call_id") ?: throw ModelError.BadResponse("Tool Call Missing Numbering", inStream = streamed)
                    val name = item.str("name") ?: throw ModelError.BadResponse("Missing name for tool call", inStream = streamed)
                    calls += Part.ToolCall(id, name, item.str("arguments")?.ifEmpty { null } ?: "{}")
                }
            }
        }
        if (text.isEmpty() && visible.isNotEmpty()) text.append(visible)
        val reason = (response["incomplete_details"] as? JsonObject)?.str("reason")
        Refusal.check(refusal || (incomplete && reason == Refusal.CHAT_FINISH))
        val withReasoning = if (reasoning.isNotEmpty() && calls.isNotEmpty()) {
            listOf(calls.first().copy(opaque = JsonArray(reasoning).toString())) + calls.drop(1)
        } else calls
        val parts = buildList {
            if (thinking.isNotEmpty()) add(Part.Thinking(thinking.toString()))
            if (text.isNotEmpty()) add(Part.Text(text.toString()))
            addAll(withReasoning)
        }
        val stop = when {
            calls.isNotEmpty() -> StopReason.ToolUse
            incomplete && reason == "max_output_tokens" -> StopReason.MaxTokens
            incomplete -> StopReason.Other
            else -> StopReason.EndTurn
        }
        return ModelReply(parts, stop, usageOf(response["usage"]))
    }

    private fun usageOf(el: JsonElement?): Usage? {
        val u = el as? JsonObject ?: return null
        fun int(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.intOrNull
        val input = int(u, "input_tokens") ?: return null
        val cached = int(u["input_tokens_details"] as? JsonObject, "cached_tokens")
        val output = int(u, "output_tokens") ?: 0
        val reasoning = (int(u["output_tokens_details"] as? JsonObject, "reasoning_tokens") ?: 0).coerceIn(0, output)
        return Usage(input, output, (cached ?: 0).coerceAtMost(input), reasoning, cacheReported = cached != null)
    }
}
