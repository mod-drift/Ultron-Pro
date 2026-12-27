package com.wangzan101.ultronpro.core.remote

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.security.MessageDigest

/**
 * Computer connection gateway: Each request passes here first, and only after passing is it handed over to the protocol layer. Order fixed:
 * Browsers (with Origin) always set to 403; Too many authentication failures at the same address cause 429; Access token is incorrect 401. Routing and error serialization are handed over to the entry adapter.
 * Tokens are compared by constant time; The number of failures is recorded according to the source of the request ([HttpRequest.source]), [clock] can be swapped, and the test dials the time.
 * If the correct token is not allowed during the cooldown, it means the guesser is told "I guessed correctly this time," and the cooldown cannot stop the guessing token.
 * Requests forwarded by the gateway are recorded separately by the caller seen by the gateway; an anonymous caller guesses wrong and only cools itself.
 * [token] Recognize any connection from anywhere; [loopbackToken] (The one used for connecting to computers via USB) only recognizes connections from the local loop.
 * [oauth] When given, the access token it issues is also recognized (the web version of AI is connected via the gateway), and the ownership is the same as [token]; 401 Prompt on where to bring authorization.
 * When [grants] is given, the token issued to each AI during connection description and configuration is also recognized, and the ownership is the same as [[token], with the request indicating which AI it belongs to.
 */
class RemoteAccess(
    private val token: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxFailures: Int = 5,
    private val windowMs: Long = 60_000,
    private val lockMs: Long = 60_000,
    private val loopbackToken: () -> String? = { null },
    private val oauth: RemoteOAuth? = null,
    /** Parallel MCP entry behind the door: Returns an error in its format when denying requests on its path. */
    private val protocol: ProtocolEndpoint? = null,
    /** Tokens issued to each AI: matching the AI's number; if not, it is null. */
    private val grants: ((String) -> String?)? = null,
) {
    sealed interface Verdict {
        data class Pass(val owner: String, val client: RemoteOAuth.ClientRef? = null, val grant: String? = null) : Verdict
        data class Reject(val status: Int, val message: String, val headers: Map<String, String> = emptyMap()) : Verdict
    }

    private class Failures(var count: Int, var since: Long, var lockedUntil: Long)
    private val failures = HashMap<String, Failures>()

    fun check(req: HttpRequest): Verdict {
        // Browser requests always include Origin; The MCP client on the computer is not included. Webpages should not be able to touch this port (to prevent DNS rebinding).
        if (req.header("origin") != null) return Verdict.Reject(403, "Browser requests are not allowed")
        val who = req.source
        val now = clock()
        synchronized(failures) {
            val f = failures[who]
            if (f != null && f.lockedUntil > now) {
                val wait = ((f.lockedUntil - now + 999) / 1000).coerceAtLeast(1)
                return Verdict.Reject(429, "Too many failed attempts", mapOf("Retry-After" to wait.toString()))
            }
        }
        val given = presented(req)
        val loopback = if (req.remote.isLoopbackAddress) loopbackToken() else null
        // Compare both, and don't reduce the number of matches just because you match the first.
        val networkMatch = given != null && matches(given, token())
        val usbMatch = given != null && matches(given, loopback)
        val grant = if (given != null && !networkMatch && !usbMatch) grants?.invoke(given) else null
        val client = if (given != null && !networkMatch && !usbMatch && grant == null) oauth?.clientFor(given) else null
        val oauthMatch = client != null
        if (given == null || !(networkMatch || usbMatch || grant != null || oauthMatch)) {
            fail(who, now)
            return Verdict.Reject(401, "Missing or wrong access token", mapOf("WWW-Authenticate" to (oauth?.challenge() ?: "Bearer")))
        }
        synchronized(failures) { failures.remove(who) }

        // Assigned to the token slot, not the token value: after exchanging tokens, old tasks still belong to this token slot ([RemoteOwnership]).
        return Verdict.Pass(if (networkMatch || oauthMatch || grant != null) RemoteOwnership.NETWORK else RemoteOwnership.USB, client, grant)
    }

    /** Local listening and remote forwarding share authentication and protocol errors; Only after passing through can you enter the mission layer. */
    fun handle(req: HttpRequest, next: (HttpRequest) -> HttpResponse): HttpResponse = when (val verdict = check(req)) {
        is Verdict.Reject -> if (protocol != null && req.path == protocol.path)
            protocol.rejected(verdict.status, verdict.message, verdict.headers)
        else RemoteTaskApi.error(verdict.status, "access_denied", verdict.message, verdict.headers)
        is Verdict.Pass -> next(req.ownedBy(verdict.owner, verdict.client, verdict.grant))
    }

    private fun presented(req: HttpRequest) = req.header("authorization")?.let { h ->
        if (h.length > 7 && h.substring(0, 7).equals("Bearer ", ignoreCase = true)) h.substring(7).trim() else null
    }

    private fun matches(given: String, expected: String?) = !expected.isNullOrEmpty() && same(given, expected)

    private fun fail(who: String, now: Long) = synchronized(failures) {
        val f = failures.getOrPut(who) { Failures(0, now, 0) }
        if (now - f.since > windowMs) { f.count = 0; f.since = now }
        f.count++
        if (f.count >= maxFailures) { f.lockedUntil = now + lockMs; f.count = 0; f.since = now }
        // If you have too many addresses, only keep the closest ones, so the watch doesn't get infinitely long
        if (failures.size > 256) failures.entries.minByOrNull { it.value.since }?.let { failures.remove(it.key) }
    }

    companion object {
        /** Constant time comparison: First, summarize each to equal length, then compare byte-by-byte. The time does not change with how many characters are preceded. */
        fun same(a: String, b: String): Boolean {
            val d = MessageDigest.getInstance("SHA-256")
            val x = d.digest(a.toByteArray(Charsets.UTF_8))
            val y = d.digest(b.toByteArray(Charsets.UTF_8))
            return MessageDigest.isEqual(x, y)
        }

        /**
         * Whether to accept connections at this address: local loopback, LAN private segment (10/8, 172.16/12, 192.168/16),
         * Common carrier-grade NAT segments (100.64/10) and IPv4 link-local for private networking are commonly used, as well as unique IPv6 locals (fc00::/7) and link-local (fe80::/10).
         * Public network addresses (such as mobile data transfers) are not accepted.
         */
        fun privateAddress(a: InetAddress): Boolean {
            val v4 = when (a) {
                is Inet4Address -> a.address
                is Inet6Address -> a.address.let { b ->
                    // IPv4 mapped to IPv6 (::ffff:a.b.c.d) is used as IPv4
                    if ((0 until 10).all { b[it] == 0.toByte() } && b[10] == 0xff.toByte() && b[11] == 0xff.toByte()) b.copyOfRange(12, 16) else null
                }
                else -> null
            }
            if (v4 != null) {
                val o0 = v4[0].toInt() and 0xff
                val o1 = v4[1].toInt() and 0xff
                return o0 == 127 || o0 == 10 || (o0 == 172 && o1 in 16..31) || (o0 == 192 && o1 == 168) ||
                    (o0 == 100 && o1 in 64..127) || (o0 == 169 && o1 == 254)
            }
            if (a.isLoopbackAddress) return true
            val b0 = a.address[0].toInt() and 0xff
            val b1 = a.address[1].toInt() and 0xff
            return (b0 and 0xfe) == 0xfc || (b0 == 0xfe && (b1 and 0xc0) == 0x80)
        }
    }
}
