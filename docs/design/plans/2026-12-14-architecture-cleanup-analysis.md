# ULTRON-PRO comprehensive review: architecture, cleaning and patch implementation (2026-12-14)

Based on the submission of `6d5885c9a` (0.1.61). This document is a working script for the successor and Agent: each article has a number, location, evidence, modification, risk and assurance, which can be taken separately by number.

## 0. How to use this document

### Range and three hard constraints

This round is optimized only, and three constraints cut across all entries:

- **No new features added. **
- **Do not change page UI**: The appearance and interaction of the Compose page remain unchanged. The business logic, duplicate states, and Composables that no one uses are mixed in the page file and can be moved.
- **External behavior remains unchanged**: Tool names and parameters, CLI commands, MCP protocols, relay protocols, readability of disk data formats, and interception and release ranges remain unchanged.

Some entries of high value but touching third are singled out for "extra-extraact behaviour" in the fourth batch, requiring a first-hand appraisal by the defender and not a self-help exercise.

### Methodology and credibility

The whole warehouse is about 30 line code, which is divided into 8 regions with read-only reviews (core main cycle, model and service provider, capability layer and equipment fit, App backbone, voice and telephone, channel and MCP, learning and small applications, horizontal scanning of the whole warehouse).

The conclusion of "no one called" comes from the right. app、core It's... main / test / androidTestinventory, resources xml、companions、tools . Do not delete it before you do so. grep Once, after the cut. `tools/check.sh` Corresponding paragraphs.

Each article is "under control": high = well-documented; medium = current status, modified or affected; low = only clues. The label "veiled" is independently checked at the time of consolidation. The part of the label "unverified" must be cleared before it is taken.

### Path abbreviation

- `A/` = `app/src/main/java/com/wangzan101/ultronpro/`
- `C/` = `core/src/main/kotlin/com/wangzan101/ultronpro/core/`

Line numbers are based on `6d5885c9a`, which will float and be searched by symbol name.

### Project rules to follow when doing it

- Each article lists other paths for the same reason and must be covered; the test sets the general rule and not just the case in the report.
- When reporting, state: What is the root cause and what paths have been covered this time.
- Don’t add defensive codes, checksums and proofs easily.
- For brand adaptation, the device file `C/device/DeviceProfile.kt` is unified, and unrecognized models are returned to AOSP.
- The full name of the components registered in the manifest cannot be changed; these small packages `a11y/`, `assist/`, `sandbox/`, `shell/`, `setup/` are reserved entries for this purpose and are not considered legacy.
- There is no upper limit on the number of file lines. Only if the responsibilities are really mixed can it be split.

### Relation to the analysis on 12-07

LD0KL focuses on functional gaps (pulling packages, model failure paths, machine fit, diagnostics), this architecture, clean-up, and patchwork, two complementary approaches. Two of the inner names (`CircuitBreaker`, end-of-pipe verification paths) that have been named and not yet addressed have been incorporated into this paper.

## Progress (updated on 2026-12-14)

The first and second instalments (including 2-E, 2-F) have been completed and submitted to main. The following entry text is kept as the record; this section is the subject of the live life and is not repeated.

### Completed

| Entry | Submit | Annotations |
|---|---|---|
| BUG-1、ARCH-10 | `0d1fd3b43` | Prefer secret registration supports the "JSON map" shape, with the registration of the image / video Key; `BackupPrefs.encryptedKeys` becoming the only registration form from which `PlainData`, `ENCRYPTED_FILES` was derived; the test is changed to check that "each key written with cipher has been registered" and two backup xml; delete the unwritten web_fetch registration. The backup of the system xml is not generated from the registration form, only checking tests have been added |
| BUG-2、ARCH-11、CLEAN-8 | `a4c1e0d2c` | Guard code harvest `GuardCode` (no change in wire value), `StopRules.guard` is fully matched; `same_state`, `state_cycle` is given a new sentence "Repeat back to the same interfaces"; `repeating_action` and its perimeter (with permanently empty `beforeAction` and guard alarms stopped); three State yield constants coordinated with plugs |
| CLEAN-3 | `a4c1e0d2c` | Task level Token budget chain deleted; `TaskStarted.tokenBudget` maintains old records and no active daily budget is maintained |
| PATCH-1 | `a4c1e0d2c` | The number keyboard is only structured. See the "behavior change" below |
| PATCH-2 | `a4c1e0d2c` | Replaying is determined by `RunSpec.replay`, which turns off the mandatory web channel when evaluating; 7 channel only adds to the "webpage" evaluation question in the target |
| PATCH-11 | `33a8e1887`、`9ffad9b93` | `DeviceProfiles`; `RepoRulesTest.vendorBuildFieldsOnlyReadThroughDeviceProfiles` secure; preread device files at startup |
| PATCH-12 | `ddc483130` | `core/run/ChannelPairing.kt`; four channels are deleted with a string of useless Runtime |
| CLEAN-4 | `5ee2db017` | `ShellTransport`, completely deleted, the engine actually is going |
| CLEAN-6 | `43b43b39d`、`a4c1e0d2c`、`9f5c17a69` | `ComponentLib.kt` not moved (to be determined) |
| CLEAN-7、ARCH-33 | `f0c77909a`、`9ffad9b93` | `persona` not moved (to be determined); the animation is only left on the "return" side |
| CLEAN-9 | `c34b3ab83` | |
| CLEAN-10 | `251f2cd0a` | `voice-input.md` Sync to Status |
| CLEAN-11 | `f1ea06113` | |
| CLEAN-12 | `9f5c17a69` | |
| CLEAN-13 | `43b43b39d`、`064160edf`、`5e2e07b0b` | No deletions: `MemoryRuntime.wipeAll` (appraisal runners in use), `pass` (only certificates that can be adjusted by the executive entrance), `MiniAppIndex.render` (to be modified by ContextBuilder), `CallAudioPreflight` (to be determined) |
| CLEAN-14 | `064160edf` | Deleted 29, key (list of 23s killed with code deleted, 6) and 39 empty files |
| CLEAN-15 | Last submission | lint baseline 379 → 333 |
| CLEAN-16 | `ea1aa5383` | Keep GitHub noreply address |
| CLEAN-18 (inactive reference, examples of plugins, signature) | `ea1aa5383` | One-time document and removal of plans (to be determined); comment for KK1KT with upstream version numbers is port source, reserved |
| CLEAN-19 | `ea1aa5383` | 14 to `openspec/changes/archive/2026-12-14-*`; `feat-screen-map` to stay where it is |
| PATCH-13 | `153d0d920` | Client only recognizes final and VIP processing of two collections, while the rest is pressing; `RemoteCliContractTest` nails to `RemoteStatus` and checks CLI, flybooks; api_version judgement `speaks_api`, `pyproject.toml` version read `ultronpro_cli.VERSION` |
| PATCH-14 | `2018d878a`、`ee14c5e13` | `build_catalog.py --check` in CI; `build_logos.py --check` to network to pull unpkg, not put in CI |
| ARCH-26 | `f47bf35b2` | HTTP client takes `mcpHandshake`, version constant at `McpProtocol.kt`; mobile phone tools move in to `core/remote` (`DeviceTools` et al, `RemoteTool`, `RemoteToolError`), remote via `ProtocolEndpoint` interface, `PackageDependencyTest.remoteDoesNotKnowMcp` secure |
| ARCH-31 | `6984eb60e` | Export contract unreadable fields deleted, formatted back-end is a table in `ExportProcessor`; `ExportWarning.Code` count, `ExportLabels.line/time` shared in core |
| ARCH-9 | `f339b09a7` | `RunRecordStore`, UltronProApp holds a copy, static `dirStates` to instance field |
| ARCH-13 | `ce1ae6c3f` | `media/ChatMedia`, `chat/ChatAssembly`, `StartupChores` (list form, articles still separate launch) |
| CLEAN-22 | `50b7c66aa`、`efb32047d` | Device information goes along with `DeviceIdentity` /K2KT; changes to `TaskCenterState.run` for dialogue; pocket 3 Java to Kotlin; downloads only `WebDownloads.cleanName`; `SystemPackages.SYSTEM_UI`. `ON_PHONE_NOTE` merges with external files, not done |
| PATCH-17 | `e4636e499` | Run currents (the calibre remains `hasActiveRuns`); downloaders for `AutomaticUpdates` are not currents and are kept on the line |
| ARCH-29 | `1c6fbdf3d` | Move files into cap, open main interface by component name, subscription to accessibility events, sandbox no longer recognizing chat type; `PackageDependencyTest.appCapabilitiesDoNotKnowFeatures` guard |
| ARCH-32 | `525c535a1` | `core/model/Pcm16.kt`: WAV head, code, volume (tics to parameter); sampling and split algorithms differ, moving to one location only and not merged |
| CLEAN-20 | `dccfb881a` | `Log.w/e`, change, `UltronProLog`, `diag/LogRuleTest`, watch |

### Behavior changes (need to be known to maintainers)

- **PATCH-1 Digital keyboard**: The exemption condition is "a complete 10 keyboard" + Numbers on top that are editing + Not on payment page + There are no other irreversible controls on screen. The number of "the edits" is "the number in the frame of your own drawing" because it is the original number, except for the input box that gets the focus or editable. PR #256 The price fields in the real machine data are neither editable nor focused. `NumericKeypadEditing.editingNumber` - Yes. `name.any(isDigit)`。
- **PATCH-2 Playback**The real user says "Wear pages..." will now match the route learned.
- **BUG-2 New Script**：`task_fail_guard_circling`"Repeated to the same interfaces, there has been no new progress."13 (b) All languages;`GuardWhy.Other` And it's been deleted.

- **Download file name** (CLEAN-22): The upper limit of the browser download name is changed from 100 characters to 80 characters and invisible characters are removed; `:*?"<>|` in the Agent download name is replaced with an underscore.
- **WAV Decoding** (ARCH-32): Bad files with extremely large block lengths now return null and no longer throw an out-of-bounds exception.
- **Launch Cleanup** (ARCH-13): The cleanup that was originally launched later in onCreate is now launched together with the first block, starting earlier.

### Newly discovered during the process of doing it (without doing it)

- `ActionOutcome.before` (and the fields of the same name in `Refused`, `Ran`, `Cancelled`, the `before` parameter of `Refusals.content`, `BatchRunner` and `AgentLoop`’s judgment on it) will always be empty after removing `beforeAction`, and `val before = emptyList<GuardVerdict>()` remains in `ActionExecutor.aimed`.
- No one passes true in the `autonomous` parameter production of `ConfirmDecision`, `ActionExecutor` and `AgentLoop`.
- Only tests are left in use: `ProactiveBudget.limitOf`, `RealtimeSelectionController.callFollows`, `WebLogin.logout(host)` (only androidTest is left).
- Only default values are used in production: `TaskTools(sandboxBudgetMs)`, `limits` of `DeviceWorkspaceImports` / `AndroidDeviceFiles`, `workspaceMax` of `AndroidSandbox`, `scope` of `VoiceCatalogStore.markVerification` (related to the save format).
- The restore side of `AnimationHold` and `releaseAnimations` are only useful for mobile phones that have disabled animation in the previous version. They can be deleted after a new version.
- There are Keystore ciphertexts in `feature_flags.xml` and `web_search.xml`, but they are not excluded from the system backup and will be taken away with cloud backup and machine migration as undecipherable ciphertexts. There are also common settings in these two files and cannot be excluded in full.
- `volc_credentials_v1` of `CallSettings` has only a path left to read old data, retaining the backup registration by CLEAN-23.
- The page `licenses_note_calls` (13) also says "real time voice through the volcano engine" , which is the interface text, and the round remains unchanged.
- `app/.../chat/ConversationStore.kt` It's... `persona` / `setPersona` Yes. `docs/dev/persona.md` The "no longer used" note is not verified.
- The "no experience replaying web-page tasks" of `docs/dev/roadmap.md:58` does not match the status quo since PATCH-2.

- The same "state but question" type as `task/RunPhoneStage.kt`, `while (otherRunHasDisplay) delay(...)`, `selfcheck/AndroidSelfCheck.kt`, and `taskBusy()`.
- There is also a set of file name cleaning: `cap/sandbox/Attachments.safeName`, `channel/ChannelImages.safeName`.
- The access list filtering of `AndroidSandbox.workspaceEnv`, `NotificationData`, and `ScreenAccessibility` obtains business objects through `(applicationContext as UltronProApp)`. Package-level rules cannot prevent it, so it needs to be changed to injection at the assembly layer.
- The third resampler in `CallRecorder`, `TtsModel.finalizeStreamingWavHeader`’s own block-finding loop is not merged into `Pcm16` (the algorithm or stop condition is different).
- The gateway console also uses `statusClass` for dialogue rounds. The round status (succeeded, unverified) is not in the mapping and has no color.
- No one reads the `answer` and `screens` of `ExportLabels`, so delete the strings in 13 languages.
- The model spelling of `cap/phonedata/DeviceData.kt` is inconsistent with `DeviceIdentity.modelName`. It is the tool output and has not been touched.

### Real phone returns (2026-12-15, Honor Android 14, ULTRON-PRO Dev)

- Selected 34 real machine test categories related to these three batches of changes (task, mute, confirm, takeover, report and timeline, export, switch, self-test, accessibility, sandbox, read aloud, conversation page, small window, browser, backup dialog, pairing page, channel image collection), 12 out of 187 failed; when running the same group on `70e20870f` before the change, these 12 failed Articles and reasons are the same, they are all existing: `scheduledPartialOutcomeKeepsOneShotPlan`, `stopLeavesASummaryAsTheAnswer`, `CancelLeakDeviceTest.quickCancelLeavesNoDisplay`, `TakeoverTest.handOverMovesToMainAndBack`, `TaskReportScreenTest` of `TaskServiceTest` Three, `RunTimelineDeviceTest.opensFromTaskCard`, `ChatScreenDeviceTest` four.
- Manually ran a real task: cold start, mobile assistant handover, opening settings on the secondary screen, stopping to ask questions, stopping, and running process pages were all normal.
- The experience question (not this round): The mission was sent from the dialogue box as a new one, and the original one was stopped waiting for answers.

