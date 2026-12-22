## 1. Model callback brings HTTP status

- [x] 1.1 `GeminiModel`: `onRateLimit: ((String, Long?) -> Unit)?` was changed to `onKeyRejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)?`, complete / completeStreaming two callbacks pass in the actual status code; the key retry logic does not change.
- [x] 1.2 `OpenAiCompatModel`: Same as 1.1 (complete/completeStreaming has two call points).

## 2. The wiring is divided according to the status.

- [x] 2.1 `KeyPoolManager.markRejected(providerId, key, status, retryAfterMs)`: 429 → `markRateLimited`, 401/403 → `markExhausted`; `ProviderStore.buildModel` Two wiring changes to adjust it.
- [x] 2.2 `activeApiKey` maintains the status quo of falling back to the first key when the entire pool is exhausted (a single bad key reports an error truthfully, and the test `authFailureMarksKeyExhaustedThroughWiredModel` does not change the path).

## 3. Test

- [x] 3.1 `:core` model layer: MockWebServer returns 401/403/429, asserts that the callback receives the corresponding status code and changes the key to try again (OpenAiCompatModelTest +2, GeminiModelTest +1).
- [x] 3.2 `:app` Wiring layer: `ProviderStoreTest.authFailureMarksKeyExhaustedThroughWiredModel` - True buildModel goes to MockWebServer, and only good keys are left in the pool after 401.
- [x] 3.3 regression: `./gradlew :core:test :app:testDebugUnitTest :core:cliTest` + `tools/i18n` 12 items + `translations.py check` all green.

## 4. Verification and closing

- [x] 4.1 The mock endpoint behavior evidence falls in `evidence/evidence.md` (the model HTTP layer is pure JVM code, no real machine specialization).
- [ ] 4.2 submits branches, push fork, open PR (titled "Change by Status" practice), and complete greening of CI four groups.
