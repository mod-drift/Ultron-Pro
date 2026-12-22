# fix-keypool-auth-exhaustion evidence

## 2026-11-20 Local verification (JVM layer)

Baseline: `main` @ `0c258ac9` (#747 entered, unissued); branch `fix/keypool-auth-exhaustion`.

1. **'s defective location **
   - `grep -rn markExhausted --include="*.kt" core/ app/`: zero calls from production code (only used by `KeyPoolManagerTest`).
   - `ProviderStore.buildModel` The two connections (OpenAiCompat/Gemini) for 429/401/403 are all `markRateLimited` (default cooling of 60s). Bad keys are resurrected after expiration and are repeatedly selected by polling.
   - #747 commit message states "Automatically mark rate-limited **or exhausted** keys on HTTP 429, 401, 403", exhaustion semantics are never wired.

2. ** Post-rehabilitation ** (`./gradlew` local, JDK 17)
   - `:core:test --tests …KeyPoolManagerTest --tests …OpenAiCompatModelTest --tests …GeminiModelTest`: Pass (add a new 5 for example: 401 Zero Depletion, 403 Zero Depletion, 429 Zirconium Recoverable, OpenAi Relay + key, Gemini Relay + key).
   - `:app:testDebugUnitTest --tests …ProviderStoreTest`: 90/90 passes (new real connection example `authFailureMarksKeyExhaustedThroughWiredModel`:KK3KT back to 401/200, claiming that when `sk-bad` was depleted, `getActiveKey` was only `sk-good`, and two requests Authorization were sk-bad/sk-good.
   - Full regression: `:core:test :app:testDebugUnitTest`, `:core:cliTest`, `python3 -m unittest discover -s tools/i18n` (12 OK), `python3 tools/i18n/translations.py check` (3667 resources OK) all passed.

3. ** behaviour reproduces ** (semonyms on main, for example)
   - No test on main covers this wiring; before repairing, 401 will only cool down for 60s (the behavior of `KeyPoolManagerTest.rateLimitedKeyBypassedAndAutoRecovers` is also true for 401), and after expiration, `getActiveKey` will check the bad key.

## Description

- Model HTTP layer is pure JVM code, no device specific behaviour, no real machine special (real machine provider configuration is user routine data, as usual).
- Changes in the same area as open PR #758 (`requestWithKeyRotation` refactoring) do not overlap: it maintains the two-parameter callback and does not perform state splitting; if it is merged first, a small rebase is required.
