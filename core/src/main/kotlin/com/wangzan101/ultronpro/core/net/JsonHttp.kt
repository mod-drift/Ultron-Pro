package com.wangzan101.ultronpro.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 * The segment shared by external JSON interfaces (web search, web scraping): sending requests, replacing common HTTP states with failures for models, reading JSON.
 * Each family's special status is identified by [call]'s special: it can be a failure or a result (for example, Jina's zero-hit 422).
 * [service] Only feeds into the model's statements ("search service", "fetch service").
 */
internal object JsonHttp {
    private const val MAX_RESPONSE_CHARS = 1_000_000
    private val JSON_TYPE = "application/json".toMediaType()
    private const val USER_AGENT = "ULTRON-PRO (+https://github.com/wangzan101/ULTRON-PRO)"

    /** Reasons why the first call failed; The caller switches to its own failure type. */
    data class Failure(val code: String, val message: String, val retryAfterSeconds: Long? = null)

    fun json(body: JsonObject): RequestBody = body.toString().toRequestBody(JSON_TYPE)

    /**
     * Returns [T]: special first acknowledges the response (returns the result accordingly), then changes HTTP status to failure; otherwise, JSON reading is handed over to parse.
     * Even when the network is down, I walk [failure].
     */
    suspend fun <T> call(
        client: OkHttpClient,
        request: Request,
        service: String,
        timeoutSec: Int? = null,
        special: (Response) -> T? = { null },
        failure: (Failure) -> T,
        parse: (JsonObject) -> T,
    ): T {
        val r = request.newBuilder().header("Accept", "application/json").header("User-Agent", USER_AGENT).build()
        return try {
            client.newCall(r).awaitBody(timeoutSec) { response ->
                special(response)?.let { return@awaitBody it }
                failureOf(response, service)?.let { return@awaitBody failure(it) }
                val body = response.body?.charStream()?.use { reader ->
                    val text = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        // Reading one extra character is considered overloaded, avoiding waiting for the entire oversized main text to be downloaded.
                        val count = reader.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_CHARS - text.length + 1))
                        if (count == -1) break
                        if (text.length + count > MAX_RESPONSE_CHARS) {
                            return@awaitBody failure(Failure("invalid_response", "The $service service response is too large."))
                        }
                        text.append(buffer, 0, count)
                    }
                    text.toString()
                }.orEmpty()
                val root = try { Json.parseToJsonElement(body) as? JsonObject } catch (e: IllegalArgumentException) { null }
                    ?: return@awaitBody failure(Failure("invalid_response", "The $service service did not return a JSON object."))
                parse(root)
            }
        } catch (e: IOException) {
            failure(Failure("offline", "The $service service could not be reached; check the network and proxy."))
        }
    }

    private fun failureOf(response: Response, service: String): Failure? = when (response.code) {
        in 200..299 -> null
        401, 403 -> Failure("authentication_failed", "The $service service rejected the configured API key.")
        402 -> Failure("quota_exhausted", "The $service service reports that its quota or credits are exhausted.")
        429 -> Failure(
            "rate_limited", "The $service service is rate limiting requests; retry later or use the browser.",
            response.header("Retry-After")?.toLongOrNull()?.coerceAtLeast(0),
        )
        else -> Failure("service_unavailable", "The $service service returned HTTP ${response.code}.")
    }

    /** Read a string field; No, not strings, all blank strings are labeled as empty strings. */
    fun text(o: JsonObject, name: String): String = (o[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}