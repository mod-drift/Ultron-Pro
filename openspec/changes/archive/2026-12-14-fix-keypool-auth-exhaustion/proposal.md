## Why

#747 Connected dynamic polling to the key pool: `GeminiModel` / `OpenAiCompatModel` calls back `onRateLimit` when HTTP 429, 401, 403, `ProviderStore` wiring always adjusts `KeyPoolManager.markRateLimited` (automatically revives after 60 seconds of cooling). But `KeyPoolManager.markExhausted` (401/403 permanently invalidated, #747 submission information states "Automatically mark rate-limited **or exhausted** keys on HTTP 429, 401, 403") has **zero calls** in the production code - bad keys with 401/403 will only be cooled down for 60 seconds, resurrected upon expiration, selected by polling again, 401 again, and loop forever.

Consequences: When multiple key pools are mixed into a failed key (overdue / delete / is wrong), it is the turn to burn each time it requests a round; 60 is the second round, never heals. Reverting to sign `(key, retryAfterMs) -> Unit` without HTTP status, the line does not distinguish.

## What Changes

- The callbacks of `GeminiModel` / `OpenAiCompatModel` carry HTTP status code: `onRateLimit: ((key: String, retryAfterMs: Long?) -> Unit)?` changed to `onKeyRejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)?` (#747 Unreleased version, no compatibility burden when changing the name; the original name is correct 401/403 is misleading). The trigger set is still 429/401/403, and the retry logic for key replacement within the model remains unchanged.
- `ProviderStore.buildModel` wiring is divided according to status: 429 → `markRateLimited(key, retryAfterMs)`; 401/403 → `markExhausted(key)`, and the "exhausted" semantics are truly connected.

## Capabilities

### New Capabilities

- `key-pool-auth-exhaustion`: The key permanent mark of the key pool pair 401/403 (authentication failure/ban) is exhausted and will no longer be repeatedly resurrected with a 60-second current limit cooldown; 429 is still temporarily avoided by Retry-After/default cooldown.

### Modified Capabilities

(N-#747 has not been issued, and the external conduct of `key-pooling` has been amended before release and does not constitute a change in the published capability
