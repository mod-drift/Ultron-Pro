package com.wangzan101.ultronpro.core.model.oauth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PKCE (RFC 7636) and random values used for callback verification. A new log is generated with each login, no storage is saved.
 * The check string uses base64url to write 32 random bytes (43 characters falling between 43–128 required by the specification, and the characters are all within the allowed range).
 */
object Pkce {
    private val random = SecureRandom()

    /** New check string (code_verifier). */
    fun verifier(bytes: Int = 32): String = randomString(bytes)

    /** S256: SHA-256 for the checksum string, base64url without padding */
    fun challenge(verifier: String): String =
        b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** Bring back the callback as is, used to identify whether it is the random string (state) for this login. */
    fun state(): String = randomString(24)

    private fun randomString(bytes: Int): String = ByteArray(bytes).also(random::nextBytes).let(::b64url)

    private fun b64url(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
}
