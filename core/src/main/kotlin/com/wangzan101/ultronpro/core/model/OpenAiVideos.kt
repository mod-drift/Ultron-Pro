package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/**
 * OpenAI's video interface (`POST /v1/videos`, same as Sora 2). According to OpenAI documentation (Video generation / Videos API):
 * - Submissions: `model`, `prompt`, `seconds`("4" / "8" / "12"), `size` (Width x Height: 720x1280, 1280x720; sora-2-pro also available in 1024x1792 and 1792x1024);
 *   When using the first frame, use multipart, and place the file in `input_reference` (the image must be the same size as the size; if the provider does not meet the requirements, it will be rejected; ULTRON-PRO does not crop).
 * - Polling `GET /videos/{id}`: queued / in_progress / completed / failed; After completion, `GET /videos/{id}/content` extract the MP4. When giving up `DELETE /videos/{id}`.
 * Address recognition: Only recognize OpenAI official service providers ending with `[[[0]]] `/v1' (Moonshot, Groq, Mistral,
 * xAI, OpenRouter, etc.) mostly do not have `/videos`; by path, they are all listed as capable of generating videos, and if selected, it will be 404; Compatible gateways are required, and an explicit switch will be added later.
 */
object OpenAiVideos : VideoBackend {
    override val id = "openai-videos"
    override val modelHint = "sora-2"
    override val models = listOf("sora-2", "sora-2-pro")

    /** Documents only accept these three durations; The seconds set by the tool are assigned to the nearest level. */
    internal val SECONDS = listOf(4, 8, 12)

    override fun serves(baseUrl: String): Boolean {
        val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
        if (!url.isHttps) return false
        return url.host == "api.openai.com" && url.port == 443
    }

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = SECONDS.first()..SECONDS.last(),
        aspects = setOf("16:9", "9:16"),
        resolutions = if ("pro" in model.trim().lowercase()) setOf("720p", "1080p") else setOf("720p"),
        supportsFirstFrame = true,
        firstFrameKeepsAspect = false,
        supportsAudio = false,
    )

    /** The most recent slot duration; The same is the closest to the longer one. */
    internal fun seconds(requested: Int): Int = SECONDS.minByOrNull { kotlin.math.abs(it - requested) * 2 - (if (it > requested) 1 else 0) }!!

    /** "1080p" is only available for the Pro, corresponding to the 1792x1024 / 1024x1792 in the documentation. */
    internal fun size(aspect: String, resolution: String): String {
        val portrait = aspect == "9:16"
        return if (resolution == "1080p") (if (portrait) "1024x1792" else "1792x1024") else (if (portrait) "720x1280" else "1280x720")
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = OpenAiVideosModel(
        endpoint.baseUrl, endpoint.apiKey, endpoint.model, capabilities(endpoint.model), endpoint.http, endpoint.headers,
        keySupplier = endpoint.nextKey, keyLedger = endpoint.keyLedger,
    )
}

/**
 * Billing security photo [[ArkSeedanceModel]: Submission does not automatically resend and disconnects [VideoModelError.Unconfirmed]; Try to DELETE when giving up.
 * After completion, return the link (some gateways provide URLs/video_url) and if not on the same host, directly hand it over to the caller for download; otherwise, use the key to retrieve `/videos/{id}/content`.
 */