### Not done yet

The pending items for the third and fourth instalments (section 6) and the 7 have not been moved.

## 1. Overall judgment

Bottoms are cleaner than 2300, with no input for the following pieces:

- The only execution entry is established: `ActionPass()`. The whole warehouse is only constructed in `C/action/ActionExecutor.kt:69`.
- The backbone (agent, run, tool, action, safety, etc.) does not have hard-coded brand names, package names, and model names; there is only `C/eval/RunFacts.kt:86` to judge by tool name.
- Dialog protocol adapters (`OpenAiCompatModel`, `AnthropicModel`, `GeminiModel`, `ResponsesModel`) do not have special cases written by model name or service provider name. The differences are all in `Capabilities`, `ListedModel` and defaults.
- The remote side is well closed: LAN, USB, and relay all enter the same `RemoteEndpoints.handle`, and HTTP and MCP share `RemoteTaskService` and `PhoneTools`.
- Both speech recognition and reading use `VoiceAdapterRegistry`, each adapter does not copy and paste; WebSocket only has 3 places.
- The user browser reuses `WebTab`, `WebSites`, and `PageScript` of `cap/web`, without duplicate WebView encapsulation.
- There are no special cases for individual app package names in screen reading and mobile phone actions.
- Atomic writes have been unified into `C/workspace/AtomicFiles.kt`.
- Only 23 of the 5058 string keys are unused; there are no orphans in drawables, assets, and xml; TODO, FIXME, and commented out code blocks in the production code are all 0; all 35 dependencies have imports.
- No real keys; `*.jks`, `local.properties`, `.env`, root directory `build/` are not tracked.
- Built-in knowledge (App, site) does not have brand-specific content or hard-coded coordinates.

Debt is concentrated in three categories:

1. ** has been substantially altered to confiscate tails of a two-way **: service provider's form is covered on the old register, old voice configuration parallels voice catalogues, single task model parallels parallel missions, and two generations of channels.
2. Logical and test ** after the downline of **: management of active learning, end-of-service verification, mission Token budget, channel selection, write dead switches.
3. **'s list of words and special cases by language or case: irreversible determination, memory intent, sensitive words, notification split, page text, modeling ability.

## 2. Bugs that are wrong now (BUG)

These are not clean-up, and it is suggested that they be first repaired.

### BUG-1 The Key for image and video services cannot be decrypted after backing up the device.

- **Location**: `A/backup/BackupPrefs.kt:42-80`; `A/settings/MediaServiceKeys.kt:15-39`; `A/settings/ImageModelSettings.kt:174`; `A/settings/VideoSettings.kt:129`.
- **Evidence**(reviewed):`image_service_keys`、`video_service_keys` Existence `feature_flags.xml`, the value is "service." id → Keystore "Scripts." JSON。`BackupPrefs.encryptedKeys` Lee. `feature_flags.xml` Only two voice keys were registered, so they were entered in the original text in a backup package and could not be removed after the switch.`BackupAliasRegistryTest` Only check if the aliases are registered, and both aliases are used `ultronpro-provider-keys` Because provider-keys.json Registered, tested.
- **Root cause**: The encrypted prefs key is registered manually, and the test only checks the alias and not the key.
- ** is changed to **: Lets store a statement of "What prefs key is a secret, what shape (or each value in a JSON map)" and the backup is taken from the statement summary; the test is changed to check that "every key written by cipher has been registered for prefs". The current registration only supports the whole value (`Exact`, `Prefix`) by adding a "JSON map" shape.
- **Same cause**: `web_fetch.xml` / `ultronpro-web-fetch-key` of `BackupPrefs.kt:51-53` no longer has any write method in the main code. It is an outdated registration and will be deleted together. The ARCH-10 is two halves of the same thing and can be done together.
- **Risk**: Medium, will change the result after recovery (correction direction). **Confidence**: High.

### BUG-2, two guards have stopped to "other" and there's no corresponding file

- ** position **: `C/agent/StopRules.kt:48-58`; `C/safety/guard/OperationGuards.kt:203,211`.
- **Evidence** (reviewed): The guard actually issues `no_progress`, `same_state`, `state_cycle`, `no_new_state`, `read_loop`, `too_many_failures`, `sandbox_loop`. `when` of `StopRules.guard` does not have `same_state`, `state_cycle` branches (nor `no_new_state`), and falls into `GuardWhy.Other`.
- **Root cause**: The guard code is a bare string, and the sender and mapper write their own codes, see ARCH-11.
- **Modification**: With ARCH-11, the guard code is changed to an enumeration with a wire name, and `when` becomes an exhaustive match.
- **Risk**: Small, you will be able to change these types of failed copywriting. **Confidence**: High.

## 3. Architecture and Design (ARCH)

### The ARCH-1 service list is not the only source: "Who is this address?" has a 6 matching set

- ** position **: `A/settings/ProviderPresets.kt:38`, `A/settings/ProviderKeySites.kt:10`, `C/model/VendorVideos.kt:44,105,172,222`, `A/voice/model/VoiceVendors.kt:232-282`, `C/model/ModelFacts.kt:36`, `A/settings/AllowanceRoute.kt:23`, `C/model/usage/DeepSeekPricing.kt:26`.
- **Evidence**:
  - MiniMax host list is 4 in video (`VendorVideos.kt:105`) and 3 in voice (`VoiceVendors.kt:265`).
  - There are two URLs for applying for Key with different contents: `Vendor.keyUrl` and `ProviderKeySites.byHost` (Bailian, Zhipu, Huoshan, Gemini are not compatible), `A/settings/ui/models/ModelsVendorForm.kt:128` reads both.
  - DeepSeek's `/v1` aliases are only ad hoc in `AllowanceRoute.kt:23`.
  - `host == "api.openai.com"` "Is it OpenAI Official" writes about each other in 5: `C/model/ResponsesModel.kt:155`, `A/settings/ProviderTypes.kt:139`, `C/model/OpenAiVideos.kt:49`, `C/model/OpenAiSpeechModel.kt:110,157`.
- The underlying cause of ** is **: the service form submitted to `7e2a24a35` is a "recognization level" on the old registers, and the data is not moved.
- **: Each service provider's list states the official address (with aliases and a package address) once, and the rest is taken by `Vendors.of(provider)` all the attributes (keyUrl, balance, price, video, voice). `ProviderKeySites` goes in the table. "Is it the official address of this house" produces a function.
- **Risk**: Medium, no change in behavior. **Confidence**: High.

### ARCH-2 service provider "What can" have two sources of truth

- ** position **: `A/settings/ui/models/ModelsVendors.kt:78` (`keyAbilities`), `A/settings/Vendors.kt:47,53`, `A/settings/VideoSelection.kt:46`, `C/model/ArkSeedance.kt:32`, `C/model/VendorVideos.kt:44`.
- **Evidence**: Service provider ' s drafting `v.abilities.filter(v::sharesKey)`No, I don't. `imageFor(p)`I don't look. `VideoBackend.serves(baseUrl)`. Picture page `Vendors.imageFor`, the video page is used `VideoBackends.forBaseUrl`. Push by code, "The Volcanic Ark." Coding Plan"Pretty." Token Plan"The business of a set of addresses like this will write a "show." · Video, but neither page.**Not authenticated.**
- **Modification**: Add a `Vendors.abilitiesOf(provider)`, and use it for copywriting, image pages, and video pages. Leave one place for the string id of `Vendor.video` and the host list of core.
- **Risk**: Medium, one copywriting error will be corrected. **Confirmation**: Medium.

### ARCH-3 defaults to the Chinese display name as the primary key

- ** position **: `A/settings/Vendors.kt:80-118`, `A/settings/AllowanceRoute.kt:24-28`, `A/settings/ui/models/ModelSetupUiState.kt:122`, `A/settings/ui/models/ModelsCopy.kt:211`.
- **Evidence**：`presets = listOf("General Yi Chi", …)`、`when (label) { "Silicon flow" -> … }`、`preset == "Cloudflare Workers AI"`。`ProviderPreset` No, I'm not. id, the name is shown and the association is broken.
- **Modified method**: Add a stable id to `ProviderPreset`, and judge the reference id in the table and everywhere; the label is only displayed. Let’s first look at what the “service provider default” rules of `RepoRulesTest` follow.
- **RISK**: Small to moderate. **Confidence**: High.

ARCH-1, 2, 3 and PATCH-4 are the same thing, suggesting that a task be combined: the service business list becomes the only source of "Who is this family, what can it do?"

### ARCH-4 voice retention of two full run paths for the "old configuration KK1KT voice directory"

- ** position **: based on `.migrated` split fork at 27 (reviewed). `A/UltronProApp.kt:509-524`, `A/voice/VoiceInput.kt:55,103`, `A/task/TaskRun.kt:100,631`, `A/media/AndroidTranscribePort.kt:44`, `A/calls/CallVoiceOps.kt:22-166`, `A/calls/CallWorkRun.kt:96`, `A/voicecall/ui/VoiceCallController.kt:138-148,339`, `A/voice/ui/VoiceModelScreen.kt:61`, `A/voice/ui/SpeechModelScreen.kt:223`, `A/settings/ProviderServices.kt:207`, `A/settings/VoiceSettings.kt:22-48`.
- **Evidence**`LegacyVoiceMigration`11-22 The old road is still in its entirety:`A/voice/SpeechChoice.kt` and `SpeechSettings`334 Okay.`VoiceChoice` With old version `readAloud``A/media/ReadAloud.kt:13``ProviderStore.ttsModel``CallVoiceProfiles` And its page,`VoiceModelContent``LiveSpeechSetup``VoiceSettingsState` Lee. `choice.voice/speed` and `voice/speed` One in each. Two in the same name. `TtsProtocol` Enumeration (%1)settings Packages and voice.model The new path is still in its old shape:`CallRealtimeProvider.connect(profile, credentials…)` The parameters are ignored in the directory path.`CallVoiceOps.kt:177` Directly empty. `CallVoiceProfile()`
- **: The old storage is only a moving input and only a directory is recognized during run-time. The migration failed to read " empty directory, prompt to try again " and delete the reading and writing of the old branch, the old page and the old storage.
- **RISK**: Moderate to large. Only old installations that failed to migrate are affected, and normal user behavior remains unchanged. **Confirmation**: The current status is high, whether it can be deleted in one go. **Maintainer approval required** (see Section 7).

### ARCH-5 four channels are divided into two generations for implementation

- **Location**:
  - Archives: `A/wechat/WechatStore.kt:81-126`, `A/telegram/TelegramStore.kt:87-132` compared to `A/discord/DiscordStore.kt:107-123`, `A/slack/SlackStore.kt:116-132`.
  - Pictures: `A/telegram/TelegramImageFiles.kt:61-184`, `A/wechat/WechatImageFiles.kt:58-129` compared to `A/channel/ChannelImages.kt:69` (`StoredRemoteImages`); `A/discord/DiscordImageFiles.kt` compared `A/slack/SlackImageFiles.kt` (only about 20 lines missing after replacing the names).
  - Send and receive: `A/discord/DiscordChannel.kt:54-99,139-167` vs. `A/slack/SlackChannel.kt:58-100,164-193`.
- **Evidence**: We believe in the best of the best Telegram It's... `setEnabled` / `setUnlockAllowed` / `canUnlock` / `writeAtomic` Almost identical;Discord and Slack It's another way to write. It's a copy of each other. Store One for each one. `MAX_ACKNOWLEDGED_MESSAGES = 512` and pending / Confirmed account book. 'unsupported → Plain Text → Strip → The four sections were written in four different houses.
- **Reform**: Smuggle `ChannelJournal`（pending + acknowledged + And... `ChannelUnlockGrant` 4 families shared; Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-Wei-We-Wei-Wei-Wei-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-We-Telegram Other Organiser `StoredRemoteImages`;place "one message in one message" → `PendingChannelMessage`* And I'll take it * `ChannelInbox`, the channel is only a map of the agreement to the normalized message;`send` We'll have a joint skeleton. `sendText` / `sendImage` Two hooks. 600–800 All right.
- **Constraint**: Archive file formats remain compatible.
- **RISK**: Medium. **Confidence**: High.

### The ARCH-6 channel setting page writes the binding process state machine in Composable, one copy for each of the three companies.

- **LOCATION**: `A/discord/ui/DiscordSettings.kt` (line 527), `A/slack/ui/SlackSettings.kt` (line 574), `A/telegram/ui/TelegramSettings.kt` (line 523).
- **Evidence**: Discord and Slack only have 189 lines of diff difference after replacing their names. Verify token → generate pairing code → `awaitPairing` → switch / test message / unbinding, all are `remember` plus `scope.launch` in the page.
- **: Draw a `ChannelBindingController` (sole logic) plus a common "beltted" block with the same page look.
- **Risk**: Medium, no UI changes. **Confidence**: High.

### ARCH-7 has four ways of writing dependencies. Instances with the same name `get(context)` have inconsistent semantics.

- ** position **: `A/UltronProApp.kt:85-91` (the class note refers to "the rest of the code is tectonically obtained"), `A/chat/ConversationStore.kt:1068`, `A/settings/FeatureFlags.kt:418`, `A/voice/SpeechChoice.kt:330`, `A/settings/VideoSettings.kt:131`, `A/settings/ImageModelSettings.kt:176`, `A/settings/NetProxyStore.kt:81`, `A/settings/ProviderStore.kt:255`.
- **Evidence**:
  - Owner interface: ProviderStore, SandboxState, VoiceSettings.
  - Static `instance`: NetProxyStore, DecisionSettings, EnvVarStore, MiniApps.
  - Each new is one: FeatureFlags, SpeechSettings, VideoSettings, ImageModelSettings, DeviceImportStore. The notes for the last three settings have been written "two examples of set that do not see each other".
  - Direct forced transfer: 137 places in `as UltronProApp` in the whole app; 38 places in `ConversationStore.shared()`, coexisting with 14 places in `app.conversations`.
  - UltronProApp itself has a detour: `:118` uses `PhoneServices.of(this)`, `:521` uses `ProviderStore.get(this)`.
