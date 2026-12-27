package com.wangzan101.ultronpro.core.cap.telegram

import com.wangzan101.ultronpro.core.run.ChannelMarkup
import com.wangzan101.ultronpro.core.run.ChannelText
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val DEFAULT_BASE_URL = "https://api.telegram.org"
/** How long can you wait after being restricted by (429)? The server didn't specify how long to wait to set this number. */
private const val RATE_LIMIT_MAX_SEC = 15
private const val RATE_LIMIT_DEFAULT_SEC = 2
private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
private val OCTET_MEDIA = "application/octet-stream".toMediaType()
private val TOKEN_REGEX = Regex("""^\d{5,16}:[A-Za-z0-9_-]{20,}$""")

/** Persisted Telegram bot + owner binding. */
@Serializable
data class TelegramAccount(
    val botToken: String,
    val botId: Long,
    val botUsername: String,
    val botName: String = "",
    val ownerUserId: Long,
    val ownerChatId: Long,
    val ownerUsername: String? = null,
    val ownerDisplayName: String? = null,
)

@Serializable
data class TelegramBotInfo(
    val id: Long,
    val username: String = "",
    @SerialName("first_name") val firstName: String = "",
)

@Serializable
data class TelegramUser(
    val id: Long,
    @SerialName("is_bot") val isBot: Boolean = false,
    @SerialName("first_name") val firstName: String = "",
    @SerialName("last_name") val lastName: String? = null,
    val username: String? = null,
) {
    fun displayName(): String = listOfNotNull(
        firstName.takeIf { it.isNotBlank() },
        lastName?.takeIf { it.isNotBlank() },
    ).joinToString(" ").ifBlank { username?.let { "@$it" } ?: id.toString() }
}

@Serializable
data class TelegramChat(
    val id: Long,
    val type: String = "",
)

@Serializable
data class TelegramPhotoSize(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_unique_id") val fileUniqueId: String = "",
    val width: Int = 0,
    val height: Int = 0,
    @SerialName("file_size") val fileSize: Long? = null,
)

@Serializable
data class TelegramDocument(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("file_size") val fileSize: Long? = null,
)

@Serializable
data class TelegramMessage(
    @SerialName("message_id") val messageId: Long,
    val from: TelegramUser? = null,
    val chat: TelegramChat,
    val date: Long = 0,
    val text: String? = null,
    val caption: String? = null,
    val photo: List<TelegramPhotoSize>? = null,
    val document: TelegramDocument? = null,
    /** Several messages from a single album (multiple selected images sent together) are shared with it; Single single shot is null. In the Bot API, it's a string. */
    @SerialName("media_group_id") val mediaGroupId: String? = null,
    @SerialName("reply_to_message") val replyToMessage: TelegramMessage? = null,
    // The following ULTRON-PRO models can't be accepted; just check if they exist, content won't be parsed
    val voice: JsonElement? = null,
    val audio: JsonElement? = null,
    val video: JsonElement? = null,
    @SerialName("video_note") val videoNote: JsonElement? = null,
    val animation: JsonElement? = null,
    val sticker: JsonElement? = null,
) {
    fun userText(): String = (text ?: caption).orEmpty().trim()

    /** Accessories other than images (voice, audio, video, GIFs, stickers, files that are not images). */
    fun hasNonImageAttachment(): Boolean =
        voice != null || audio != null || video != null || videoNote != null || animation != null || sticker != null ||
            (document != null && !document.mimeType.orEmpty().lowercase().startsWith("image/"))
}

@Serializable
data class TelegramUpdate(
    @SerialName("update_id") val updateId: Long,
    val message: TelegramMessage? = null,
)

@Serializable
data class TelegramFileInfo(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_size") val fileSize: Long? = null,
    @SerialName("file_path") val filePath: String? = null,
)

