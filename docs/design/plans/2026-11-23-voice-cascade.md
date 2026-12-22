# Speech cascade (listen → think → speak) implementation plan

Prototype: `docs/design/prototypes/2026-11-23-voice-listen-speak.html` (approved).

## Target

- Using the voice call in the inside and the AI caller default, you go "Audience (ASR)" (LLM) and lower the live voice model to advanced options.
- Service Provider → Two-level model: A service provider fills in credentials once to bring out its listening/speaking/real-time model.
- There are more than ten built-in service providers, just fill in the fields you need.

## Access point

Both calls only recognize `CallRealtimeSession` (PCM in, `VolcRealtimeEvent` out):

- AI calls: `CallRuntime.runWork` → `RealtimeSelectionController.callProvider()` → `provider.connect(...)` → `CallPcmBridge`.
- Voice calls: `connect` of `VoiceCallOverlay` → `VoiceCallSession` (requires `ultronpro_request` tool).

The cascades are made into another. `CallRealtimeSession` Achieved by provider The factory is selected by the "telephone" method.`CallRuntime` / `CallPcmBridge` / `VoiceCallSession` The events were dealt with unchanged.

## Module (`voice/cascade/`)

| Category | Duties |
|---|---|
| `FeedRecorder` | `StreamingRecorder` is realized, PCM is pushed from the outside; all existing STT sessions (uploading, legume, FunASR, milling) can be eaten by the telephone |
| `Pcm16` | Byte / Sampling, Linear Retweeting, WAV Parsing |
| `UtteranceDetector` | By volume: Auto-adaptation to noise floor, opening determination, Mute N sec end, single-sent cap, lead buffer |
| `CascadeListener` | One STT session and feed to the audio, and then release, take Final, and then finish |
| `SentenceSplitter` | Comma-terminator to be synthesized by paragraph |
| `CascadeSpeaker` | TTS → PCM → 24 kHz, `Audio` events; can be interrupted |
| `CascadeBrain` | Think: use `LlmBrain` in a single way. Call it `send_dtmf`; apply to `ultronpro_request` - the result of the route is a command in English to read the model, and the model has to be passed over again to say the same thing, so the application does not read the same thing |
| `CascadeVoiceSession` | Arranged above sections with the same output as the real-time model for the sequence of events; rough break |
| `CascadeEngine` | Listen to / by selection. / says, "I want to use two kinds of calls." |

Event engagement: Open `UserSpeaking`, transact `UserTranscript(final, complete, current)`; answer `AssistantAudioStarted` → `AssistantTranscript` → `Audio`... → `AssistantTextEnded` → `AssistantAudioEnded`; interrupt `AssistantInterrupted`; `sendGreeting(text)` synthesis.

## Directory and Selection

`VoiceSelections` Add:

- `engine` (standard/realtime, default standard)
- `think` (light model / main model)
- `silenceMs` (default 1500)
- `bargeIn` (on by default)
- Phone specific: `callEngine`, `callStt`, `callTts`, `callTtsVoice`; followed when null

## Service providers (`voice/vendors/`)

`VoiceVendors` registration form: Each home gives fields, models (listen to / for / in real time) and default sound colours, generating `VoicePresetPlan` when saving.

Multifield map to the existing `VoiceCredentials` three slots without changing storage format:

- Tencent: SecretId → appId, SecretKey → apiKey
- iFlytek: APPID → appId, APIKey → apiKey, APISecret → accessKey
- Azure: Region written into binding.region

New protocol:

| Capacity | Agreements |
|---|---|
| Listen | ElevenLabs, Deepgram, Azure short audio, tent-sent-sent-sent-sent-sent-sent-sent-sent-sent-screech |
| Say it | MiniMax T2A, Volcano TTS, Deck3KT, ElevenLabs, Deepgram, Azure, Ting, Ting-fing |

Several OpenAI compatible families (Groq, Silicon-based flow, think spectrum) use `AudioTranscriptions` / `OpenAiSpeech` plus endpoint.

## Interface

- Voice: Home page ① Listen/Speak/Call Method/Voice Service; ② Listen, ③ Talk, ④ Call Method, ⑤ Real-time Model, ⑥ Service Provider List, ⑦ Service Provider Details, ⑧ Add, ⑨ Fill in Credentials, ⑩ Result.
- Telephone: ⑪ answer calls / make calls / record three tags plus ⚙, ready card; ⑫ listen and speak status during the call; ⑬ preparation list; ⑭ settings; ⑮ listening and speaking for the phone; ⑯ call audio; ⑰ rules; ⑱ opening remarks; ⑲ record details.
- New strings in 12 language directories.

## Order

1. Directory Selection and Servicer Registration Form (JVM test)
2. New protocol (JVM test, by official document)
3. Cascade Engine (JVM test: cut, cut, event sequence, break)
4. Get two lines and ready to make judgment
5. Interface and String
6. Full single measure, perf package, real machine walk-by page and a voice call

## Known limitations

- The mobile phone is only available for microphones, and the telephone "hear" is not available; the preparation list is a reminder.
- New real-time protocols (Bailian Omni, Gemini Live) are not accepted in this round, and real-time is still Volcano and OpenAI.
- Each interface is implemented according to public documents. If there is no real key, only the request/parsing unit test is done.
