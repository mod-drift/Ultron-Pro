# Voice model unified access design

Date: 2026-11-22  
Status: Approved (2026-11-22)  
Work Branch: `worktree-voice-model-integration`

## 1. Goals and reasons

ULTRON-PRO voice input, answering reading and real-time voice calls should be only three ways of using:

```text
Voice input →STT: Audio → text
Answer the phoning TTS: Text → Audio
Live call →Realtime: Audio ↔ Audio KK1KT event
```

The problem is not that the functions are complex per se, but that the three models are separate:

- STT has different configuration forms such as chat service provider model, independent credential streaming service, self-built service and system identification; the chat service provider model will also use one second of silence to try multiple protocols in sequence.
- TTS returns to chat service providers, but needs to write the global "read-only" tag on the service provider's model, affecting chat, visualization, backup and modeling groups.
- Realtime also has independent configuration, credentials, selections and test status.

Only one thing this time: ** uses the same voice model catalogue and adapter mechanism to access STT, TTS, Realtime, and to get three functions to take models from here

The goal is to access a voice model only once at a later stage: configuration services, declaration of abilities and protocols, testing, and functional use. The functional code no longer recognizes the specific service provider, nor guesses the agreement.

## 2. Scope

### Do

- Establish a unified voice service, voice model and model selection data structure.
- Establish a registration and creation mechanism for STT, TTS, and Realtime adapters.
- Migrate all existing speech models, protocols, credential references, selections, and test states.
- Provides a unified voice model management page; existing voice input, reading and real-time settings pages are read from the same directory.
- The only way to get the silent automatic guess is to remove the silent protocol and the global "read-only" rule.
- Register Android system recognition and system TTS as built-in speech models; system TTS uses the standard `TextToSpeech` API to supplement a non-streaming adapter.
- Preserve actual request and response behavior of existing protocols and supplement configuration, migration, adapter and settings page testing.

### Don’t do it

- Does not override recording, player, audio focus, Bluetooth routing or background services.
- No redoing of live calls, carrier calls, task execution or approval logic.
- No new cloud service providers will be added.
- No local model download, wake word or continuous dialogue new features.
- The existing media bugs of normal reading and real-time calls will not be fixed this time; separate tasks will be opened for processing.
- Do not reconstruct the main loop of the chat model, nor merge the chat and picture viewing models into the voice directory.

## 3. Solution selection

### A. Continue to expand the existing configuration

Keeps the `SpeechChoice`, `VoiceChoice`, `CallVoiceProfile` three sets of write paths, making only a single entry on the interface.

Advantages: Few changes. Disadvantages: The bottom is still three sets of configurations and three rules, the new model still needs to be treated separately, and the global "read-only" coupling is still in place. Not adopted.

### B. Independent voice directory, reusing existing accounts and protocols (adopted)

Create a new voice directory that will preserve voice services, model capabilities, protocols and choices. Chat providers can be cited as account sources; voice services are still maintained in the voice directory. The existing STT/TTS/Realtime protocol is gradually being attached to the Unified Adaptor Registration Form.

Advantages: Voice really has only one model access, without rewriteting the chat account system and the existing protocols. Shortcomings: A full old configuration migration is required and the migration compatible code is maintained for the time being.

### C. Insert all voice protocols into the chat `Provider`

Continue to expand the type of protocol and model use of chat providers.

Advantages: A storage category is missing on the surface. Shortcomings: Voice-specific protocols affect the chat, model group and use selection in reverse, which is the source of the current coupling. Not.

## 4. Core model

### 4.1 Separate services, models, and selections

Three concepts are no longer in one `Choice`:

```text
VoiceService: Who is the service, where the account number and the documents are obtained
VoiceModel: Which model of this service, what can be done, what protocols are used separately?
VoiceSelection: Who is currently selected for voice input, reading, real-time calls, and the preferences for the use of the sound / language
```

The suggested data pattern is as follows, and field names can be adjusted to project style when achieved:

