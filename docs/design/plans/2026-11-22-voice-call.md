# In-app real-time voice call Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Full-duplex real-time voice conversation with the assistant in the app + voice service (strict security gate) + input field/capsule entrance, all at once.

**Architecture:** Reuse existing engines (`VolcRealtimeClient` dual protocol, `CallPlaybackQueue` intergenerational, `PcmRecorder` streaming, `PlaybackTickets`, `CallVoiceProfileStore`), add `voicecall/` package (arrangement/security gate/routing/transcription/front service/audio routing) and full-screen Compose call page. The reference implementation only takes the design semantics, not the code.

**Tech Stack:** Kotlin, coroutines/Flow, Compose, AudioRecord/AudioTrack, existing calls/voice base.

**Spec:** `docs/design/specs/2026-11-22-voice-call-design.md`

## Global Constraints

- Generic AOSP, no brand exception; no external project name may appear in code/comments/documentation/commit information.
- The visible strings for each new user must be in all 12 directories: values, values-zh, values-b+zh+Hant, values-ar/es/fa/in/ja/ko/pt/ru/tr. New file `strings_voicecall.xml`.
- Regression command: `./gradlew :core:test :app:testDebugUnitTest` (nudity `:app:test`,OOM). Gradle output must look for "BUILD SUCCESSFUL/FAILED" and do not trust the `$?` after the pipe.
- Gold sample regeneration requires double filtering: `./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots`.
- minSdk 29: `AudioRecord.isClientSilenced()` (API 29) is directly available without capability detection; `setCommunicationDevice` requires API 31 detection.
- Engine zero override: `VolcRealtimeProtocol` already has session.create/append/update(tools)/item.create/greeting/mute/close and all event constants; `CallRealtimeSession` already has sendPcm16/sendGreeting/setMuted/sendToolResult/close. Only add what is missing.
- androidTest fake engine mode: pass in the fake parameter of the handwritten implementation interface (refer to VoiceHoldTest), without using DI; `ChineseUi()` rule.
- TaskState subscription: Parallel tasks must be retrieved by conversationId using `runState(id)`, and direct collection of global taskState is prohibited.

## Review Focus

1. Forgery of `function_call` (unable rotational re-play of / parameters across the wheel and not matching transliteration) must be completely rejected and not consumed - Task 3 test.
2. The assistant 's own voice was turned by the service when the user rewrites the echo guard discards and does not trigger the --TaskK2KT test.
3. barge-in never enters an ear (writer testing `isCurrent`) - Task 4 test.
4. / cap limit / caller / focus when / hangs, FGS, Audio Focus, AudioTrack, WebSocket all released (state machine tailings etc., not rethrow) - Task 4 test.
5. The progress status is the highest for 12 rows and does not contain details such as coordinates / schedule titles - Task 5 tests.

---

### Task 1: PcmRecorder parameterization (inputSource / chunkMs / silent reading)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/voice/PcmRecorder.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/voice/PcmRecorderTest.kt` (Add an example if it already exists)

**Interfaces:**
- Produces: `class PcmRecorder(maxMs: Int = 60_000, streaming: Boolean = false, unbounded: Boolean = false, inputSource: Int = MediaRecorder.AudioSource.MIC, chunkMs: Int = 50) : StreamingRecorder`, added `val silenced: StateFlow<Boolean>`(read per block `AudioRecord.isClientSilenced()`). The behavior of existing three-parameter callers remains unchanged (voice input is not affected).

- [ ] **Step 1: Write failure test**——The default value of inputSource/chunkMs is consistent with the current behavior (chunk length 320 samples at 20ms, 800 samples at 50ms); silenced is initially false. Run `./gradlew :app:testDebugUnitTest --tests '*PcmRecorder*' -q` to confirm red (the parameter does not exist).
- [ ] **Step 2: Implementation** - add two parameters to the structure, and change the block length from `Wav.RATE / 20` to calculated in chunkMs; update `_silenced` after recording each block. VOICE_COMMUNICATION The logic of falling back to MIC if initialization fails is not placed here (it is placed in the Task 4 orchestration layer).
- [ ] **Step 3: Run green** + full volume `./gradlew :app:testDebugUnitTest --tests '*Voice*' -q` Confirm that the existing voice path has zero regression.
- [ ] **Step 4: Commit** `feat(voicecall): PcmRecorder Parametric Collection Source/Size/Mute Reader`

