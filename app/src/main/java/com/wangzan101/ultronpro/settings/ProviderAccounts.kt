package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptAuth
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptSession
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptTokens
import com.wangzan101.ultronpro.core.model.oauth.AccountSession
import com.wangzan101.ultronpro.core.model.oauth.AccountTokens
import com.wangzan101.ultronpro.core.model.oauth.OauthTokenResult
import com.wangzan101.ultronpro.core.model.oauth.OpenRouterAuth
import com.wangzan101.ultronpro.core.model.oauth.XaiAuth
import com.wangzan101.ultronpro.core.model.ListedModel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.CHATGPT_NAME
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.XAI_NAME
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.OPENROUTER_NAME
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.OPENROUTER_SIGN_IN
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.XAI_ACCOUNT
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.get

// Service provider storage: ChatGPT, xAI, OpenRouter account login and token refresh
/** Login to the ChatGPT service provider (which is located in the same place as the API Key and is equally encrypted); None or unsolvable to null. */
fun ProviderStore.chatGptSession(providerId: String): ChatGptSession? = ChatGptSession.fromJson(providerKey(providerId))

/** Connected ChatGPT service providers (only one). */
fun ProviderStore.chatGptProvider(): Provider? = _providers.value.firstOrNull { it.kind == ProviderConfig.Kind.ChatGpt }

/** Login successful: Save the login and listed models; If a ChatGPT service provider already exists, update that one. */
fun ProviderStore.connectChatGpt(session: ChatGptSession, models: List<ListedModel>): Provider = synchronized(this) {
    connect(CHATGPT_NAME, ProviderConfig.Kind.ChatGpt, ChatGptAuth.API_BASE, session.toJson(), models) }

/**
 * Log out: First, cancel the refresh token on the server (even if you can't confirm, clear it anyway), then clear the local token; Register (client_id) and keep your account to continue when logging in.
 * Returns whether the server confirmed logout. The service provider, its model, and its purpose remain unchanged.
 */
suspend fun ProviderStore.signOutChatGpt(providerId: String): Boolean {
    val s = chatGptSession(providerId) ?: return true
    val revoked = s.refreshToken.isEmpty() || chatGptAuth.revoke(s.clientId, s.refreshToken)
    saveChatGptSession(providerId, s.signedOut())
    return revoked
}

/**
 * This device is identified locally on ChatGPT's side and registered with the client_id. The label is generated the first time and remains unchanged thereafter; client_id Record after registration,
 * After logging in, keep it (continue logging in, don't register again), and forget when deleting ChatGPT service providers. Neither is a key; it is plaintext.
 */
fun ProviderStore.chatGptRegistration(): Pair<String, String?> {
    return synchronized(this) {
        val saved = runCatching { json.parseToJsonElement(chatGptHostFile.readText()).jsonObject }.getOrNull()
        val host = saved?.get("hostId")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val client = saved?.get("clientId")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        if (host != null) return host to client
        val fresh = ChatGptAuth.newHostId()
        writeAtomically(chatGptHostFile, buildJsonObject { put("hostId", fresh) }.toString())
        return fresh to null
    }
}

/** Record the registered client_id (record before switching tokens; if the swap fails, you won't need to register again next time). */
fun ProviderStore.rememberChatGptClient(clientId: String) {
    synchronized(this) {
        val host = chatGptRegistration().first
        writeAtomically(chatGptHostFile, buildJsonObject { put("hostId", host); put("clientId", clientId) }.toString())
    }
}

internal fun ProviderStore.saveChatGptSession(providerId: String, session: ChatGptSession) {
    synchronized(this) {
        if (provider(providerId) != null) setKey(providerId, session.toJson())
    }
}

internal fun ProviderStore.tokensFor(providerId: String): ChatGptTokens = synchronized(chatGptTokens) {
    chatGptTokens.getOrPut(providerId) {
        ChatGptTokens(chatGptAuth, { chatGptSession(providerId) }, { saveChatGptSession(providerId, it) })
    }
}

/** Login of subscription accounts (same location and encryption as the API Key); None or unsolvable to null. */
fun ProviderStore.accountSession(providerId: String): AccountSession? = AccountSession.fromJson(providerKey(providerId))

fun ProviderStore.xaiProvider(): Provider? = _providers.value.firstOrNull { it.kind == ProviderConfig.Kind.Xai }

