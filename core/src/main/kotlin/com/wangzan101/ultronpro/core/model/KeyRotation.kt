package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.CancellationException

/**
 * Upstream rejected this key: HTTP status (429 rate limit; 401/403 invalid or blocked) and its recommended cooling.
 * [record] When it is fake, just swap in this request for another untried one, and don't record in the pool (no cooldown, no depletion): this game might work fine for other models.
 */
data class KeyRejection(val status: Int, val retryAfterMs: Long?, val record: Boolean = true)

/**
 * The result of each key used in a request is recorded by the key pool. All rotation entries (see [withKeyRotation], [[withKeyRotationOnFailure]) are reported here:
 * Rejected by the upstream player [rejected] (429 cooldown, 401/403 exhausted), successfully used and reported [accepted] (previously marked as rejected/cooldown restored to usability).
 * The pool only records failures and ignores successes. A key that was depleted by the flag will always display "Rejected" even if it is later returned and successfully used.
 */
fun interface KeyLedger {
    fun rejected(key: String, retryAfterMs: Long?, status: Int)
    fun accepted(key: String) {}
}

/**
 * A logical request rotates by key pool: When the result of [send] is determined by [[rejectionOf] as "This key was rejected," the one to be booked ([KeyRejection.record]) is submitted first [[ledger].
 * (At the wiring terminal, mark the status code as 429 Cooled or 401/403 Exhausted), then resend to [nextKey] for the next round; Each key can be tested at most once,
 * If there are no other available keys in the pool, return the last result as is. [succeeded] Judged as a success and recorded this hand as a success ([[KeyLedger.accepted]).
 * Budgeting, cancellations, and network errors are not handled here.
 */
suspend fun <T> withKeyRotation(
    nextKey: () -> String?,
    ledger: KeyLedger?,
    rejectionOf: (T) -> KeyRejection?,
    succeeded: (T) -> Boolean,
    send: suspend (String?) -> T,
): T {
    var key = nextKey()
    val attempted = mutableSetOf(key)
    while (true) {
        val result = send(key)
        val rejection = rejectionOf(result)
        if (rejection == null) {
            if (key != null && succeeded(result)) ledger?.accepted(key)
            return result
        }
        if (key == null || ledger == null) return result
        if (rejection.record) ledger.rejected(key, rejection.retryAfterMs, rejection.status)
        val next = nextKey()
        if (next.isNullOrBlank() || !attempted.add(next)) return result
        key = next
    }
}

/**
 * The conversation adapter's path: first map HTTP errors as [ModelError]([[mapError]) according to the adapter's own terms, then pass [keyRejectionOf] to determine if the key is rejected.
 * If rejected and not cooled (429), the ledger will record the status code as upstream.
 */
internal suspend fun requestWithKeyRotation(
    nextKey: () -> String?,
    ledger: KeyLedger?,
    mapError: (status: Int, retryAfter: String?, body: String) -> ModelError,
    send: suspend (String?) -> RawResponse,
): RawResponse = withKeyRotation(nextKey, ledger, { response ->
    if (response.status in 200..299) null
    else keyRejectionOf(mapError(response.status, response.retryAfter, response.body))
        ?.let { if (it.status == 429) it else it.copy(status = response.status) }
}, { it.status in 200..299 }, send)

/**
 * The only judgment of "this key rejected, should be replaced with another"—all rotation entry points (dialogue adapters, images/reading aloud/video/decision-making/transcription, search grounding) pass through here.
 * Find [ModelError] along the cause chain: the voice layer will wrap it one layer before throwing it.
 * - Authentication failed [ModelError.Auth] (including Gemini's 400 + API_KEY_INVALID for invalid key returns) → 401, pool liner exhaustion;
 * - Limit flow [ModelError.RateLimited], limit [ModelError.QuotaExceeded], this account has zero quota on this model
 *   (429's [ModelError.ModelNotAvailable])→ 429, pool cooldown: both flow limits and limits are calculated by account, switching might be enough, and it might recover after a while;
 * - This account is either not activated or has no permission to use this model (403 [ModelError.ModelNotAvailable])→ This time I requested to switch to another game I haven't tried before (possibly another account),
 *   No accounting in the pool: this game works just fine for other models;
 * - Maps that do not recognize the original status and leave 401/403/429 ([[ModelError.Server]) are recorded according to the status.
 * If the model does not exist (404), request parameters are incorrect (400), network and server failures are not problems with this key, so do not replace it.
 */
fun keyRejectionOf(error: Throwable): KeyRejection? = generateSequence(error) { it.cause }
    .take(MAX_CAUSE_DEPTH)
    .firstNotNullOfOrNull { cause ->
        when (cause) {
            is ModelError.Auth -> KeyRejection(401, null)
            is ModelError.RateLimited -> KeyRejection(429, cause.retryAfterMs)
            is ModelError.QuotaExceeded -> KeyRejection(429, null)
            is ModelError.ModelNotAvailable -> when (cause.status) {
                429 -> KeyRejection(429, null)
                403 -> KeyRejection(403, null, record = false)
                else -> null
            }
            is ModelError.Server -> cause.status.takeIf { it in REJECTED_KEY_STATUSES }?.let { KeyRejection(it, null) }
            else -> null
        }
    }

private val REJECTED_KEY_STATUSES = setOf(401, 403, 429)
private const val MAX_CAUSE_DEPTH = 8

/**
 * Calls that fail without [RawResponse] (images, reading aloud, decision decisions, videos, etc.) are rotated by key pool:
 * If an exception thrown by [send] is determined by [[keyRejectionOf] as "This key was rejected," first submit [ledger] for accounting, then request the next resend to [nextKey];
 * [send] Returns normally, and this round is marked as successful ([[KeyLedger.accepted]);
 * Each key can be tested at most once; if there are no other available keys in the pool, the last exception is thrown back as is. Other exceptions (budget, cancellation, network, parameters) are thrown as usual.
 * [mayRetry] When false (for example, streaming reading has already delivered audio), the key will not be changed and retransmitted; the exception will be thrown as-is.
 */
suspend fun <T> withKeyRotationOnFailure(
    nextKey: () -> String?,
    ledger: KeyLedger?,
    mayRetry: () -> Boolean = { true },
    send: suspend (String?) -> T,
): T {
    var key = nextKey()
    val attempted = mutableSetOf(key)
    while (true) {
        val failure = try {
            val result = send(key)
            key?.let { ledger?.accepted(it) }
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            e
        }
        val rejection = keyRejectionOf(failure)
        if (rejection == null || key == null || ledger == null || !mayRetry()) throw failure
        if (rejection.record) ledger.rejected(key, rejection.retryAfterMs, rejection.status)
        val next = nextKey()
        if (next.isNullOrBlank() || !attempted.add(next)) throw failure
        key = next
    }
}