### Task 2: Protocol completion - ultronpro_request registration and agentTools configuration

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/calls/VolcRealtimeProtocol.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/calls/VolcRealtimeClient.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/calls/VolcRealtimeAgentToolsTest.kt`

**Interfaces:**
- Consumes: Existing `enablePhoneTools` (template of session.update tools frame), `VolcRealtimeConfig`, `sendToolResult` (function result already exists, use it directly).
- Produces: `VolcRealtimeConfig` plus `agentTools: Boolean = false`; `VolcRealtimeProtocol.ultronproRequestTool(): JsonObject` (tool definition: ultronpro_request, parameter `utterance` string required); automatically send session.update registration after SESSION_CREATED when agentTools=true. FunctionResult/synthesize/response.done in **spec is no longer added** (sendToolResult/sendGreeting/AssistantAudioEnded has been overwritten) - this is a narrowed ruling after inventory.

- [ ] **Step 1: Write failed test (MockWebServer fake real-time service)**——When agentTools=true, session.update containing ultronpro_request is received after connection; when false, it is not sent; tool definition JSON containing utterance is required. Run to confirm red.
- [ ] **Step 2: Achieved**Photo by @Ambassah enablePhoneTools ..the frame construction and the time of dispatch;ultronpro_request It's... description Write "Design the complete user request to the task system for execution."(English,The same style as the existing tool frame). At the same time:agentTools=true Time session instructions Additional binding paragraph(Models only one to each full sentence ultronpro_request And silent, and the results are repeated only once.)instructions Resource Inward prompts,Do not code hard-code;Test nailed. instructions Contains a binding paragraph.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VolcRealtime*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): Real-time Session ultronpro_request Tool Registration and Configure Switches`

### Task 3: VoiceCallRequest execution safety gate (pure logic)

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallRequest.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/voicecall/VoiceCallRequestTest.kt`

**Interfaces:**
- Produces:
  - `class VoiceCallRequest(private val echoWindow: RingBuffer<String> /* The assistant has already said what he said.,Capacity 500 Word */)`
  - `fun onUserTranscript(text: String)`: Register final+complete user transcription for the current round (covered in each round, only the latest is retained)
  - `fun offer(callId: String, utterance: String): VoiceCallDecision`
  - `sealed interface VoiceCallDecision { data class Accept(val text: String) : VoiceCallDecision; data object Reject : VoiceCallDecision }`
- Rules (all testable): ① No current round writing → Reject; ② callId has been seen (including reconnection and replay) → Reject; ③ utterance after normalization (remove blanks/punctuation/capitalization) and current round writing are not substrings of each other → Reject and do not consume translation; ④utterance It is a substring of each other with the assistant content in the echo window → Reject; ⑤ Pass → Accept (transliteration), transcribe one-time consumption (re-offer in the same round → Reject).

- [ ] **Step 1: Write failure test** - 5 positive and negative examples of each rule + cross-round replay + second offer in the same round after consumption + 500-word circular boundary of the echo window. Run to confirm red (class does not exist).
- [ ] **Step 2: Implement VoiceCallRequest.kt** - all self-written, normalized function file level private.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCallRequest*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): Voice request to secure the gate.(Counterfeiting/Weight-proof./Anti-repeal)`

