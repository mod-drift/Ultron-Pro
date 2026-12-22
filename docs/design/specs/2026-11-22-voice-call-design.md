# In-app real-time voice call · Design (all done at once)

Date: 2026-11-22
Status: Pending approval
Research background: Research notes in the session (source reference to PR full chain reading + engine layer matching in the warehouse; notes are not in the library and conclusions are all in this specification)

## Intention and Why

In App, talk to the assistant in real time, ** and can do voice-based **: double-working, cut-off, speaker-free, front-office service maintenance; user-speaks to the task system, with strict security doors to execute the work, progress rolling on the panel, with results repeated in the model; call text falling back.
Engine layer (`VolcRealtimeClient`/`CallPlaybackQueue`/`CallInputPacer`/`PcmRecorder`/`PlaybackTickets`/`CallVoiceProfileStore`) The original warehouse of the engine store — ** does not transplant the other client, ** (that is the split fork of our old engine, the transplant is equivalent to a downgrade); incremental concentration on shell, safety gate, route and UI, approximately 1,600/1,900 line code + 600-800 test.
User boarded: Do it all at once, regardless of duration; worktree isolated.

## Acceptance (all thresholds)

1. JVM Green: All branches of security gate, movement of the status plane, frame of agreement (false service), route decision, transliteration, echo watch, back pressure.
2. androidTest smoke: full chain of telephone pages (connection to sound-show breaker cap) + permission to refuse path + false task execution route.
3. ** Real Audio Matrix (hard threshold) **: Voicer / Bluetoothphone x Interrupted / echo; VOICE_COMMUNICATION usability and AEC; isSilenced; Hot-plug; call interruption; focus being robbed; lock-screen behaviour; echo guards stopping / leaks.
4. ** voice-services whole-link validation of **: a sentence recapitulating the execution status; all wrongful execution (forgery of function_call, echo-activation command, multi-wheel replay) is not effective.

## Functional semantics (UX full link)