class OpenAiVideosModel(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    override val capabilities: VideoCapabilities,
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
    private val pollMs: Long = 5_000,
    private val timeoutMs: Long = 30 * 60_000,
    private val keySupplier: (() -> String?)? = null,
    /** Each key result is submitted to the key pool for accounting: rejected (429/401/403) with HTTP status code, and a successful notification (see [KeyLedger]). */
    private val keyLedger: KeyLedger? = null,
) : VideoModel {
    override val name: String get() = model
    private fun resolveKey(): String = keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey
    private val root = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()
    private val submitHttp = http.newBuilder().retryOnConnectionFailure(false).build()

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        if (request.prompt.isBlank()) throw VideoModelError.Unsupported("prompt is empty")
        val seconds = OpenAiVideos.seconds(request.durationSec)
        // After creating a task, querying, downloading, and canceling it all uses the same key as the submission: if you use another to check, the provider recognizes the same task
        val submitted = submit(request, seconds)
        val jobId = submitted.jobId
        val done = try {
            onProgress(VideoJobStage.Submitted)
            withTimeoutOrNull(timeoutMs) { poll(jobId, submitted.key, onProgress) }
        } catch (e: CancellationException) {
            abandon(jobId, submitted.key); throw e
        } catch (e: Exception) {
            if (e !is VideoModelError.Failed && e !is VideoModelError.Timeout) abandon(jobId, submitted.key)
            throw e
        }
        if (done == null) {
            abandon(jobId, submitted.key)
            throw VideoModelError.Timeout("video job did not finish within ${timeoutMs / 60_000} minutes")
        }
        val durationMs = seconds * 1000L
        val link = done.url?.let { absolute(it) }
        if (link != null && link.host != root.toHttpUrlOrNull()?.host) return VideoOutput(url = link.toString(), jobId = jobId, durationMs = durationMs)
        // Links on the same gateway may require authentication: download them yourself with the Key
        return VideoOutput(bytes = download(link?.toString() ?: "$root/videos/$jobId/content", submitted.key), jobId = jobId, durationMs = durationMs)
    }

    /**
     * Commit: When one key pool is rejected (429/401/403), it is recorded and reissued with the next one; Network disconnection, uncertain submission results ([VideoModelError.Unconfirmed])
     * If it's not about the key, just throw it away as usual, so the higher-ups don't treat it as uncommitted and reissue it.
     */
    private suspend fun submit(request: VideoRequest, seconds: Int): Submitted = withKeyRotationOnFailure(::resolveKey, keyLedger) { key ->
        val size = OpenAiVideos.size(request.aspect, request.resolution)
        val first = request.firstFrame
        val body = if (first == null) buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("seconds", seconds.toString())
            put("size", size)
        }.toString().toRequestBody(jsonType) else {
            val mime = (request.firstFrameMime ?: "image/jpeg").lowercase()
            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
            MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart("prompt", request.prompt)
                .addFormDataPart("seconds", seconds.toString())
                .addFormDataPart("size", size)
                .addFormDataPart("input_reference", "first_frame.$ext", first.toRequestBody(mime.toMediaType()))
                .build()
        }
        val req = Request.Builder().url("$root/videos").withHeaders(headers)
            .headerOrReject("Authorization", "Bearer ${key.orEmpty()}").post(body).build()
        val r = try {
            HttpSupport.execute(submitHttp, req)
        } catch (e: ModelError.Network) {
            val c = e.cause
            if (c is UnknownHostException || c is ConnectException || c is NoRouteToHostException) throw e
            throw VideoModelError.Unconfirmed(e)
        }
        if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
        val o = parse(r.body)
        Submitted(str(o, "id") ?: throw VideoModelError.BadResponse("no video id"), key.orEmpty())
    }

    /** The completed task and the key used to build it. */
    private class Submitted(val jobId: String, val key: String)

    private class Done(val url: String?)

    private suspend fun poll(jobId: String, key: String, onProgress: suspend (VideoJobStage) -> Unit): Done {
        var last = VideoJobStage.Submitted
        var errors = 0
        while (true) {
            delay(pollMs)
            val r = try {
                HttpSupport.execute(http, video(jobId, key).get().build())
            } catch (e: ModelError) {
                if (e.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw e
            }
            if (r.status !in 200..299) {
                val err = ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
                if (err.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw err
            }
            errors = 0
            val o = parse(r.body)
            when (str(o, "status")?.lowercase()) {
                "completed", "succeeded", "success" -> return Done(str(o, "url") ?: str(o, "video_url")
                    ?: listOf("result", "content", "data", "output").firstNotNullOfOrNull { k ->
                        (o[k] as? JsonObject)?.let { str(it, "url") ?: str(it, "video_url") }
                    })
                "failed", "error" -> {
                    val err = o["error"] as? JsonObject
                    throw VideoModelError.Failed((err?.let { str(it, "message") } ?: "video task failed").take(300))
                }
                "cancelled", "canceled" -> throw VideoModelError.Failed("video task was cancelled")
                "expired" -> throw VideoModelError.Timeout("video task expired")
                "queued", "pending", "submitted" -> if (last != VideoJobStage.Queued && last != VideoJobStage.Running) {
                    last = VideoJobStage.Queued; onProgress(last)
                }
                else -> if (last != VideoJobStage.Running) { last = VideoJobStage.Running; onProgress(last) }
            }
        }
    }

    private fun absolute(link: String): okhttp3.HttpUrl? {
        val base = root.toHttpUrlOrNull() ?: return link.toHttpUrlOrNull()
        return link.toHttpUrlOrNull() ?: base.resolve(link)
    }

    private suspend fun download(url: String, key: String): ByteArray {
        val req = Request.Builder().url(url).withHeaders(headers)
            .headerOrReject("Authorization", "Bearer $key").get().build()
        return try {
            withContext(Dispatchers.IO) {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw ModelError.Server(resp.code, resp.body?.string()?.take(200))
                    val body = resp.body ?: throw VideoModelError.BadResponse("empty video content")
                    val out = ByteArrayOutputStream()
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_VIDEO_BYTES) throw VideoModelError.BadResponse("video larger than ${MAX_VIDEO_BYTES / 1_000_000} MB")
                            out.write(buf, 0, n)
                        }
                    }
                    out.toByteArray()
                }
            }
        } catch (e: IOException) {
            throw HttpSupport.networkError(http, req, e)
        }
    }

    private suspend fun abandon(jobId: String, key: String) {
        withContext(NonCancellable) {
            withTimeoutOrNull(5_000L) { runCatching { HttpSupport.execute(http, video(jobId, key).delete().build()) } }
        }
    }

    private fun video(jobId: String, key: String): Request.Builder = Request.Builder().url("$root/videos/$jobId")
        .withHeaders(headers).headerOrReject("Authorization", "Bearer $key")

    private fun parse(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { throw VideoModelError.BadResponse("bad video response") }

    private fun str(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun ModelError.transient(): Boolean =
        this is ModelError.Network || this is ModelError.RateLimited || (this is ModelError.Server && status >= 500)

    companion object {
        private const val MAX_POLL_ERRORS = 5
        private const val MAX_VIDEO_BYTES = 300_000_000L
    }
}