```kotlin
enum class VoiceCapability { STT, TTS, REALTIME }

data class VoiceModelRef(
    val serviceId: String,
    val modelId: String,
    val capability: VoiceCapability,
)

data class VoiceService(
    val id: String,
    val name: String,
    val account: VoiceAccount,
)

sealed interface VoiceAccount {
    data class ExistingProvider(val providerId: String) : VoiceAccount
    data class VoiceOwned(val secretId: String) : VoiceAccount
    data object None : VoiceAccount
}

data class VoiceModel(
    val serviceId: String,
    val id: String,
    val displayName: String,
    val stt: SttBinding? = null,
    val tts: TtsBinding? = null,
    val realtime: RealtimeBinding? = null,
)
```

The capability is derived directly from an empty binding, and no more a boolean value is saved that may conflict with the protocol. The same model can have both STT, TTS, Realtime binding; or only one of them. `VoiceModelRef` is enabled, so the same model is clearly configured when used for different capabilities.

### 4.2 The protocol is explicitly configured

Each binding contains a clear protocol that no longer relies on model names or detection results:

```text
SttBinding
├── AndroidSystem
├── AudioTranscriptions
Ideas - ChatInputAudio (clearly recording data writing and whether to attach a transliteration command)
├── GeminiInline
├── DoubaoStreaming
├── FunAsrStreaming
└── BailianStreaming

TtsBinding
├── AndroidSystem
├── OpenAiSpeech
└── GeminiTts

RealtimeBinding
├── VolcDuplex
└── OpenAiRealtime
```

The non-secret parameters required for the protocol are placed in the corresponding binding, e.g. address, geography, resources, ID, operating space. Keys are provided only by account source and do not enter `VoiceModel`.

There are five types of `TranscribeMethod` that are currently being mapped in a visible configuration when moving. The custom chat audio protocol is not automatically rotated if it is written differently in advanced settings.

### 4.3 Usage preferences do not belong to the model definition

The sound, speed, language recognition, automatic reading switches, etc. continue to be used:

- `SpeechSettings` retains system health information and STT usage preferences, and changes the current model to `VoiceModelRef` selection.
- `VoiceSettings` retains `enabled`, `autoRead`, `speakTool`, timbre, speaking speed, streaming preference and word limit, and the current model is changed to `VoiceModelRef`.
- Live calls retain their own usage policy and current Realtime selections.

These settings do not save a copy of the protocol; the protocol is always obtained from a model in the directory.

## 5. Unify directory and account

### 5.1 `VoiceCatalogStore`

Add a unique voice directory to:

- Add, delete, modify and check services, models and account sources.
- Connection test, proficiency verification status of each model.
- Reading and saving of current STT, TTS, Realtime selections, or providing a unified read and write interface to existing usage settings.
- Invalidate old verification status after configuration change.
- Non-secret configuration is written atomically; secrets are still stored encrypted by the existing `KeyCipher`.
- Provide the same status stream to the settings page and adapter factory to avoid reading one set from different pages.

The directory damage must not empty the old configuration or return silently to the default. The old path is used until the migration is completed; after the migration is completed, the damage should show " voice configuration failure to read " and maintain the fixes.

### 5.2 Reuse the chat service provider account, but do not reuse the chat usage rules

`ExistingProvider(providerId)` means the directory using the address of an existing chat provider, Key, request header and model:

- The voice directory does not copy this key.
- When adding a voice model, you can directly select an existing service provider, and then select STT/TTS/Realtime capabilities and protocols.
- Service provider saving and chat model testing are separated. When only voice is configured, the chat tool call test is not sent.
- After the chat service provider is modified, the voice model that references it uses the new account information, and the verification status becomes invalid according to the configured fingerprint.
- Before deleting the service provider, list the voice models that refer to it; after the user confirms, these voice models will be deleted together, and the selection in use will return to a safe unconfigured state and a clear prompt will be given. Leave no unexplained dangling references.