@Serializable
private data class TelegramEnvelope<T>(
    val ok: Boolean = false,
    val result: T? = null,
    @SerialName("error_code") val errorCode: Int? = null,
    val description: String? = null,
    /** Only bring it when you are throttled (429). */
    val parameters: TelegramErrorParameters? = null,
)

@Serializable
private data class TelegramErrorParameters(@SerialName("retry_after") val retryAfter: Int? = null)

@Serializable
private data class GetUpdatesRequest(
    val offset: Long,
    val timeout: Int,
    @SerialName("allowed_updates") val allowedUpdates: List<String> = listOf("message"),
)

@Serializable
private data class DeleteWebhookRequest(
    @SerialName("drop_pending_updates") val dropPendingUpdates: Boolean = false,
)

@Serializable
private data class SendMessageRequest(
    @SerialName("chat_id") val chatId: Long,
    val text: String,
)

@Serializable
private data class DeleteMessageRequest(
    @SerialName("chat_id") val chatId: Long,
    @SerialName("message_id") val messageId: Long,
)

@Serializable
private data class SendChatActionRequest(
    @SerialName("chat_id") val chatId: Long,
    val action: String,
)

/** [retryAfterSec]: How many seconds the server allows to wait when throttled (429); Other errors are null when it doesn't say anything. */
class TelegramApiException(val code: Int, message: String, val retryAfterSec: Int? = null) :
    IOException(message), com.wangzan101.ultronpro.core.run.ChannelRejection

/** How long to wait after being throttled: The server says the specified number of seconds, limited to 1 to [RATE_LIMIT_MAX_SEC] seconds; It doesn't say press [RATE_LIMIT_DEFAULT_SEC] seconds (same value as Slack). */
internal fun telegramRetryDelayMs(retryAfterSec: Int?): Long =
    (retryAfterSec ?: RATE_LIMIT_DEFAULT_SEC).coerceIn(1, RATE_LIMIT_MAX_SEC) * 1_000L
class TelegramHttpException(val httpCode: Int) : IOException("Telegram HTTP $httpCode")

/**
 * Bot API rejected this token (401 revoke, 404 void): retry won't work, so the user needs to rebind.
 * When analyzing incorrect physical abilities, it is [TelegramApiException]; if it cannot be parsed, it is [TelegramHttpException]; both count.
 */
fun Throwable.isRevokedToken(): Boolean = when (this) {
    is TelegramApiException -> code == 401 || code == 404
    is TelegramHttpException -> httpCode == 401 || httpCode == 404
    else -> false
}

/**
 * Pure Kotlin client for the Telegram Bot API (`getMe`, `deleteWebhook`, `getUpdates`,
 * `sendMessage`, `sendPhoto`, `sendChatAction`, `getFile`). Never includes raw tokens in errors.
 */
