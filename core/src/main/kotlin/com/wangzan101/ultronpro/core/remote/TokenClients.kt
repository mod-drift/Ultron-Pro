package com.wangzan101.ultronpro.core.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * An AI connected with a token.
 * [name] is the name it reports itself (clientInfo for MCP handshake, X-ULTRON-PRO-CLIENT for the command line, version number removed), and if not reported, it is empty;
 * [kind] Specify which token it uses to decide whether it can be removed individually; [source] is where the token sent to it was copied from at the time (connection description, request header, configuration, command line).
 */
data class TokenClientInfo(
    val id: String, val name: String, val via: RemoteTransport, val firstAt: Long, val lastAt: Long,
    val kind: TokenKind = TokenKind.Own, val source: String? = null,
)

enum class TokenKind {
    /** Your own token: copy the connection description, request header, and configuration issue, one AI per token; remove it and it becomes void. */
    Own,
    /** The access token everyone used to share; Remove it and replace it; disconnect it together with it. */
    Shared,
    /** For USB (the local loopback token), unplugging the cable will cause disconnection, not removed here. */
    Usb,
}

/**
 * AIs connected with tokens (not authorization from the web version of AI) are listed on the "Let AI use ULTRON-PRO" page, and each can be removed individually.
 * Each time I copy the connection description, request header values, MCP configuration, and command line token, [issue] a new token (only the summary is stored): the one who connects with it is an AI,
 * The first time you use it, note its name and the route it takes; removing it invalidates the token. After copying an unused token [UNUSED_MS], it becomes invalid, preventing invisible tokens from remaining valid.
 * Previously, shared access tokens and USB tokens connected to each link were listed by name.
 * The names were given by the other party themselves, only to help people recognize who they were, and did not participate in the authenticity of the certificate. Write the disk every ten minutes after use, and the list on the interface updates each time.
 */
class TokenClients(
    private val load: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    @Serializable private data class Entry(
        val name: String = "", val via: String? = null, val firstAt: Long? = null, val lastAt: Long? = null,
        val id: String = "", val kind: String = "", val source: String? = null, val hash: String? = null, val createdAt: Long = 0,
    )
    @Serializable private data class Stored(val clients: List<Entry> = emptyList())

    private val map = LinkedHashMap<String, Entry>()
    private var lastSaved = 0L
    private val mutable = MutableStateFlow<List<TokenClientInfo>>(emptyList())
    /** Tokens that have been inbound (tokens issued but unused are not listed), and those recently used are listed first. */
    val clients: StateFlow<List<TokenClientInfo>> = mutable.asStateFlow()

    init {
        runCatching { load()?.let { json.decodeFromString<Stored>(it) } }.getOrNull()?.clients?.forEach { e ->
            // In the previous version, only shared tokens and USB were recorded by name, with the numbers and types added
            val kind = e.kind.ifEmpty { if (e.via == RemoteTransport.Usb.name) TokenKind.Usb.name else TokenKind.Shared.name }
            val id = e.id.ifEmpty { keyOf(kind, e.name) }
            map[id] = e.copy(id = id, kind = kind)
        }
        publish()
    }

    /** A new token, which doesn't count: copy it out and then [issue]. */
    fun newToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    /** Record the copied token; from now on, it will be usable; [source] is copied from. */
    @Synchronized fun issue(token: String, source: String) {
        val now = clock()
        prune(now)
        val id = "t" + newToken().take(12)
        map[id] = Entry(id = id, kind = TokenKind.Own.name, source = source, hash = hash(token), createdAt = now)
        persist(now)
    }

    /** Which AI is this token (its number); If the token is not issued, or has been removed, unused, or expired, it is null. */
    @Synchronized fun grantFor(token: String): String? {
        val now = clock()
        val h = hash(token)
        // Compare each one one without losing the chance to match first
        var found: String? = null
        for (e in map.values) if (e.hash != null && RemoteAccess.same(e.hash, h) && !expired(e, now)) found = e.id
        return found
    }

    /** Record a note: Use your own token to press [grant] to record (even if you don't know the name yet); Shared tokens and USB devices must be remembered only if they have a name. */
    @Synchronized fun seen(rawName: String?, via: RemoteTransport, grant: String? = null, usb: Boolean = false) {
        val name = normalize(rawName)
        val now = clock()
        val id = grant ?: if (name.isEmpty()) return else keyOf(if (usb) TokenKind.Usb.name else TokenKind.Shared.name, name)
        val old = map[id]
        if (grant != null && old == null) return
        val kind = old?.kind ?: if (usb) TokenKind.Usb.name else TokenKind.Shared.name
        val next = (old ?: Entry(id = id, kind = kind)).let {
            it.copy(name = name.ifEmpty { it.name }, via = via.name, firstAt = it.firstAt ?: now, lastAt = now)
        }
        map[id] = next
        // First-time visitors, those who have changed names or routes, and store immediately; I just saved it every ten minutes after another use
        if (old?.lastAt == null || old.via != via.name || old.name != next.name || now - lastSaved > SAVE_EVERY_MS) persist(now) else publish()
    }

    /** Single removal: its token is invalidated on the spot. For shared tokens, the caller must replace the token and then [clearShared]. */
    @Synchronized fun remove(id: String): Boolean {
        if (map.remove(id) == null) return false
        persist(clock()); return true
    }

    /** Replaced the shared access token: all connections with it were disconnected and no longer listed. */
    @Synchronized fun clearShared() {
        if (map.entries.removeAll { it.value.kind == TokenKind.Shared.name }) persist(clock())
    }

    private fun expired(e: Entry, now: Long) = e.lastAt == null && now - e.createdAt > UNUSED_MS

    private fun prune(now: Long) {
        map.entries.removeAll { expired(it.value, now) }
        // I have copied many times but no one uses them, so I only keep the most recent ones
        val unused = map.values.filter { it.hash != null && it.lastAt == null }.sortedBy { it.createdAt }
        unused.take((unused.size - MAX_UNUSED + 1).coerceAtLeast(0)).forEach { map.remove(it.id) }
    }

    private fun persist(now: Long) {
        lastSaved = now
        runCatching { save(json.encodeToString(Stored.serializer(), Stored(map.values.toList()))) }
        publish()
    }

    private fun publish() {
        mutable.value = map.values.filter { it.lastAt != null }.sortedByDescending { it.lastAt }.map {
            TokenClientInfo(it.id, it.name, runCatching { RemoteTransport.valueOf(it.via!!) }.getOrDefault(RemoteTransport.Network),
                it.firstAt ?: it.lastAt!!, it.lastAt!!, runCatching { TokenKind.valueOf(it.kind) }.getOrDefault(TokenKind.Shared), it.source)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val SAVE_EVERY_MS = 10 * 60_000L
        /** How long after a copied token is unused becomes invalid. */
        const val UNUSED_MS = 7 * 24 * 60 * 60_000L
        private const val MAX_UNUSED = 50

        /** Where it was copied from: connection description, request header values, MCP configuration, command line. */
        const val FROM_MESSAGE = "message"
        const val FROM_HEADER = "header"
        const val FROM_CONFIG = "config"
        const val FROM_CLI = "cli"

        private fun keyOf(kind: String, name: String) = "${kind.lowercase()}:$name"

        private fun hash(token: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

        /** Versions like "claude-code/2.1" and "ultronpro-cli/0.1.62" are omitted; There is a limit to the length of a name; if not reported, it is empty. */
        fun normalize(raw: String?): String = raw?.trim()?.substringBefore('/')?.trim()?.take(64).orEmpty()
    }
}