`VoiceOwned` is used for voice-specific accounts, such as the current stand-alone ASR and Realtime configuration. It is still managed by a voice directory and does not open a separate set of settings.

`None` is used in the Android system model and in self-construction services without proof.

## 6. Unified Adapter

### 6.1 One registry, three conversation interfaces

Add a new `VoiceAdapterRegistry` to find adapter by " Capability + Protocol " . The user only submits model references and parameters for this use:

```text
STT adapter → Creates existing SpeechSession
TTS adapter     → Create Existing TtsModel / StreamingTtsModel
Realtime adapter → Creates existing CallRealtimeSession
```

The three interfaces are different and do not have a one-size-fits-all interface that contains all methods. The uniform is configuration, registration, creation, testing and error classification.

Existing `VoiceInput`, `ReadAloud`, Realtime sessions are no longer performed by choice of service provider or model name, but are:

```text
Current VoiceModelRef
→ VoiceCatalogStore Read Models and Accounts
VoiceAdapterRegistry, find adapter
→ Return to original session / model object
♪ Walking the functional logic of the current
```

The model is still in the directory without the capability of the RecognitionService or TTS engine, but in a state that is not available and provides guidance for setting; it cannot disappear silently or be converted to a fee model implicitly.

### 6.2 Migrate existing implementation

- STT: Retain `SystemSpeech`, `ProviderSpeech`, `DoubaoSpeech`, `LiveSpeech` and existing protocols. `Transcriber` requests to be constructed to be re-used by visible protocol and no more to call `detect`.
- TTS: Retain existing OpenAI Speech, Gemini TTS and streaming capabilities. Added system TTS adapter.
- Realtime: Keep the existing two real-time protocols, events and session implementations, and hang the connection configuration to the unified adapter factory.

The system TTS, version 1, generates the full WAV using `TextToSpeech.synthesizeToFile`+`UtteranceProgressListener` and then gives it to the existing `VoicePlayer`. This does not introduce a second play path or change the current reading logic. Initialization, missing language data, missing engines, synthesis failure, cancellation and `shutdown` are all processed in adapters; flowability is declared to be false.

## 7. Unify testing and errors

### 7.1 Distinguish between preservation, connection testing and proficiency verification

- ** saves **: Only local verifications can be kept as "unverified" and no network is mandatory.
- ** connection test **: only show that the address, assurance and protocol handshake is available, and the interface cannot be described as "already sound"
- **Capability Verification**: Real verification based on model type.

Capacity validation:

- STT: The user presses and says a sentence to display the true transcription. It is forbidden to use one second of silence to automatically determine the protocol.
- TTS: synthesize a test text and start playing it from the real playback path; prompts for synthesis failure and playback failure respectively.
- Realtime: Only the connection status will be recorded if the connection is successful. Audio verification will continue to use the existing real-device verification record and cannot be replaced by a handshake.

Configure, account or protocol changes and returns uncertified. Keeps the audio validation records of the existing Realtime and migrates according to the new model.

### 7.2 Unified error classification

The adapter boundary maps existing errors to the speech generic category:

```text
The configuration of / missing certificate / jurisdiction failed. / model or capability does not support /
Network failure / timeout / limit stream / protocol response error /
System capabilities not available / user canceled
```

The protocols retain the original service end error for diagnosis, but the functional pages only deal with uniform categories. Cancelling is not a failure. It is not an option to mix the unresponsiveness of the identification service, the occupancy of the microphone, and the failure of the authority with "microphones are not available " .

## 8. Settings page

Add a new Voice Model directory page, grouping by service, with model lines showing `STT`, `TTS`, `Realtime` capabilities directly.

Displays the corresponding field by capacity when adding or editing:

1. Select the existing server account number or create a new voice service.
2. Fill in the model and state one or more capabilities.
3. Clear selection protocols for each capability; default protocols for preset services are completed and custom services can be modified at advanced level.
4. Save as unverified, or perform corresponding tests.

