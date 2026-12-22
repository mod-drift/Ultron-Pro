## 1. core: guard and transparent transmission

- [x] 1.1 `SandboxGuard.exhausted()` message dynamically outputs the minutes according to `budgetMs`; new `SandboxGuardTest`: under the default/custom budget, it will not be rejected if it is not full, or if it is full (error code, usedMs, the message contains the actual minutes), `capTimeout` will be pressed to the remaining time and no legal requests will be made
- [x] 1.2 `SandboxCapability` adds `budgetMs: Long = SANDBOX_BUDGET_MS` construction parameters and is used for `guard()`; `TaskTools.toolDispatcher` adds `sandboxBudgetMs` parameter transparent transmission (the default value remains unchanged, and other callers have no changes)
- [x] 1.3 `./gradlew :core:test` all green

## 2. app: storage and wiring

- [x] 2.1 `FeatureFlags` added `sandboxBudgetMinutes()`/`setSandboxBudgetMinutes()` (gear 30/60/120/240, 0/illegal = default 30); added `FeatureFlagsSandboxBudgetTest`: default, gear round trip, illegal value fallback
- [x] 2.2 `TaskRun` has two main tasks and sub-tasks. `toolDispatcher` is called and passed in `sandboxBudgetMs`

## 3. app: Set entrance and copywriting

- [x] 3.1K2KT plus parameters, `ListRow` (shows the current slot minutes) and `SandboxBudgetDialog` (RadioRow slot, no 'unlimited '); `SettingsScreen` connection status and backsizing
- [x] 3.2 `strings_settings.xml` (values + all language directories) plus `settings_sandbox_budget`, `settings_sandbox_budget_sub`, plurals `settings_sandbox_budget_minutes_n`; `python3 tools/i18n/translations.py check` passed
- [x] 3.3 `./gradlew :app:testDebugUnitTest` All green

## 4. Verification and Delivery

- [x] 4.1 Local full version: `:core:test :core:cliTest :app:testDebugUnitTest` + i18n two checks of cli group
- [x] 4.2 Real machine smoke: the default file behavior remains unchanged + set 240 and the new task will take effect (logcat/run record evidence collection, put evidence/)
- [ ] 4.3 `openspec validate`; branch, commit (Chinese), PR (related to #774, with test results and evidence description)
