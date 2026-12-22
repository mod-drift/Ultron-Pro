## Context

#747 (unreleased version) introduces key pool: `KeyPoolManager` distinguishes two types of failures according to 429 current limit cooling (`markRateLimited`, automatically defrosted after 60 seconds by default) and 401/403 permanent exhaustion (`markExhausted`). On the model side, `GeminiModel` / `OpenAiCompatModel` calls back `onRateLimit(key, retryAfterMs)` in three states of 429/401/403 and changes the next key on the spot and tries again; `ProviderStore.buildModel` connects the callback to `KeyPoolManager.shared.markRateLimited` - all three states are cooled down.

`markExhausted` is therefore a dead code (testing call only). The keyK2KT is not valid. → Round select →401 → cools and loops more than that. Turn back missing HTTP state parameters, the interface cannot be diverted.

The open kkkaqi #KK1KT #KK2KT retrys the model "for key" to form `requestWithKeyRotation`, but the echo is still two chorus, still full volume `markRateLimited` - this gap is not recognized. The change is based on main; if #758 joins first, rebase can bring the state parameters into its new helper (change points and sources, mechanical integration).

## Goals / Non-Goals

**Goals:**
- 401/403 keys are marked `Exhausted` in the pool and are no longer automatically resurrected; 429 behavior remains unchanged.
- The callback carries the HTTP status code and is named appropriately (`onKeyRejected`).
- `:core` and `:app` single test coverage: 429→cooling, 401/403→exhaustion, single key 401 still throws errors as expected.

**Non-Goals:**
- Do not change the polling/unfreezing/re-registration strategy (working on kkkaqi #757).
- Do not change the structure of key replacement retry in the model (kkkaqi #758 is working on it).
- Do not add the guess classification of "permanent even if quota is exhausted" to 429 - Retry-After semantics maintain the status quo.

## Decisions

1. ** is re-posted and renamed `onKeyRejected`** -#747 is unpublished and not subject to compatible burden; the original name `onRateLimit` is misleading to 401/403.
2. ** is split in `ProviderStore` (429 → `markRateLimited`, 401/403 → `markExhausted`) at the `ProviderStore` connection, with the model side only reporting to the state and not policy - keeping the `:core` model type and pool policy decoupling, as is the contract for `KeyPoolManagerTest` already used.
3. The recovery path for **`Exhausted` maintains the current status of ** (kickText is maintained when re-assembly configurations are re-established): in the same direction as #757 "Re-registered Reservations"; all keys fall back to the first key if exhausted, and act as if it was a bad key.

## Risks / Trade-offs

- **Text conflict with #758**: If the same batch of functions are merged first, a small rebase is required; the changes are small and the direction is orthogonal (he refactored the retry structure, this change only changes the callback signature and wiring), and the conflict can be resolved mechanically.
- **Individual gateways are occasional 401**(Assisting backend shaking) key Permanent Tag: with `KeyPoolManager` Use your own document syntax (in %1)"401 Unauthorized / Invalid Key → permanently Exhausted") Unanimously, re-store key or re-engineer settings to replace; replace with invalid key The net gain is positive, as the toxic round is no longer being poisoned.