- **: Set a rule. Any memory is held by UltronProApp, which only searches; only read and writes are new allowed. First, the category "new at a time" is removed.
- **Same cause**: ARCH-8 and ARCH-9 are two specific instances under the same rule.
- **Risk**: Medium, no external behavior. **Confidence**: High.

### ARCH-8 scheduled storage is the only ledger not held by UltronProApp

- ** position **: `A/task/TriggerRuntime.kt:44-45,205-212,276-277`; `A/task/FileTriggerStore.kt:23-123`.
- **Evidence**`store(context)` Every call new `FileTriggerStore`(Reread 2 files, count) sha256Shit. `object` Level `@Synchronized` And static. `recovered` Mark maintained.`runStore` / `outbox` / `followUpQueue` Both. UltronProApp One (%)`UltronProApp.kt:268` The blogger says that the "same document cannot have two examples"`TriggerDefinition` Split into Main File plus `.conditions` sidecar♪ With ♪ hash and `previous` We're gonna have to go around every field that's added. 14 field.
- **Change**: UltronProApp holds a store and engine. The sidecar composite file is the second step (requires one-time migration).
- ** did not verify that **:sidecar was left for the "old version readable master file" and whether there are any backups to restore the old version.
- **Risk**: Medium, the second step is to change the format on the disk. **Confirmation**: The instance problem is high and the sidecar can be merged.

### ARCH-9 Two `RunStore` have the same name, and the running records are everywhere new

- **Location**: `A/record/RunStore.kt:44` (running record) and `C/run/RunStore` (running ledger, `UltronProApp.kt:269`); `RunStore(context)` total 13 Location: `UltronProApp.kt:171,294`, `A/ui/MainActivity.kt:965,972,981`, `A/task/RunPrepStages.kt:75`, `A/task/RunToolStage.kt:230`, `A/capsule/CapsuleController.kt:169`, etc.
- **Evidence**: The `dirStates` static table in companion allows multiple instances to share state; in UltronProApp, only fully qualified names can be used to distinguish two classes.
- **Change**: Record the name change (such as `RunRecordStore`), UltronProApp holds a copy.
- **RISK**: Small. **Confidence**: High.

### ARCH-10 backup and migration lists are manually maintained in five locations

- ** position **: `A/backup/BackupEngine.kt:145-165` (`ENCRYPTED_FILES`), `A/backup/BackupPrefs.kt:42`, `A/backup/PlainData.kt:25-41`, `app/src/main/res/xml/data_extraction_rules.xml` (the cloud backup and equipment migration is identical) and `backup_rules.xml`.
- **Evidence**: By traversing filesDir for ordinary files, new storage will not be leaked; however, every time an encrypted or plaintext migration is added, 3 to 5 places must be changed simultaneously, and the two xmls are not tested and verified.
- **Modified method**: A storage registration table (path, alias, whether it is secret, whether to enter system backup), each code table is derived from it, and a test verification xml is added. In collaboration with BUG-1.
- ** is offline with the document because **: `docs/dev/architecture.md` § 24 writes "Replay without personal help" and does not exist in `excludedDirs`.
- **Risk**: Medium, no external behavior. **Confidence**: High.

### ARCH-11 guard code and running status name are bare strings, and the mapping has drifted

- ** position **: `C/agent/StopRules.kt:49-57`, `C/agent/StuckAdvice.kt:26`, `C/action/ActionExecutor.kt:282,290`, `C/safety/guard/OperationGuards.kt:156-292`, `C/cap/sandbox/SandboxGuard.kt:64`, `A/task/ui/RunTimelineViewModel.kt:344-346`, `A/task/TaskRun.kt:493-495`.
- **EVIDENCE**: See BUG-2. In addition, `RunEvent.State` has 25 names, all of which are literals. `TaskRun` is coordinated by three string drivers such as `e.name == "reply_interrupted"`.
- **Modification**: The guard code is changed to an enumeration with a wire name, and `GuardVerdict.code` uses it; the State name used for control flow is a constant or subtype. The wire value remains unchanged.
- **RISK**: Medium. **Confidence**: High.

### ARCH-12 The “displayed task” model in the single-task era coexists with fetching tasks by dialogue

- ** position **: `A/task/TaskCenterState.kt:70-145`, `A/task/TaskRunState.kt:20-45,97`, `A/chat/ui/ChatActions.kt:20-45`, `A/UltronProApp.kt:580-603,616`.
- **Evidence**: 14 `Mirrored` streams are added with `shownLock` to copy the status of each Run to the global. In the global share, `state` / `takeoverStage` / `sharedFiles` / `audios` / `photos` / `videos` / `miniapps` / `endedRunId` / `activities` / `steers` / `shownTask` only has UltronProApp assembly ChatViewModel in one place, `frames` / `pipInput` / `pipSoundOn` Only MainActivity is reading. The same ChatViewModel also contains the `runState` / `runStage` / `runActivities` group of entries based on the conversation. Mutable streams such as `_runs` / `_state` of `TaskCenterState` are public.
- **: **: In two steps. First step, see CLEAN-9 (absolute action, small). Second step, ChatViewModel only uses screen-based conversations from `runs`, removing mirrors and `shownLock`.
- **Risk**: The second step is big and should be scheduled separately. **Confirmation**: Medium.

### ARCH-13 UltronProApp In addition to the container, it also contains business and assembly

- **Position**: `A/UltronProApp.kt:486-557` (workspace audio, video playback, reading, cover); `:565-724` (ChatViewModel has about 60 parameters, 160 lines of assembly, including front-end brain and title logic); `:757-855` (about 15 startup cleanups are launched once each).
- **Modification**: Media playback is moved to a class of chat or media; chat assembly is moved to the assembly function under `chat/`; cleanup is started to generate a list. Pure mobile.
- **RISK**: Small. **Confidence**: High.

### ARCH-14 AgentLoop is more than just scheduling

- ** position **: `C/agent/AgentLoop.kt:594-665` (`handleAnswer`), `:783-822` (`handleTool`).
- **Evidence**`emptyNudged` / `leakNudged` / `followUpNudged` / `resultReadNudged` / `languageNudged` / `gapsNudged` / `endQuestioned` / `changeWentThrough` / `paymentHandedOver` / `progressOnlyTurns>=3` The "not a reminder" status and order are in the loop.`TurnPolicy` Only spelling. Two other English reminders are written directly in the loop (in English).`:545``:644`I'm not leaving. `Feedback`
- **: A chain of "Classes before Answers" is produced, each level is in a single state and the cycle is only one-off; two inline reminders are moved into `feedback/loop.md`.
- **Risk**: Medium, sequence sensitive, relied on existing snapshot testing. **Confirmation**: Medium.

### There are two sets of implementations and two tag tables for ARCH-15 tool call leakage into text.

- **Location**: `C/model/LeakedToolMarkup.kt` (only called by `OpenAiCompatModel.kt:377,470,492`) and `C/agent/LeakedToolCall.kt:12-18` (called by `AgentLoop.kt:621`).
- **Evidence**: The former is restored or stripped according to DeepSeek DSML and Qwen `<tool_call>`; the latter is returned with another copy of `<|python_tag|>`, `[TOOL_CALLS]` and other tags. Only compatible interfaces can be restored.
- **: Combining an "outform" table (mark and select solver) on the model layer, adapter is processed in a uniform manner, not marking `ModelReply`, and recycles only read marks.
- **RISK**: Medium. Other interfaces will also start to be restored, which is a behavioral enhancement, **external behavior**, and the fourth batch will be released. **Confirmation**: Medium.

### ARCH-16 has two sets of multi-language mechanisms for copywriting to users.

- **Location**：`C/agent/StopSummary.kt:43-55,81-97,112-125,303 Rise`（`StopPhrases`) `C/agent/FailureCode.kt` + `FailureTexts`；`C/agent/AgentLoop.kt:851,854`。
- **Evidence**: Structure Document Writingcore Do not select languages for interfaces" , failed text by App Injecting. But... `StopSummary` Yes. core The list of phrases and phrases in the language of the `isZh` Branch, use `rolePrompt.replace("Example:\nIt's stopped...")` Replace the example in the hint by a Chinese text face (the text file is silent as soon as it is changed).`VERIFYING_NOTE = "Verifying results"`、`UNCONFIRMED_NOTE = "Not confirmed:"` Same.
- **Modification**: The phrase that stops the summary goes through the same injection port as `FailureTexts`; the example is made into the `{{example}}` placeholder in the prompt word. The copy remains the same.
- **RISK**: Medium. **Confidence**: High.

### The general interface of ARCH-17 real-time speech follows the volcano naming, and the OpenAI dialect is stuffed in the same class.

- **LOCATION**: `A/calls/VolcRealtimeClient.kt` (line 869, `openAi` appears 44 times); `CallVoiceProtocol` (`A/calls/CallVoiceProfiles.kt:18`) versus `RealtimeProtocol` (`A/voice/model/VoiceCatalog.kt:112`).
- **Evidence**: `VolcRealtimeEvent`, `VolcRealtimeCredentials`, and `VolcRealtimeException` are used as common types by 23 files including cascade, voicecall, and briefing; there are two copies of the protocol enumeration.
- **: The event, certificate, abnormal change to a neutral name and the addition of a protocol list; the frame resolution of OpenAI and the dispatch of a separate session to be decomposed into a simultaneous interface is achieved.
- **Risk**: Medium, pure refactoring, lots of testing. **Confidence**: High.

### ARCH-18, Voice-to-Speech mission, bypasses the unified real-time portal

- **Location**: `A/calls/briefing/VoiceBriefingController.kt:93,279`, `A/calls/ui/CallVoiceBriefingHost.kt:43`, `A/calls/briefing/AndroidVoiceBriefingAudio.kt:58-90`, compare `A/voicecall/VoiceCallAudio.kt:95-150`.
- **Evidence**: Briefing directly `VolcRealtimeClient(endpoint).connect` instead of `CallRealtimeProvider` / `RealtimeSelectionController`, so the standard engine (cascade) and directory credential resolution are not used. It also comes with a set of `AudioRecord`, focus and AEC, and `VoiceCallAudio` (taken from `PcmRecorder`).
- **Modification**: briefing is changed to `CallRealtimeSession`, and the audio is reused as `VoiceCallAudio`.
- **Risk**: Medium, the audio behavior of the handover task needs to be verified by a real machine. **Grasp**: Current situation is high.

### ARCH-19 3-Durect "Real Events Queue / Transfer / Tool" cycle

- **Location**: `A/calls/CallPcmBridge.kt:140-260`, `A/voicecall/VoiceCallSession.kt:381-465`, `A/calls/briefing/VoiceBriefingController.kt:165-200`.
- **Evidence**: Both helper text buffers with ceilings, breaks `queue.invalidate()`、`UserTranscript` It's... final / currentTurn "Choose."OpenAI It's... function_call Maybe before you write it. Hold it. 3 "Secs" only `VoiceCallSession.kt:382-400,590` Yes, the telephone side is a different logic to the same time-series issue.
- **: Draw a shared turn-state machine, with three side effects (goodbye, front gate, authorization); `HELD_CALL_MS`, such as waiting to sink to the session level by the time of the service provider.
- **RISK**: Medium. **Confirmation**: Medium.

### ARCH-20 video "Submit → Round → Results" has three sets; the out-of-text and video are two modes of registration

- **Location**: `C/model/AsyncVideoModel.kt:27` (new base class, used by 5 families), `C/model/OpenAiVideos.kt:170-254`, `C/model/ArkSeedanceModel.kt` (approx. :230); `A/settings/ImageModelSettings.kt:24-52,109-123`, `C/model/VendorImages.kt:32-45`, `C/model/VideoBackend.kt:28`.
- **Evidence**: One in each of the three places `transient()`、`MAX_POLL_ERRORS = 5` And the round of questions. The video is... core - Yes. `VideoBackend` registration form;the figure is app It's... `ImageProtocol` Sum of the number of names core It's... `ImageDialect` One by one, and then one by one. 4 Location `when(dialect)`，OpenAI / Gemini The ability to produce the drawings is still in the same place. app It's... `ImageModelSettings.capabilities()` Lee.
- **: The base category plus the optional "Cancel Job" "Dick with Accuracy" hooks, OpenAI and the Ark move up. The image is a `VideoBackend` registration form, which is used to synthesize two pieces.
- **RISK**: Medium, pure refactoring. **Confirmation**: Polling is high, and the picture is in the registration form.

### There are three representations for ARCH-21 account login.

- ** position **: `A/settings/ProviderConnections.kt:87`, `A/settings/ProviderTypes.kt:150`, `A/settings/ProviderServices.kt:330-335`, `A/settings/ui/models/ModelsAccounts.kt:62`, `A/settings/ui/models/ModelSetupSignInOps.kt:179`.
- **Evidence**: ChatGPT is `Kind.ChatGpt`, xAI is `Kind.Xai`, OpenRouter is `OpenAiCompat` plus `signIn="openrouter"`. `Kind` mixes protocols and login methods. There are 56 references to these two Kinds in the entire app. `tokensFor` / `accountTokensFor`, `signOutAccount` / `signOutOpenRouter` are paired in parallel.
- **Modified method**: Put an `auth` (ApiKey / some kind of account login) on `Provider`, `Kind` only represents the agreement, and the predicate is `provider.isAccountLogin`.
- **Risk**: High, requiring storage reading and writing. **Confirmation**: Medium. Put in the fourth batch.

### ARCH-22 Four sets of HTTP error mapping skeletons are the same, but the details are divergent

- **Location**: `C/model/ModelHttp.kt:31,125`, `C/model/AnthropicModel.kt:186`, `C/model/ResponsesModel.kt:249`.
- ** evidence: **: Gemini has a "long context" with a weaker set of judgements (`ModelHttp.kt:138`) that are not shared.
- **Revised method**: The public skeleton is added with the pre-hook of each protocol, and `saysContextTooLong` is used for long lengths.
- **Same cause**: The service provider error code mappings of `A/voice/vendors/VendorTts.kt:123,146` and `VendorStt.kt:117,182` on the voice side are duplicated. You can receive one mapping by vendor in `VendorHttp`.
- **RISK**: Small. **Confirmation**: Medium.

