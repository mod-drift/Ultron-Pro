package com.wangzan101.ultronpro.core.model.oauth

import com.wangzan101.ultronpro.core.model.BearerToken
import com.wangzan101.ultronpro.core.model.ModelError
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The reason why the subscription account login failed. The interface speaks human language when pressed. The exception text contains only the category and error code, without tokens, authorization codes, or device codes.
 * [NoSubscription] The account does not have this subscription; [BadIssuer] means the detected address is not on an allowed host, and the request will not be sent.
 */
enum class AccountSignInFailure { Denied, Expired, TimedOut, Rejected, NoSubscription, Network, BadIssuer }

/** [code] is an error code on the server side (not confidential). */
class AccountSignInException(
    val reason: AccountSignInFailure,
    val code: String? = null,
    cause: Throwable? = null,
) : Exception(buildString {
    append(reason.name)
    if (!code.isNullOrBlank()) append(": ").append(code)
}, cause)

/** A set of tokens obtained by exchanging tokens. Fields not given when refreshed remain null, and the caller retains the old ones. */
data class OauthTokens(
    val accessToken: String,
    val refreshToken: String? = null,
    val idToken: String? = null,
    val expiresInSec: Long = 3600,
    val scopes: List<String> = emptyList(),
    /** Replaced interface root; Not given as null. */
    val apiBase: String? = null,
)

/** Token exchange results. If denied, [terminal] is true means this authorization can no longer be used and should be cleared and re-logined. */
sealed interface OauthTokenResult {
    data class Ok(val tokens: OauthTokens) : OauthTokenResult
    data class Rejected(val code: String, val terminal: Boolean) : OauthTokenResult
    data class Failed(val error: ModelError) : OauthTokenResult
}

/**
 * One account login (currently xAI) is encrypted and stored using an API key.
 * [accessToken] is the access token used to call the model, and [refreshToken] is used to replace the new token.
 * After logging in, the token is cleared, and the account name is left for others to see.
 */
@Serializable
data class AccountSession(
    val provider: String,
    val accountId: String = "",
    val label: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0,
    val scopes: List<String> = emptyList(),
    val apiBase: String = "",
    val clientId: String = "",
    val issuer: String = "",
    /** Upon login, the discovery document reads and verifies the host's token address; Refresh it. If the old version is not saved, press the issuer to push when refreshing. */
    val tokenUrl: String = "",
) {
    val signedIn: Boolean get() = accessToken.isNotEmpty() || refreshToken.isNotEmpty()

    fun signedOut() = copy(accessToken = "", refreshToken = "", expiresAtMs = 0)

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String?): AccountSession? =
            text?.takeIf { it.isNotBlank() }?.let { runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/**
 * Access token used for the call. When the previous one is about to expire or the previous one is rejected, [refresh] it needs to be replaced with a new one, and at the same time, only one is being replaced.
 * The tokens obtained are first [save] before being used; [save] At the same time, receive the previous copy and store it to determine whether the user logged out or logged back in during this period (in which case it should not be written back). If the authorization is no longer usable, clear the token or discard [[ModelError.SignInExpired]; If the network or server encounters an error, the token is discarded as usual, and the token is kept.
 */
class AccountTokens(
    /** Which company's login (the name on the interface) is told to the user when the login expires. */
    private val account: String,
    private val refresh: suspend (AccountSession) -> OauthTokenResult,
    private val load: () -> AccountSession?,
    private val save: (before: AccountSession, after: AccountSession) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val refreshAheadMs: Long = 5 * 60_000L,
) : BearerToken {
    private val lock = Mutex()
    override val refreshable: Boolean get() = true

    override suspend fun get(fresh: Boolean): String = lock.withLock {
        val s = load()?.takeIf { it.signedIn } ?: throw ModelError.SignInExpired(account)
        if (!fresh && s.accessToken.isNotEmpty() && now() < s.expiresAtMs - refreshAheadMs) return@withLock s.accessToken
        when (val r = refresh(s)) {
            is OauthTokenResult.Ok -> {
                val t = r.tokens
                val next = s.copy(
                    accessToken = t.accessToken,
                    refreshToken = t.refreshToken ?: s.refreshToken,
                    expiresAtMs = now() + t.expiresInSec * 1000,
                    scopes = t.scopes.ifEmpty { s.scopes },
                    apiBase = t.apiBase ?: s.apiBase,
                )
                save(s, next)
                next.accessToken
            }
            is OauthTokenResult.Rejected -> {
                if (r.terminal) {
                    save(s, s.signedOut())
                    throw ModelError.SignInExpired(account)
                }
                throw ModelError.Auth()
            }
            is OauthTokenResult.Failed -> throw r.error
        }
    }
}
