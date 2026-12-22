#ULTRON-PRO project analysis: optimization direction and improvement plan (2026-12-07)

Scope: See only where the project itself is incomplete, unpositioned and inadequate, excluding new functions and directions. Based on the submission of `b5139e0e3` (0.1.56).

Method: Six orientation reading codes and open issue (engineering infrastructure and testing, core running time, machine fit, interface with multilingualism, peripheral capability, storage and backstage). Key entries are checked and code-scrutinised. No real machine, no running construction; need machine or data confirmation for "supplied"

Path abbreviation: `A/` = `app/src/main/java/com/wangzan101/ultronpro/`, `C/` = `core/src/main/kotlin/com/wangzan101/ultronpro/core/`.

Workload: Small = half-day, medium = one to three days, large = about a week.

## Overall judgment

The solid part of the bottom is no longer needed:

- The ratio between single measurement and main code is close to 1:1 (core 654 source files vs. 561 test files, app 1040 vs. 627); CI four-way parallelization takes about 10 minutes.
- Complete translations in 13 languages (5077 items, 0 missing), both plural forms and RTL are correct.
- Basically, all writes are done atomically (`C/workspace/AtomicFiles.kt`), and files that are read bad will be isolated.
- Tablets, folding screens, edge-to-edge, predictive return, and dark modes have all been processed; front-end service types are complete; native libraries are aligned to 16KB.
- Among the four adapters of the dialogue model, there is basically no special classification according to the model name, and the capabilities are unified `Capabilities`.
- There are no TODO and FIXME in the main code, and there are no placeholder items in the interface.

The panels are concentrated around: the packages and processes that are released externally, the failure path of model calls, the lock screens and the ability to inject the two types of machine, the channels and the sound.

## First batch: Urgent, small changes

