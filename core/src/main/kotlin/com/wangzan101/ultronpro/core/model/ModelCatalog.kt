package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import com.wangzan101.ultronpro.core.net.str
import com.wangzan101.ultronpro.core.net.ProxyFailure
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A model listed by the service provider. If the capability field is null, it means the interface is not provided; the caller uses its own initial value, so I won't guess here.
 *
 * Some service providers use different interface protocols for models under one Key, listing the protocol and address for each model (`api` table).
 * [endpoint] is the one ULTRON-PRO will mention; when calling this model, select the adapter and address accordingly; When null, according to the service provider's interface type.
 * [unsupportedApis] is a protocol name that ULTRON-PRO does not mention: such a model call will inevitably fail and will not be selected (see [usable]).
 * [[chat] is whether the interface says it is a dialogue model (`type` is chat / embedding / rerank..., or whether the output mode contains text); It wasn't said to be null.
 */
data class ListedModel(
    val id: String,
    val displayName: String = "",
    val toolCalls: Boolean? = null,
    val vision: Boolean? = null,
    val contextTokens: Int? = null,
    val reasoning: Boolean? = null,
    val endpoint: ModelEndpoint? = null,
    val unsupportedApis: List<String> = emptyList(),
    val chat: Boolean? = null,
    /** The service provider's clearly defined thinking level; null means unknown, and an empty list means no selectable tiers. Preserve the order of service providers. */
    val reasoningEfforts: List<String>? = null,
    /**
     * The service provider specifies the way of thinking this model accepts (the types supported in the Anthropic list `capabilities.thinking.types`,
     * For example, `adaptive`, `enabled`, `disabled`); null means he didn't say anything.
     */
    val thinkingTypes: List<String>? = null,
    /**
     * The interface specifies which protocols this model can follow (some aggregation services use `supported_endpoints`, such as `/chat/completions`,
     * `/messages`); null means he didn't say anything. Calling with an interface type not included in it will inevitably fail, see [ModelProtocol.ofPath].
     */
    val protocols: List<ModelProtocol>? = null,
) {
    val usable: Boolean get() = endpoint != null || unsupportedApis.isEmpty()
}

/** Interface protocols recognized by the `api` table in the model list; [wire] is the key's name. */
enum class ModelProtocol(val wire: String) {
    /** OpenAI Chat Completions, called by [OpenAiCompatModel]. */
    ChatCompletions("chat-completions"),
    /** Anthropic Messages, called by [AnthropicModel]. */
    Messages("messages"),
    /** Gemini generateContent, called by [GeminiModel]. */
    GenerateContent("generate-content"),
    /** OpenAI Responses, called by [ResponsesModel]. Last of the lineup: the same model also includes the previous ones, so continue to use the first few as usual. */
    Responses("responses");

    companion object {
        fun of(wire: String?): ModelProtocol? = entries.firstOrNull { it.wire == wire }

        /**
         * Protocol recognition by endpoint path: Some aggregation services use `supported_endpoints` to specify which endpoints each model can traverse ([`/chat/completions`,
         * '/messages', ['/responses', ['/v1beta/models/{model}:generateContent'), only the path is written, not the protocol name. Cannot recognize as null.
         *
         * Only recognize `…:generateContent` Gemini generation endpoints: bare `/models` (or `/v1/models`, `/provider/v1/models`)
         * It lists the model's endpoints; listing them doesn't mean they can be manipulated. If you judge 'can generate' the model you shouldn't have tested, it's better not to recognize it.
         */
        fun ofPath(path: String?): ModelProtocol? {
            val p = path?.trim()?.trimEnd('/')?.lowercase() ?: return null
            return when {
                p.endsWith("/chat/completions") -> ChatCompletions
                p.endsWith("/messages") -> Messages
                p.endsWith("/responses") -> Responses
                p.endsWith(":generatecontent") -> GenerateContent
                else -> null
            }
        }
    }
}

/**
 * An interface specified individually by a model: protocol, address given in the list ([baseUrl], which is the root of the protocol, e.g., `…/anthropic/v1`),
 * and which field the compatibility interface places the thought content ([reasoningField], such as `reasoning_content`; It was not said to be null).
 */
data class ModelEndpoint(val protocol: ModelProtocol, val baseUrl: String, val reasoningField: String? = null) {
    /**
     * Base URL passed to the adapter. The adapter itself connects to the version path: [AnthropicModel] to `/v1/messages`, [[GeminiModel] to the version
     * `/v1beta/models/…`, so remove the segment at the end of the list address to avoid duplication; Chat Completions only accepts `/chat/completions`,
     * Responses only takes `/responses`, used as-is.
     */
    val adapterBaseUrl: String
        get() {
            val url = baseUrl.trim().trimEnd('/')
            return when (protocol) {
                ModelProtocol.ChatCompletions, ModelProtocol.Responses -> url
                ModelProtocol.Messages -> url.removeSuffix("/v1")
                ModelProtocol.GenerateContent -> url.removeSuffix("/v1beta")
            }
        }
}

/** Why column models fail; [text] is the reason people see it. */
enum class ListFailure(val text: String) {
    BadUrl("The interface address is incorrect and should start with http:// or https://"),
    Auth("API Key is invalid or lacks permission"),
    /** The pasted Key contains characters that cannot fit into the HTTP header. The request was not issued. */
    IllegalKey("API Key contains unusable characters; please paste only the key itself"),
    Quota("Account limit has been exhausted"),
    RateLimited("Requests are too frequent, please try again later"),
    Network("If you cannot reach this address, please check the network and interface addresses"),
    ProxyUnreachable("Unable to connect to the network agent, or the agent did not forward the request; Please check Settings › Network Proxy"),
    ProxyAuth("The network proxy has rejected the account or password; please check Settings › Network Proxy"),
    NotSupported("This service does not provide a list of models"),
    Server("Service is temporarily incorrect; please try again later"),
    BadResponse("If the returned content is unclear, please check the interface address and interface type"),
    ;

    companion object {
        /** Request not sent: The issue with the proxy section is honest; other issues are not connected. */
        fun of(e: Throwable): ListFailure = when ((e as? ModelError.Proxy)?.failure) {
            ProxyFailure.Unreachable -> ProxyUnreachable
            ProxyFailure.AuthFailed -> ProxyAuth
            null -> Network
        }
    }
}

sealed interface ModelListResult {
    /** [fromCatalog]: This brand cannot list models; [models] is the built-in model list for this brand in ULTRON-PRO (see [ModelFacts.listed]). */
    data class Ok(val models: List<ListedModel>, val fromCatalog: Boolean = false) : ModelListResult
    data class Failed(val reason: ListFailure, val detail: String = "") : ModelListResult {
        val message: String get() = if (detail.isEmpty()) reason.text else "${reason.text}($detail)"
    }
}

/**
 * Use the publicly available "List Models" interface from various vendors to retrieve available models:
 * - OpenAI compatible: `GET {base}/models` (Bearer). Returns only the actual ID of the id; with `context_length`,
 *   `architecture.input_modalities`, [`supported_parameters` (some aggregation services provide them) to fill in the capability.
 *   Also recognize another form of writing: `capabilities.tools.supported`, [`capabilities.reasoning.supported`, `limit.context`,
 *   `modalities.input` (If you have `image/…`, you can view the diagram), and the `api` table assigned to addresses according to the protocol (see [ListedModel.endpoint]).
 *   The list for ChatGPT accounts is `models`]: names in `slug`, display names in [`display_name`, leaving only `visibility` as `list`, maintaining server order;
 *   Provided `input_modalities`, [`context_window`, [`supported_reasoning_levels` as filled.
 * - Anthropic: `GET {base}/v1/models`, press `after_id` to turn the page; `max_input_tokens` is the context,
 *   `capabilities.image_input` / [`capabilities.thinking` is for looking at the picture and reasoning. Do not call information to the tool.
 *   Think levels should be filled in item by item `capabilities.effort` and `capabilities.thinking.types` (see [anthropicEfforts]).
 * - Gemini: `GET {base}/v1beta/models`, press `pageToken` to turn the page; Only those that can `generateContent` are retained,
 *   `inputTokenLimit` is the context, `thinking` is the reasoning. No tool calls, image viewing information, or thinking gear settings.
 */
class ModelCatalog(private val http: OkHttpClient) {
    // Headers for each method: each request has a header (see [ClientHeaders]); The Key's head is added here by itself
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun openAiCompat(baseUrl: String, apiKey: String?, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        if (isCloudflareWorkersAi(baseUrl)) {
            val cfResult = cloudflareWorkersAi(baseUrl, apiKey, headers)
            if (cfResult is ModelListResult.Ok && cfResult.models.isNotEmpty()) {
                return@run cfResult
            }
        }
        val url = endpoint(baseUrl, "/models") ?: return@run badUrl()
        val req = buildRequest {
            Request.Builder().url(url).get().withHeaders(headers)
                .apply { if (!apiKey.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $apiKey") }.build()
        } ?: return@run illegalKey()
        val root = fetch(req).getOrElse { return@run it.asFailure() }
        val data = (root["data"] ?: root["models"]) as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
        ModelListResult.Ok(data.mapNotNull { (it as? JsonObject)?.let(::openAiModel) }.distinctBy { it.id })
    }

    suspend fun anthropic(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        val base = endpoint(baseUrl.trim().trimEnd('/').removeSuffix("/v1"), "/v1/models") ?: return@run badUrl()
        val all = mutableListOf<ListedModel>()
        var after: String? = null
        // Some relay gateways don't recognize `limit` or simply don't have a column model interface, instead returning a general 400: remove the parameters and ask again, or just pretend 400 doesn't support column models and let users fill in manually
        var limit = true
        repeat(MAX_PAGES) {
            val url = base.newBuilder().apply { if (limit) addQueryParameter("limit", "1000") }
                .apply { if (after != null) addQueryParameter("after_id", after) }.build()
            val req = buildRequest {
                Request.Builder().url(url).get().withHeaders(headers)
                    .headerOrReject("x-api-key", apiKey).header("anthropic-version", "2023-06-01").build()
            } ?: return@run illegalKey()
            var page = fetch(req)
            if (after == null && page.isBadRequest()) {
                limit = false
                page = fetch(req.newBuilder().url(url.newBuilder().removeAllQueryParameters("limit").build()).build())
                if (page.isBadRequest()) return@run ModelListResult.Failed(ListFailure.NotSupported, page.exceptionOrNull()!!.asFailure().detail)
            }
            val root = page.getOrElse { return@run it.asFailure() }
            val data = root["data"] as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
            all += data.mapNotNull { (it as? JsonObject)?.let(::anthropicModel) }
            after = root.str("last_id")
            if (root.bool("has_more") != true || after == null) return@run ModelListResult.Ok(all.distinctBy { it.id })
        }
        ModelListResult.Ok(all.distinctBy { it.id })
    }

    suspend fun gemini(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        val base = endpoint(baseUrl.trim().trimEnd('/').removeSuffix("/v1beta"), "/v1beta/models") ?: return@run badUrl()
        val all = mutableListOf<ListedModel>()
        var token: String? = null
        repeat(MAX_PAGES) {
            val url = base.newBuilder().addQueryParameter("pageSize", "1000")
                .apply { if (token != null) addQueryParameter("pageToken", token) }.build()
            val req = buildRequest {
                Request.Builder().url(url).get().withHeaders(headers).headerOrReject("x-goog-api-key", apiKey).build()
            } ?: return@run illegalKey()
            val root = fetch(req).getOrElse { return@run it.asFailure() }
            val data = root["models"] as? JsonArray ?: JsonArray(emptyList())
            all += data.mapNotNull { (it as? JsonObject)?.let(::geminiModel) }
            token = root.str("nextPageToken")?.takeIf { it.isNotEmpty() }
            if (token == null) return@run ModelListResult.Ok(all.distinctBy { it.id })
        }
        ModelListResult.Ok(all.distinctBy { it.id })
    }

    private fun openAiModel(o: JsonObject): ListedModel? {
        // When using a ChatGPT account to list models ([`models` table), the name is in [`slug`, the display name is in [`display_name`, leaving only `visibility` as the list
        o.str("visibility")?.let { if (it != "list") return null }
        val id = (o.str("id") ?: o.str("slug"))?.takeIf { it.isNotBlank() } ?: return null
        val arch = o["architecture"] as? JsonObject
        val inputs = (arch?.get("input_modalities") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val modality = arch?.str("modality")?.substringBefore("->")
        val outputs = ((arch?.get("output_modalities") ?: o.obj("modalities")?.get("output")) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: arch?.str("modality")?.takeIf { "->" in it }?.substringAfter("->")?.split('+')
        val params = (o["supported_parameters"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.takeIf { it.isNotEmpty() }
        val caps = o["capabilities"] as? JsonObject
        val modalIn = ((o.obj("modalities")?.get("input") ?: o["input_modalities"]) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        // The DeepSeek list is written in `effort.supported_levels` (there is also `default_level`, which is not used here)
        val reasoningLevels = (o["supported_reasoning_levels"] ?: caps?.obj("reasoning")?.get("effort")
            ?: o.obj("effort")?.get("supported_levels")) as? JsonArray
        val efforts = reasoningLevels?.mapNotNull { level ->
            (((level as? JsonObject)?.get("effort") ?: level) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
        }?.distinct()
        val api = o.obj("api")
        // Some aggregation services do not provide a `api` table, but instead use `supported_endpoints` to write which endpoints the model can reach
        val protocols = (o["supported_endpoints"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(ModelProtocol::ofPath) }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
        // A model might write several protocols: in the order of Chat Completions, Messages, GenerateContent, Responses, and the first one that will be spoken
        val endpoint = api?.let { a ->
            ModelProtocol.entries.firstNotNullOfOrNull { p ->
                val e = a.obj(p.wire) ?: return@firstNotNullOfOrNull null
                val url = e.str("base_url")?.takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
                ModelEndpoint(p, url, e.obj("compatibility")?.str("reasoning_field"))
            }
        }
        return ListedModel(
            id = id,
            displayName = (o.str("name") ?: o.str("display_name")).orEmpty(),
            // Some gateways only list thinking parameters; if you don't list tools, it doesn't mean tool calls are not supported.
            toolCalls = caps?.obj("tools")?.bool("supported") ?: caps?.bool("tools")
                ?: caps?.bool("function_calling") ?: caps?.bool("tool_calls")
                ?: params?.takeUnless { it.all(::isReasoningParam) }?.let { "tools" in it },
            vision = inputs?.let { "image" in it } ?: modalIn?.let { m -> m.any { it == "image" || it.startsWith("image/") } }
                ?: modality?.let { "image" in it } ?: o.bool("supports_image_in") ?: caps?.bool("vision"),
            contextTokens = o.int("context_length") ?: o.int("context_window") ?: o.int("max_context_length")
                ?: o.obj("limit")?.int("context"),
            reasoning = params?.any(::isReasoningParam) ?: caps?.obj("reasoning")?.bool("supported")
                ?: o.bool("supports_reasoning") ?: reasoningLevels?.let { it.isNotEmpty() },
            endpoint = endpoint,
            reasoningEfforts = efforts,
            unsupportedApis = if (endpoint == null) api?.keys?.toList().orEmpty() else emptyList(),
            protocols = protocols,
            chat = when (o.str("type")?.lowercase()) {
                in CHAT_TYPES -> true
                in NON_CHAT_TYPES -> false
                // Dialogue models that only produce images and sounds are not dialogue models; Written text is not recorded separately
                else -> outputs?.takeIf { "text" !in it }?.let { false }
            },
        )
    }

    private fun isReasoningParam(name: String): Boolean =
        name == "reasoning" || name == "include_reasoning" || name.startsWith("reasoning_") || name.startsWith("reasoning.")

    private fun anthropicModel(o: JsonObject): ListedModel? {
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val caps = o["capabilities"] as? JsonObject
        val thinking = caps?.obj("thinking")
        val types = thinking?.obj("types")?.supportedKeys()
        return ListedModel(
            id = id,
            displayName = o.str("display_name").orEmpty(),
            vision = (caps?.get("image_input") as? JsonObject)?.bool("supported"),
            contextTokens = o.int("max_input_tokens"),
            reasoning = thinking?.bool("supported"),
            reasoningEfforts = types?.let { anthropicEfforts(caps?.obj("effort"), it) },
            thinkingTypes = types,
        )
    }

    /**
     * Optional thinking levels for the Anthropic model: only when it accepts adaptive thinking (`adaptive`, with the gear set to [`output_config.effort`),
     * The level is the one marked with the supported levels in `capabilities.effort`; Also accepts turning off thinking ([`disabled`), adding a stop `none` in front.
     * Only budget-based thinking (`enabled` + [`budget_tokens`) or no tier is accepted; no selectable tiers are available.
     */
    private fun anthropicEfforts(effort: JsonObject?, types: List<String>): List<String> {
        val levels = effort?.takeIf { it.bool("supported") == true }?.supportedKeys().orEmpty()
            .sortedBy { EFFORT_ORDER.indexOf(it).takeIf { i -> i >= 0 } ?: EFFORT_ORDER.size }
        if ("adaptive" !in types || levels.isEmpty()) return emptyList()
        return listOfNotNull("none".takeIf { "disabled" in types }) + levels
    }

    /** `{"a":{"supported":true},"b":{"supported":false},"supported":true}` indicates supported subterms: `[a]`. */
    private fun JsonObject.supportedKeys(): List<String> = keys.filter { (this[it] as? JsonObject)?.bool("supported") == true }

    private fun geminiModel(o: JsonObject): ListedModel? {
        val id = o.str("name")?.removePrefix("models/")?.takeIf { it.isNotBlank() } ?: return null
        val methods = (o["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if (methods != null && "generateContent" !in methods) return null
        return ListedModel(
            id = id,
            displayName = o.str("displayName").orEmpty(),
            contextTokens = o.int("inputTokenLimit"),
            reasoning = o.bool("thinking"),
        )
    }

    private fun isCloudflareWorkersAi(baseUrl: String): Boolean {
        val trimmed = baseUrl.trim()
        return trimmed.contains("/accounts/", ignoreCase = true) &&
            (trimmed.contains("api.cloudflare.com", ignoreCase = true) || trimmed.contains("/ai", ignoreCase = true))
    }

    private suspend fun cloudflareWorkersAi(baseUrl: String, apiKey: String?, headers: Map<String, String>): ModelListResult = run {
        val trimmed = baseUrl.trim().trimEnd('/')
        val searchUrl = trimmed.removeSuffix("/v1").trimEnd('/') + "/models/search?task=Text%20Generation"
        val url = searchUrl.toHttpUrlOrNull() ?: return@run badUrl()
        val req = buildRequest {
            Request.Builder().url(url).get().withHeaders(headers)
                .apply { if (!apiKey.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $apiKey") }.build()
        } ?: return@run illegalKey()
        val root = fetch(req).getOrElse { return@run it.asFailure() }
        val result = root["result"] as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
        val models = result.mapNotNull { (it as? JsonObject)?.let(::cloudflareModel) }
            .sortedWith(compareByDescending<ListedModel> { it.toolCalls == true }.thenBy { it.id })
            .distinctBy { it.id }
        ModelListResult.Ok(models)
    }

    private fun cloudflareModel(o: JsonObject): ListedModel? {
        val id = (o.str("name") ?: o.str("id"))?.takeIf { it.isNotBlank() } ?: return null
        val props = (o["properties"] as? JsonArray)?.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val pid = obj.str("property_id") ?: return@mapNotNull null
            pid to obj["value"]
        }?.toMap().orEmpty()

        if (props.containsKey("planned_deprecation_date")) return null

        fun propStr(pid: String): String? = (props[pid] as? JsonPrimitive)?.contentOrNull
        fun propBool(pid: String): Boolean? = propStr(pid)?.toBooleanStrictOrNull()

        val context = propStr("context_window")?.toIntOrNull()
        val tools = propBool("function_calling")
        val vision = propBool("vision")
        val reasoning = propBool("reasoning")

        val efforts = (props["reasoning_effort"] as? JsonObject)?.obj("value")?.let { effortObj ->
            (effortObj["supported_efforts"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }

        return ListedModel(
            id = id,
            displayName = id.removePrefix("@cf/"),
            toolCalls = tools,
            vision = vision,
            contextTokens = context,
            reasoning = reasoning,
            reasoningEfforts = efforts,
            chat = true,
        )
    }

    private class Failure(val result: ModelListResult.Failed) : Exception(result.message)

    /** Cannot be classified into 400 for known reasons (see the last tier of [failureFor]). */
    private fun Result<JsonObject>.isBadRequest(): Boolean = (exceptionOrNull() as? Failure)?.result?.let {
        it.reason == ListFailure.BadResponse && (it.detail == "HTTP 400" || it.detail.startsWith("HTTP 400:"))
    } == true

    private fun Throwable.asFailure(): ModelListResult.Failed =
        (this as? Failure)?.result ?: ModelListResult.Failed(ListFailure.Network)

    private suspend fun fetch(req: Request): Result<JsonObject> {
        val raw = try {
            HttpSupport.execute(http, req)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(Failure(ModelListResult.Failed(ListFailure.of(e))))
        }
        if (raw.status !in 200..299) return Result.failure(Failure(failureFor(raw.status, raw.body)))
        val root = json.jsonObjectOrNull(raw.body)
            ?: return Result.failure(Failure(ModelListResult.Failed(ListFailure.BadResponse)))
        return Result.success(root)
    }

    private fun failureFor(status: Int, body: String): ModelListResult.Failed = when {
        status == 401 -> ModelListResult.Failed(ListFailure.Auth)
        // 403 with insufficient_quota means credit limit is exhausted, not invalid key; Maintain the same order as [ModelHttp.openAiError] (credit before 403).
        status == 402 || body.contains("insufficient_quota") -> ModelListResult.Failed(ListFailure.Quota)
        // Gemini returns 400 INVALID_ARGUMENT for invalid keys, and the reason is written in the content
        ModelHttp.isGeminiInvalidKey(status, body) -> ModelListResult.Failed(ListFailure.Auth)
        status == 429 -> ModelListResult.Failed(ListFailure.RateLimited)
        status == 404 || status == 405 || status == 501 -> ModelListResult.Failed(ListFailure.NotSupported)
        status in 500..599 -> ModelListResult.Failed(ListFailure.Server, "HTTP $status")
        status == 403 -> ModelListResult.Failed(ListFailure.Auth)
        // It cannot be classified into any of the above: bring the original words from the server-side JSON; Non-JSON (reverse proxy HTML pages) only retain the status code
        else -> ModelListResult.Failed(
            ListFailure.BadResponse,
            "HTTP $status" + ModelAccessErrors.jsonDetail(body).let { if (it.isEmpty()) "" else ": $it" },
        )
    }

    private fun badUrl() = ModelListResult.Failed(ListFailure.BadUrl)

    private fun illegalKey() = ModelListResult.Failed(ListFailure.IllegalKey)

    /**
     * Construct request. If the header cannot fit into OkHttp, it returns null to prevent [IllegalArgumentException] from escaping
     * (The original text with the head in that abnormal message.)
     */
    private fun buildRequest(build: () -> Request): Request? = try {
        build()
    } catch (e: ModelError.IllegalHeader) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun endpoint(baseUrl: String, path: String) = (baseUrl.trim().trimEnd('/') + path).toHttpUrlOrNull()

    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }

    private companion object {
        /** Page Turn Limit: Prevents the server from continuously switching to the next page. */
        const val MAX_PAGES = 10
        /** Anthropic `capabilities.effort` is arranged alphabetically; Interfaces are sorted from shallow to deep, with unrecognized ones placed last. */
        val EFFORT_ORDER = listOf("low", "medium", "high", "xhigh", "max")
        /** The way to write the `type` item in the list: is for the dialog model and is not (vector, rearrangement, drawing, speech, review). */
        val CHAT_TYPES = setOf("chat", "llm", "language", "text", "vlm", "code")
        val NON_CHAT_TYPES = setOf(
            "embedding", "embeddings", "rerank", "reranker", "image", "images", "video", "audio", "tts", "stt", "asr",
            "speech", "transcription", "moderation",
        )
    }
}