### ARCH-23 Write each of the seven single-file JSON storages once. There are three calibers for bad file processing.

- ** position **: `A/memory/EncryptedMemoryFile.kt`, `TaskMemoryFile.kt`, `FileProfileBackend.kt`; `A/proactive/TopicPoolFile.kt`, `ContactPoolFile.kt`, `DigestFile.kt`, `NoticeJournalFile.kt`; `A/knowledge/FileScreenMapStore.kt:26-29` (self-written tmp + `Files.move`, no use `AtomicFiles`).
- **Evidence**: TopicPoolFile and ContactPoolFile only differ in version number after removing their names; the two copies of memory are the same line by line. Bad file size: memory is saved according to the exception blacklist, proactive is according to the `StoreCodec` whitelist, digest is deleted directly, and Profile is thrown without processing. `EncryptedMemoryFile` now writes clear text and the name is obsolete.
- **Modified method**: Extract a `JsonFileStore<T>(file, cipher, serializer, version, onBroken)`, based on the `StoreCodec` caliber, seven places become declarations.
- **RISK**: Medium, memory/profile bad file behavior will be unified. **Confidence**: High.

### ARCH-24 One notification listener, two separately implemented ingestion paths

- **Location**: `A/proactive/NoticeListenerService.kt:46-50`, `A/proactive/NoticeMapper.kt:66-106`, `A/miniapp/NoticeFeedDispatcher.kt:100-108,258-279`.
- ** evidence **: Small application data sources themselves take titles and text from extras, weigh themselves (`SEEN_MAX`), cut themselves off and recognize themselves as "their own package" using `== packageName`; and voluntary use of `NoticeMapper` + `NoticeFilter.sanitize` to identify themselves as using a different conclusion on both sides of the `startsWith("com.wangzan101.ultronpro")` (.dev). The coordination of / untied at `ProactiveRuntime.kt:440-461`, `NoticeFeedListener`, `ListenerReconnect`.
- **Reform**: Listening service only once."sbn → Clean it up. NoticeRecordThe two consumers subscribe to the same one; "Whether or not to be connected" yields a single judgment.
- **RISK**: Medium. The text obtained by the small application will be cleaned and **external behavior** will be slightly affected. **Confirmation**: Medium.

### ARCH-25 read-only projection of mobile phone conversations has two sets of interfaces

- ** position **: `A/task/PhoneHistory.kt` (`/api/v1/history/conversations…`, CLI desktop page) compares `A/chat/RemoteConversationReader.kt` + `C/remote/CompanionApi.kt` (`/api/v1/conversations`, `/running`, relay page).
- **Evidence**: two sets of separate pages, cut-off, field names, and separate authorizations: the former looks at the "permissive to look at history" switch, the latter only looks at whether it's injected or not companion。`C/remote/RemoteEndpoints.kt:35` Comment Relaysnever local historyBut the relay passed. companion Read the conversation.`CompanionApi.kt:102-126` I've got a copy of it. `RemoteTaskApi` It's... `query` / `method` / `invalid` / Accept Verify.
- **Modified method**: Both routes are retained (the external protocol remains unchanged), and a reader and a set of truncation rules are synthesized underneath; the HTTP gadget mentions commonality; correct the comment.
- **Unverified**: Whether the difference between the two sets of authorizations is intentional.
- **RISK**: Medium. **Confirmation**: Medium.

### There are two ARCH-26 MCP client handshakes; `core/remote` and `core/mcp` depend on each other

- ** position **: `C/cap/mcp/McpHandshake.kt:25` compares `C/cap/mcp/HttpMcpClient.kt:181-330`; `PROTOCOL_VERSION = "2025-03-26"` writes once each of `HttpMcpClient.kt:165` and `StdioMcpClient.kt:111`. `C/remote/RemoteTaskApi.kt:28,39,93` relies on `mcp.PhoneTools` and `McpTaskTools.ToolError`; `C/mcp/McpTaskTools.kt` relies on `remote.RemoteTaskService`.
- **Modification**: `HttpMcpClient` also uses `mcpHandshake(request, notify)`, and the protocol version constant is placed in `McpProtocol.kt`. `PhoneTools`, `Tool`, `ToolError` are protocol independent, moved to `remote`, `mcp` only leaves JSON-RPC adaptation.
- **RISK**: Small to moderate. **Grasp**: Medium to high.

### ARCH-27 has two implementations of writing schedules, with inconsistent semantics.

- **Location**: `A/cap/phonedata/CalendarData.kt:75-126` (`save`); `A/cap/phone/a11y/CalendarBulkWriter.kt:19-78` (`insert`, `AndroidScreen.kt:319` called).
- ** evidence **: "Click calendar + group Events fields" are written over and over in both places. One of the full-day events is stored in `utcMidnight`, the other directly in `beginMs`. One of the selected calendars is returned to the unseeable calendar, and the other is only recognized.
- **Modified method**: Create a small module for writing schedules (select calendar, all-day rules, default duration), and share it with both parties. The cap directories do not reference each other and should be placed in a public location.
- **Risk**: Medium, the behavior of one of the paths will change after unification, **Slightly touch the external behavior** (correction direction). **Confidence**: High.

### ARCH-28 settings page automatic click: both Navigators each have the same set of tool functions

- **Location**: `A/cap/phone/setup/DeveloperOptionsNavigator.kt:210-307`; `WirelessPairingNavigator.kt:156-277`.
- ** evidence **: Find Settings Package, `Resources?.strings`, `findOffSwitch`, `findRow`, `matchesHeading`, `matches`, `runAction`, BLOW id Table, `systemPromptPackages` / `consentPackages`, each of which is written. There are three "Developer Options" headings (`DeveloperOptionsNavigator.kt:36`, `WirelessPairingNavigator.kt:35`, `DeveloperOptionsProfiles.kt:67`).
- **Modified method**: extract one `SettingsPageDriver` (find package, read resource string, find line/switch, detect pop-up window, scroll), the two Navigators only keep their own processes; one copy of the tag table is obtained. In partnership with PATCH-8.
- **RISK**: Small. **Confidence**: High.

### ARCH-29 Capability layer reversely depends on the interface and other business domains

- **Location**: `A/cap/phone/setup/PairingNotifier.kt:18-19`, `PairingCoordinator.kt:16-17` (depending on `settings.ui.PhoneSetupCopy`, `ui.MainActivity`); `A/cap/phone/a11y/ScreenAccessibility.kt:15,107` (directly calling `calls.onCallerLabelEvent`); `A/cap/sandbox/SandboxUsage.kt:3-4`, `WorkspaceKey.kt:3` (depends on `chat.*`).
- **Evidence**: `PackageDependencyTest` only concerns the core, and the App-side cap has no restrictions on references to UI, calls, and chat.
- **Modification**: The copywriting object is moved out of `settings/ui`; accessibility events are changed to subscription distribution, and calls are registered by themselves.
- **RISK**: Small. **Confidence**: High.

### ARCH-30 The channel fallback order of touch and input can be customized everywhere.

- **Location**: `A/cap/phone/a11y/TouchInjector.kt:73-93`; `TextInput.kt:52-260`.
- **Evidence**: `touch` is an accessibility gesture → Assistant injects point by point (when only rhythm is present) → `injectTap`. When `drag` is rhythmic, the assistant is used first and then barrier-free. When there is no rhythm, only barrier-free is used. The text input has five channels, and the channel changing conditions are scattered in the if of `typeField` / `typeAt` / `typeUnseen`.
- **: Make a chart of the "Whether or not the channel + is sure to be sent out to change the route" in order. Only structure is done and no behaviour is changed.
- **Risk**: Medium, easy to behave like real machine. **Confirmation**: Medium (the text input part has not been read line by line).

### ARCH-31 A batch of abstractions in the export contract that no one reads; duplication of Markdown and HTML backends

- **Location**: `C/export/ExportContracts.kt:26-65`, `C/export/ExportBackend.kt:42-61`; `C/export/markdown/MarkdownExportBackend.kt:61-71,170`, `A/export/html/HtmlExportBackend.kt:191-199`.
- **Evidence**: 11 values for `ExportCapability` are declared by three backends, and `descriptor.capabilities` is not read anywhere. The three calls to `ExportPresentation` (theme/pageSize/imageQuality) all pass default values, which are not read by the backend. `presentationKeys`, `maxBlocksPerVolume`, `nameKey`, `defaultKind`, `includeSystemPrompt` are only declared in the entire warehouse. Warning code → Copy one copy each of the `when` (5 character string codes) and the time format of the copywriting.
- ** to **: Delete unreadable fields, Registry is returned to the Format & Backend map; `ExportWarning.code` is re-opened, `ExportLabels.line(warning)` is shared with core in time format.
- **RISK**: Small. **Confidence**: High.

### ARCH-32 PCM Gadget Scattered

- **Position**: WAV first 4 places (`A/voice/Pcm16.kt:55`, `C/model/TtsModel.kt:116`, `A/calls/CallRecorder.kt:276`, `A/cap/phone/shell/ShellSystemAudio.kt:111`); WAV decoding 2 at (`Wav.decode`, `Pcm16.parseWav`); RMS 4 places and different full scales (`Pcm16.kt:47` except 32768, `PcmRecorder.kt:104` apart from 8000, `VoiceCallSession.kt:551,558`); resampling 2 at (`Pcm16.resample`, `A/calls/OpenAiCallProtocol.kt:163`); at clause 2 (`A/media/ReadAloud.kt:81`, `A/calls/cascade/SentenceSplitter.kt`).
- **Modification**: unified to `Pcm16` (can be sunk into core). The volume scale is not unified first. Unification will affect the look and feel of the waveform.
- **RISK**: Small. **Confidence**: High.

### ARCH-33 `FeatureFlags` does not live up to its name

- **Location**: `A/settings/FeatureFlags.kt:125-129,138-304`.
- **Evidence**: The same paragraph `callbackFlow { OnSharedPreferenceChangeListener… }` has been written 9 times, and the `booleanChanges` helper already exists. `setAppPaceOverrides` manually spells JSON, but uses kotlinx to read it. The class contains themes, skins, logos, and capsule positions; the `feature_flags` prefs file is also shared by VoiceSettings, SpeechSettings, ImageModelSettings, and VideoSettings.
- **Modified method**: Extract a generic `changes(keys, read)`; split the appearance and capsule into one class each, and the prefs file name remains unchanged. In partnership with CLEAN-7.
- **RISK**: Small. **Confidence**: High.

### ARCH-34 `assistant/` and `assist/` are the same function split into two packages

- **Location**: `A/assist/` (4 system components, line 87); `A/assistant/` (session, panel, role).
- ** evidence **: Both packages belong to the "default digital assistant" and have nothing to do with retired personal helpers.
- **Modification**: You can stay still. To merge, merge it into a package and keep the `assist/` component class name. Low priority.
- **RISK**: Small. **Confidence**: High.

## 4. Code cleaning (CLEAN)

### CLEAN-1 Actively learn the entire set of management operations left after the interface is removed

- **Location**:
  - `A/proactive/LearnTopicOps.kt:21`（`deleteTopic`）、`:50`（`mergeTopic`）、`:129`（`deleteSensitive`）、`:132`（`clearApp`）、`:135`（`deleteContact`）、`:148-158`（`setContactRelation`、`allowDeletedTopics`、`allowDeletedContacts`）
  - `A/proactive/LearnDigestOps.kt:126`（`deleteNote`）、`:189`（`digestToday`）、`:198`（`deleteDay`）、`:282,294`（`digestWeek`、`digestMonth`）、`:307`（`deleteSpan`）
  - `A/proactive/LearnJournalOps.kt:127`（`rawFor`）
  - `A/proactive/LearnRunner.kt:120-144` (`digestDays` / `Weeks` / `Months` / `Removed` / `RemovedDays` / `topicsBlocked` / `digestNotes` seven StateFlows)
  - `ContactIdStrategy.Key` of `C/proactive/TopicPool.kt:363` (`mergeCandidates`), `C/proactive/ContactIdentity.kt`
- ** evidence **: main does not have a caller, only `LearnRunnerTest.kt` (3384 line, quoted about 80-130). The "ULTRON-PRO knows what" page is on the KK8KT line, and the architecture document §21 writes about the subject, contacts, and generalizations are not on the interface.
- **Same cause**: `sensitive = { false }` of `A/proactive/ProactiveRuntime.kt:133` and `digest = { true }` of `:136` are hard-coded, so the entire branch of `allowSensitive` / `includeSensitive` / `PURGE_SENSITIVE` can never be reached.
- ** is changed to **: delete the callless operation and matching tests; remove the parameters from the sensitive switch and write dead by "do not do"
- **Unverified**: After deletion, what marks are left in `purge` / `LearnPurges` that really have their origins.
- **Risk**: Medium (large quantity), no behavior involved. **Confidence**: High. **The maintainer needs to confirm that he will no longer make this interface**.

### CLEAN-2 Final check that the entire path is not reachable in the product

- **Location**: `C/safety/verify/Verifier.kt` (317 line), `C/agent/AnswerReview.kt:59-85`, `C/agent/AgentLoopFinish.kt:105-119`, `TurnPolicy.unconfirmed`, `core/src/main/resources/prompts/roles/verifier.md`, `RunEvent.Verifier` / `AnswerCheck` / `Unconfirmed`.
- **Evidence** (reviewed): `A/task/RunAgentStage.kt:113` and `A/task/RunToolStage.kt:127` are hardcoded `reviewFinalAnswer = false`; `Verifier(` has no construct in the main code; the default value of `C/agent/AgentLoop.kt:177` is true, the test defaults to a path that the product does not have.
- **Reserved**: `Grounding.check` is still used by `C/eval/Checks.kt`; `EvidenceLedger` is still used; deserialization of event types in old records must be retained.
- **Modification**: Choose one of the two. If you don’t plan to open it again, delete the Verifier, review branches and related reminders, leaving only `sourcesOnly` and Grounding; if you want to keep them, change the default value of core to false.
- ** risk **: in, the deleted quantity is large but the product is not the same. ** captures **: high. ** requires maintainer board **.

