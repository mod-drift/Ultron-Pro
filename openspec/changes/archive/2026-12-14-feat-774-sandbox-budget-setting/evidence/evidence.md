# Evidence collection timeline (real machine: Huawei Mate X2, TET-AN50, API 31, 2026-11-21)

| Time | Operation | Result |
|---|---|---|
| 17:32 | `./gradlew :app:assembleDebug` Build debug Packages with Changes | BUILD SUCCESSFUL |
| 17:33 | Prepackage verification: most recent running record is 2026-11-20 (unactive task), screen checker confirmation front desk is empty chat head page | Clear, actionable |
| 17:33 | `adb install -r app-debug.apk` | Success; initial launch "Speech preference" guide, dot "set aside" to keep the original settings |
| 17:34 | Sidebar › Settings › Task Run | The new line "Sandbox time limit for each task" appears after "the maximum running time of the scheduled task" and the value is default **30 min**(Campus) 01） |
| 17:34 | It's a good idea. | Blast Header + Description of the text + Four sets of singles:30 / 60 / 120 / 240 Minutes (interview) 02） |
| 17:35 | Select "240 Minutes" | Line value is **240 minute ** (interview 03); `run-as … cat shared_prefs/feature_flags.xml` display `sandbox_budget_limit_minutes" value="240"` |
| 17:36 | Re-elect 30 minutes | prefs back to `value="30"`, device is defaulted, exit settings are restored |

Default behaviour is unchanged and guarded maths (default / customized time, message minutes, capTimeout folder) is covered by `SandboxGuardTest` (core, 5 example) and `FeatureFlagsSandboxBudgetTest` (app, 1 example); see the four-group local full-volume test.

## Local test (2026-11-21)

- `./gradlew :core:test`: all green (including 5 new SandboxGuardTest examples)
- `./gradlew :core:cliTest`：OK
- `python3 -m unittest discover -s tools/i18n`: 12 examples OK; `python3 tools/i18n/translations.py check`: 3718 resources / 12 languages passed
- `python3 -m unittest discover -s tools -p 'test_pull_logs.py'`：OK
- `./gradlew :app:testDebugUnitTest`: all green (the first round of TerminalHubTest.deletingProjectClosesSharedProjectTerminal has a 15s timeout flake, both individual reruns and the entire group of reruns are green, which has nothing to do with this change - the use case budget of 2s→15s is a timing-sensitive item that the maintainer just adjusted in 3b513b1e)
- `./gradlew :app:assembleDebug :app:compileDebugAndroidTestKotlin` (CI app group composition): passed
- `./gradlew :core:relayTest` (Go group): BUILD SUCCESSFUL

## Device use case

(This change does not involve the use of equipment as an example; this is a machine that is not available for the suspension of instrumentation because of the barrier-free binding. See AGENTS.md - two consecutive rounds of verification of the ROM state before restarting and PIN locks cannot be unopened).