class TelegramApi(
    private val http: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    suspend fun getMe(botToken: String): TelegramBotInfo {
        val body = executeGet(botToken, "getMe")
        val env = json.decodeFromString(TelegramEnvelope.serializer(TelegramBotInfo.serializer()), body)
        if (!env.ok || env.result == null) {
            throw TelegramApiException(env.errorCode ?: -1, env.description ?: "Telegram getMe failed")
        }
        return env.result
    }

    suspend fun deleteWebhook(botToken: String) {
        val payload = json.encodeToString(DeleteWebhookRequest.serializer(), DeleteWebhookRequest(false))
        val body = executePostJson(botToken, "deleteWebhook", payload)
        val env = json.decodeFromString(TelegramEnvelope.serializer(Boolean.serializer()), body)
        if (!env.ok) {
            throw TelegramApiException(env.errorCode ?: -1, env.description ?: "Telegram deleteWebhook failed")
        }
    }

    suspend fun getUpdatesCancellable(
        botToken: String,
        offset: Long,
        timeoutSeconds: Int = DEFAULT_POLL_TIMEOUT_SEC,
    ): List<TelegramUpdate> {
        val payload = json.encodeToString(
            GetUpdatesRequest.serializer(),
            GetUpdatesRequest(offset = offset, timeout = timeoutSeconds),
        )
        val body = executePostJsonCancellable(botToken, "getUpdates", payload)
        val env = json.decodeFromString(
            TelegramEnvelope.serializer(ListSerializer(TelegramUpdate.serializer())),
            body,
        )
        if (!env.ok || env.result == null) {
            throw TelegramApiException(env.errorCode ?: -1, env.description ?: "Telegram getUpdates failed")
        }
        return env.result
    }

    suspend fun sendMessage(botToken: String, chatId: Long, text: String): Long? {
        var firstMessageId: Long? = null
        for (chunk in ChannelText.prepare(text, ChannelMarkup.Plain, MAX_MESSAGE_CHARS)) {
            val payload = json.encodeToString(SendMessageRequest.serializer(), SendMessageRequest(chatId, chunk))
            val body = executePostJson(botToken, "sendMessage", payload)
            val env = json.decodeFromString(
                TelegramEnvelope.serializer(TelegramMessage.serializer()),
                body,
            )
            if (!env.ok) {
                throw TelegramApiException(env.errorCode ?: -1, env.description ?: "Telegram sendMessage failed")
            }
            if (firstMessageId == null) {
                firstMessageId = env.result?.messageId
            }
        }
        return firstMessageId
    }

    suspend fun deleteMessage(botToken: String, chatId: Long, messageId: Long) {
        val payload = json.encodeToString(DeleteMessageRequest.serializer(), DeleteMessageRequest(chatId, messageId))
        val body = executePostJson(botToken, "deleteMessage", payload)
        val env = json.decodeFromString(TelegramEnvelope.serializer(Boolean.serializer()), body)
        if (!env.ok) {
            throw TelegramApiException(env.errorCode ?: -1, env.description ?: "Telegram deleteMessage failed")
        }
    }

    suspend fun sendChatAction(botToken: String, chatId: Long, action: String = "typing") {
        val payload = json.encodeToString(SendChatActionRequest.serializer(), SendChatActionRequest(chatId, action))
        executePostJson(botToken, "sendChatAction", payload)
    }

    suspend fun sendPhoto(
        botToken: String,
        chatId: Long,
        bytes: ByteArray,
        filename: String,
        caption: String? = null,
    ) {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("photo", filename, bytes.toRequestBody(OCTET_MEDIA))
        if (!caption.isNullOrBlank()) {
            multipart.addFormDataPart("caption", ChannelText.format(caption, ChannelMarkup.Plain).take(MAX_CAPTION_CHARS))
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/bot$botToken/sendPhoto")
            .post(multipart.build())
            .build()
        val body = executeCall(request)
        val env = json.decodeFromString(TelegramEnvelope.serializer(TelegramMessage.serializer()), body)
        if (!env.ok) {
            throw TelegramApiException(env.errorCode ?: -1, env.description ?: "Telegram sendPhoto failed")
        }
    }

    suspend fun downloadFile(
        botToken: String,
        fileId: String,
        maxBytes: Long = MAX_DOWNLOAD_BYTES,
    ): ByteArray {
        val infoBody = executeGet(botToken, "getFile?file_id=${java.net.URLEncoder.encode(fileId, "UTF-8")}")
        val env = json.decodeFromString(TelegramEnvelope.serializer(TelegramFileInfo.serializer()), infoBody)
        val info = if (env.ok) env.result else null
        val path = info?.filePath?.takeIf { it.isNotBlank() }
            ?: throw TelegramApiException(env.errorCode ?: -1, env.description ?: "Telegram file unavailable")
        if (info.fileSize != null && info.fileSize > maxBytes) {
            throw IOException("Telegram file exceeds max size (${info.fileSize} bytes)")
        }
        val cleanPath = path.trimStart('/')
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/file/bot$botToken/$cleanPath")
            .get()
            .build()
        return executeBytesCall(http.newCall(request), maxBytes)
    }

    private suspend fun executeGet(botToken: String, path: String): String {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/bot$botToken/$path")
            .get()
            .build()
        return executeCall(request)
    }

    private suspend fun executePostJson(botToken: String, method: String, jsonBody: String): String {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/bot$botToken/$method")
            .post(jsonBody.toRequestBody(JSON_MEDIA))
            .build()
        return executeCall(request)
    }

    private suspend fun executePostJsonCancellable(botToken: String, method: String, jsonBody: String): String {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/bot$botToken/$method")
            .post(jsonBody.toRequestBody(JSON_MEDIA))
            .build()
        return executeCall(request)
    }

    /**
     * When throttled (HTTP 429), the same request is resent once according to the seconds given by the server; Other errors and reposts were rejected and discarded as usual.
     * When sending long replies in fragments, the same session is usually only allowed to pass one reply per second; otherwise, starting from the second reply, the entire reply is recorded as a failed send.
     * The exit for Discord and Slack is done similarly. OkHttp calls cannot be submitted twice; retry requires creating a new one, so here we accept [Request].
     */
    private suspend fun executeCall(request: Request): String {
        var attempt = 0
        while (true) {
            try {
                return executeOnce(http.newCall(request))
            } catch (e: TelegramApiException) {
                if (e.code != 429 || attempt > 0) throw e
                attempt++
                delay(telegramRetryDelayMs(e.retryAfterSec))
            }
        }
    }

    private suspend fun executeOnce(call: Call): String = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val raw = res.body?.string().orEmpty()
                    if (!res.isSuccessful) {
                        val parsed = runCatching {
                            json.decodeFromString(
                                TelegramEnvelope.serializer(kotlinx.serialization.json.JsonElement.serializer()),
                                raw,
                            )
                        }.getOrNull()
                        val err = if (parsed?.errorCode != null && !parsed.description.isNullOrBlank()) {
                            TelegramApiException(parsed.errorCode, parsed.description, parsed.parameters?.retryAfter)
                        } else {
                            TelegramHttpException(res.code)
                        }
                        if (cont.isActive) cont.resumeWithException(err)
                        return
                    }
                    if (cont.isActive) cont.resume(raw)
                }
            }
        })
    }

    private suspend fun executeBytesCall(call: Call, maxBytes: Long): ByteArray = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        if (cont.isActive) cont.resumeWithException(TelegramHttpException(res.code))
                        return
                    }
                    val len = res.body?.contentLength() ?: -1L
                    if (len > maxBytes) {
                        if (cont.isActive) cont.resumeWithException(IOException("Telegram file exceeds max size ($len bytes)"))
                        return
                    }
                    val stream = res.body?.byteStream()
                    if (stream == null) {
                        if (cont.isActive) cont.resume(ByteArray(0))
                        return
                    }
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) {
                            if (cont.isActive) cont.resumeWithException(IOException("Telegram file exceeds max size"))
                            return
                        }
                        out.write(buf, 0, read)
                    }
                    if (cont.isActive) cont.resume(out.toByteArray())
                }
            }
        })
    }

    companion object {
        const val MAX_MESSAGE_CHARS = 4096
        const val MAX_CAPTION_CHARS = 1024
        const val MAX_DOWNLOAD_BYTES = 20L * 1024 * 1024
        const val DEFAULT_POLL_TIMEOUT_SEC = 30
        /** Telegram getUpdates defaults and maximum page sizes. */
        const val MAX_UPDATE_PAGE_SIZE = 100

        fun sanitizeToken(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.startsWith("bot", ignoreCase = true) && trimmed.length > 3 && trimmed[3].isDigit()) {
                trimmed.substring(3)
            } else {
                trimmed
            }
        }

        fun isValidTokenFormat(raw: String): Boolean = TOKEN_REGEX.matches(sanitizeToken(raw))
    }
}