| # | Problem | Location | Approach | Workload |
|---|---|---|---|---|
| 1 | All calls for live voice calls were denied (#1192) | `A/calls/VolcRealtimeClient.kt:479,733,537` | See 6.1 | Medium |
| 2 | OpenAI Read Model 2027-01-06 Downline (#1097) | `A/voice/model/ProviderVoiceOffers.kt:74`、`VoiceVendors.kt:212` | See 6.2 | Small to medium |
| 3 | Sending documents out of time, and then sending debugging signatures | `.github/CONTRIBUTING.md:79`、`CONTRIBUTING.zh-CN.md:79` | See 1.3 | Small |
| 4 | Anthropic: Output limit when the Anthropic protocol is not open for thought | `C/model/AnthropicModel.kt:64,384` | See 2.1 | Medium |
| 5 | The whole mission ends with a bad frame of data | `C/model/ModelError.kt:103` | See 2.2 | Small |
| 6 | Non-Wind channel unlocking failure hint "Check the micro-mail settings" | `A/task/RunPhoneStage.kt:318` | Documentary routing name parameters | Small |
| 7 | Backup Super 128MB The whole thing is not going to work. | `A/backup/BackupEngine.kt:122,126` | - No, you're not. `runs/*/screens` and `personal/replays` | Small |
| 8 | Two APK workflow points to deleted branches; 5 tests for Python failed | `.github/workflows/test-apk.yml`、`ultronpro-test-apk.yml`、`ci.yml:63-73` | Delete one, one, only manual trigger; test access to cli job | Small |

## 1. Release package and project infrastructure

### 1.1 Release package is not open R8

- Evidence: There are no `minify`, `shrink`, and `proguard` in `app/build.gradle.kts`. The arm64 release package is 144,424,394 bytes, including dex 58.7MB (uncompressed storage), rootfs 60.7MB, sherpa 9.3MB, and resources.arsc 7.3MB. There are 46,228 categories in dex, and ULTRON-PRO itself has 23,563 categories.
- Impact: Download and in-app updates are both 144MB; Compose is not optimized for R8.
- Approach:`release` Open `isMinifyEnabled` and `isShrinkResources`,Add `app/proguard-rules.pro`(kotlinx.serialization、protobuf-lite、Shizuku、AIDL、sherpa JNI、ML Kit)- First. `perf` Pack the real plane back.CI It's... app job One more time. `assemblePerf`,Now. CI - No, not at all. release Variables.
- Workload: Medium. How much can be saved is speculation, dex is estimated to be reduced by more than half.

### 1.2 Directly enter large files into git

- Evidence: `app/src/main/assets/runtime/rootfs.tar.xz` has a 6 historical version (31MB7MB); `.git` 470MB; `app/libs/sherpa-onnx-2.0.3-static.aar` 40MB; no LFS. `ci.yml:101` has a comment "rootfs 31MB".
- Impact: Each time the running environment is rebuilt, it will increase by another 60MB; `pipx install git+…#subdirectory=companions/ultronpro` will also need to pull these when installing pure Python CLI.
- Method: Press `tools/sandbox/sources.lock` or check value to download and cache from GitHub Release when building. The offline voice package already has the same approach (`tools/voice-models/publish.py`).
- Workload: Medium.

### 1.3 Release process

- `.github/CONTRIBUTING.md:79` and the Chinese version still write "Playing the release package `perf` build type"; it has been changed to `assembleRelease` with the release key (`docs/dev/release.md`). Doing the same package as the old document will debug the signature, the old user cannot overwrite the upgrade.
- The `release.py` and `test_release.py` used for release are in `.claude/skills/ultronpro-release/`, while `.gitignore` ignores `.claude/` and only exists on one machine, and the test does not enter CI.
- Method: Move the scripts and tests to `tools/release/`, and leave only the judgment and call the skill; the steps in `release.md` point to the script; delete the CONTRIBUTING paragraph and change it to a sentence pointing to `release.md`.
- Workload: small.

### 1.4 Installation blocked (#1085, #1051)

- Evidence: The two issue report versions are 0.1.52 and 0.1.53, and there is no label or reply. 0.1.54 and earlier were signed with the debug certificate, and the release key was changed in 0.1.55. The list also declares SMS permissions, accessibility, and notification monitoring. The FAQ and README have no instructions.
- Practice: Reporter is requested to retest the debug certificate with 0.1.55 above to confirm whether the certificate is the primary cause; the English language of FAQ and the release notes template is added to the "computer KK4KT when stopped"; complaint is made to Play Protect (outside submission, by the defender himself) with a package signed with the release key.
- Workload: small. The specific reason for the interception is speculative.

### 1.5 The dependency is old and there is no automatic update.

- Evidence (`gradle/libs.versions.toml`): AGP 8.7.3 (the highest officially supported compileSdk is 35, the project uses 36), Compose BOM 2024.12.01, activity-compose 1.9.3, serialization-json 1.7.3, okhttp 4.12.0, Gradle 8.11.1. There is already a patch for the old BOM in `app/build.gradle.kts`. No dependabot or renovate.
- Method: Manually upgrade AGP, Gradle, and Compose BOM; add `dependabot.yml` (gradle and github-actions, merged weekly, by group). okhttp 5 is released.
- Workload: Medium.

### 1.6 Device test only compiles but does not execute

- Evidence: `ci.yml:101-103` only runs `compileDebugAndroidTestKotlin`. androidTest has a total of 208 files and 31,204 lines, of which about 101 are pure interface tests of the `createComposeRule` class. 199 submissions have been made to androidTest in the last 30 days.
- Method: Add a simulator job (API 34 or 35), only run the Compose test under `*/ui/*`, and use annotations to exclude real machine use cases. Put nightly first or just run it on main.
- Workload: Medium. The first run may expose a batch of invalid use cases (speculation).

### 1.7 CI does not run Lint

- Evidence: There is no `lint` in the four workflows; only one rule is disabled in `app/lint.xml`.
- Method: add `:app:lintDebug` to app job, first generate `lint-baseline.xml` to freeze the inventory. detekt and ktlint are not added now.
- Workload: small.

### 1.8 Others

- **Real time tests**: `StepTimerTest.kt:16-34`, `LegacySseMcpClientTest.kt:219,251`(sleep 10 seconds), `NoticeFeedDispatcherTest.kt:300`, `RemoteConversationReaderTest.kt:28`. Only change these four places and inject the clock. Small.
- **: `teach` for app (8 files for 1), `skills`, `telegram`, `slack`, `discord`, `assistant` (0); `general`, `export`, `assembly`. The three channel packages are structured in the same way and are in the process of a common channel contract test.
- **The evaluation leaves no trace of results**: `eval/README.md` stipulates that the results will not be entered into the warehouse, and no summary of any run can be found in the docs. Add a ledger containing only numbers (date, submission, model, number of passes, time taken, cost) under `eval/`. Small.
- **: `companions/ultronpro` version fixed 0.1.0 in two places; CLI was only measured on ubuntu plus PythonK7KT, but declared support for 3.10 and Windows; relay does not have a version and pre-build mirror. Version is changed to a single source, CLI is tested and entered in the feishu matrix.
- **Issue template**: only `device-report.yml`, no bug template and `config.yml`. #1180, #293 Such empty reports cannot be stopped. Small.
- **Warehouse hygiene**: `docs/design/prototypes` 98MB; `openspec/` 109 files, 6.7MB, untouched after 11-25; `docs/dev/` contains one-time documents with dates (two copies triage, `flashphone-*`, `miniapps-acceptance-*`); `docs/backup-export-import.md`, `docs/granted-folders.md` Chinese and English are not paired. Small.

## 2. Core runtime

### 2.1 model "Maximity Output" does not have model

- Evidence: `C/model/AnthropicModel.kt:64,383-385`, when not thinking about `DEFAULT_MAX_TOKENS = 4096`. `maxOutputTokens` in the task is null, and only the connection test passes the value. `OpenAiCompatModel` and Gemini do not issue upper limits. `models/catalog.json` Each model has only four fields: c, r, t, and v. `C/agent/AgentLoop.kt:622-628`: The truncated tool call ends the task after 3 consecutive calls.
- Impact: When using the Anthropic protocol and not thinking, long answers and large parameter tool calls (writing files, saving small applications) are truncated and the task fails. Other protocols rely on server defaults, and behavior varies by service provider.
- Practice: Directory with " Max output " field, four adapters are taken from the same location; `ContextLimits` output is reserved for the same number; by-pass calls (intent, outcome, summary) are covered.
- Workload: Medium.

### 2.2 If response parsing fails, no retry or backup will be performed.

- Evidence: `transient` of `C/model/ModelError.kt:103-108` only contains restricted flow, network, stop stream, 5xx, agent not available. `BadResponse` ( "Flow response is not legal JSON" "Flow response is not content.") is not included. `AgentLoop.kt:559-565` model is all gone.
- Method: If the format in the stream is wrong or the empty stream is returned, you can try again. If the retries are exhausted, switch to backup. Non-streaming deterministic format does not match and still does not retry. Change the four adapters together.
- Workload: small.

### 2.3 The content read after compression is lost

- Evidence: `C/agent/ContextCompressor.kt:285-295` Only one line of action and ending is retained for each step; `:212` The text of the model is not retained. `C/agent/HistoryPruner.kt:38,157` writes `obsIds` but is not consumed anywhere. `SpeedFlags.kt:11`’s `structuredCompaction = false`, its `FACT_KEYS` also only has currentApp, url, path.
- Impact: Long tasks such as page-by-page collection, price comparison, and list sorting will either require re-reading after compression or compilation based on impressions.
- Method: When folding, leave the key points of each step according to the budget, or provide a read-only tool to retrieve the original text by `obsIds`. `structuredCompaction` is enabled by default after completion, or deleted.
- Workload: Medium.

### 2.4 Parallel tool calls only execute the first one

- Evidence: `C/agent/AgentLoop.kt:119-120`; `C/agent/ReplyCalls.kt:32-40` The rest returns to `parallel_tool_call_skipped`. `parallel_tool_calls` or `disable_parallel_tool_use` cannot be found in core.
- Impact: When the model issues read-only calls in parallel by default, each round of output is wasted and then reissued.
- Method: First send the parameter to turn off parallelism on the supported protocol (small); better yet, read-only calls that do not occupy the screen are executed side by side in the same round (medium).

### 2.5 "Dejected" is not consistent

- Evidence: `GeminiModel.kt:338-343` non-streaming throws `ContentRefused`, `:412-416` streaming falls to `Other`. The `content_filter` of `OpenAiCompatModel` and the `refusal` of `AnthropicModel` both fall to `Other`, and become empty replies and try again.
- Method: The streaming and non-streaming paths of the four adapters are uniformly mapped to `ContentRefused`.
- Workload: small.

### 2.6 There are two sets of backup implementations

- Evidence: `C/agent/FallbackChatModel.kt:20-74` is used by the front desk, only replaces the next one, without retrying and limiting the wait; `A/frontdesk/DeskModel.kt:40-44` does not even have this layer when there is only one model.
- Impact: The front-end dialogue will report an error once it encounters 429, and the same error in the task will be retried.
- Practice: To retry temporary errors in `ModelCaller` into a common package.
- Workload: Medium.

### 2.7 There are too many model calls outside the main loop

- Evidence: `AgentLoop.kt:577-592` Judge the intention one more time before calling the first non-reference tool, and judge the main model again without tools during the discussion; `A/task/RunTeardown.kt:114-117` Judge every successful outcome, and also judge the pure question and answer.
- Method: Only decide the ending when the task is done; use the text in the first reply when discussing the change of judgment.
- Effort: light to medium. The proportion of costs has not been quantified.

### 2.8 Dead code and half-wiring

- `C/model/CircuitBreaker.kt` (about line 141) has no references in the main code.
- After `reviewFinalAnswer = false`, `C/safety/verify/Verifier.kt` (line 317), `C/agent/AnswerReview.kt` and the second half of `AgentLoopFinish.conclude` cannot be found in the product, `Verifier(` is only constructed in the test. `Grounding` and `EvidenceLedger` are still used.
- Method: Delete it, or write it into roadmap as an item to be restored and specify the restoration conditions. Small.

### 2.9 Others

- **Illegal tool parameters in history JSON**: Anthropic and Gemini are replaced with `{}`, OpenAI compatibility and Responses are returned as they are. On a service provider with strict verification, every subsequent request may get 400 (speculation). Repair it before putting in the adapter. Small.
- The ** task cost is only for DeepSeek to achieve **: `C/model/usage/DeepSeekPricing.kt`, `RunEvent.kt:271`, `RunMetrics.kt:67`. The fields are called `deepSeekCost`.
- **Model single action has no total time limit**: `actionCapMs = null` in `C/action/Origin.kt:75,80`. Give a loose value and the timeout copy is already there. Small.
- **Recalculate the entire context estimate on each attempt**: `ModelCaller.attemptMember`. System prompts and tool tables are cached by content. Small, time-consuming and unmeasured.
- **If the lightweight model reply is rejected, the entire response will be invalidated**: Adapt according to the rejection rate within the run. Small, first count the rejection rate from the running records.
- **Structure**: `AgentLoop` has more than 40 construction parameters; `A/task/TaskRun.kt:649` has been forced to disassemble the function by the ART validator. Collect parameters into several groups according to responsibilities. middle.

## 3. Adaptation of model and system version

open issue by root cause:

| Gene | issue | Annotations |
|---|---|---|
| shell identity debugged security switch down | #1107, history #622, #789, #278, #430 | Return key failed, permission denied, security settings failed |
| Lock screen confirmation | #1083, #307, #453, #570, #337, #834, #881, #1055 | One rule at a time, one system |
| The radio is being accessed by the system | #870 | Only aftercare |
| Insufficient information reported | #283、#291、#293、#80、#1180 | #1180, #293 is not a problem of compatibility |

### 3.1 Keystroke injection is not recognized when rejected by the system

- Evidence: `A/cap/phone/shell/ShellInputOps.kt:36-45` captures all abnormal logs without distinguishing between "rejected" and "no window attached". #789 contains the original `SecurityException … requires INJECT_EVENTS`. `A/cap/phone/a11y/ScreenActions.kt:155-162` returns only two-stage exits. `A/cap/phone/setup/ShellGrantHints.kt:17-22` knows that the milliton and OPPO are switches, but only for the restoration of access failed. `docs/setup-guide.md` does not mention the two switches.
- Impact: Return key, `phone_press_key`, rhythmic sliding, and pasting of self-drawn input boxes are all injected. There are accessibility gestures for tapping and normal swiping, so the self-check only sees back failure.
- Practice: Assistant takes back the rejection of injection as a separate result; self-check and `phone_diagnose`; assistant goes up and is denied one time to set the page to "open debug security switch". Brand suitable to re-use `ShellGrantHints` tables and add to the vivo system, etc., unrecognized for generic tips.
- Workload: Medium. Because the root is speculative (the evidence is strong), the switch is compared to a millet. The two previous rounds of repairing the "key-by-key" assumption were not resolved.

### 3.2 The lock screen does not support patterns and recognize hard-coded resource names.

- Evidence: `A/device/KeyguardFields.kt:14` only recognizes `com.android.systemui:id/` prefix; `C/device/DeviceAccess.kt:13`’s `CredentialKind` only recognizes Pin and Password.
- Impact: For mobile phones with pattern lock screen, scheduled tasks and remote tasks will all be `unsupported_keyguard` when the screen is locked.
- Practice: Filling pattern (input one in the SystemUI area). Identify the common features of changing the resource name from prefix to "package, password sign, digital keyboard geometry of the lock-in window" and add sub-sections to the resource name. The switch button for the biometric priority page can be used by pressing the system to reach the known entry.
- Workload: Medium to Large. #1083 users also mentioned "updated locks are not unlocked" and may be returning in the near future, following them alone.

### 3.3 Lock screen operation is not available on Android 12, and there is no explanation on the interface

- Evidence: `A/cap/phone/shell/ShellService.kt:740-752` Android 13 and below does not have a trusted screen mark; `A/device/AndroidDeviceAccess.kt:55,92,186` returns after unlocking `api_below_33`;`A/device/ui/DeviceAccessSection.kt` and `A/task/ui/ScreenOffSetup.kt` have no version judgment.
- Practice: Show "This cell phone cannot run automatically when locked" in a system version, so that users do not have the proof to use; FAQ adds the difference.
- Workload: small.

### 3.4 Vendor identification is scattered and there is no device file layer

- Evidence: `DeveloperOptionsProfiles.kt`, `ShellGrantHints.kt:25`, `A/calls/CallAudioConflicts.kt:15,35`, `A/voice/SystemSpeech.kt:152` each maintain a list such as `xiaomi/redmi/poco`; there is no device file layer in core. The header of the self-test report only has the manufacturer, model, and Android version, but no system skin name and version, and `DeveloperOptionsProfiles.kt:97-140` can already be read.
- Method: Put a purely logical `DeviceProfile` (vendor family, system skin name, major version) under `C/device/`, and it will not be recognized as `Generic`. The above points have been changed to check it, and a line of ROM is added for self-test and diagnostic information.
- Workload: Medium.

### 3.5 Manufacturer backend control

- Evidence: Only one general tip (`capsule_settings_background`) is available throughout the warehouse; the battery is only checked for the original white list. The system with the backstage management of the home is self-checked for "authorities" and the process, the opening of the radio, and the alarm clock may still be blocked.
- Practice: Push back with results. When you start the radio, you find that the radio was not running, that the alarm clock was much later than scheduled, and you have been given "systemic restraint" and guidance.
- Workload: Medium.

### 3.6 Self-test

- Three items are missing: injection channel, recovery ability (whether `WRITE_SECURE_SETTINGS` is in effect), and whether the lock screen method is within the supported range.
- The details of the failure were not sufficient: actions only reported "backK2KT", the actual channel was only in the assistant logcat; the virtual screen failed only with an abnormal class name; the return test was followed by the Chinese input and was disturbed by the input method.
- When there is no credible screen (returns to the normal virtual screen), do not inform: self-checking the "virtual screen" entries directly by `trusted yes/no`.
- There are about 130 hidden interfaces in the assistant that reflect their own retreats, and there is no summary: maintain a capability table (available, standby, unavailable), self-test and diagnostic output.
- Workload: small to medium.

### 3.7 Others

- **The virtual screen size is taken as the main screen at the moment when the screen is opened**: `A/task/PhoneRuntime.kt:278-281`. When the task starts, the phone is held horizontally, and the vertical screen app on Android 12 and 13 is pulled into a horizontal screen; when the folding screen is unfolded, the large screen layout is used, which is inconsistent with the learned path. The built-in screen size is standardized to be vertical, and large-screen devices use mobile phone proportions by default. , the impact on success rate is speculative.
- **, HK1KT, no wireless debugging entry for **: `DeveloperOptionsProfiles.kt:139` has fallen to the aosp file, and it takes 45 seconds to start the computer card. If you do not find a switch, you can start the computer immediately and KK6KT two paths.
- **The version range of Developer Options auxiliary is hard-coded**: `DeveloperOptionsProfiles.kt:108-134`. New major versions automatically lose the auxiliary, and OxygenOS does not have it directly. If it is out of range, first click on the latest version of the file to try. Small.
- ** calls only recognize small **:`A/calls/CallAudioConflicts.kt:13-16`. When a failure occurs, the "uploading device is empty" and "occupied residence" are divided into two conclusions: the former automatically replaces the redirection mode; and the " one-way" judgement moves to the two-way audio confirmation step.
- **Wrong package for non-arm64 devices**: README and release notes put general packages first. Small.

The current status of individual brands:

| Brand / system | Developer Options Guide | Debug the security switch hint | Audio hint for call | Backstage guidance |
|---|---|---|---|---|
| Original Anjo, Pixel | Yes | Universal | Universal | None |
| Mi, Redmi, POCO | Yes | Yes | Yes | None |
| OPPO, 1+, realme | Yes (OxygenOS None) | Yes | Universal | None |
| vivo、iQOO | Yes | None | Universal | None |
| Glory | Yes | None | Universal | None |
| Samsung | Yes | None | Universal | None |
| Hwa-yun, Hong-mong, 4 | None | None | Universal | None |
| Sing-hyun, Nubian, Mymite, Motor, Voice | None | None | Universal | None |

## 4. Diagnosability, storage and backend

### 4.1 No crash records

- Evidence: `UncaughtExceptionHandler` and `ApplicationExitInfo` cannot be found in the entire warehouse. The automatic pull-up entrances include channel keep-alive, MCP, incoming call standby (all `START_STICKY`), barrier-free rebinding, and assistant pull-up. Only the assistant side has limited flow.
- Method: Install the global handler and write the stack to `files/crash/`; read `getHistoricalProcessExitReasons` at startup and add ANR, native and low memory; use the same record count, skip `channels.ensureRunning`, `proactive.start`, `mcp.ensureRunning` if there are continuous crashes in a short period of time; and enter `DiagnosticsCollector`. This also fills the gap in roadmap known issue number 2.
- Effort: light to medium.

### 4.2 Official version users cannot export failed task records

- Evidence: `A/task/ui/RunTimelineScreen.kt:213` only has "export logs"; `mirrorToExternal` only under DEBUG; `tools/pull-logs.py` only reads a new logs package; diagnostic information only takes a summary of the most recent 3 run.
- The method: "See the process" plus "Export this record" and re-enact the dissensitization of `RunStore.copyTo` and `C/remote/RunRecordExport.kt`, which is shared by the zip walk system.
- Workload: Medium.

### 4.3 Failure is swallowed silently, and the log is only entered into logcat

- Evidence: `runCatching` 1548 times, of which 321 do not see the results; `Log.*` 399 only enter logcat; there is no file log.
- Method: Do not change one by one. With the addition of in-process ring logs, hundreds of recent warnings and errors are regularly dropped into `files/logs/` and brought out with export and diagnosis.
- Workload: small.

### 4.4 Backup

- **128MB upper limit and the entire amount is entered into the memory**:`A/backup/BackupEngine.kt:126,173,196,448`; The import also reads the entire ZIP into a byte array. First exclude large reproducible directories (Item 7 of the first batch), and then change to file-by-file streaming. in.
- **Import without checking the App version**: The list has recorded `appVersionCode`, which is useless when importing. If the version is higher than the current version, it will be rejected and prompted to upgrade first. Small.
- **Scope Gap**: `app_webview` (built-in browser login state), `databases/` are not backed up, and the document is not written. Add an explanation. Small.
- **Encrypted files are registered by two manual tables** (`BackupEngine.kt:96-119`, `BackupPrefs.kt:41-68`). New encrypted storage leak registration will be included in the package in ciphertext. Add a single test to check the Keystore alias collection. Small.
- **Background writing did not stop after recovery**, it is possible that the old data was written back (speculation). End the process directly after the import is successful. Small.

### 4.5 As the amount of data increases, it will inevitably become slower.

- **Full rescan of the conversation list**: `A/chat/ConversationStore.kt:174-198` Each time the directory is listed, each conversation reads about 8 side files, and the lock is held throughout; `A/chat/ui/ChatWithDrawer.kt:255` is triggered by any conversation writing. The same reason also exists for `CapsuleThreadOps.kt:37`, `ChatConversationOps.kt:106,269`, `ProjectDeleter.kt:70`, `ConversationStore.kt:512,603,384,987`. Method: Maintain an in-process summary table in the store, and write operations update it in place. middle.
- **The delivery and subtask ledgers only increase but not decrease**: `A/task/FileOutboxStore.kt:86`, `FileChildRunStore.kt:23` Each time the status changes, the entire copy is rewritten and fsync; the running ledger has been used to fix similar problems using `retainRecent`(`FileRunStateStore.kt:128`). Apply the same function. Small.
- **Single conversation changes the entire read and write each time**: `ConversationStore.kt:900-918,946`; Read and write two handwritten field tables (about 30 fields), no version number. First replace the two handwritten tables with a single codec of `@Serializable`. middle.
- ** running records are only kept on the "Recent 30" **:`A/record/RunStore.kt:51`. Users with more channels roll out within a day, and users with more mobile phones may have hundreds of MBs. Replace with a maximum bytes by days and times, and the same quota for Traces.

### 4.6 Others

- ** does not store the General and Unified Clearing Access KK1KT: The maximum limit for each workspace in a sandbox is 4GiB, WebView data can only be cleared in the built-in browser. The Backup and Data page adds a list of the sum requested by directory, each of which is ready for cleanup action.
- **Affiliated services are not automatically restored after the App is updated**: There is no `MY_PACKAGE_REPLACED` in the list. Add the same receiver and follow the same path as booting. Small, the actual impact needs to be verified on a real machine.
- **No metrics for cold start**:`A/UltronProApp.kt:760-813` There is a series of simultaneous disk reading and decryption on the main thread. Add measurements first, and then decide which items to move when the data is available; `sharedDrafts.cleanup()` can directly move into existing IO blocks. Small.
- **There is no CPU lock for off-screen channel monitoring** (speculation): Add it to the real machine verification list first.

Summary of data storage:

| Data | Location | Format | Backup | Cleaning |
|---|---|---|---|---|
| Dialogue | `files/conversations/` | Specific JSON plus 12 type side files | Yes | User Delete |
| Servicer and Key | `files/settings/` | JSON, key. AES-GCM | Yes | None |
| Other Settings | `shared_prefs/` about 40 | XML | Yes | None |
| Memory, portraits | `files/memory/` | AES-GCM | Yes | Clear in Settings |
| Run Records | `files/runs/<id>/` | JSON、JSONL、JPEG | Yes | Most recent 30 |
| Run, deliver, sub-task books | `files/*-v3.json` | JSON Rewrite whole | Yes | runs left 500; two others were not available |
| Detail Trace | `no_backup/harness-traces` | protobuf | Yes | 100MiB quota |
| Small applications | `files/miniapps/` | Add SQLite | Yes | User Delete |
| Computer Job Incoming | `databases/` | SQLite | Yes | By time and number of bars |
| Sandbox | `files/sandbox/` | Documentation | Yes | 4GiB cap per workspace |
| Offline voice pack | `files/voice-models/` | Model File | Yes | Manage in Settings |
| WebView data | `app_webview/` | Chromium | Yes | Inline browser clear |

## 5. Interface and multi-language

### 5.1 The reason for task failure is the hard-coded Chinese in the core

- Evidence:`C/agent/StopRules.kt` Multiple `TaskState.Failed("Chinese...")`;`C/model/ModelError.kt` 16 Chinese message。`A/chat/ui/ChatReduce.kt:111` Could not close temporary folder: %s,`ChatCards.kt:178` Show directly.`A/task/TaskFailureCopy.kt` Only admit it. `FailureCode.ModelRateLimited` One.,Other `null -> return state`。
- Impact: Under 12 non-Chinese interfaces, failure cards, suspended capsules, and front-end results are all in Chinese.
- Method: Complement each case of StopRules and ModelError with the `FailureCode` enumeration (with parameters), and replace them uniformly in `localizeTaskFailure`.
- Workload: Medium.

### 5.2 AI phone operation feedback and ending reasons

- Evidence: About 208 lines of Chinese under `A/calls/` are in `ok()`, `fail()`, `report()`, `CallProblem()`; `A/calls/ui/CallSettingsScreen.kt:468,339` is directly displayed. Call logs only have 10 constants that change languages. `A/personal/PersonalRuntime.kt:44-83` Similar.
- Method: The result contains resource id or enumeration code plus parameters; the code is stored in the record without copywriting, and the old records are saved according to the existing constants.
- Workload: Medium to heavy, mechanical.

### 5.3 Four sets of interface text extraction methods coexist

- Evidence: The right path is `stringResource`, `tr()`; there is also `A/ui/ToolLabels.kt:21` (about 120's `K4KT' counterpart resource”), `localizedCallResult`, `PersonalSystemText`. Three sets by the'Calcative Chinese Keys', and core returns the Chinese with a Punctuation.
- Method: Provide stable keys (tool name, enumeration code) on the core side, and search resources by pressing the app key. The original Chinese text is only for the bottom line. Do it with 5.1, 5.2.
- Workload: Medium.

### 5.4 Others

- **Open source license page description written in Chinese**: `A/about/ui/LicensesScreen.kt:36-42`. Moved into `strings_about.xml`. Small.
- **The skill reading page is equipped with icons according to Chinese subtitles**: `A/skills/ui/SkillReadingView.kt:54-60`. Skill drafts are segmented with fixed structure keys. Small to medium.
- The Chinese text in the ** call summary ends up in a follow-up draft of "micro-information" **: `A/calls/CallSummaryGenerator.kt:97`, which is a common term in English.
- **Global components are not used in calls and other pages**: 67 places in `MaterialTheme.` in the whole app, 60 in `calls/ui/`; 25 places in native `AlertDialog` (library, plug-ins, calls), 138 places in `UltronProDialog`; 11 places in native `OutlinedTextField`. Replace uniformly by category. middle.
- **Pages are not in the `ui/` sub-package**: `proactive/` three pages, `export/` two, `teach/TeachChip.kt`, 11 under the `capsule/` root; `DiagnosticsSheet.kt`, `ToolLabels.kt`, `ui/terminal/` and `ui/viewer/` under the `ui/` root. Screen files. The activity registered in the manifest does not move. Pure move, a PR. Small.
- **`UltronProRoot` single function line 620** (`A/ui/MainActivity.kt:533-1155`): Each Route is delivered to the belonging function package. Inside.
- **Set home page to directly read and write storage, 59 callback parameters** (`A/settings/ui/SettingsScreen.kt`): Extract status holding classes by group. middle.
- ** "ULTRON-PRO Knows What" page with a set of cards and sub-pages to navigate ** (`A/proactive/ProactiveLearnScreen.kt`): mention `ui/components/` for lazy load group cards. Small to medium.
- **Export pop-up window single function line 445** (`A/export/ExportConversationDialog.kt:129-574`): Process extraction status holding class. Small to medium.
- **Use `remember`** for the form text in editing: it will be lost after the process is recycled (speculation). This class is unified into `rememberSaveable`. Small.
- **8 time display hard-coded 24-hour format**: Make the format function of `A/task/ui/PlanTimeFormat.kt` globally shared. Small.
- **16 clickable icon touch areas are less than 40dp**: use `BarIconButton` and `FieldClearButton` uniformly. Small.
- **Fixed four grids for sector entrance** (remainder of #1084): `A/capsule/CapsuleLauncher.kt:73,78`. Relax to 1 to 4. Small to medium.

## 6. Peripheral capabilities such as models, voice, and channels

### 6.1 Real-time voice tool calls are always rejected (#1192)

- Root cause A:`unresolvedAnonymousTurn` is only set to true in `A/calls/VolcRealtimeClient.kt:479,733`, and is not cleared; `:537` and `hasUnresolvedPriorTurn` are entered. After triggering once, the entire session will not be registered for transcription in every round, and `A/voicecall/VoiceCallRequest.kt:72` will be directly rejected.
- Root cause B:`VoiceCallRequest.kt:80` requires the `words` given by the model to be a substring transcribed by the service provider. The real-time model listens to audio. If the number writing and omitted words are different, it will be rejected.
- Similar paths: farewell judgment for operator calls (`A/calls/CallPcmBridge.kt:152`); same gate for front-end executor (`C/frontdesk/DeskToolExecutor.kt:162,171,177`); unofficial OpenAI compatible address does not deliver the transliteration model (`A/calls/OpenAiCallProtocol.kt:22,46`).
- Method: mark settlement by turns; change `words` check to tolerate rewriting, or directly hand over the entire sentence to the tool in turn; use the same implementation for the three gates.
- Workload: Medium.

### 6.2 Voice model offline and manifest bifurcation (#1097)

- Evidence: `A/voice/model/RetiredVoiceModels.kt:9-11` handles the transcription and real-time, and the reading is not included in the table. The default reading is still `gpt-4o-mini-tts` (`ProviderVoiceOffers.kt:74`, `VoiceVendors.kt:212`, `A/voice/ui/VoiceServicesScreen.kt:583`). Gemini reads `gemini-2.5-flash-preview-tts` in `ProviderVoiceOffers.kt:77` and `gemini-3.8-flash-tts` in `VoiceVendors.kt:220`.
- Practice: The default model leaves only one definition; the bottom sheet supports "no interface replaces, read and hinting to the system".
- Effort: light to medium.

### 6.3 Channels

- ** non-photo messages silently discard **: Four channels to access the station (`C/cap/wechat/WechatApi.kt:134-141`, etc.); `A/task/ResultDelivery.kt:14` to exit, only the image extension. First, add a unified `ChannelInbox` "unsupported message type, one sentence" (small); the incoming and outgoing file is medium to large.
- ** can only be "master initiated, back on" **: Timed missions do not include channelPeer (`A/task/TaskService.kt:192-200`); only the only active exports of `wechat_send_owner` have a micro-credit; channel missions cannot be scheduled (`A/task/RunToolStage.kt:220-221`). Practice: Broadly read "to the owner of the bound channel", timed missions record the channels through which they were created, and call summaries, and alerts to the same exit.
- **Inconsistent sending semantics**: Discord and Slack count all exceptions as failures, WeChat and Telegram count IO exceptions as uncertain; WeChat does not cut long text, and the other three companies each write a splitter; none of the four companies convert Markdown. The shared layer provides exception mapping, slicers with upper bound parameters, and format conversion. The first two items are small.
- **Messages in Discord and Slack during offline periods will be lost**: There is no interface to pull history. After reconnecting, press the last confirmed message ID to make up for it. middle.
- **The four channels are two sets of copies**: WeChat does not use the shared layer (private network monitoring and backoff limit is 30 seconds, and the other three are 60 seconds); Discord and Slack are more than 80% the same line by line; the shared layer `A/channel/` only has about 400 lines. The upper limit of images, handling of bad images, and images in reference messages are different. Merge the long connection base class, and the picture strategy is mentioned once. middle.
- ** determines the ability to divide in a dozen places. **:`A/task/RunToolStage.kt` 8.

Channel function matrix:

| Functions | Wessy | Telegram | Discord | Slack | Flying Book (computer connector) |
|---|---|---|---|---|---|
| Text, pictures | Yes | Yes | Yes | Yes | Text Only |
| Receipt and distribution of documents, voice | None | None | None | None | None |
| Offline Message Retrieving | Yes | Yes | None | None | Not verified |
| Long message | None | Yes | Yes | Yes | Yes |
| Task progress | None | None | None | None | Part |
| Command | Just stop | Just stop | Just stop | Just stop | 5 |

### 6.4 External MCP connection

- The ** intermediate failure did not restore **: SSE, stdio read cycle does not remember " broken " after it has ended, and every call is then full of time (ceiling 600 seconds, 3600 seconds); Streamable7KT returns to 404 without reshocking hands; the OAuth token is only refreshed once at the start of the task. Three transfers are in the same "Conformity status plus each request at the request head".
- **The images, audio, and binaries in the tool results only become placeholder text**: `C/cap/mcp/McpProtocol.kt:51-64`. Write to the workspace uniformly and return the path. in.

### 6.5 Computer connection

- The capabilities of MCP and CLI are not equivalent: CLI has attachment uploading, result file downloading, and record exporting, but MCP does not; MCP has wake-up unlocking, calling, and small application tools, but CLI does not.
- The meaning of the return field of cancellation is opposite: MCP returns `cancelled`, HTTP returns `accepted`.
- Task ownership is tied to the token: after the token is changed on the LAN, all the old tasks will get 404, and the USB will be migrated.
- Exporting a gateway path exceeding 1MiB will result in 502.
- Method: Two adapters are completed item by item facing `RemoteTaskService`, the attribution rules are unified, and the chunks are exported. middle.

### 6.6 Registration of model and voice

- **Two sets of text and voice registration**: The same Key needs to be matched twice. The only bridge is `ProviderVoiceOffers.kt:21-36`, which can be recognized by the host. Changed to data-driven: The voice manufacturer declares which text default host it corresponds to. This is the true root cause of #1118. middle.
- **Inconsistent coverage of failed transfer**: The backup chain is only connected in the task and front desk; there are no one-time call points such as call summary, small application, teaching ULTRON-PRO, and application classification. Let the return value of `modelFor` come with its own backup chain. middle.
- **Real-time speech abstract semi-finished product**: Volcano and OpenAI two dialects share `VolcRealtimeClient`, which is distinguished by 34 `openAi` branches; there are two protocol enumerations. Split the event parsing of the OpenAI dialect into independent adaptation. Medium to large.
- **Voice backup**: There is a backup chain for whole segment recognition and reading, but not for streaming recognition and real-time calls.
- ** (all voice) is given a special award of ** (all) by model name prefix: `Transcriber.kt:159` (`gpt-transcribe`), `BailianProtocol.kt:40` (`qwen-audio`), `VendorStt.kt:141` (`qwen3-asr`), `VoiceVoices.kt:35` (`seed-tts-1`).
- **Vendor attributes scattered everywhere**: Defaults, `AllowanceRoute`, `ProviderKeySites`, `tools/models/refresh-catalog.py`.

### 6.7 Others

- **The process can only be started manually from the interface**: `TriggerDefinition` has small application fields and no process fields. Reuse small applications. middle.
- ** plugin **: `permissions` for manifest only verifys that it is not connected, and there is no reading point for `annotations`, `maxCostUnits`, `author`; for example, `com.example.feishu/manifest.full.json` is not loaded as currently verified; the details page contains the dead file name `persona.conf`; upgrading the whole directory replacement will lose the user ' s modified configuration.
- **Interface exists but not wired**: `Delivery.Progress` has never been constructed; `ChannelInput.Confirm` and `Stop` have no channels generated; the budget of the MCP connector only deducts non-standard fields; `C/mcp/McpServer.kt` is only used for testing; `GroupLimits` and `raceReadOnly` of the model group are only saved but not executed. Add or delete items one by one.

## 7. Documentation

- **`docs/dev/architecture.md`**: 680 lines, 360,000 characters, 32 lines over 2000 characters, the longest line 13,142 characters; the last 30 days 111 changes. PR diff The difference between the two lines is inevitably a collision. Super long article, 1 article, 1 line, 6th, 15th, 16th, 19th article. `DocsConsistencyTest` Please refer to the following text, the timing of the change. Inside.
- **architecture does not match the code**:`:363` Write two connection methods (actually three);`:374` Missing `ultronpro_steer_task`;`:77` Export only writes Markdown, JSON;`:171` Write four channels sharing the network layer (WeChat is useless); there are no plug-ins, personal assistants, and backup chapters.
- **`docs/features.md`**: Principal ability, personal assistant, case, Telegram, Discord, Slack, skill, model team, environment change, contact information.
- **`docs/dev/roadmap.md:47`** The "Choose Channels Beyond Micro-Credit" are also included in the future plan. Four built-in channels do not have user files.
- **`docs/models.md`** has no user description and list of voice manufacturers for model groups; `docs/cli.md` lacks export and page flip parameters.

## Things that need to be determined by the maintainer

- The preset OpenDesign Go, OpenCode Go are a platform of aggregation or subscription, and whether the rule "no-interput platform" is compatible.
- Whether to release Android 11: The threshold only comes from wireless pairing. Computer, root, and Shizuku startup do not require Android 12.
- What capabilities can be used by channels and timing sources?
- Check whether the relevant codes (`Verifier`, `AnswerReview`) have been deleted or left to be restored.
- Departure of `openspec/`.
- Whether the active ability takes the fail transfer of the model group (now only the top member is taken).

## Suggested order

1. First 8 strips.
2. Three diagnostics (4.1, 4.2, 4.3): other problems are not available until after completion.
3. Model failure path (2.1, 2.2, 2.5, 2.4 switch): Long, useless mission failure will be less.
4. Two roots of a machine type (3.1 injection, 3.2 lock) plus an equipment archive layer (3.4).
5. Release packages (1.1 R8, 1.2 large files out of the warehouse, 1.5 dependent).
6. Multilingual by code (5.1 to 5.3).
7. Channels (6.3) and Condensed Retention (2.3).
8. The rest of the structure is organized and will be carried out with the relevant changes.
