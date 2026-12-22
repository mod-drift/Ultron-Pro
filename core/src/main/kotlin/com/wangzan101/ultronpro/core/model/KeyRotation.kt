package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.CancellationException

/**
 * Upstream rejected this key: HTTP status (429 Throttling; 401/403 Invalid or Blocked) and its recommended cooldown.
 * When [record] is false, only one that has not been tried will be replaced in this request, and will not be recorded in the pool (no cooling, no depletion mark): This one may be useful for other models.
 */
data class KeyRejection(val status: Int, val retryAfterMs: Long?, val record: Boolean = true)

/**
 * The result of each key used in a request is handed over to the key pool for accounting, and all rotation entries (see [withKeyRotation], [withKeyRotationOnFailure]) are reported here:
 * If it is rejected by the upstream, it will be reported as [rejected] (429 cooldown, 401/403 exhaustion), and if it is successfully used, it will be reported as [accepted] (the weapon that was previously marked as rejected/cooled will be restored to usable).
 * The pool is only recorded by failure and is not heard, and it is "rejected" when a key that has been depleted is kept in its entirety, even if it is later returned and used to succeed.
 */
fun interface KeyLedger {
    fun rejected(key: String, retryAfterMs: Long?, status: Int)
    fun accepted(key: String) {}
}

/**
 * Logic request rotates by key pool: [send] results are handed over ([KeyRejection.record]) to [ledger] as "the key is rejected" by [rejectionOf]
 * (The wiring area records the status code 429 Cooling or 401/403 Exhausted), then ask [nextKey] for the next key and resend it; each key can be tried once at most.
 * If there are no other available keys in the pool, return the last result unchanged. [succeeded] If the result is judged as successful, this will be recorded as successful ([KeyLedger.accepted]).
 *Budgets, cancellations and network errors are not handled here.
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
 * The path of the conversation adapter: first map the HTTP error to [ModelError]([mapError]) according to the adapter itself, and then submit [keyRejectionOf] to determine whether the key is rejected.
 * If it is rejected and is not cooled down (429), the status code as it is upstream will be recorded.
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
 * The only decision that "this key is rejected and the next one should be replaced" is that all the rotational entrances (dialogue adapter, photo / reading / video / decision / transcribing, searching the site) are through here.
 * Find [ModelError] along the cause chain: the speech layer will wrap it up and throw it away.
 * - Authentication failed [ModelError.Auth] (including 400 + API_KEY_INVALID returned by Gemini for the invalid key) → 401, the pool is exhausted;
 * - Limited flow of [ModelError.RateLimited], / balance exhausted
 * (429 of [ModelError.ModelNotAvailable]) → 429, pool cooling: current limit and quota are calculated according to the account, it may be better to change it, and it may be restored after a while;
 * - This account has not been opened or does not have permission to use this model (403 [ModelError.ModelNotAvailable])→ This time I request to change to another one that I have not tried (may be another account),
 * There is no accounting in the pool: this one can still be used on other models;
 * - Each mapping company cannot recognize the 401/403/429 ([ModelError.Server]) status record as it is.
 * The model does not exist (404), the request parameters are incorrect (400), and network and server failures are not the problem with this key and will not be replaced.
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
 * Calls that directly throw failure without going through [RawResponse] (pictures, readings, decisions, videos, etc.) are rotated according to the key pool:
 * When [send] throws an anomaly that [keyRejectionOf] has been sentenced to "the key is rejected", it is first paid to [ledger] for booking, then to [nextKey] for the next re-offer;
 * [send] If it returns normally, it will be recorded as successfully used ([KeyLedger.accepted]);
 * Each key is tried at most once. If there is no other available key in the pool, the last exception will be thrown back unchanged. Other exceptions (budget, cancellation, network, parameters) are thrown as usual.
 * When [mayRetry] is false (for example, the voice has been handed over during streaming reading), the key will not be changed and resent, and the exception will be thrown as is.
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