### CLEAN-3 The entire task-level Token budget chain cannot be reached in production

- ** position **: `C/run/RunContracts.kt:26`, `C/model/usage/RunUsageTally.kt:17,48`, `C/model/ModelError.kt:15`, `C/agent/StopRules.kt:42`, `C/agent/ModelCaller.kt:153,245`, `C/agent/AgentLoop.kt:271`, `C/model/usage/TokenBudgetLimits.kt`.
- ** evidence ** (reviewed): There is no place in the main code that gives a non-empty value to `RunSpec.tokenBudget`; `docs/dev/ui.md:198` states "task no budget". `A/settings/FeatureFlags.kt:82` is constant, `FeatureFlagsTokenBudgetTest` only measures this constant.
- **Reserved**: `TaskStarted.tokenBudget` reads the field of the old record; the daily budget of the active ability (`ProactiveBudget`) is still in use, do not delete it by mistake.
- **Change**: Removed to `RunUsageTally` and only care about the cost.
- **Risk**: Medium, the agent package needs to be modified and the behavior will not change. **Confidence**: High.

### CLEAN-4 The channel selection of the built-in mobile assistant has been retired, but the branch is still there

- **Location**: `A/cap/phone/setup/BuiltinShellManager.kt:81-89,134,235-242,429`; `C/device/shell/BuiltinShellEngine.kt:145-418` About 15 `ShellTransport.Shizuku` / `WirelessDebugging` branches and `selectTransport`(:282); `C/device/shell/BuiltinShell.kt:136-139`; `A/cap/phone/setup/BuiltinShellRecovery.kt:181`; `A/settings/Prerequisites.kt:47`.
- ** evidence **: The `transport()` permanently returns to `Auto` in production (note "Select no more"); `selectTransport` only has test calls; `_transport` flow is always Auto; `KEY_TRANSPORT` only does not read. Select interfaces are removed at `954babb5d`.
- **Modification**: Delete the selection semantics of the enumeration, leaving only one Auto logic in the engine (Shizuku ready priority → root → wireless debugging), together with the prefs key and corresponding tests.
- **Risk**: Medium (many engine branches), no external behavior. **Confidence**: High.

### CLEAN-5 Undoing the match without the production entrance

- ** position **: `C/device/shell/BuiltinShellEngine.kt:680` (`unpair`); `C/device/shell/BuiltinShell.kt:152`; `C/device/shell/RecoveryPermissions.kt:201` (`revokeAll`); `docs/dev/capabilities.md:79,96,107`.
- ** evidence **: `unpair` is defined in the main code only; `revokeAll` only has a test call, which is removed from `94a0e1cc8`. The document still writes "Six pairs to recover several of the valid ones."
- **Modified method**: Delete these two method, test and document paragraphs if it is confirmed that it is intentionally offline. If the entrance is lost, it is a function return and will be handled separately, not in this round.
- **RISK**: Small. **Confidence**: High. **Confirmation required from maintainer**.

### CLEAN-6 core only has the entire block used for testing.

| Location | Annotations |
|---|---|
| `C/model/CircuitBreaker.kt` (approximately 145 row) | `CircuitBreaker.shared` is not picked up, only `KeyPoolManagerTest:225-263` is measuring (revised) |
| `C/model/KeyPoolManager.kt:207,217,229` | `hasAvailableKey`、`allKeys`、`activeKeyCount` |
| `C/learn/replay/RouteShare.kt`(115 row), `RouteImport.kt`(85 row) | Route export import, no entry on the app side, corresponding `strings_routes_share.xml` is empty |
| `C/mcp/McpServer.kt:81` `class McpServer` | The note says "this is the transmission pillar" and only `McpServerTest` |
| `C/mcp/McpTaskTools.kt:270-280` | `DEFAULT_WAIT_S` et al., `newConversation`2KT `isConversation`, `(tasks, pollMs, device)` subtectonic functions |
| `C/run/ChildRuns.kt:28` `MemoryChildRunStore` | Test double on main, move to testFixtures |
| `C/screen/map/ScreenNode.kt:54` `ScreenNodeCodec` | |
| `C/screen/uistate/Interfaces.kt:346` `actionAfter` | |
| `C/cap/sandbox/Sha256.kt` | Only `Sha256Test` for the entire file |
| `C/agent/StopRules.kt:63` `userReason` | |
| `C/trigger/ExecutionWindow.kt:71` `isWithinExecutionWindow` | |
| `C/run/Outbox.kt:67` `pendingRecovery` | |
| `C/agent/ContextBuilder.kt:27` `clipKnowledge` | |
| `C/learn/knowledge/KnowledgeStore.kt:64` `packageFor` | |
| `C/miniapp/ComponentLib.kt` | They're only tested to check the skills, and they're left to see if they're intentional |

Check that the function is not pre-set for the upcoming function. The main code for the `C/eval/` package (1278 line) is not import, but the androidTest evaluation tracker is in use, normal, non-moveable.

- **RISK**: Small. **Confidence**: High.

### CLEAN-7 Hard-coded switches and dead branches

The `A/settings/FeatureFlags.kt:51-99` function is constant (reviewed):

| Switch | Value | Call points and links |
|---|---|---|
| `animationsOffInTasks()` | Constant false | `A/task/RunPhoneStage.kt:150` never executes; along with the "Close" side of `A/task/AnimationHold.kt` and `TaskRecovery.holdAnimations` (`A/task/TaskRecovery.kt:211`) leave a copy on the "Recovery" side to prevent the previous version of the mobile phone that turned off the animation from being returned |
| `triggerRunMinutes()` | Constant null | `withTimeout` branch and file case for `task_trigger_time_limit` is dead |
| `taskStepLimit()` | Constant null | `A/task/RunPrepStages.kt:215` |
| `keepScreenOn()` | Constant true | `A/task/TaskRun.kt:791` branch of else |
| `muteTarget()` | Constant true | `A/task/PhoneRuntime.kt:286` |
| `pipOperate()` | Constant true | `A/ui/MainActivity.kt:789` |
| `parallelMax()`、`sandboxBudgetMinutes()`、`attachmentMaxMb()`、`workspaceMaxGb()`、`proactiveDailyTokenBudget()` | Constant | Move to the respective module equivalent constant; `workspaceMaxGb()` is only used by `workspaceMaxBytes()` with the same file and dropped |

- **Same Cause**:
  - `persona()` (`FeatureFlags.kt:222-227`): `setPersona` is only called in tests and cannot be turned off anywhere in production. Only old installations that have been manually closed before will read false. Before deleting, you must first decide what to do with these users.
  - `SPEED_UPGRADES` v2 to v5 (`FeatureFlags.kt:375-383`) have been completely covered by v6 (v6 sets all six items to true, and the upgrade to be done is to fold at once), leaving only v6.
  - The setting items described in `openspec/changes/feat-774-sandbox-budget-setting` and `feat-774-sandbox-storage-settings` are now hard-coded, and the content is inconsistent with the current situation.
  - `FeatureFlagsFixedDefaultsTest` and `FeatureFlagsTokenBudgetTest` specifically nail these constants and process them synchronously.
- ** does not count as dead switch **: `SpeedFlags` items are used for comparison with the Quester; the `deepLinks` default, debugging only, is open, consistent with the decision to "relay deep chains."
- **Modification**: Delete accessors and dead branches.
- **RISK**: Small. **Confidence**: High.

### CLEAN-8 `repeating_action` The guard has no sender, and there is still a circle around it.

- ** position **: `C/safety/guard/OperationGuards.kt:290,302-303` (`GuardScope.loop` / `loopWarnedAt`), `C/safety/guard/GuardRules.kt:35` (`repeatLadder`), `C/agent/StopRules.kt:51`, `C/agent/FailureCode.kt:99,184`, `core/src/main/resources/prompts/feedback/tools.md:42`, `A/task/TaskFailureCopy.kt:77`, `A/task/ui/RunTimelineViewModel.kt:344`.
- ** evidence ** (referred): There is no `verdict("repeating_action"…)` in the warehouse. `repeatLadder` only `GuardRulesTest` is in use, `loopWarnedAt` is not reading or writing. The architecture document § 3 also says "Repeat the same action" will stop.
- **Modification**: Delete the entire entry and change the document; if there is this code in the old running record, the translation of the details page can be retained. If the sender was deleted by mistake, that is another matter. Check the git log first to confirm. In partnership with ARCH-11.
- **RISK**: Small. **Confidence**: High.

### CLEAN-9 Ten parameterless methods of `TaskActions`

- **LOCATION**: Implementation of `A/chat/ui/ChatActions.kt:20-45`; `A/UltronProApp.kt:580-603`.
- **Evidence**: `cancel()` / `resume()` / `takeOver()` / `handBack()` / `finishedMyself()` / `skip()` / `answer()` / `approve()` / `approveForTask()` / `decline()` are abstract methods of the interface, and the `xxxIn(conversationId)` version falls back to them by default. `A/chat/ui/ChatSendOps.kt:556-584` uses `xxxIn`, and the no-parameter version only leaves the interface default fallback, the implementation of UltronProApp and the test dummy object.
- **Modification**: Change `xxxIn` to an abstract method, delete the no-parameter version; change the fake test object accordingly. This is the first step for ARCH-12.
- **RISK**: Small. **Confidence**: High.

### Residues of CLEAN-10 speech pack "Importing / Copy Downloading Address From File"

- ** position **: `A/voice/ondevice/VoicePackInstaller.kt:67-80,111,172-199,221-309` (`ImportInput`, `ImportResult`, `import`, `importInto`, `isZip`, `downloadUrls`); `docs/dev/voice-input.md:104,113`.
- **Evidence**: The interface and `VoicePackOps` were removed in `72ca48545`, now only `VoicePackInstallerTest` is tuned.
- **Modification**: Delete together with test and documentation paragraphs; if `packFileName` is only imported, delete it too.
- **Unverified**: The `AudioCapability(saveEnabled, askBeforeSave)` parameter of core is still there. It needs to be confirmed whether the passed value is a constant.
- **RISK**: Small. **Confidence**: High.

### CLEAN-11 page "Supreme service" only reads and deletes

- **Location**: `A/settings/ImageModelSettings.kt:96`, `A/settings/ui/models/ImageModelScreen.kt:73,75`.
- **Evidence**: `ImageModelSettings.addService` is not called in the main code, only `ImageModelSettingsTest` and `MediaServiceScreenTest:90` are used. The `addService` of the video can be used flexibly (`VideoModelScreen.kt:193`), do not delete it by mistake.
- **Modification**: Delete `addService` and corresponding tests, and retain the reading and deletion of old data.
- **RISK**: Small. **Confidence**: High.

### CLEAN-12 `files/personal/` user notes is a dead path

- ** position **: `A/task/RunPrepStages.kt:56-57`; `C/learn/knowledge/KnowledgeStore.kt:139`; `A/chat/PersonalHistoryImport.kt:23-32`.
- **Evidence**: `files/personal/{apps,sites}` is read every time the task is started, but there is no writing method in the entire warehouse; `PersonalHistoryImport` will also recursively delete the entire `files/personal/` every time it is started.
- **Modification**: Delete the `userNotes` section of `loadNotes` and `KnowledgeStore`. `PersonalHistoryImport` itself was a migration added in 12-11 and is retained.
- **RISK**: Small. **Confidence**: High.

### CLEAN-13 Scattered dead code

**No one uses it for production or testing:**

| Location | Statement |
|---|---|
| `A/calls/ui/CallVoiceSetup.kt:294` | `callAudioSummary` |
| `A/calls/CallRuntime.kt:305` | `callVoiceFollows` |
| `A/voice/ui/VoiceSetup.kt:338` | `voiceServiceCount` |
| `A/ui/components/Rows.kt:583` | `PickRow`♪ Only left `LiveSpeechSetup.kt:149` It's... KDoc (Refer to) |
| `A/memory/ui/MemoryScreen.kt:214` | `private SwitchRow` |
| `A/capsule/region/RegionRedaction.kt:112` | `mosaicBlock` (old rectangle Marseille, replaced by a pen version) |
| `A/capsule/region/RegionGeometry.kt:24,53-54` | `intersects`、`contentW`、`contentH` |
| `A/capsule/region/RegionCaptureOverlay.kt:108` | `textPlace` |
| `A/assistant/AssistantRole.kt:28` | `shellReady` |
| `A/settings/ui/StatusCopy.kt:74` | `accessibilityValue` |
| `A/cap/phone/a11y/OverlayHost.kt:478` | `hiddenWhile` (two KDocs still quoted) |
| `A/terminal/TerminalSession.kt:91` | `echoInput = false` |
| `C/action/Origin.kt:111` | `typealias Invoker = Origin` |
| `C/learn/skills/SkillFetch.kt:52` | `latestCommit` |
| `C/cap/discord/DiscordApi.kt:167` | `createDm` |

**Only the test is in use (app):**

| Location | Statement |
|---|---|
| `A/settings/ProviderRoleOps.kt:107` | `setMainFallback` (note "Keeping Old Method Signs Fully Compatible", quoted in 27 in test, modified to the Universal Function) |
| `A/settings/ProviderModelFactory.kt:227` | `modelForConfig` |
| `A/settings/ProviderTypes.kt:163` | `MAX_MAIN_FALLBACKS` |
| `A/settings/ModelOptions.kt:28` | `canSee` |
| `A/capsule/region/RegionRedaction.kt:122,370` | `mosaicPixels`、`cropPixels` |
| `A/voice/model/LegacyVoiceMigration.kt:253` | `toLegacySelection` |
| `A/calls/RealtimeSelectionController.kt:123-127` | `isAudioVerified`、`markAudioVerified` |
| `A/voice/ui/VoiceCatalogViewModel.kt:181,214` | `updateEndpoint`、`probeAsync` |
| `A/task/ui/TaskReportScreen.kt:35` | `TaskReportEntries` |
| `A/chat/ui/ChatEvidence.kt:24` | `evidenceSource` |
| `A/memory/MemoryRuntime.kt:117` | `wipeAll` |
| `A/cap/phone/setup/ShizukuController.kt:223` | `stopHelperAsync` |
| `A/cap/sandbox/RootfsInstaller.kt:168` | `clearWorkspaces` |
| `A/cap/web/WebTabPool.kt:266` | `clearSiteData` (androidTest only) |

