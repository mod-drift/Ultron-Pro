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
 * [name] is the name reported by itself (clientInfo of MCP handshake, X-ULTRON-PRO-Client of command line, removing the version number), if not reported, it will be empty;
 * [kind] says what kind of token it is using, and determines whether it can be removed individually; [source] is where the token sent to it was copied from (connection instructions, request headers, configuration, command line).
 */
data class TokenClientInfo(
    val id: String, val name: String, val via: RemoteTransport, val firstAt: Long, val lastAt: Long,
    val kind: TokenKind = TokenKind.Own, val source: String? = null,
)

enum class TokenKind {
    /** Your own token: Copy the connection description, request header, and configuration sent, one for each AI. If you remove it, it will become invalid. */
    Own,
    /** The access token that was shared by everyone before; if you remove it, replace it and disconnect it with it. */
    Shared,
    /** Via USB (token loopbacked by the local machine), it will be disconnected when unplugging the cable and will not be removed here. */
    Usb,
}

/**
 * The AI that comes in with a token (not authorized by the web version of AI) "Lets AI follow the ULTRON-PRO page and remove each one separately."
 * Each time you copy the connection description, request header value, MCP configuration, and command line token, [issue] a new token (only the summary is saved): the one connected with it is an AI,
 * When you use it for the first time, write down the name it reports and which route it takes. Removing it will invalidate the token. After copying the unused token [UNUSED_MS], it will become invalid, so that the invisible token will not remain valid.
 * Previously shared access tokens and tokens connected via USB are listed one by name.
 * The name is reported by the other party. It is only used to identify who it is and does not participate in authentication. It takes ten minutes to write to the disk, and the list on the interface is updated every time.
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
    /** Those that have been in the past (tokens that have been sent out and have not been used are not listed), the most recently used ones are listed first. */
    val clients: StateFlow<List<TokenClientInfo>> = mutable.asStateFlow()

    init {
        runCatching { load()?.let { json.decodeFromString<Stored>(it) } }.getOrNull()?.clients?.forEach { e ->
            // The previous version only recorded the shared token and USB by name, please add the number and type.
            val kind = e.kind.ifEmpty { if (e.via == RemoteTransport.Usb.name) TokenKind.Usb.name else TokenKind.Shared.name }
            val id = e.id.ifEmpty { keyOf(kind, e.name) }
            map[id] = e.copy(id = id, kind = kind)
        }
        publish()
    }

    /** A new token, not counting yet: [issue] when copied out. */
    fun newToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    /** Write down the copied token, it will be usable from now on; where [source] was copied from. */
    @Synchronized fun issue(token: String, source: String) {
        val now = clock()
        prune(now)
        val id = "t" + newToken().take(12)
        map[id] = Entry(id = id, kind = TokenKind.Own.name, source = source, hash = hash(token), createdAt = now)
        persist(now)
    }

    /** Which AI does this token belong to (its number)? It is null if it is not an issued token, or it has been removed and no one has used it. */
    @Synchronized fun grantFor(token: String): String? {
        val now = clock()
        val h = hash(token)
        // One by one, not just one by one
        var found: String? = null
        for (e in map.values) if (e.hash != null && RemoteAccess.same(e.hash, h) && !expired(e, now)) found = e.id
        return found
    }

    /** Remember one thing: If you come with your own token, press [grant] to remember it (even if you don’t know the name yet); if you use a shared token or USB, you must have a name. */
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
        // First time, change of name or route; just another 10 minutes
        if (old?.lastAt == null || old.via != via.name || old.name != next.name || now - lastSaved > SAVE_EVERY_MS) persist(now) else publish()
    }

    /** Single removal: Its token is invalidated on the spot. For shared tokens, the caller replaces the token and then [clearShared]. */
    @Synchronized fun remove(id: String): Boolean {
        if (map.remove(id) == null) return false
        persist(clock()); return true
    }

    /** The shared access token has been replaced: all connections using it are disconnected and no longer listed. */
    @Synchronized fun clearShared() {
        if (map.entries.removeAll { it.value.kind == TokenKind.Shared.name }) persist(clock())
    }

    private fun expired(e: Entry, now: Long) = e.lastAt == null && now - e.createdAt > UNUSED_MS

    private fun prune(now: Long) {
        map.entries.removeAll { expired(it.value, now) }
        // I've done it many times, but it's not used. I've only left the latest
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
        /** The copied token will become invalid after a period of time when no one uses it. */
        const val UNUSED_MS = 7 * 24 * 60 * 60_000L
        private const val MAX_UNUSED = 50

        /** Copied from: connection description, request header value, MCP configuration, command line. */
        const val FROM_MESSAGE = "message"
        const val FROM_HEADER = "header"
        const val FROM_CONFIG = "config"
        const val FROM_CLI = "cli"

        private fun keyOf(kind: String, name: String) = "${kind.lowercase()}:$name"

        private fun hash(token: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

        /** The term "claude-code/2.1" "ultronpro-cli/0.1.62" removes the version number; the name is up to the limit and is not reported as empty. */
        fun normalize(raw: String?): String = raw?.trim()?.substringBefore('/')?.trim()?.take(64).orEmpty()
    }
}