- ** entry **: Chat input bar listener button (coordinate with holddown, enter call mode); Suspended capsule menu "Speak chat" visible intent straight open. Prefix = Real-time voice document configured (repeated to AI phone configuration) + microphone privileges. The System Digital Assistant entrance is different from our IA and this specification is not done.
- ** privileges stream **: RECORD_AUDIO (not automatically) requested by the user point button in the call panel; to " set " the button after refusal to jump to the details page, ON_RESUME recheck; to jump to the real time voice configuration page with the missing button.
- ** connects to interfaces such as **: Connecting (can cancel) → RESUMED (3 second failed to return to the front desk) →Mikephone front desk service takes a lease → Requesting audio focus → Start-up-Mac (no-empty and system- silent in the first block of 3 second) → Start-up-shows the local two-singled sound sound sound sound → → + + + mm:ss time + red-stroke + 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 red-struck.
- **Dialogue**: User speaks → Server-side VAD transcribes → The model is constrained by prompt words: only one `ultronpro_request` tool is called for each complete utterance and is silent → After strict verification on the App side, it is handed over to the existing chat/work portal for execution → The progress is scrolled with short status lines (up to 12 lines, not including details such as coordinates/schedule titles) → The results are returned to the model as function result → The model only repeats the results once. The panel has a text input box for typing and speaking.
- **Barge-in**: As soon as the user speaks (server speech_started) → the play queue generation is invalidated + AudioTrack pause/flush/play + Cancel unfinished local tasks (does not claim to cancel the effective operation).
- **Hands-free**: Android 12+ `setCommunicationDevice` (wired/Bluetooth headset takes priority over the earpiece; leave the speaker when there is no private listening device), older systems use the speakerphone switch; select the actual communication device of the system to read, hot-swap and refreshed by AudioDeviceCallback; hang up to restore the original audio mode.
- **End**:Hang up the button. / Poster Bar / Call.(MODE_IN_CALL/RINGTONE Or caller's busy. → busy Error)/ Quietly hang up.(The minutes set on the phone are not new -- nobody talks, nobody types,ULTRON-PRO No words, no progress on the mission -- hang up.,Show 'X "The minute is quiet. The call is over.",Do not autotry;It's an option for "the way to talk." 2 / 5 / 10 Minutes, Custom 1–120 Minutes or non-automatic hang-up,Default 5 min;Before point 30 sec ULTRON-PRO You still have it?,That's not new.;No total time limit,AI It doesn't control the phone.)/ Page ON_STOP The text is on the line. finally Lee. NonCancellable Batchback to launch session.
- **The relationship between calls and conversations** (Decided on 2026-11-24): Dialogue is the main link, and calls are just a part of the conversation.
  - **Chat Page**It's a complete conversation.:Every time you talk, you're saving it for the conversation.(Wheel belt `callId`),And the line is like a typed line.;"In the line of the line, the light word is the word "in the line."📞 Voice call. · 9:41"Closed call. · 3:12」("It's been too long."). A line of "speak" is left for a call that doesn't say a word. · 0:05 · "No talk.",Press the switch to close the dialogue.
  - ** page ** only shows this: each opening starts with a blank, the top line "Last time to call KK2KT" has a click on the chat.
  - ** calls: The top right corner of the page, the "phone log" lists every connection to this conversation (time, length, no words indicated), clicks on the opening of the line back to the chat and highlights it, without opening the page; and also has "call settings" to "talk" to "talk."
  - Recording the conversation next to it. `<Dialogue>.json.calls`(Make a call, close it when you hang it up and get it over and for what it is.),Delete the conversation and delete it.
  - The ** page is a normal page of **: Enter the page, return key / closes the button and continues the call; at this point, each of the remaining pages has a green line "Telephone . Return to call" and clocks, and calls back. From the call point taskcards to the task time line and back to the call page.
- **Error UX**: Authentication, connection timeout, disconnection, current limiting, service provider error, microphone no input, audio focus failure, playback failure, each has an independent copy + retry on the spot (attempt++ reruns the entire connection process).

## Audio pipeline and full duplex (established fact, implement it as such)

Microphone AudioRecord(16k mono PCM16,320 Sample/20ms Blocks)→ WebSocket(Double-work real-time services,STT+LLM+TTS All on the service side)→ Down 24k mono PCM16 → Ring Queue → AudioTrack(USAGE_VOICE_COMMUNICATION / CONTENT_TYPE_SPEECH,MODE_STREAM,Unblocked writing)VAD Fully at the service end,Client does not do local VADI'm not doing it. push-to-talk. Up and down the independent process;Sound recordings `Channel<ShortArray>(100)` Back pressure.,Connection buildup period maximum 5 sec,If you spill, you lose, you never leave the sample silent.;Line Up 20ms Frames absolute. deadline pacing;Play Queue Maximum 20 sec(#695 Lessons learned),Next Line Single Pack ≤1 sec. Beep:Local Synthesis 720/960Hz Sine [S] 65ms Fade Out of Convey,Write playback directly,Do not count the level.

## Component list

All new codes are designed for general AOSP: open API capability test + backlink without special exceptions for any type of machine; code / notes / document / does not contain any external project name.

1. **`voice/PcmRecorder`(+~15, re) **:`inputSource` (Calling VOICE_COMMUNICATION trigger platform AEC/NS, initialization failed to retreat MIC), `chunkSamples`, `isSilenced` readings (capability detection, not supporting constant false).
2. **`calls/VolcRealtimeProtocol`(+~80,Change)**:`ultronproActions` Configure item,`ultronpro_request` Tool registration frame,`functionResult` Frames, frames.`synthesize` Frame(Read Repetition)、`response.done` Event resolution.
3. **`calls/VolcRealtimeClient`(+~60,Change)**:`VolcRealtimeConfig.agentTools`、`sendFunctionResult(callId, text)`、`synthesize(text)`、`VolcRealtimeEvent.ResponseDone`。
4. **`voicecall/VoiceCallSession`(~350,New)**:Phone Organization,**Visible Elemental State Machine**(Connecting→MicCheck→Active→Ended/Error;Ban Boolean Collapse,`ensureActive()` Distinguishing External Cancel):RESUMED Wait, focus, check the wheat.(3s First Block + isSilenced + VOICE_COMMUNICATION→MIC Back up.)♪ To the sound, to the greeting, to the play ♪ writer(Reuse CallPlaybackQueue)- I'm sorry.(Queue to be abolished+pause/flush/play+Call route abort.)Quietly hang up.(See above)8 Class Error Text + Try again, echo guard.(The message was shared with the assistant. 500 "User transliteration" discards the circle buffer of the substring,Thresholds adjustable)
5. **`voicecall/VoiceCallRequest`(~120,New)**:The enforcement of the safety gate -- only "on the wheel,final and complete* The user can feed the execution *;`utterance` Parameters and transliteration**Unidirectional**Include verification--utterance It has to be in the rotational writing.,It's longer than transliteration.(The model adds something that the user didn't say.)No one.(No match for consumption should be transcribed);callId One-time(Replay with Heavy Thread);Assistant Quick-Screech;Writes a one-time consumption round.
6. **`voicecall/VoiceCallRoute`(~200, new) **: Voice requests are based on one-time destination (first-to-first-to-first-to-first-to-know) of the chat / task portal; subscription to TaskState for short-state walk; missions need to confirm that / has taken over by prompting "go to the task page"; interrupt the start-up of the uncompleted task; result back to `sendFunctionResult`.
7. **`voicecall/VoiceCallTranscript`(~50,New)**:Events→Turn(Question/Answer/Time)Aggregation,End of writing back to launch session.
8. **`voicecall/VoiceCallService`(~130,New)**:Microphone front desk service + CATEGORY_CALL ongoing Announcements(Contains a hung-up action);`select` Contestation and call suspension;Android 14+ mic FGS Only the front desk.;The page is closed.
9. **`voicecall/VoiceCallAudioRoute`(~120,New)**:Two ways to use the no-tempo + Actual Device for Selected State Reader System + Hot Plug In Refresh + Hangup Restore;Decision-Spacing Pure Functions for JVM Measure.
10. **`voicecall/ui/VoiceCallPage`(Original VoiceCallOverlay)**:A page in the page stack(`Route.VoiceCall`,2026-11-24 Start is not full screen Dialog),Dark Opaque;Top Right ⋯(Phone records / Phone Settings,`VoiceCallRecords`);The remaining green bar on top of the page is in `VoiceCallBar`;The central breathing ball rises and falls with the two-way electric level.(**Draw yourself.**,Reuse VoiceWave/Breathing Languages,Do not introduce third-party particle engines);Statusline scrolling area(≤12 Okay.)+ mm:ss + Hang up. + No mention + Collapse + text input box.
11. ** portal (~30, retro) **: Enter the bar-phone button into the call mode; the capsule menu "Speak chat" is open.
12. ** prompts to **: session instructions makes the model turn only one `ultronpro_request` for each full phrase and only repeats the results once; enters prompts resources.
13. ** string **: About a new 40 x 12 directory (values + 11 locale), localize greetings, uncoding.

## Execution security (the core that must be maintained when transplanting)

The model is a fake for `function_call` - ** to trigger only **: final+complete verification, parameter-relay compatibility verification (not even a matching transliteration), callId one-time weight-relay, echo-clip-back-back-back-back-to-back instructions, and re-transmit-to-back on each round of one-time consumption.

## Test strategy

- JVM: VoiceCallRequest all branches (echo/compatible/one-time/cross-round), full state machine migration (retry attempt++, external cancellation vs internal failure), protocol frame construction and analysis (MockWebServer fake real-time service: registration tool/downstream audio/function_call/interruption), routing decision pure function, transliteration aggregation, backpressure overflow, error → copywriting mapping.
- androidTest: call page smoke (inject fake runCall full chain), permission denial path, fake task execution → status line → function result.
- Real machine matrix + full service link: see Acceptance 3 and 4, record each item in the PR description.

## Risks and Countermeasures

- **Audio path device difference (maximum)**: AEC quality, AudioTrack suspended animation, isSilenced, setCommunicationDevice compatibility - capability detection + fallback chain, the real machine matrix is the acceptance threshold.
- ** echo auto-exercising residual **: Guards are probabilistic when platform AEC is disabled (≥4 string inspiration, possibly by repeating the user ' s assistant ' s words); conservative direction is preferred (reduced execution sensitivity when broadcast) and the threshold is very sharp.
- **Permissions and Policies**: RECORD_AUDIO runtime permission; microphone-type FGS must be hung for continuous recording in the background (Android 14+ can only be started from the foreground); FGS keep-alive + notification hang-up when exiting the background.
- **Power consumption and heating**: Continuous 16k collection + 24k playback + long connection; audio thread `THREAD_PRIORITY_AUDIO`; silently hang up (will not stay on when no one is using it; default 5 minutes).
- **Service-end charges/Limited flow**:Long time and time.;The error file distinguishes between "tried" and "disconfigured".
- **Certificate Separation by Purpose**: The default real-time voice file for call reading; the pitfall of the wrong API for listening/reading written credentials is known, and access is separated according to purpose.
- **Multiple playback source overlapping**: In-process mutual exclusion + generation tokens to block late callbacks (PlaybackTickets is the correct solution).
