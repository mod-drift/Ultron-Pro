# Voice configuration revision implementation plan

Prototype: `docs/design/prototypes/2026-11-23-voice-config.html` (user 11-23 accredited).

Target: Model page "voice" in three rows (spoken input / reading answers / voice calls) + "voice service"; voice that can be made by a chat account automatically appears; access to go-off presets; protocol only appears "high-level custom"; telephone page only concerns the telephone itself, and voice is defaulted to follow voice calls.

Only the migration path (`legacyMigrationComplete`) is changed. The old page remains as it is when the migration fails.

## Key points of current situation

- The user's voice calls and the AI phone call read: "Following" is the status quo, and what is missing is "the phone is designated alone."
- The sound is saved in two copies: `RealtimeBinding.speaker` and `CallConfig.speaker`, which are synchronized in both directions in `CallRuntime`.
- The chat account will not be automatically entered into the directory and must be registered manually on the directory page.
- The portal is scattered: `RolesSection`'s read cards, `SpeechSection`, `VoiceCatalogSection`, and /'s voice service, on the telephone page.

## A data layer (pure Kotlin, write tests first)

1. **`voice/model/ProviderVoiceOffers.kt`**: Presentation of the voice model (official address only) that it can provide from a chat service provider.
   - OpenAI (`api.openai.com`): Transcription, synthesis, real-time speech.
   - Gemini: Inline recognition, TTS.
   - If you can't match it, you can go "auto-defined"
   - `adopt(offer)`: upsert `provider:<id>` service and corresponding model on demand, and then return ref. The service ID must be consistent with the one used for migration.
2. **`voice/model/VoiceVoices.kt`**: List of selected sound (TTS+ real time) for each protocol. The stored custom value is retained and shown as "Custom: xxx " .
3. ** calls are individually designated **: `VoiceSelections` plus `callRealtime: VoiceModelRef? = null` as a follower for null. `RealtimeSelectionController` plus `callCurrent()` and `selectForCalls()`. `CallRuntime` read `callCurrent()`; still read `current()` in the voice call.

## B Voice Group + Three Purpose Pages

1. `ModelSetupScreen`: Change the speaking of RoleCard, `SpeechSection` and `VoiceCatalogSection` to a `VoiceHubSection` with three rows + voice service after migration. Current selection and status of each line of writing (available for / to set).
2. Voice input page: Options = Take your cell phone. + In the directory STT + The chat account was launched. offer. Each with a label (speaks and writes) / I'll tell you what. It's free. / The next set is a "accessible" scenario.
3. Read: TTS option is the same as above. The sound is drawn down to the lower level (from A2), which is speed, flow, and automatically read to read "when."
4. Add a new voice call page: Real-time voice options + sound drop-down + "At this option: AI to call."

## C Voice Service + Default Access

1. Voice service pages are divided into two groups:
   - "From Chat Account": read-only, with ability listed by offer.
   - "Voice specific": cell phone. + In the directory VoiceOwned / None Services.
2. Add pages preset: Volcanic engines (both in the fields of identification and real time), Ali Yunpung (1 for Key+ territory), OpenAI compatible, self-defined identification services. The current table of contents is moved to "Advanced `Definite'.
3. Save and then test item by item, and each of the result pages is shown with the " For... " button.

## D Phone Page

1. The voice and model group is replaced by the line "Who for whom" and the click is the phone voice page: follow / and assigns a separate + sound color.
2. The call configuration dialogue box only leaves opening remarks, default statements, duration; the sound numbering and audio channels are removed from the inside.
3. The cell phone group: the mobile phone phone audio page (channel + two-way measurement), which is blocked at a point when it is visible.
4. Removes the key dialogue box (based on the document to voice service) from the telephone page.

## E Ending

- New strings to complete 12 values directories.
- Unit test: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.voice.*' ... ui.*`.
- Compile `compileDebugAndroidTestKotlin`, install it on a real machine and use the perf package.

Each stage is presented separately.