** has no documented constants: **K2KT (`KEY_SAVED`, `KEY_NONE`, `NEW_KEY_HINT`, `SPEECH_LABEL`, `IMAGE_LABEL`), `A/settings/ui/models/ModelSetupScreen.kt:683` (`KEY_HINT`), `A/capsule/CapsuleContent.kt:105` (`CapsuleCopy.TALK`), `A/capsule/ui/CapsuleSettingsScreen.kt:50-56` (`SUBTITLE`, `IDLE_OPACITY_DETAIL`, `CARD_SIZE_DETAIL`). These constants are also cited as a string that is unused and investigated.

**Minor issues:**

- `A/settings/ui/models/ModelSetupForm.kt:107`：`if (!f.urlEditable) 0.dp else 0.dp`。
- The following is not a statement: `A/UltronProApp.kt:412,444,451` (`:451` is a "long-term personal session" left by personal assistants), `A/settings/ProviderServices.kt:225`.
- The "microlink" comment for `A/UltronProApp.kt:822` is already generic `channels`.
- 6 places `@Suppress("UNUSED_PARAMETER")`: `A/settings/ProviderServices.kt:116,123` (`source`), `VoiceCallFeed.kt:62`, `Surfaces.kt:282` (`icon`), `MiniAppIndex.kt:36` (`bound`), `ToolDispatcher.kt:234`.
- `C/proactive/ContactIdentity.kt:12`: Comment label "No more" fields.
- The four channel runtimes retain the useless imports before extracting the base class: `channelTaskGateway`, `startChannelService`, `MemoryOwnerIdentity`, `MutableStateFlow`. All four of them only appear in the import line; `ChannelNetworkWatch`, three, and `kotlin.math.min` are the same. Location: `A/telegram/TelegramRuntime.kt:3-40`, `A/discord/DiscordRuntime.kt`, `A/slack/SlackRuntime.kt`, `A/wechat/WechatRuntime.kt`.
- All four companies write `remoteUnlock = true`, and the switch in `A/channel/RemoteChannels.kt:20,66` has no distinguishing effect.
- `ERR_PERMISSIONS` around `A/plugin/PluginManifest.kt:71` is not generated anywhere and is only matched in `A/plugin/ui/PluginsScreen.kt:248`.
- `A/cap/sandbox/SkillsSync.kt:62-63`: Clear migration lines for old `skills.sha256` flags.

**Determined by the maintainer:** `A/cap/phone/shell/CallAudioPreflight.kt:14` is the app_process manual diagnosis entry of `@Keep`, which is not called anywhere in the entire warehouse (including documentation and CLI).

**Not dead code, don’t delete:** `A/shell/ScreenInspectMain.kt` is started by `companions/ultronpro/scripts/ultronpro_cli.py` according to the class name string; `NioFdSys` comments indicate that it is only for JVM testing; `SANDBOX_PACKAGES` is read by `tools/sandbox/build-runtime.py`.

- **RISK**: Small. **Confidence**: High.

### CLEAN-14 Unreferenced strings and empty files

- **23 unquoted keys** (along with 12 translations and about 300 lines):
  - `personal_replay_close / empty / live / live_screen / loading / pause / play / recorded_screen / return_live / title` (starting from `strings.xml:151`, personal assistant missed deletion when `292839981` goes offline)
  - `appaccess_allowed`、`desk_card_steps`、`device_access_save`、`mcp_request_received`、`memory_fact`、`model_reasoning_inherit`、`no_thanks`、`notice_hint_open`、`settings_saved_data`、`settings_status`、`skin_pick`、`vendor_signin_sub`、`voice_hub_services_sub`
- **39 empty string files**: `strings_phonedata.xml`, `strings_routes_share.xml`, `strings_workflows.xml` not a single entry, 3 for each of the 13 language directories.
- ** states that **: `tools/i18n/translations.py check` ensures that all languages are aligned to the default language, without checking that "the code is in the default language and is not used."
- **: Delete key and empty files and remove `python3 tools/i18n/translations.py check`. Consider adding a "no-quoted key" check to this script to prevent its accumulation.
- **RISK**: None. **Confidence**: High.

### CLEAN-15 `lint-baseline.xml` expired

- **Location**: `app/lint-baseline.xml`, 381 entries in total.
- **Evidence**: 4 points to deleted files (`proactive/ProactiveLearnScreen.kt` ×2, `strings_checklists.xml`, `strings_pause.xml`); 16 points to personal worktree paths (`:1189` Starting from `$HOME/coding-projects/ULTRON-PRO/.claude/worktrees/agent-a3702b…`); `:139,150` retains entries for deleted code; `mcp_servers_help` is now referenced in 3 UnusedResources.
- **Modification**: Regenerate the baseline after completing CLEAN-14.
- **RISK**: None. **Confidence**: High.

### Private traces in CLEAN-16 documents

Not in the code, in the document and the test:

| Location | Contents |
|---|---|
| `docs/design/plans/2026-11-22-voice-model-integration.md:15` | `.claude/worktrees/…` path in the home directory of the individual |
| Ibid. `:561` | Tester adb serial number (twice occurrence) |
| `docs/design/plans/2026-11-23-front-desk-handoff.md:7,36,77,79` | Personal home directory, cache path for `.claude` plugin, memory directory path; whole hand-over to agent |
| `docs/design/plans/2026-11-25-*.md` for 6 | The `Co-authored-by` line contains mailboxes of an external contributor to 4 (approximately 13 rows) |
| `app/src/test/java/com/wangzan101/ultronpro/settings/ui/models/ModelSetupViewModelTest.kt:320,418` | `192.168.2.231:8091`, like a real LAN machine, for example |
| `app/lint-baseline.xml:1189` Lift | See CLEAN-15 |

Not a problem:`C/model/oauth/XaiAuth.kt:173` It's... xAI OAuth client id Open client id；`res/drawable-nodpi/wechat_qr.jpg` It's a 2-D code for the page;`app/signing/ultronpro.lineage` It is a signature that is intentionally tracked, and does not contain a private key.

- **RISK**: None. **Confidence**: High.

### CLEAN-17 Big files and media no one cites

- `docs/media`: 108 files 23.6MB, 12 of which are not referenced by any .md / .html / .kt, total 13.8MB: `wechat-group.gif`, `xhs-summary.gif`, `amazon-cart.gif`, `boss-greet.gif`, `google-flights.gif`, `hacker-news.gif`, `wechat-send-side.gif`, `conversation-usage.png`, `food-order.jpg`, `job-greet.jpg`, `music-vip.jpg`, `star-banner-v2.png`. **Only the references within the repository were checked**. If external issues or release notes are referenced using raw links, they will be broken if deleted.
- `docs/design/prototypes`: 111 files 18.4MB. `2026-11-25-empty-chat-greeting.html` is 11MB (with embedded pictures); `2026-11-25-empty-chat-ideas.html` 1.4MB, `2026-12-12-visual-pass.html` 1.1MB, `readme-draft/hero/hero.mp4` 1.7MB. 100 out of 107 are not referenced anywhere except readme-draft.
- `openspec/changes/fix-workspace-ref-percent-decode/evidence/*.png` Two files totaling 1.2MB.
- The source code of `libultronrun.so` under `app/src/main/jniLibs` is in `app/src/main/cpp/ultronrun/ultronrun.c`, but there is no NDK build in gradle, so it is compiled and submitted manually. Only registration, this rotation is not recommended.
- `.git` is 372MB after packaging, mainly from `rootfs.tar.xz` (57.8MB, 6 historical versions) and `sherpa-onnx-2.0.3-static.aar` (38.1MB). Losing weight requires rewriting history, so this rotation is not recommended.
- **It needs to be determined by the maintainer**: which ones to delete and how many prototypes to keep.

### CLEAN-18 Outdated Documentation

