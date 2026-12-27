package com.wangzan101.ultronpro.core.model.oauth

import com.wangzan101.ultronpro.core.model.HttpSupport
import com.wangzan101.ultronpro.core.model.ModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Random value for a single OpenRouter authorization: each time a new value is generated. [callbackUrl] is the callback address for this local listen. */
data class OpenRouterAttempt(val state: String, val verifier: String, val callbackUrl: String) {
    val challenge: String get() = Pkce.challenge(verifier)
}

/**
 * Log in with your OpenRouter account: OpenRouter's official OAuth PKCE for third-party applications. Open the authorization page in your browser, and after the user agrees, add `code`
 * Return to the local callback, then use `code` and the validation string to swap the API key for that user. What you get is a regular OpenRouter Key,
 * Afterwards, it is used the same as the OpenRouter service provider where keys are entered (column model and calls are both [API_BASE]).
 * Key does not enter the log; The exception text contains only categories and error codes.
 */
class OpenRouterAuth(
    private val http: OkHttpClient,
    private val authUrl: String = AUTH_URL,
    private val keysUrl: String = KEYS_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun newAttempt(callbackUrl: String) = OpenRouterAttempt(Pkce.state(), Pkce.verifier(), callbackUrl)

    /** Authorization page address: callback address, S256 validation, key name (pre-filled, user can modify), state. */
    fun authorizeUrl(attempt: OpenRouterAttempt): String = authUrl.toHttpUrl().newBuilder()
        .addQueryParameter("callback_url", attempt.callbackUrl)
        .addQueryParameter("code_challenge", attempt.challenge)
        .addQueryParameter("code_challenge_method", "S256")
        .addQueryParameter("key_label", KEY_LABEL)
        .addQueryParameter("state", attempt.state)
        .build().toString()

    /**
     * Whether to accept this callback on this machine: Collect if the state matches the callback; If you don't have state, no code, or `error` (if the user refuses on the authorization page, OpenRouter doesn't have state) will also be accepted.
     * Pretend you didn't agree. Other (with code but no or matching state, or nothing) not accepted: not initiated this time, reply to 400 and then wait.
     */
    fun accepts(params: Map<String, String>, attempt: OpenRouterAttempt): Boolean {
        val state = params["state"]
        if (state != null) return state == attempt.state
        return params["code"].isNullOrEmpty() && !params["error"].isNullOrEmpty()
    }

    /** Remove `code`from callback; If not, it means the user hasn't consented (or the authorization page reports an error). */
    fun readCallback(params: Map<String, String>, attempt: OpenRouterAttempt): String {
        val state = params["state"]
        if (state != null && state != attempt.state) throw AccountSignInException(AccountSignInFailure.Rejected, "state")
        val code = params["code"]?.takeIf { it.isNotEmpty() }
            ?: throw AccountSignInException(AccountSignInFailure.Denied, params["error"]?.take(40) ?: "no_code")
        if (state == null) throw AccountSignInException(AccountSignInFailure.Rejected, "state")
        return code
    }

    /**
     * Swap Key([`POST /api/v1/auth/keys`] with [`code` and checksum strings). 400 means the validation method does not match; 403 means the code or validation string is incorrect, or the code has expired (10 minutes).
     * When an error occurs, only the status code is returned, without the response body.
     */
    suspend fun exchange(code: String, attempt: OpenRouterAttempt): String {
        val body = buildJsonObject {
            put("code", code)
            put("code_verifier", attempt.verifier)
            put("code_challenge_method", "S256")
        }.toString().toRequestBody(JSON_TYPE)
        val raw = try {
            HttpSupport.execute(http, Request.Builder().url(keysUrl).header("Accept", "application/json").post(body).build())
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelError) {
            throw AccountSignInException(AccountSignInFailure.Network, "http", e)
        }
        when {
            raw.status == 403 -> throw AccountSignInException(AccountSignInFailure.Expired, "http_403")
            raw.status == 429 || raw.status in 500..599 -> throw AccountSignInException(AccountSignInFailure.Network, "http_${raw.status}")
            raw.status != 200 -> throw AccountSignInException(AccountSignInFailure.Rejected, "http_${raw.status}")
        }
        val root = runCatching { json.parseToJsonElement(raw.body) as? JsonObject }.getOrNull()
        return (root?.get("key") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw AccountSignInException(AccountSignInFailure.Rejected, "no_key")
    }

    companion object {
        const val AUTH_URL = "https://openrouter.ai/auth"
        const val KEYS_URL = "https://openrouter.ai/api/v1/auth/keys"
        /** The interface root for the Key call is the same as the OpenRouter preset. */
        const val API_BASE = "https://openrouter.ai/api/v1"
        /** The page where users manage (delete) keys on OpenRouter. */
        const val KEYS_PAGE = "https://openrouter.ai/settings/keys"
        /** The key name pre-filled on the authorization page allows users to recognize which one it is on the keys page. */
        const val KEY_LABEL = "ULTRON-PRO"
        /** The callback address is localhost (OpenRouter specifies that local callback can be any port); Listening is only bound to 127.0.0.1. */
        const val CALLBACK_HOST = "localhost"
        private val JSON_TYPE = "application/json".toMediaType()
    }
}

/**
 * Go through OpenRouter login: open local callback → [openBrowser] Open the authorization page → wait for callback → change key.
 * After completing the key change step (at most [finishTimeoutMs]]), the resulting webpage is returned to the browser: [page] Receiving a null is a success; otherwise, it is the reason for failure.
 * Failure throw [AccountSignInException]; Cancel and throw it out as usual. Returns the API Key to which it was replaced.
 */
suspend fun signInWithOpenRouter(
    auth: OpenRouterAuth,
    openBrowser: (String) -> Unit,
    page: (AccountSignInException?) -> String,
    timeoutMs: Long = 5 * 60_000L,
    finishTimeoutMs: Long = 20_000L,
): String {
    var outcome: Result<String>? = null
    LoopbackCallback.open().use { cb ->
        val attempt = auth.newAttempt(cb.redirectUri(OpenRouterAuth.CALLBACK_HOST))
        openBrowser(auth.authorizeUrl(attempt))
        cb.await(timeoutMs, { auth.accepts(it, attempt) }) { params ->
            val r = try {
                Result.success(withTimeout(finishTimeoutMs) { auth.exchange(auth.readCallback(params, attempt), attempt) })
            } catch (e: TimeoutCancellationException) {
                Result.failure(AccountSignInException(AccountSignInFailure.Network, "timeout", e))
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccountSignInException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(AccountSignInException(AccountSignInFailure.Network, cause = e))
            }
            outcome = r
            page(r.exceptionOrNull() as AccountSignInException?)
        } ?: throw AccountSignInException(AccountSignInFailure.TimedOut)
    }
    return outcome!!.getOrThrow()
}