/**
 * Login successful: Save the login and listed models. The same account logs in to only one service provider; logging in again will update it.
 */
fun ProviderStore.connectAccount(session: AccountSession, models: List<ListedModel>): Provider {
    return synchronized(this) {
        val (name, kind, base) = when (session.provider) {
            XaiAuth.PROVIDER -> Triple(XAI_NAME, ProviderConfig.Kind.Xai, XaiAuth.API_BASE)
            else -> throw IllegalArgumentException("unknown account provider")
        }
        val existing = _providers.value.firstOrNull { it.kind == kind }
        if (existing == null) return connect(name, kind, base, session.toJson(), models)
        val p = existing.copy(name = name, baseUrl = base, models = models)
        _providers.value = _providers.value.map { if (it.id == p.id) p else it }
        _configs.value = _configs.value.map { if (it.providerId == p.id) it.copy(baseUrl = base, name = name) else it }
        setKey(p.id, session.toJson())
        writeConfig()
        return p
    }
}

/** Log out: Only clear the token on this phone. Authorization in your xAI account must be disconnected automatically in xAI's settings. */
fun ProviderStore.signOutAccount(providerId: String) {
    synchronized(this) {
        val s = accountSession(providerId) ?: return
        saveAccount(providerId, s.signedOut())
    }
}

internal fun ProviderStore.saveAccount(providerId: String, session: AccountSession) {
    synchronized(this) {
        if (provider(providerId) == null) return
        setKey(providerId, session.toJson())
        val base = session.apiBase
        if (base.isNotBlank() && provider(providerId)?.baseUrl != base) {
            _providers.value = _providers.value.map { if (it.id == providerId) it.copy(baseUrl = base) else it }
            _configs.value = _configs.value.map { if (it.providerId == providerId) it.copy(baseUrl = base) else it }
            writeConfig()
        }
    }
}

/** The one you connected with an authorized OpenRouter account; Not null. */
fun ProviderStore.openRouterAccount(): Provider? = _providers.value.firstOrNull { it.signIn == OPENROUTER_SIGN_IN }

/**
 * The license was changed to Key: saved as a regular OpenAI-compatible service provider (Key encrypted as usual) according to OpenRouter's preset, marked as authorized.
 * Whichever company has authorization to come will update it; Users fill in their own keys on OpenRouter, so both companies coexist.
 */
fun ProviderStore.connectOpenRouter(apiKey: String, models: List<ListedModel>): Provider = synchronized(this) {
    connect(OPENROUTER_NAME, ProviderConfig.Kind.OpenAiCompat, OpenRouterAuth.API_BASE, apiKey, models, signIn = OPENROUTER_SIGN_IN) }

/** Log out of OpenRouter: delete the key on this phone; Service providers, models, and uses are retained. The key on the OpenRouter side needs users to delete it on the Keys page. */
fun ProviderStore.signOutOpenRouter(providerId: String) {
    synchronized(this) {
        if (provider(providerId)?.signIn == OPENROUTER_SIGN_IN && providerId in keys) setKey(providerId, "")
    }
}

/**
 * Refresh the replaced token and write it back, provided the login saved during this period hasn't changed: you have to wait for the network to change the token, and the user may have logged out or logged in again.
 * The old refresh result cannot be overridden (otherwise, if you log out, you might be quietly logged back in, or the new login might be overtaken by the old token).
 */
internal fun ProviderStore.saveRefreshed(providerId: String, before: AccountSession, after: AccountSession) {
    synchronized(this) {
        val now = accountSession(providerId) ?: return
        if (now.refreshToken != before.refreshToken || now.accessToken != before.accessToken) return
        saveAccount(providerId, after)
    }
}

internal fun ProviderStore.accountTokensFor(providerId: String): AccountTokens = synchronized(accountTokens) {
    accountTokens.getOrPut(providerId) {
        AccountTokens(
            account = XAI_ACCOUNT,
            refresh = { session ->
                when (session.provider) {
                    XaiAuth.PROVIDER -> xaiAuth.refresh(session)
                    else -> OauthTokenResult.Rejected("unknown", terminal = true)
                }
            },
            load = { accountSession(providerId) },
            save = { before, after -> saveRefreshed(providerId, before, after) },
        )
    }
}