- **`docs/dev` Lower primary nature text** (To be included in `docs/dev/README.md` sum `.en.md` index):
  - `triage-2026-11-18.md` (line 222, triage snapshot of 95 open issues at that time)
  - `triage-2026-11-29.md` (72 lines, based on v0.1.51)
  - `miniapps-acceptance-2026-12-01.md` (line 241)
  - `remote-device-access-check.md` (line 55, a verification record in 10-31 and 0.1.16)
  - `flashphone-v1.1.6-v1.1.12.md` (97 lines, one-time porting record of PR #670; the file name is written to v1.1.12, the content is written to v1.1.13, the porting of v1.1.14–16 is only recorded in `licenses/THIRD_PARTY_NOTICES.md:16-38`)
  - ** is not moving, but **: `chatgpt-signin-check.md` is a `core/src/chatgptCheck` usage note, which is quoted by `core/build.gradle.kts`.
- **`docs/design/plans`**: 27 in 29 copies are not linked anywhere and are all completed functions; total 1000 has more than `- [ ]` without a tick. `docs/design/acceptance` 3, `specs`KKK10KT is the same.
- **DEFAULT REFERENCE**:
  - `docs/dev/architecture.md:648`: `ModelSetupViewModel.PROBE_CANDIDATES` and `ModelSetupUi.probeBeforePick` are no longer in the code.
  - `docs/dev/architecture.md:675`: `ChatTokens.cost`, object is now called `ChatTokensCopy`.
  - `docs/dev/persona.md:111`: `RunSpec.disabledCapabilities`, no longer exists.
  - `docs/dev/architecture.md` § 3 also writes "Repeat the same move" and stops (see CLEAN-8); § 24 writes "Relay without personal help" (see ARCH-10).
  - `docs/dev/voice-input.md:22` also uses the "stream-reading switch" old model description; `:104,113` see CLEAN-10.
  - `docs/dev/capabilities.md:79,96,107` See CLEAN-5.
- The ** plugin example stops at "P1a Only Skills" **: `plugins/examples/README.md:8,35,39`, `plugins/examples/com.example.feishu/README.md:5`, `A/plugin/PluginManifest.kt:8,27` (note). Official `plugins/ultronpro.translate/manifest.json` has been taken with `tools` and `run-scripts`; README also writes "Waiting for PR #160 to be joined", while `companions/ultronpro-feishu` is already in the warehouse; for example, `manifest.full.json`'s script is `send.py`, which will be rejected by the current `script_not_sh` rule.
- ** by **: `licenses/THIRD_PARTY_NOTICES.md:39` writes "Real Voice Volcanic Engine" and now there are OpenAI and cascade. The code contains an annotation for the upstream version of 3: `A/calls/CallStandbyRecoveryJob.kt:17`, `CallStandbyService.kt:153`, `CallStateOps.kt:155`.
- **RISK**: None. **Confidence**: High. **Whether one-time documents and plans should be deleted or archived is decided by the maintainer**.

### CLEAN-19 openspec is not archived

`openspec/changes/`'s 15 directories, without `archive/`, are all entered by the same `7ff1703f6` (11-25) submission.

| Change | Status | Basis |
|---|---|---|
| computer-link-port | Other Organiser | `A/mcp/McpRuntime.kt:132` `setPort` |
| feat-574-per-app-pace | Other Organiser | `493fa7967` (#673) |
| feat-774-sandbox-budget-setting | We're in. We're dead | `6789ff59c` (#780); see CLEAN-7 |
| feat-774-sandbox-storage-settings | We're in. We're dead | `148078c90` (#797); see CLEAN-7 |
| feat-do-each-loop | Other Organiser | `f82f3fd82`、`40f8aa832` |
| fix-314-cli-version-mismatch-errors | Other Organiser | `eea52de1e` (#707) |
| fix-323-capsule-open-stall | Other Organiser | `594856a98` (#621); two real machine claims the mission is still "blocked" |
| fix-361-user-ca-trust | Other Organiser | `0745d7afd`; `network_security_config.xml` already contains `src="user"` |
| fix-589-pip-sound-toggle | Other Organiser | `143e65765` |
| fix-638-locked-pause-stuck | Other Organiser | `8c07c5540` |
| fix-ja-step-reason-hidden | Other Organiser | `d34b9f702` (#771) |
| fix-keypool-auth-exhaustion | Other Organiser | `C/model/KeyPoolManager.kt`, follow up with `952db7f0f` etc |
| fix-voicecall-feed-step-loss | Other Organiser | `adf9c5a9e` |
| fix-workspace-ref-percent-decode | Other Organiser | `55849966b` |
| feat-screen-map | Some of them are in.**Not verified** | Task 1–6、8、9 (a) Codes and submissions are available;Task 7 Back to play the drawings.Task 10 merge gate No one's checking it out. |

- **Modification**: The first 14 archives; Task 7 and Task 10 of feat-screen-map are confirmed separately.
- **Grasp**: High (screen-map medium).

### CLEAN-20 log two paths

- **Evidence**: There are 41 naked `Log.*` and 41 `UltronProLog.*` in the App main body; the naked ones are concentrated in the core of the task: 8 `A/task/TriggerRuntime.kt`, 4 `RemoteTaskHub.kt`, 4 `PhoneRuntime.kt` and 3 `TaskRun.kt`. These warnings cannot be entered into the diagnostic package.
- **Modification**: w and e are replaced by `UltronProLog`.
- **RISK**: Small. **Confidence**: High.

### CLEAN-21 test stays in old package location

- **Evidence**: 20 out of 22 in `app/src/test/.../ui/`, 10 out of 33 in `androidTest/.../ui/` do not reference anything in the `ui` package, and test the codes of settings, chat, skills, teach, selfcheck, and about. For example `JevSettingsTest`, `OpenRouterSignInTest`, `WebSearchCopyTest`, `SkillPreviewTest`, `TeachEntryTest`, `LicensesTest`, `SavedTasksDeviceTest`, `ProjectDrawerUiTest`.
- **Modification**: Move back respective function packages. Pure position, optional, low priority.

### CLEAN-22 Scattered repetition

- `"com.android.systemui"` literal is written in 8 places (`DeviceUnlockInput.kt:168`, `ScreenAccessibility.kt:302`, `AndroidDeviceAccess.kt:310`, `ScreenSpill.kt:78`, `MainSplashSkip.kt:38`, `UserAppHandoff.kt:31`, two Navigator), harvest a constant.
- The device information is spelled three times: `A/ui/MainActivity.kt:907`, `A/about/DiagnosticsCollector.kt:76`, `A/selfcheck/AndroidSelfCheck.kt:109`.
- Same lookup mess: `liveRun` and `frames` of `A/UltronProApp.kt:363,398`, `A/ui/MainActivity.kt` both have handwritten `taskState.runs.value.firstOrNull { it.conversationId == id }`, while `TaskCenterState.run(id)` already exists.
- `PocketDetector.java`, `GuardLifecycle.java`, and `CompletionLockGate.java` under `A/pocket/` are the only three Java files in the main code of the entire warehouse (brought in by contributor PR #679, each with about 20 lines of pure logic, not an external library copied in). Changed to Kotlin, duration 500 / 2000 milliseconds commission named constants.
- `C/mcp/McpTaskTools.kt:276` Private `ON_PHONE_NOTE` and `C/remote/RemoteTasks.kt:83` are two copies of the same sentence. The merge will change the prompt text returned by MCP, and the **external copy** will be determined by the maintainer.
- Concatenate two sets of rules for download file name cleaning: `A/browser/BrowserDownloads.kt:203-232` (`DownloadNames`, upper limit of 100 characters), `A/cap/web/WebDownloads.kt:406-438` (80 characters, truncated by bytes), `A/browser/PageDownloads.kt:42-43` (go through each one in succession). Keep one set. **Unchecked**: Are there mergeable duplicates of `A/browser/*Downloads*` (~500 lines) and `cap/web/WebDownloads.kt` on downloads with cookies.

### CLEAN-23 Migration and compatibility code: only registration, not deletion in this round

The first submission of the project is 2026-10-29, which is about 6 weeks to date, and these codes are new and will affect the old version of the upgrade:

- `A/voice/model/LegacyVoiceMigration.kt` (line 371) + `LegacyVoiceSnapshot.kt` (11-22)
- `A/backup/PlainData.migrate`、`A/chat/PersonalHistoryImport.kt`、`dropOldCutTitles`（12-11）
- `A/settings/ProviderPersistence.kt:88,105,154`（`migrateRoles`、`migrate`、`repairStaleContextDefaults`）
- `A/settings/WebSearchSettings.kt:68-80,131`
- `A/settings/VoiceSettings.kt:74` (`reconcileTtsChoice`, adjusted every time the service provider changes)
- `C/tool/LegacyNames.kt` (line 115), `C/assembly/TaskTools.kt:300-334` (renamed to third generation tools)
- `C/run/record/LegacyEvents.kt`、`C/run/trace/TraceFiles.kt:130-182`
- `C/eval/RunFacts.kt:75-89`（`LEGACY_FINISH`）、`C/eval/RecordedEvidence.kt:44`
- `RETIRED` list in `C/agent/SpeedFlags.kt:28`
- `C/cap/mcp/LegacySseMcpClient.kt` (line 280) is the MCP legacy transport protocol, which is a feature, not a legacy

It is suggested that a line "lower than a version of the version is no longer in the straight line" be deleted together and not piecemeal.

## 5. Patch implementation (PATCH)

### PATCH-1 numeric keyboard exemption only recognizes one panel of one App

- **Location**: `C/safety/gate/NumericKeypadEditing.kt:14,51-53`.
- **Evidence**(reviewed):`priceFieldNames = listOf("Price Settings", "Original price settings", "Inventory Settings")`requires three labels to appear on the keyboard at the same time to be exempted / Delete. There are other groups 30 / 60 / 200 / 500 The number of coordinates.
- **Modification**: Judge based on structure only (complete ten-key pad, plus focused numerical input above, and not on the payment page), remove the tag list.
- **RISK**: Small to moderate. The numeric keyboard of other apps is no longer blocked by mistake. It is relaxed and does not affect external behavior. **Confidence**: High.

### PATCH-2 main loop skips playback according to the Chinese prefix used for evaluation

- **Location**：`C/agent/AgentLoop.kt:516,909`（`WEB_CHANNEL_PREFIX = "Use the web"`) , prefix from `C/eval/EvalTask.kt:181`。
- ** evidence ** (revised): The product code is used to decide not to play back. The real user says "by browsers..." or in English it doesn't hit.
- **: Channels restrict the fields of `RunSpec` or evaluate hooks, or are judged by route matching machines based on the `mode-only mobile phone approach'.
- **RISK**: Small. **Confidence**: High.

### PATCH-3 scheduled execution window is hardcoded by DeepSeek family

- **Location**: `C/trigger/ExecutionWindow.kt:28-39`, `C/general/ScheduleTask.kt:67-70,260,286`, `C/trigger/Triggers.kt`, `C/trigger/PlanEditor.kt`, `A/task/ui/PlanEditorDialog.kt`.
- **Evidence**: The enumeration value is `DeepSeekOffPeak`, and the tool parameter is `deepseek_off_peak`, regardless of which model is actually used for the task.
- **Modified method**: The off-peak period is registered in the service provider table. The window type is called `off_peak`, which is parsed by the service provider of the task; the old value is mapped when reading.
- **Same reason**: The task cost is only implemented for DeepSeek (`C/model/usage/DeepSeekPricing.kt`, the field is called `deepSeekCost`), 2.9 analyzed on 12-07 has been named.
- **Risk**: Medium, touch tool parameters and existing plans, **touch external behavior**. **Confirmation**: Medium.

### PATCH-4 Cloudflare special case worn in 7 places

- ** position **: `C/model/ModelCatalog.kt:161,326-348`, `A/settings/ProviderTypes.kt:127`, `A/settings/ui/models/ModelSetupFormOps.kt:58-70`, `A/settings/ui/models/ModelSetupUiState.kt:85,122-135,169,183`, `A/settings/ui/models/ModelsVendorForm.kt:93`, `A/settings/ui/models/ModelsCopy.kt:211`, `A/settings/ProviderPresets.kt:49`.
- ** evidence **: `isCloudflareWorkersAi` is conditioned to "include `/accounts/` and (including `api.cloudflare.com` or `/ai`)" and any path with a transit address for `/accounts/…/ai` is treated as a Cloudflare columning model.
- ** is changed to **: Preset statements of " address template parameters " (parameters, input box cases, rules drawn from paste) and " column model modalities " , all of which follow the statement. Together, ARCH-1.
- **RISK**: Medium. **Confidence**: High.

### PATCH-5 Irreversible determination is an exception for Chinese and English keyword list stacking

- **Location**: `C/safety/gate/IrreversibleDetector.kt:43-133,356-377`.
- **Evidence**: Ten words (STRONG / EXACT_PAY / CONTACT_WORDS / APPLY_WORDS / CONTACT_ENGLISHThe following is a list of the exceptions:`FINANCIAL_JOB` Add `JOB_ACTION_CUES` Add `JOB_PAYMENT_DETAILS` The project is dedicated to the title of a "paying product manager" and is aimed at the following:`PAYMENT_ADS` The project is designed to support the payment of the flowers.`ORDER_CONTEXT``STATUS_SUFFIXES` Same thing. Chinese (in a complex fold) and English only; interfaces available 13 Language, "Send" on interfaces like Japan, Korea, Russia, etc. / "The payment" is totally unrecognized.
- **Modification**: Split the word list into data by language (one piece per language), change the exceptions into structural rules (whether it can be clicked, whether it is in the list row, whether there is an amount payable on the same screen), and no longer add a list of counterexamples for each word. At least incorporate the general rule that the list row or title text is not an action button into the job title group.
- ** carries a parallel confirmation list with `ClickFallback`, which is due to **:PATCH-9.
- **Risk**: Large. It manages approvals and the rhythm of external affairs, and when it comes to external behavior, it must be done step by step. **Confirmation**: Medium.

### PATCH-6 Two word lists for the same judgment, but inconsistent conclusions

- ** sensitive information **: `C/learn/memory/SensitiveFilter.kt:11-13` (Q+ English, 11) is called by 11: Memory, Skills, Teaching, App Knowledge) for `C/proactive/LearnText.kt:55-87` (Screech, Japan, Korea, S.R., Indonesia, A. Persians, `NOT_AUTH` exclusionary form with 40, only for notification. The same sentence, "Certification 482913" is blocked in the notification and is used in memory and skills.
  - **Modified method**: The vocabulary list is combined with `SensitiveFilter`, and `LearnText` only leaves notification-specific processing.
  - **Risk**: Medium, memory/skills will block verification codes in other languages, **external behavior**. **Confidence**: High.
- **Memory Delete Intention**：`C/learn/memory/MemoryExtractor.kt:107-108`（`FORGET = Forget it.|Don't remember.|Delete|Don't remember.|forget`、`ONE_OFF`Yes. `C/general/MemoryRequests.kt`（684 In the Japanese or Korean language, "forget it" is used in the English language. `MemoryEdit` It is recognized that automatic extraction is denied.
  - ** conversion: extracts to `MemoryRequests.requested("delete", …)`; `ONE_OFF` is incorporated into the same wordsheet or allows the model to output a "one-time" field in op.
  - **Risk**: Small to medium, behavior changes in the same direction, **external behavior**. **Confidence**: High.

### PATCH-7 memory "Does the user speak out" in the regular 13 language; except for the Chinese place names inspiration superstition

- **Location**: `C/general/MemoryRequests.kt` full text line 684 (called in `C/general/MemoryTools.kt:134,196` and `C/learn/memory/MemoryExtractor.kt:70`); `C/learn/memory/UserUtterances.kt:154-174`.
- **Evidence**: one group for each language save / update / delete / Negative. / Assumptions / The positive side of the question is that there are many counter-repeated cases of "replacement, change, not counting" "deposit, not counting".`PLACE` Exactly. 24 A Chinese stint. 60 individual `ORDINARY_ENDINGS` and 15 individual `ORDINARY_STARTS` Except that, the note itself lists instances where there may be a miscarriage of justice, which is valid only in Chinese.
- ** conversion: Only the structural article (the quotation must be from the user ' s current round, already available) is intended to be passed on to the model, which is to be covered by the available results tips and revocations; the place names are given to the model for a string check after the word-in-text reference in quote, and the post-fix sheet is removed.
- **Risk**: Medium, interception will be relaxed, **external behavior** will require a decision from the maintainer. **Confirmation**: Medium.

### The text on the PATCH-8 setting guide page is only written in Chinese, English, and Traditional; the new version of the brand you recognize is not universal.

- **Location**: `A/cap/phone/setup/DeveloperOptionsProfiles.kt:32-70,82-113`; `DeveloperOptionsNavigator.kt:32-37`; `WirelessPairingNavigator.kt:35-38`.
- **Evidence**: Common practice (set your own string by resource-reading system) already exists, but HyperOS / MIUI "'OS version」、One UI "'Software information」、ColorOS "'Version* There is no resource to back up, the rest * 10 The language of the interface is bound to be infrequent.`forProfile` Return recognized brands, unreconciled large versions null(Down manual) Instead, the brand that you can't recognize is pressed. AOSP Try.
- **Modified method**: Each profile is mainly based on the resource name or control id, and the hard-coded text is only used as a supplement; for unchecked versions, return to AOSP to try once, and if it fails, try again manually (already `MAX_IDLE_CHECKS` is used). Works with ARCH-28.
- ** risk **: Medium. The second half changes the behaviour of some of the machines, and ** is exposed to the external behaviour of **, which requires maintenance boards and real-time validation. ** holds **: high.

### PATCH-9 Chinese and English vocabulary lists in screen reading and clicking are provided everywhere.

- **Location**: `A/cap/phone/a11y/ClickFallback.kt:18-35` (comes with confirmation word, external id word, switch word, and `IrreversibleDetector` Parallel); `A/cap/phone/a11y/AndroidScreen.kt:745` (`SEARCH_WORDS`); `C/screen/uistate/BackAffordance.kt:16`; `C/screen/uistate/LimitNotice.kt:18`; Open screen advertisements are shown below.
- **Open screen ads**: `C/cap/phone/SplashAd.kt:37-42` (determined using `SKIP_WORD`, `SKIP_ID` ​​regular rules) versus `A/cap/phone/a11y/SplashScan.kt:104-107` (searched using `TEXTS`, `MORE_TEXTS`, `IDS`). One copy of the search word and one copy of the judgment word must be manually aligned. `IDS` contains the special IDs of two advertising SDKs, `tt_splash_skip_btn` and `ksad_splash_skip_view`, and the project already has a general mechanism for remembering ids by app (`SplashMemory` / `SplashButtons`).
- ** evidence **: The same vocabulary of "intent by interface" has at least five places, with only Chinese and English (partly with a complex body). `ContextEditMenu.kt` uses system resources `android.R.string.paste` to recognize "paint" as a universal way of writing.
- **Modification**: The vocabulary list is centralized in the core, and system resources, control IDs, and control roles can be used first; the external words of `ClickFallback` are merged into the same copy of `IrreversibleDetector`; the search words and id patterns of open-screen ads are exported from `SplashAd` at a single point, and the SDK-specific id is reserved as the initial seed of `SplashMemory`.
- **RISK**: Medium. **Confirmation**: Medium.

### PATCH-10 Guessing ability by model name substring or host name

- ** Voice (5) **: `A/voice/Transcriber.kt:159` (`gpt-transcribe`), `A/voice/BailianProtocol.kt:40` (`qwen-audio`), `A/voice/vendors/VendorStt.kt:141` (`qwen3-asr`), `A/voice/model/VoiceVoices.kt:38` (`seed-tts-1`), `A/calls/OpenAiCallProtocol.kt:68` (`host == "api.openai.com"` only sends a transliteration model, along with `A/calls/VolcRealtimeClient.kt:125` to an unofficial address to place the connection over time on 60 seconds).
  - **Modification**: Write the fields on `SttBinding` / `TtsBinding` / `RealtimeBinding` (language field name, whether to require intermediate results, timbre table id, transliteration model, connection timeout), which are filled in by `VoiceVendors` when registering, and are read-only fields at the protocol layer.
- **Media Models**: `C/model/VendorImages.kt:38,42`, `C/model/VendorVideos.kt:49-52,68,121,225,271`, `C/model/OpenAiVideos.kt:55`, `C/model/ArkSeedance.kt:39-45`. `startsWith("wan2.7")`, `"edit" in m`, `"i2v" in model`, `"pro" in model`, `"flash" in model`, `startsWith("T2V-01")`, and the `models` list is originally a hard-coded official list.
  - ** conversion: Each backend gives a model capability table, which is the same as `models`; unrecognized return co-benefit (this retreat already exists).
- **Risk**: Small to medium, no change in external behavior. **Grasp**: High voice, medium.

### There are 4 missing device file entries in PATCH-11 brand judgment.

- **Location** (reviewed):
  - `A/voice/SystemSpeech.kt:151-155`: Only pass manufacturer, and use `INCREMENTAL` regular pattern `^OS\d+\.` to recognize HyperOS, and `SystemSkin.HyperOS` already exists.
  - `A/calls/CallAudioConflicts.kt:15-18`: comes with `Vendor{GENERIC, XIAOMI}` enumeration and does not pass `Build.PRODUCT`.
  - `A/cap/phone/setup/ShellGrantHints.kt:17`: Do not pass `product`.
  - `A/cap/phone/shell/ShellCallAudio.kt:911` and `A/calls/TelecomMuteLease.kt:63`: two methods for the same judgment. The former is in the shell process. There is a reason for direct reading. Add product and write comments.
- **Evidence**: `product` is not passed in the last three places, and the judgment of the official simulator is different from `DeviceProfiles.family`. `RepoRulesTest.kt:148-155` only checks the quoted brand string, and does not check the direct reading of `Build.MANUFACTURER|BRAND`.
- **Reform**：App Use it in the process `DeviceProfiles.family` / `current.skin`;replace call conflict alerts to `VendorFamily` an attribute above; rule test with a "`Build.MANUFACTURER` / `Build.BRAND` Only `DeviceProfiles.kt` The blog also shows how the government is doing its best to help people in the country.
- **RISK**: Small. **Confidence**: High.

### PATCH-12 The string matching of the pairing instruction is written in four places.

- ** position **: `A/discord/DiscordChannel.kt:203-206`, `A/slack/SlackChannel.kt:204-208` (`isPairingCommand`), `C/cap/discord/DiscordApi.kt:414-419`, `C/cap/slack/SlackApi.kt:370-375` (`extractPairCode`), UI has more than ten words in `"!pair ${code}"` (`A/discord/ui/DiscordSettings.kt:267-318`, `A/slack/ui/SlackSettings.kt:323-359`).
- **Same cause**: `A/telegram/TelegramChannel.kt:265` Special decision `/start`; three pairs of matching codes are generated (`TelegramRuntime.kt:118`, `DiscordRuntime.kt:125`, `SlackRuntime.kt:140`), the alphabet is the same, Telegram’s generation algorithm and code length are different from the other two.
- **Modification**: A `ChannelPairing`, including generation, command prefix constants, `parse`, `isPairingCommand`, shared everywhere. The code length and command text of each company remain unchanged.
- **RISK**: Small. **Confidence**: High.

### PATCH-13 status enumeration is manually copied into a closed set on each client, and has drifted out of bugs

- ** position **: `companions/ultronpro/scripts/ultronpro_cli.py:44-46`, `companions/ultronpro-feishu/src/ultronpro_feishu/bridge.py:15-16`, `companions/relay/web/console.js:34,86`, `companions/ultronpro/scripts/ultronpro_desk/desk.js:72,223`; source in `C/remote/RemoteTasks.kt:73-81`.
- ** evidence: `0781855f8` "Flying Book Partner's Failure to recognize queued's state led to...locking of the session". `api_version != 1`'s judgement is also copied in three places (`ultronpro_cli.py:158,329`, `ultronpro_feishu/api.py:111`). CLI version `ultronpro_cli.py:27` and `pyproject.toml:7` are written in one copy.
- **: The client only has a hard-coded "end" and "governor processing" collections, with the remaining unknowns being processed in progress; `RemoteStatus` is nailed to the whole set with a contract test (`cliContractTest` is already in place).
- **Risk**: Small, no changes to the agreement. **Grasp**: Medium to high.

### PATCH-14 MCP service directory generation verification is not included in CI

- **Location**: `tools/check.sh:15-24` only runs `tools/mcp/tests`, but does not run `tools/mcp/build_catalog.py --check` and `build_logos.py --check` (i18n has a corresponding `translations.py check`).
- **Evidence**: I ran two manually and both passed. There was no drift, but no one was guarding them.
- **Modification**: Add two lines to the `cli()` section.
- **RISK**: Small. **Confidence**: High.

### PATCH-15 notification split by hard-coded application

- ** position **: `C/proactive/NoticeShapes.kt:25-33` (4 package name of QQ + micro-mail, "[3]" "person:"); `C/proactive/ContactIdentity.kt:37-39,59` ("((N new message)") and the positive bracketed number, with `LEGACY_UNREAD_COUNT`.
- ** evidence **: The notes state two of the four writings: "I have not seen it on a real machine, I guess it's a guess" and "I see one by one"; the unreadable is only Chinese.
- **Reform**: not by package name by structure. Harmonize all non-session style notifications with "head count " and " text `Name: Word` And the same. key Multiple "judgements; or hand this step over to the existing summary model output sender / group。
- **Risk**: Medium, change the contact merging result, **external behavior**. **Confirmation**: Medium.

### PATCH-16 There are domain case sentences in the basic prompt words

- **Location**: `core/src/main/resources/prompts/system/principles.md`.
- **Evidence**"Help.", Cut the price., Clock invites"Buy it.", Order., Purchase, Payments or Take a shot. means the whole purchase"and the previous one."buying includes payment"I repeat, and only in Chinese; the address of the delivery, the verbal commitments of the guests, the post-certificate price, etc., are taken with the shopping rules for every job.
- **Modification**: Shopping and delivery rules are moved to a skill or on-demand knowledge; the duplicate one is merged.
- **Risk**: Small to medium, model behavior will be changed, **external behavior** will need to be evaluated. **Confirmation**: Medium.

### PATCH-17 Polling for stateful streams

- ** position **: `A/task/RunTeardown.kt:150` (`while (service.hasActiveRuns()) delay(500)`); `A/about/AutomaticUpdates.kt:56-63` (checking download phase every second).
- **Modification**: The former waits until `taskState.runs` becomes empty; the latter changes the subscription if the downloader has a state stream (**not verified** whether it does).
- **RISK**: Small. **Confirmation**: Medium.

### PATCH-18 Telegram albums are all collected by "Wait 500ms"

- ** position **: `A/telegram/TelegramChannel.kt:104-110,142-171,347-350` (`ALBUM_SETTLE_MS` / `ALBUM_SETTLE_ROUNDS`).
- **Note**: The Bot API does not tell how many photos there are in the album, which is a protocol limitation and is not a casual patch; but the same thing is two layers of delayed retrieval and full page temporary storage.
- **: Reunify into "All albums are in the hold, no new members are out of the box" rule and remove the scheduled retake.
- **Risk**: Medium, the picture timing will be affected, and the real machine needs to be returned. **Confirmation**: Medium.

### PATCH-19 The self-healing criteria of the call audio are stacked 5 levels: only registered, not moving this round

- **Location**: `A/cap/phone/shell/ShellCallAudio.kt:908-934`; `A/calls/CallMediaOps.kt:152,287`.
- **Evidence**: Write to zero 600ms Reconstruction (Reconstruction)`ZERO_REBUILD_MS`The note says, "Old." 1.5s Direct surrender system still under the cover of the playback. 1strack Backlog 2s- I'm not a guy. 2s / 5s Only undernob reconstruction (maximum) 4 It's not gonna work. 2s. The application side is also 1.5s / 350ms Watchdogs and 1s / 3.5s - Say goodbye to the tail.
- **Evaluation**: The path is common to AOSP (DIRECT / REDIRECT backends are tried in order according to their capabilities), and they are not hard-coded according to the model. The problem is that the threshold is fragmented and new and old criteria coexist.
- **: A strategy sheet for a "symptomatic action" is produced, removing the old lids that are covered by the new sentence. You must first use a genuine diagnostic data to identify what has never been triggered.
- **Risk**: High, directly affecting call reliability. **Confirmation**: Medium.

## 6. Recommended batches

Each batch is not dependent on each other and can be assigned to different people or to Agent; the same entry marked " Co-made " in the same batch is moved to the same file and placed in one task.

### The first batch: pure deletion, zero behavioral risk

| Tasks | Entry | Checkpoint |
|---|---|---|
| 1-A resources and baselines | CLEAN-14、CLEAN-15 | `cli`、`app` |
| 1-B documents and private traces | CLEAN-16, CLEAN-18 (inactive references, examples of plugins, signatures), CLEAN-19 | `cli` |
| 1-C false switch | CLEAN-7 (except `persona`), ARCH-33 | `app` |
| 1-D core Dead Code | CLEAN-6, CLEAN-8, CLEAN-13 core | `core` |
| 1-E app Dead Code | CLEAN-9, CLEAN-10, CLEAN-11, CLEAN-12, CLEAN-13, app | `app` |
| 1-F Task Budget Chain | CLEAN-3 | `core`、`app` |
| 1-G channel selection | CLEAN-4 | `core`、`app` |

1-C and 1-E all touch, rank or synthesize a task under `FeatureFlags.kt` and `task/`.

### Second batch: two case-by-case patches for bugs and minor changes

| Tasks | Entry |
|---|---|
| 2-A backup registration | BUG-1、ARCH-10 |
| 2-B Guard Code Number List | BUG-2、ARCH-11 |
| 2-C brand entrance | PATCH-11 |
| 2-D prefix | PATCH-2 |
| 2-E channel pairing and status | PATCH-12、PATCH-13、PATCH-14 |
| 2-F Small Restructure | ARCH-9、ARCH-13、ARCH-26、ARCH-29、ARCH-31、ARCH-32、CLEAN-20、CLEAN-22、PATCH-17 |

### The third batch: structural closing

| Tasks | Entry |
|---|---|
| 3-A service list as the only source | ARCH-1, ARCH-2, ARCH-3, PATCH-4, PATCH-10 (media model component) |
| 3-B channel shared layer | ARCH-5、ARCH-6 |
| 3-C takes dependency rules | ARCH-7, ARCH-8 (first step) |
| 3-D Storage One | ARCH-23 |
| 3-E Media Fit | ARCH-20、ARCH-22 |
| 3-F Setup Page Driver | ARCH-28 (second half of PATCH-8 determined by maintainer) |
| 3-G Voice in Real Time | ARCH-17, ARCH-18, ARCH-19, PATCH-10 (voice portion) |
| 3-H Main Cycle | ARCH-14、ARCH-16 |
| 3-I Other | ARCH-25、ARCH-30 |

### The fourth batch: requires maintainer’s approval or independent project

- **: ARCH-4 (old voice) path, CLEAN-1 (active learning operation), CLEAN-2 (tail check), CLEAN-5 (disarm pairing), CLEAN-7 (media and prototype), CLEAN-17 (media and prototype), CLEAN-18's one-off document and plans.
- **External behavior, separate item**: PATCH-1, PATCH-3, PATCH-5, PATCH-6, PATCH-7, PATCH-8 (second half), PATCH-9, PATCH-15, PATCH-16, PATCH-18, ARCH-15, ARCH-24, ARCH-27.
- **High risk, separate scheduling**: ARCH-12 (mirror flow), ARCH-21 (account login representation), ARCH-8 second step (sidecar merge).
- **Not moving this round**: PATCH-19 (call audio threshold), CLEAN-23 (migration code), CLEAN-21 (test move, optional), ARCH-34.

## 7. Things that need to be determined by the maintainer

1. ** closes to check ** (CLEAN-2): Delete, or keep waiting for recovery? Write in roadmap and state the conditions for restoration.
2. ** voice path ** (ARCH-4): The old installation that was not moved was replaced by "Direct empty, hint again" if you are okay. This is the prerequisite for deleting the 27 disposal fork.
3. ** Active Learning Management ** (CLEAN-1): Confirm that no more "ULTRON-PRO knows what" interfaces are available and delete them.
4. ** "Disarmament Match" ** (CLEAN-5): No entry, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no exit from production, no entry from production, no entry from production, no exit from production, no exit from production, no entry, no entry from production, no exit from production, no exit from production, no exit from production, no exit, no entry, no entry from the production.
5. **`persona` Switch**（CLEAN-7: What about old installations that were previously switched off manually? Press the switch or connect them to the developers' option?
6. ** intercepts change range of **: PATCH-1 (digital keyboard relaxing), PATCH-5 (irreversible determination), PATCH-6 (comprising sensitive words and memory intent), PATCH-7 (memory intent to give to models). These go beyond "remain-end" and do nothing and do what needs to be done.
7. ** sets to guide ** (PATCH-8): Can you get a recognized brand that has an unchecked version and then press AOSP and then back off manually?
8. **`docs/design/plans`, prototype and `docs/dev` one-time documents ** (CLEAN-17, CLEAN-18): delete, archive or leave?
9. **`docs/media` It's... 12 A file**（CLEAN-17Other Organiser issue Or is it useful to publish a statement? raw Link references to them?
10. ** migration code cut-off line ** (CLEAN-23): Set a version number "less than a certain version no longer straight" and then you get it all together.
11. **`CallAudioPreflight`**（CLEAN-13: Are you going to leave the manual diagnostic entrance?