### Task 4: VoiceCallSession call arrangement (state machine core)

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallSession.kt`
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallAudio.kt` (AudioRecord/AudioTrack abstract, easy to fake)
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallTone.kt` (local two-tone prompt tone synthesis, pure function output PCM)
- Test: `app/src/test/java/com/wangzan101/ultronpro/voicecall/VoiceCallSessionTest.kt`、`VoiceCallToneTest.kt`

**Interfaces:**
- Consumes: Task 1 PcmRecorder、Task 2 agentTools、`CallRealtimeSession`、`CallPlaybackQueue`、Task 3 VoiceCallRequest。
- Produces:
  - `sealed interface VoiceCallState { data object Connecting; data object MicCheck; data class Active(val startedAt: Long); data class Ended(val reason: EndReason); data class Failed(val error: VoiceCallError, val attempt: Int) }`;`enum class EndReason { Hangup, Notification, IncomingCall, TimeLimit, Background }`;`enum class VoiceCallError { Auth, ConnectTimeout, Disconnected, RateLimited, Provider, MicSilent, AudioFocus, Playback, Busy }`
  - `class VoiceCallSession(...)`,`val state: StateFlow<VoiceCallState>`,`fun hangup()`,`fun retry()`,`val micLevel/speakerLevel: StateFlow<Float>`。
  - `VoiceCallAudio` interface: collection/playback/focus/mode all abstract, production implementation + test fake duplicate.

- [ ] **Step 1: Write failure test** - full state machine migration (Connecting→MicCheck→Active→Ended; each Failed path attempt++; external cancellation does not rethrow); RESUMED 3 seconds timeout; open mic verification (first block 3s empty/silenced→MicSilent); VOICE_COMMUNICATION initialization failure fallback MIC; 10 minute upper limit; barge-in post writer check isCurrent Abandon the old block; end it idempotently (hang it twice without crashing). Prompt tone: 720/960Hz sine, 65ms each, envelope, regardless of level. Run to confirm red.
- [ ] **Step 2: Implement** - enumeration state machine (boolean disabled); echo guard uses echoWindow of Task 3; greeting goes through `sendGreeting` (cloud synthesis), once per session; playback writer reuses CallPlaybackQueue (20s upper limit); error classification mapping VoiceCallError.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCall*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): Phone-forming status machines and audio lines`

### Task 5: VoiceCallRoute task routing + VoiceCallTranscript implementation

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallRoute.kt`
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallTranscript.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/voicecall/VoiceCallRouteTest.kt`、`VoiceCallTranscriptTest.kt`

**Interfaces:**
- Consumes: `VoiceCallDecision.Accept`, `TaskState`(core), `sendToolResult` of Task 3.
- Produces:
  - `fun interface VoiceCallTaskLauncher { fun launch(goal: String): String }` (returns conversationId; when assembling, connect TaskService to the same task entry as ChatViewModel)
  - `class VoiceCallRoute(launcher, runState: (String) -> StateFlow<TaskState>?, sendResult: (String, String) -> Unit)`:`suspend fun execute(callId, text)` - one-time destination (first come, first served), subscribe to runState by conversationId, interrupt and cancel started unfinished tasks, and return the result to sendResult.
  - `fun TaskState.toVoiceLine(): String?` - short status line (≤40 words, with coordinates/schedule title and other details); the status line buffer limit is 12 lines.
  - `class VoiceCallTranscript`:`fun onUser(text)`/`fun onAssistant(text)`;`fun turns(): List<Turn>`;`data class Turn(val question: String, val answer: String, val at: Long)`; Session ends finally(NonCancellable) Batch write back to initiate session.