The voice input, reading and real-time call selection pages still exist, but only "select which model is available + use preferences" and no longer create a service configuration.

Model list interfaces can be used for displays when there is clear information about the molars; hand-filling is not allowed when there is no. Capability cannot be determined by model name, nor multiple protocols may be called in order to determine the capability.

## 9. Old configuration migration

Use one-time, retried, atom-submitted transport:

1. Reads the current `SpeechChoice`, `VoiceChoice`, `CallVoiceProfile` and their account numbers.
2. Creates new services and models. Shares chat accounts using `ExistingProvider`; uses `VoiceOwned` for voice-specific configuration and secure migration documents.
3. Stable retention of original ID or generation of certainty migration ID to avoid retrying to create duplicate services.
4. Original STT protocol value-by-value map; TTS retention protocol, sound, speed, flow preference; Realtime maintains all configuration, current selection, connection testing and audio validation records.
5. New directories, selections and migration marks are not cut to new paths until all the new directories, selections and migration marks have been successfully written.
6. Either fails to continue using the old path and starts the next try; one half of the functionality will not be allowed to move through the new configuration, the other half will be silently defaulted.
7. Old data are not written after migration. Once the new version is validated, the compatible code and the old data are removed from the separate cleanup task.

Upon relocation:

- `Provider.ttsModels` is only used as a migration input for reading old data and no longer participates in chat, picture viewing, backup, model group or voice runtime judgment.
- Whether the chat model is available is determined by chat capability information and actual chat testing; whether the voice model is available is determined by voice directory declaration and verification.
- `Transcriber.detect` and silent detection paths are no longer called on the set page or running.

## 10. Acceptance

### 10.1 Directory and Migration

- The same service can register three models: STT, TTS, and Realtime, and one model can declare multiple capabilities.
- After the migration of each existing STT, TTS, and Realtime configuration, the protocol request parameters and current selections will be the same as before migration.
- Multiple Realtime configurations, independent credentials, region configurations and audio verification records are not lost.
- Migration can be retried if interrupted, without duplication, loss of selections, or leakage of plaintext keys.
- There are clear behaviors for account modification, deletion, directory damage and missing references.

### 10.2 Access and use

- Add a TTS-only service without sending a chat test request; it can be used for reading after saving.
- Only protocols explicitly selected by the user are used when adding STT models, no silent detection or multi-protocol rotation occurs.
- The three usage entries are all created through the same directory and adapter factory, without branching by model name.
- Gold request/response tests for existing protocols remain passed.
- When a certain capability is not supported, block it before selection or clearly mark it in the directory, and do not wait until runtime to report an unexplained error.

### 10.3 System model and real machine

- When system TTS is available, reading can be completed without a Key; missing engines, missing language data, and synthesis failures are all guided by settings.
- System identification and system TTS are tested based on public capabilities and are not branched by manufacturer or build number.
- Validated on official performance packages on real Android devices: System STT, System TTS, One Bulk STT, One Streaming STT, One Streaming TTS and Onboard and Select Migration of existing Realtime.
- This time only access and basic functions are verified, and it is not used to replace complete audio routing, interruption and long call acceptance.

## 11. Implement split recommendations

Detailed mission plans are written separately after design approval, and are fixed as follows:

1. Voice catalogues, model references, adapter registration forms and tests.
2. Existing STT/TTS/Realtime adapter is connected and only new directories are read while running.
3. The old atomic configuration is moved and the old path is retreated.
4. Harmonizes the settings page to keep the / test separate from the account number.
5. System TTS built-in adapter.
6. Delete the silent sound detection and global "read only" running rules and then clean up the old path after returning.

Each step is reversible without all changes being pressed into an unverifiable large submission. The achiever can reposition the class name and file, but it cannot change the direction already set: a unified voice catalogue, three adapters, visible protocols, reuse of accounts without repeating chat-purpose rules, undamaged migration of the old configuration, non-rewriting of media and real-time conversation logic.