- [ ] **Step 1: Writing Failed Test**- Roadway first.(Two. callId There's only one execution.);Status Line 12 Line limit and detail strip;Tasks Held/WaitingConfirmation → "Go to the mission page.";Interrupt. → Cancel Not Completed;Succeeded → Result text back sendResult;Convert Convergence Ask/Answer/Time, time, time.(Repeat End Do Not Repeat)Run to confirm red.
- [ ] **Step 2: Implementation** - all self-writing; the write-back session uses the same storage entrance as the chat.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCall*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): Voice mission route and transliteration`

### Task 6: VoiceCallService (microphone front-end service) + VoiceCallAudioRoute (hands-free)

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallService.kt`
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/VoiceCallAudioRoute.kt`
- Modify: `app/src/main/AndroidManifest.xml` (service declaration, foregroundServiceType="microphone")
- Test: `app/src/test/java/com/wangzan101/ultronpro/voicecall/VoiceCallAudioRouteTest.kt`

**Interfaces:**
- Produces: `VoiceCallService`(CATEGORY_CALL ongoing notification + hang-up action; `select` racing call coroutine and notification hang-up); `enum class RouteDevice { Speaker, Earpiece, Wired, Bluetooth }`; `fun chooseRoute(available: List<RouteDevice>, sdkInt: Int, speakerRequested: Boolean): RouteDevice` (pure function: wired/Bluetooth takes priority over the handset; no private device leaves the speaker); `class VoiceCallAudioRoute` (API 31+ setCommunicationDevice, following speakerphone; AudioDeviceCallback hot-swappable; hang-up recovery).

- [ ] **Step 1: Write failure test** - chooseRoute full combination (only speaker/handset/wired/Bluetooth/full presence × request hands-free or not × SDK 30/31). Run to confirm red.
- [ ] **Step 2: Implement **two files + Manifest.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCall*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): Microphone front desk service and speaker-free audio route`

### Task 7: VoiceCallOverlay full screen UI + entry + string

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/voicecall/ui/VoiceCallOverlay.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatScreen.kt` (input field handset button)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/capsule/CapsuleController.kt` + `CapsuleCardContent.kt` (menu "speak chat")
- Modify: `app/src/main/java/com/wangzan101/ultronpro/ui/MainActivity.kt`(EXTRA_OPEN_VOICE_CALL direct)
- Create: `app/src/main/res/values*/strings_voicecall.xml` (×12 directory)
- Test: `app/src/androidTest/java/com/wangzan101/ultronpro/voicecall/ui/VoiceCallPageTest.kt`

**Interfaces:**
- Consumes: Task 4 It's... `VoiceCallState`/`micLevel/speakerLevel`、Task 5 and the state flow,Task 6 - On speaker.
- Produces: `@Composable fun VoiceCallOverlay(session: VoiceCallSession, route: VoiceCallRoute, audioRoute: VoiceCallAudioRoute, onCollapse: () -> Unit)`——full screen Dialog(`usePlatformDefaultWidth=false`, `decorFitsSystemWindows=false`, click outside and do not collapse), opaque dark color; breathing ball self-drawing (with level, multiplexing) VoiceWave language but self-drawn size parameterization, do not copy the 22dp fixed version); status line scrolling ≤12; mm: ss; red hang up; hands-free; folding; text input box (typing and speaking are the same, use the session text channel); permission button flow (request/go to settings/go to configuration).

- [ ] **Step 1: androidTest smokes (fake runCall injection, refer to VoiceHoldTest handwriting fake)** - connect → listen → broadcast animation → interrupt → hang up → retry → upper limit of the whole chain; permission denied → go to the settings button.
- [ ] **Step 2: Implement UI + two entrances + EXTRA direct opening**.
- [ ] **Step 3: String ×12 directory completion (greeting localization)**.
- [ ] **Step 4: Run** `./gradlew :app:testDebugUnitTest -q` + `./gradlew :app:assembleDebugAndroidTest -q` (androidTest has been compiled; real machine running is left for acceptance).
- [ ] **Step 5: Commit** `feat(voicecall): Fullscreen call pages and input bar/The capsule entrance.`

### Task 8: Full return + real machine acceptance list

- [ ] **Step 1:** `./gradlew :core:test :app:testDebugUnitTest --console=plain -q` All green (find BUILD SUCCESSFUL); when TerminalHubTest is single and the diff does not touch app/terminal, it will be processed according to the known environment jitter.
- [ ] **Step 2:** Gold sample check:`./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -q` (zero diff if no prompt word changes).
- [ ] **Step 3:** Write `docs/design/acceptance/2026-11-22-voice-call-device-matrix.md`: speaker/handset/Bluetooth × interrupt/echo, isSilenced, hot plug, incoming call, focus robbed, lock screen, voice service full link, anti-misexecution (forgery/replay/echo/cross-wheel) - item by item checkbox, check it one by one during real machine verification.
- [ ] **Step 4: Commit** `test(voicecall): Full regression and real machine acceptance list.`
