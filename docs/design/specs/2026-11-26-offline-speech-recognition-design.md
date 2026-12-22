# Native offline speech recognition design

> Date: 2026-11-26. Status: Achieved (2026-11-27; approved on 2026-11-26) Scope: offline recognition of voice input (speaks, capsules). No reading, real time calls, file transliteration

## 1. Why do it?

- **Many Android phones cannot use voice input. ** ULTRON-PRO currently has only two sources of voice input:
  - Many types do not have this service, or do not respond.
  - Cloud models (`ProviderSpeech`, etc.). Users are required to find service providers themselves.

  When a mobile phone has no identification service available and the user does not have a voice model, `SpeechResolver` can only give a `Why.NoSystemNoModel` or `Why.SystemNoResponse`, and the whole voice input is not available.
- **The backup chain lacks an ending that will not fail. ** #880 Added a voice input backup chain, but the chain is all cloud models, which will encounter network disconnection, current limit and arrears. The local model can be used when the network is disconnected, has no current limit, and is suitable to be placed at the end of the chain.
- **Privacy. ** Audio does not leave the phone.

**How it works**: Any arm64 Android phone can download a voice package of about 100–240 MB and hold down to speak offline. This voice package can be used alone or as a backup only.

## 2. Target, non-target, anti-target

**Goal**
1. Add a new voice input source, "Book-out model": hold on, break hands and recognize the whole thing.
2. The voice packs are downloaded on demand without entering APK. The downloads are sourced from reliable sources, domestically available and can be imported offline.
3. Each document is verified with a SHA-256 written in APK, and only the document that is passed is verified from wherever it comes from.
4. Other Organiser
   - Can be selected as a speech input model.
   - Can be put into `sttFallbacks` fallback chain.
   - The "automated" mode is used when a mobile phone is found to be non-functional.
5. The 13 interface language that covers ULTRON-PRO has a recommended voice pack for each language.

**Non-target (not done in the first version)**
- Streaming offline recognition of words while speaking.
- Offline reading (TTS). The system basically has TTS, with low priority.
- Live calls and AI dictation for incoming and outgoing calls (`callStt`).
- Transcribe existing audio files (`batchModel`). Long audio should be cut into segments first and done separately.
- 32-bit devices (armeabi-v7a) and x86 devices.
- GPU, NPU acceleration.

**Anti-target (if it occurs, it will be considered a failure, even if the function can run)**
- Any model weight appears in the APK, or the APK size increases due to this (see §7 Budget).
- Download and load executable code (`.so`, dex) from the network. Recognition libraries must be distributed with the APK.
- Files that failed validation were loaded.
- Downloads 100 MBs with mobile data when the user is not aware of them.
- When self-contained mobile phones are used, they are quietly replaced by "automatic" offline models, which experience variation.

## 3. Constraints

- **Universal Android**: only uses public API, does not target any brand (CLAUDE.md).
- **License**:
  - Each voice package must come with its own license file and source.
  - Register in `licenses/THIRD_PARTY_NOTICES.md` and the open source license page in the app.
  - Recognize library sherpa-onnx to be Apache-2.0.
- **Release channel**:
  - The voice package is placed in a special Release in the `wangzan101/ULTRON-PRO` warehouse.
  - This Release KK1KT cannot be a "new release" **: The applied updates are `/releases/latest` (`UltronProLinks.LATEST_RELEASE_API`, `UpdateProbe`). To mark pre-release, or to set `make_latest=false` at the time of its publication.
- **Storage**:
  - Place it in the internal directory of the application and do not back it up. Now `BackupEngine.excludedDirs` only has `sandbox` and `library-attachments`, plus the voice package directory.
  - Check remaining space before downloading.

## 4. Solution (selected)

| Programme | Approach | Take it or leave it |
|---|---|---|
| A. straight up | Download from HuggingFace by file, or download the entire package of sherpa-onnx on GitHub | Domestic direct connection HuggingFace is not functional; both fp32, int8 and test audio (SenseVoice package 1 GB, actually only about 230 MB); upstream name change is invalid; permit spread |
| B. ULTRON-PRO hosting itself | A streamlined file is placed in your warehouse with a list of Release, APK | Reuse existing GitHub mirror chain and validation; to maintain the list, confirm that each model allows for distribution |
| **C. B Main, alternative sources and manual imports (selected)** | Each document in the same list contains multiple sources:ULTRON-PRO Release(Chanting chain)→ HuggingFace Official (fixed to a submission)→ Manual Import | Trust is only anchored. APK - Yes. SHA-256So there's more sources; the main source is offline or offline. |

Maintainer 2026-11-26 selects C and confirms that the model can be placed on Release in your own warehouse.

## 5. Design

### 5.1 Voice package and list

**Voice package** is a set of files for a model. The first version prepares four, of which `whisper-small-int8` is an optional package:

| Package id | Model | File (int8 only) | Size (including authorized files) | Languages recommended to | Permission |
|---|---|---|---|---|---|
| `sensevoice-small-int8` | SenseVoice Small (FunAudioLLM / Ali) | `model.int8.onnx`、`tokens.txt` | 240 MB | zh-Hans, zh-Hant, en, ja, ko (also in Chinese) | FunASR 1KT 2KT 1.1: Available, copied, modified, shared, with reference to source and author, model name retained |
| `dolphin-base-ctc-int8` | Dolphin base CTC（DataoceanAI） | `model.int8.onnx`、`tokens.txt` | 104 MB | vi (limited effect), fa (unpredicated effect, limited effect) | Apache-2.0 |
| `whisper-base-int8` | Whisper base（OpenAI） | `base-encoder.int8.onnx`、`base-decoder.int8.onnx`、`base-tokens.txt` | 161 MB | id; es, pt, ru, tr, ar (with limited effect); and all language ends | MIT（OpenAI whisper） |
| `whisper-small-int8` | Whisper small（OpenAI） | `small-encoder.int8.onnx`、`small-decoder.int8.onnx`、`small-tokens.txt` | 375 MB | Not available. Option: more accurate, but slower, and more memory (see § 8.1) | MIT（OpenAI whisper） |

The above table has been modified to take the §8 test (2026-11-26). "Limitation" means that the accuracy rate of §7 has not been measured, but it is best in the first three packages. The exact warehouse, submission, file size and Hash see §8.

The **manifest** is `app/src/main/assets/voice-models/catalog.json`, which is published with the APK, which is the trust anchor. Actual format (generated from `packs.json` by `tools/voice-models/publish.py`, see `voice/ondevice/VoicePackCatalog.kt` for parsing):

```json
{
  "schema": 1, // Manifest structure version, not considered a packaging error
  "release": "https://github.com/mod-drift/Ultron-Pro/releases/download/voice-models-v1/", // Release download prefix, shared by all packages
  "packs": [
    {
      "id": "sensevoice-small-int8",
      "version": 1,
      "backend": "sherpa-onnx", // Which inference backend to use (§5.4.1)
      "family": "sense_voice", // The model type in the backend; the model configuration corresponding to offline recognition in sherpa-onnx
      "displayName": "SenseVoice Small",
      "languages": ["zh", "en", "ja", "ko", "yue"], // Model knowledgeable language (ISO 639 language part)
      "recommendedFor": ["zh-Hans", "zh-Hant", "en", "ja", "ko"], // App interface language code, consistent with AppLanguage (Indonesian is id, not in)
      "files": [
        { "name": "model.int8.onnx", "role": "model", "size": 239233841, "sha256": "c71f0ce0…cd51" },
        { "name": "tokens.txt", "role": "tokens", "size": 315894, "sha256": "f449eb28…a1dc" },
        { "name": "LICENSE", "role": "license", "size": 5306, "sha256": "7dba975a…84f8",
          "url": "https://raw.githubusercontent.com/modelscope/FunASR/58830eca4012644aac0c3218c3ccc7d98f003fda/MODEL_LICENSE" }
      ],
      "license": { "name": "FunASR Model License 1.1", "file": "LICENSE", "attribution": "SenseVoice Small by FunAudioLLM (Tongyi Lab, Alibaba Group), …" },
      "upstream": "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/"
    }
  ]
}
```

- Release The address is top floor. `release` Add `<Packageid>--<Filename>`. Upstream address is packaged. `upstream` Add file name; file is written separately on this document when it is not there (permit) `url`, same fixed to submission.
- The license file itself is also listed as a file in `files`, and is verified and put into the installation directory together.
- The list will only be updated when a new version of the app is released. The app does not read the list from the Internet, so others cannot change what it wants to download.
- To change the model or correct the hash, send a version of the app.

**Publish script** `tools/voice-models/publish.py` (development script, put `tools/`):
1. Press a fixed submission to pull the required files from HuggingFace and check them with the upstream SHA-256.
2. Attach the licence document.
3. Upload to `voice-models-v1` KK1KT, marked pre-release, or set up `make_latest=false`.
4. Generates the size and Hash of the `catalog.json`.

Release file name pack id prefix (e.g. `sensevoice-small-int8--model.int8.onnx`) because GitHub Release attachments do not support directories.

### 5.2 Download

Reuse download mechanisms in `about/`: `ProxiedApkDownload` practices, KK2KT user mirror list, `NetProxy` application agent. Draws out a **-style tape-check downloader, **, App update and voice package sharing, without writing another set for voice.

Now, `ProxiedApkDownload` is "One file, one process, one process, one process, and one, one, and then `start` will cancel." So this step is ** to change **, not just move
- One task can download multiple files.
- App updates and voice packs are independent tasks and do not cancel each other.
- The same voice package can only have one task at the same time.

- **Source Order**:
  1. The user 's GitHub mirror (`UpdateMirrors`, order of user queue) is added to the Release address.
  2. Official Release address.
  3. HuggingFace fixes the submission address.

  If a source fails or the verification fails, the next one is the next.

- ** addresses verify **: `ApkIntegrity.requireTrustedDownloadUrl` now accept only the address at the end of `.apk`. A generalization is needed, or an equally rigorous version is needed, and only the address and " Mirror prefix + List address" are accepted.
- **Download by File**: Write first `<Documentation>.part`size and SHA-256 Change the name of each document.
- **The whole package of atoms takes effect**:
  1. Down to `voice-models/.staging/<Packageid>-<Version>/`。
  2. After all the documents were passed, they were renamed. `voice-models/<Packageid>/<Version>/`。
  3. And delete the old version.

  There is no separate "installed" log file: the version catalogue is in, and each file in the list is in, and is in, size-appropriate, even if it is installed (see §5.2 "Time for verification").

  staging was cleared when the stopover failed and the old version installed was not affected.
- ** network **: Voice packages are only downloaded when the user point "down" is not downloaded automatically from the backstage, so ** does not bind Wi-Fi**. The approach is the same as manually downloading App updates: walk `NetProxy`, do not bind the network.
  - Use `ConnectivityManager.isActiveNetworkMetered()` before starting to determine: if it is a network that is billed by traffic (mobile data, hotspot, etc.), pop up a window to indicate the size first, and then download after the user confirms.
  - Users who use SOCKS application proxy can also download without binding Wi-Fi (the path bound to Wi-Fi does not accept SOCKS, see `wifiBoundClient` in `ProxiedApkDownload.kt`).
- **Space**: Check the remaining space before downloading. There must be at least the package size plus a certain margin (the specific value is determined by the implementer). If it is not enough, it will prompt directly and the download will not start.
- **Progress and Interruptions**: The settings page displays progress and can be canceled. After the process is killed, it is considered a failure and the user can try again. Whether to support `Range` breakpoint resume download is decided by the implementer, and it does not need to be done in the first version.
- ** verification time **: Once after downloading. Then only the size is checked for each load, and Hasi is not recalculated every time, because 230 MB is too slow. When loading failed, the hint is "Voice packages are broken, please download again".

### 5.3 Manual import

For users who are completely offline or who are not moving from all sources.

- The voice package of the set pages contains "import from the file".
- Use the system file selector to select a zip whose contents are the files of the package, with or without the package id subdirectory. You can also select multiple files separately, and the interaction is determined by the implementer.
- Check file names, sizes, and SHA-256 against a checklist one by one when importing. Install only after everything is correct. Follow the same staging and rename process as in §5.2.
- Files not in the list are ignored; files that are missing or have incorrect hashes are rejected and the file is specified.
- The card provides a "replicate download address" and users can use the computer to copy the phone.

### 5.4 Recognition engine

- **Dependencies**: Android AAR of sherpa-onnx, using a fixed version (the latest is v2.0.3 when writing the design).
  - Select the version of the "static link onnxruntime" only to keep `arm64-v8a`.
  - AAR not on Maven: put it in a repository (e.g. `app/libs/`) and note the SHA-256, or build from source. It is decided by the implementer, but the version must be fixed and reproducible.
  - Added `THIRD_PARTY_NOTICES.md`.
- **Not arm64 Equipment**: If this source is not available, the interface says "This device does not support offline identification". arm64 the treatment of the`app/build.gradle.kts` The following is a comment:
- ** is used as an offline identifier (**:sherpa-onnx) for `family` fields, and is configured to the `family` field of the list. The file is based on the top configuration of `role`, not the filename. The input is the single channel of 16 kHz, `PcmRecorder` and `Wav`, which is now the format and needs confirmation when it is achieved.
- **Language parameters**:
  - SenseVoice and Whisper support specified languages and also support automatic.
  - What is passed in at runtime is the identification language tag (such as `zh-CN`, `SystemSpeech.speechTag(...)` from `VoiceInput`), not the interface language code.
  - Take the language part of the tag (`zh`, `en`...) and compare it with the `languages` of the list: specify the language if it is in it; if not, use automatic detection.
- ** timeout **: The entire existing segment identifies 30 seconds at a maximum level (`ProviderSpeech.TRANSCRIBE_TIMEOUT_MS`), and the timeout is marked as `ModelError.Network`. This machine identifies it as not fit, otherwise the slow machine displays a false "unconnected" or is cut to a cloud-end model when it is broken.
  - The local recognition limit is: 3 times the audio duration, at least 30 seconds.
  - The time to load the model for the first time is not included in the upper limit. Loading starts in the background when you press speak, and occurs simultaneously with recording.
  - The timeout is recorded as a local error (see §5.5 "Frust Category"), not as a network error.
- **Loading and Memory**:
  - The model is loaded in the background thread when used for the first time, and will persist thereafter.
  - Released when idle for a period of time, or when the system `onTrimMemory` is called. How long it remains idle is up to the implementer.
  - Loading failure (file corruption, insufficient memory) is converted to `VoiceModelError`.
- ** thread **: Recognize running on `Dispatchers.Default`, and the number of threads is "the smaller one in the CPU nuclei and 4". The implementer can re-modulate with §8.

### 5.4.1 Extensible: can be connected to any speech-to-text model

Release 1 contains only three packages, but the structure is not tied to three. A new model is divided into three scenarios, and changes are made more downward:

| New Model | What do you want to change? |
|---|---|
| sherpa-onnx Supported Types (Paraformer, Zipformer, Moonshine, FireRedASR, NeMo etc.) | Only `catalog.json`, one article, one version of App; no code |
| sherpa-onnx supported type but not yet answered here | A configuration map of `family` in `SherpaOnnxBackend` Riga (a branch) |
| Other reasoning libraries (e.g., whisper.cpp, Vosk) | New `OnDeviceSttBackend` achieved, registered in the register; library followed by APK release (counter-target: no downloadable code) |

**Interface** (all in the `voice/ondevice/` package of `app`, the pure Kotlin part can be tested on the JVM):

```kotlin
/** An inference backend, such as sherpa-onnx. Find it by the backend field of the manifest. */
interface OnDeviceSttBackend {
    val id: String                                   // "sherpa-onnx"
    fun supports(family: String): Boolean            // This backend doesn't recognize this model.
    fun abiSupported(): Boolean                      // Can this device run?arm64 Test)
    /** Load an installed and verified package; OnDeviceSttException is thrown on failure. May be very slow, adjusted in background thread. */
    fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine
}

/** A loaded model will reside in memory until close. */
interface OnDeviceSttEngine : AutoCloseable {
    /** 16 kHz mono PCM in, text out. language is the ISO 639 language part, null is autodetection. */
    suspend fun transcribe(pcm: ShortArray, language: String?): String
}

data class EngineOptions(val threads: Int)

/** A package in the list, plus the installation location; files takes the path according to role. */
data class InstalledVoicePack(val entry: VoicePackEntry, val dir: File) {
    fun file(role: String): File
}
```

- `OnDeviceBackends` is the backend registry, the same as `VoiceAdapterRegistry`: pass in the list during construction, and replace it with false when testing.
- `OnDeviceSttAdapter` (§5.5) only recognizes these two interfaces and does not know the existence of sherpa-onnx.
- When parsing the manifest, packages with `backend` not in the registry, or `supports(family)` set to false, will not be displayed (older apps will not crash after reading the new manifest).
- **Not available in the first version**: Users can import models that are not in the list (custom models). Then the user needs to ensure that the file is trustworthy. The trust anchor is no longer just a hash in the APK, but must be designed separately. The interface is not in the way: the custom package is also a `VoicePackEntry`, but from a different source.

### 5.5 Access the voice directory

- **New protocol**: `SttProtocol` plus `OnDevice` (serialization name fixed).
- **Service and model storage directory snapshot**:
  - When installing the voice package, write to the directory snapshot (`VoiceCatalogSnapshot`):
    - Fixed service `VoiceService("on-device", …, VoiceAccount.None)`, written when first installed.
    - This bag corresponds to the one. `VoiceModel`：`stt = SttBinding(SttProtocol.OnDevice, endpoint = Packageid)`，`origin = Builtin`。
  - It exists in the snapshot like other models, so the sorting logic (`fallbackUsable`, `pruneSelections`) of `requireModel`, `backupsFor` and `VoiceCatalogStore` does not need special processing.
  - It cannot be generated temporarily every time like `android-system`: then it will be deleted from the backup chain every time it is cleaned up.
- **When the file is no longer available** (restoring from backup: the snapshot is backed up, but `voice-models/` is not backed up; or the file is deleted or damaged):
  - The models and selections in the snapshot are retained and not deleted quietly.
  - The Times "Speaker Packs Not Installed": `VoiceModelError.IncompleteConfig`, with the reason that allows the interface to be distinguished.
  - The interface is "downloadable" when you select a list and a voice package card, which can be used directly without a re-select.
- **When the user deletes the voice package on the card**: delete the file and delete the corresponding model in the snapshot.
  - This is selected: Back to Auto, ** is not "Closed" when ** has its existing deleted model (`VoiceCatalogStore.pruneSelections` is now set as `SttSelection.Off`).
  - Reason: The current rules are closed to keep the switch from being a costly server; "automated" only uses a mobile phone to identify itself or another machine's voicebag, without paying for it or giving it out.
  - So we need to add a special case here and add a test to fix it.
  - If it exists in the backup chain, delete it according to the existing rules.
- **Adapters**: `SttAdapters` plus an `OnDeviceSttAdapter`.
  - `utterance()` returns the transliteration "WAV in, text out" so it automatically applies to `transcribeChain` and `VoiceFallbacks`.
  - `start()` uses `ProviderSpeech` (`PcmRecorder` records, and then transcribes after releasing), which is consistent with the existing whole segment recognition.
  - When you recognize empty text, you can do it as you already have.
- **Backup chain**: `OnDevice` adds `UTTERANCE_STT_PROTOCOLS` so that it can be used as both a chain head and a backup. Not going through the key pool because it is `VoiceAccount.None`.
- **Failure classification**: Each failure of this machine will change to the next model (`VoiceFailover.canTryNext` is true). Reason: When the local model is used as the chain head, the user is equipped with cloud backup, hoping that someone will take over when the local machine fails.

  | This is a failure | Map to | Do you want to change the next one? |
  |---|---|---|
  | Voice packs were not installed or files were missing | `VoiceModelError.PackMissing` (category `INCOMPLETE_CONFIG`) | Yes (existing rule: `INCOMPLETE_CONFIG` is true) |
  | File damage, model failed loading, memory deficiencies | `VoiceModelError.OnDeviceFailed` (category `SYSTEM_UNAVAILABLE`) | Yes (the current rule is true) |
  | Recognize timeout (§5.4) | ** is not ** 2KT | Yes |
  | Identification of empty text | It's not a failure | Yes |

  It's a failed link, and it's a failure to alert the user. Without the chain, `VoiceFailover.run` will skip the one that is not fully configured before trying. This is the current behavior.
- ** "Auto" does not use the backup chain **: Maintain the status quo. `backupsFor` returns to the support chain only when it selects a specific model. The support chain is used to "select a specific model" and "Auto" is used between the mobile phone self-identification and the machine's voice package.
- **Do not use local voice package for calls** (first version):
  - Like `SYSTEM_STT_REF`, exclude the `OnDevice` model in `CascadeEngine.listenRef`.
  - Voice packages are not displayed in the dictation model selection list for in-app calls and AI calls.
  - Reason: Whisper takes about 4 seconds to produce a word every 5 seconds, and the delay in a call is too high. Users who only have offline voice packages will get `StandardBlocker.NoListenModel` when making calls, which is the same as current users who only use the built-in recognition on their phones. Later, when the actual measured speed is enough, let it go alone.
- ** "Auto" sequence of **: Change the `SpeechChoice.Auto` branch of `SpeechResolver` and the model for Auto when `VoiceInput` is in session.
  1. The cell phone will be used to identify itself with it (change, it will be able to write while speaking).
  2. Otherwise, there are voice bags installed and recommended to the current language recognition using it.
  3. Otherwise, there are any installed voice packs that use it (using automatic detection when models do not support this language).
  4. Otherwise, the status quo (`Why.SystemNoResponse` or `Why.NoSystemNoModel`) is maintained, but a "download offline voice pack" is added to the hint.

  To meet the counter-target: offline models are only used when mobile phones are self-contained to recognize them as non-functional.

### 5.6 Interface

- ** voice setting ** (`voice/ui/`) adds a "offline voice pack" section, each with a card
  - Name, supported languages, size, license.
  - Status: Not downloaded/Downloading (progress, cancelled)/Installed (version, space occupied, deleted)/Damaged (re-download).
  - The post is part of our special coverage Global Voices Online.
  - The package recommended to the current interface language is at the top of the list and labels "Recommended".
- ** voice input model selection list **, installed in parallel with other models, labeled "Block offline".
- **`Why.NoSystemNoModel` / `Why.SystemNoResponse` presentation site**，Kaichi direct entry.
- **Do not promote downloads on first launch. **
- **Copywriting**: 13 languages must be translated and passed `python3 tools/i18n/translations.py check`.
- **Accessibility**: Progress and status must be readable by screen readers.

### 5.7 Storage location and cleanup

- Install directory:`filesDir/voice-models/<Packageid>/<Version>/`，staging The directory is... `filesDir/voice-models/.staging/`。
- `BackupEngine.excludedDirs` plus `voice-models`, a backup note indicates "speak package is large, not backed up, and then redownload".
- Clean up the remaining staging directories and non-current version directories when the app starts.
- The version of a package in the list is up and the old version installed is always available; the card shows "New version" and the user decides whether to update it or not.

## 6. Test

- **Unit Testing (JVM)**
  - Manifest parsing, and consistency of the manifest itself:
    - Every package comes with a license file and the hash is 64 bit hex.
    - `recommendedFor` for all packages taken together cover all 13 interface language codes of `AppLanguage` (`zh-Hans`, `id`, etc.).
  - Identify the mapping of language tags (`zh-CN`, `id-ID`, etc.) to the model language.
  - Natively recognized timeouts, and failure classification (§5.5 table).
  - The quoted audio package is not available after the backup has been restored: choose to keep it and show " Need to download".
  - Delete the selected voice pack and return to "automatic"; call excluded the voice pack.
  - Downloader: Sources are switched in sequence; if the verification fails, the source fails; atomicity of staging and renaming; cancellation; insufficient space.
  - Import: missing files, multiple files, incorrect hashes, with or without subdirectories.
  - The address verification only allows for the list address and the "Photo prefix + List address".
  - Directory access: cleanup selection and backup chain after uninstallation; `eligible` includes `OnDevice`; Auto four-step sequence.
  - Backup exclusions.
- **Instrument testing (real machine)**
  - Status switching and screen reading copy of the voice pack card.
  - "WAV in, text out" with a small or real model of a test kit.
  - The cloud model at the head of the backup chain failed intentionally and the offline model took over.
- **Publish script**: Single test of `tools/voice-models`, covering hash checking and file name splicing.

## 7. Budget and acceptance

- **APK size**: The arm64 package increases by ≤ 20 MB (statically linking the arm64 part of onnxruntime), which is measured during implementation and written into PR. When the general package only carries arm64 `.so`, the increment is the same.
- **Recognition speed** (mid-range arm64 machine, about Snapdragon 7 series or equivalent): 5 seconds of speech on SenseVoice ≤ 1.5 seconds to produce words, on Whisper base ≤ 4 seconds (the time of loading the model for the first time is not included). If it is not achieved, please write down the actual measured data in the PR, and then decide whether to change the model or accept it.
- **Memory**: resident increases ≤ 400 MB after loading (SenseVoice int8). Low-memory devices may be recycled by the system, with a loading failure prompt indicating the problem.
- ** accuracy rate **: The daily 10 sentence for each interface language (e.g. "Open settings" "Call your mother late") is generally recognized by the recommended package. Words that do not meet the standard are replaced by other packages, or the label "with limited effect".

## 8. Verification before implementation

1. Dolphin for vi, in, ar, fa, tr, ru, and Whisper 8KT for es, pt. Amend the recommendation table for § 5.1 as a result.
2. Get the exact warehouse and fixed submission on the HuggingFace package, and the exact file list and size.
3. Confirms the actual volume of the arm64 component of sherpa-onnx v2.0.3 static link version of AAR, and whether its Kotlin API is `OfflineRecognizer` plus `OfflineModelConfig`.
4. Confirms whether SenseVoice is exported in Chinese (quantity or jiggle). If you need to convert, the first version will not be rotated, as indicated in PR.

### 8.1 Verification results (2026-11-26)

**How to measure**
- No live recordings. Run on Mac using sherpa-onnx 2.0.3 Python package, 4 threads.
- Audio synthesized using macOS `say` and converted to 16 kHz mono WAV. One system voice per language.
- Every language with a daily instruction for the 10 sentence has the same meaning (open settings, text to mother that she is late, open blue teeth ...).
- The error rate (CER) is calculated by words for China, Japan and Korea, and the error rate (WER) for other languages is calculated by words. Remove punctuation and unify capitalization before comparison; convert both Chinese characters to simplified Chinese first.
- The error in " approach pair" means that no more than 20%. At least 7 is close to the right sentence and is a good achievement.
- **Synthetic speech is cleaner than real people, but the actual effect will be worse. ** The speed and memory on the mobile phone are not tested in this step, but will be tested on the real machine during implementation.

**1. Effects of each language** (each cell: error rate / number of nearly correct sentences; bold fonts are recommended packages)

| Interface Language | SenseVoice | Dolphin | Whisper base | Conclusions |
|---|---|---|---|---|
| zh-Hans | **0.00 / 10** | 0.00 / 10 | 0.06 / 8 | Achieved |
| zh-Hant | **0.00 / 10** | 0.00 / 10 | 0.04 / 8 | Achieving standard, but output is no (see 4) |
| en | **0.02 / 10** | Not supported | 0.00 / 10 | Achieved |
| ja | **0.03 / 10** | 0.10 / 9 | 0.17 / 7 | Achieved |
| ko | **0.04 / 9** | 0.18 / 6 | 0.11 / 7 | Achieved |
| id | Not supported | 0.26 / 5 | **0.16 / 7** | Achieved |
| ru | Not supported | 0.33 / 5 | **0.21 / 6** | Limited effect |
| es | Not supported | Not supported | **0.33 / 5** | Limited effect |
| pt | Not supported | Not supported | **0.33 / 4** | Limited effect |
| tr | Not supported | Not supported | **0.32 / 4** | Limited effect |
| vi | Not supported | **0.21 / 5** | 0.34 / 4 | Limited effect |
| ar | Not supported | 0.73 / 1 | **0.61 / 0** | It's not working. It's not working |
| fa | — | — | — | Unquantified: macOS without Persian sound and three model warehouses without Persian sample audio |

- fa recommends Dolphin: Dolphin, which is available in the official language list of the country, has been trained in the Middle East language.
- Dolphin does not actually support en, es, pt, tr. The output when identifying these languages ​​is messy and cannot be used as a guide for them.
- The errors in Whisper base are mostly mishearing of near-syllable words, not truncation.
- Another test. Whisper smallint8375 MBas optional package `whisper-small-int8` Put it on the first edition:es 0.10 / 8pt 0.06 / 9ru 0.09 / 9vi 0.11 / 7, all meet the standards;tr 0.29 / 5ar 0.55 / 0 It's still not up to the target. Mac Top base Slow. 2.7 Double, on the phone. 5 I'm gonna need a second voice. 10 It's not recommended to any language;esptruvi Should we push it?
- Real machine measurement during implementation (arm64 flagship processor, 4 threads): 5-second voice Whisper small takes 2.0–2.9 seconds (es 2.7, pt 2.0, ru 2.9, vi 2.7); the same batch of sentences es 0.04/9, pt 0.09/8, ru 0.09/9, vi 0.09/8, significantly better than Whisper base (es 0.33, pt 0.26, ru 0.21) and Dolphin (vi 0.21). However, the process memory during recognition is about 0.85 GB more (budget 400 MB; Whisper base is about 0.42 GB, also slightly more), and the speed on mid-range machines has not been tested. **Decision**: The default recommendation remains unchanged, Whisper base is still recommended for es, pt, and ru, Dolphin is still recommended for vi; Whisper small is left as an optional package and is not recommended for any language. It is up to the maintainer to decide whether to push it in the future. You can consider doing a capability test based on memory size (recommended only for mobile phones with enough memory).

**2. Warehouse and files** (all exported by sherpa-onnx author csukuangfj on HuggingFace, pinned to the commit below)

| Package id | Warehouse | Submit | Documentation (bytes) |
|---|---|---|---|
| `sensevoice-small-int8` | `csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17` | `2365baeacb507f821a0c8120fcee3d484dba7a07` | `model.int8.onnx` 239,233,841；`tokens.txt` 315,894 |
| `dolphin-base-ctc-int8` | `csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02` | `1f3a53d0ecf658f8b0974e2cfde368eee40732fa` | `model.int8.onnx` 103,729,802；`tokens.txt` 504,662 |
| `whisper-base-int8` | `csukuangfj/sherpa-onnx-whisper-base` | `bb53ee204431c90d314c1cc08d28d23e5b7927cc` | `base-encoder.int8.onnx` 29,120,534；`base-decoder.int8.onnx` 130,672,026；`base-tokens.txt` 816,730 |
| `whisper-small-int8` (optional, more accurate, but slower, more RAM, no language recommended) | `csukuangfj/sherpa-onnx-whisper-small` | `8f3c18b358db4d1f2fc1eae49d75cd20989e4309` | `small-encoder.int8.onnx` 112,442,483；`small-decoder.int8.onnx` 262,226,114；`small-tokens.txt` 816,730 |

- After downloading, I checked one by one: the large model file is consistent with the LFS SHA-256 given by HuggingFace, and the small file is consistent with the git blob hash. The SHA-256 of each file is written into the manifest by the publish script.
- SenseVoice also has a `…-int8-2025-09-09` repository. It is a fine-tuned version of ASLP-lab using Cantonese data (WSYue-ASR). It is not an official general version and is not used.
- **The license file is not in the HuggingFace repository**. It must be taken from the original repository of the model and fixed to submission:
  - SenseVoice: `MODEL_LICENSE` for `modelscope/FunASR`, commit `58830eca4012644aac0c3218c3ccc7d98f003fda`. The `LICENSE` in the HuggingFace repository only has a one-line link and cannot be used as a license file.
  - Dolphin: `LICENSE` for `DataoceanAI/Dolphin` (Apache-2.0), commit `bb70b9c0cab1235b8458141819c0ba92773d3b41`.
  - Whisper: `LICENSE` (MIT) of `openai/whisper`, shared by both Whisper packages, commit `6e3be77e1a105e59086e3e21ff5f609fd6fa89a5`.
  - So there is no alternate source for license files on HuggingFace. The source address of the publishing script must be recorded separately according to the file, and cannot be spelled after `upstream`.

**3. sherpa-onnx AAR**
- v2.0.3 is the latest official version (2026-11-22). The file name of the static link version is `sherpa-onnx-static-link-onnxruntime-2.0.3.aar`, 39,999,115 bytes, SHA-256 `7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4` (consistent with the one given by GitHub).
- arm64-v8a has only one `libsherpa-onnx-jni.so`, 24,914,464 bytes, designed. Approximately 9.3 MB compressed. ULTRON-PRO uses `useLegacyPackaging = true`, and `.so` is compressed in the APK, so the arm64 package increases by about 9–10 MB, within the 20 MB of §7.
- AAR also contains libraries for armeabi-v7a, x86, and x86_64 (a total of about 30 MB after compression), which need to be excluded during packaging, leaving only arm64-v8a.
- Kotlin API is consistent with the design, package name `com.k2fsa.sherpa.onnx`:
  - `OfflineRecognizer(assetManager = null, config)`, loaded with file path. The constructor will throw an exception if the configuration is incorrect.
  - `createStream()`、`decode(stream)`、`getResult(stream).text`、`release()`。
  - `OfflineStream.acceptWaveform(samples: FloatArray, sampleRate)`: What you want is a floating point number from -1 to 1, not `kotlin.ShortArray`, you need to convert it yourself.
  - `OfflineModelConfig` contains `senseVoice`, `whisper`, `dolphin`, as well as shared `tokens` and `numThreads`.
  - `senseVoice.language`: The empty string is automatic, it can also be zh, en, ja, ko, yue. `whisper.language`: empty string is automatic. `dolphin` has no language parameters and is always automatic.
- **Whisper needs to set a stream option**: v2.0.3 defaults to a maximum of 6 tokens per second of speech, and short commands will be truncated. Each stream calls `setOption("max_tokens_per_second", "25")` before `decode`. This is how the table above is measured.
- Whisper has two language codes that differ from ISO: `iw` for Hebrew and `jw` for Javanese.

**4. Traditional Chinese**: SenseVoice and Dolphin output are both in Simplified Chinese, all 10 sentences are in Simplified Chinese. According to the original plan, the first version will not be converted, which will be explained in the PR. Whisper base outputs mixed simplified and traditional when zh is specified.

**Speed reference** (Mac, for reference only): Voice processing time per second, SenseVoice is about 0.015 seconds, Dolphin is about 0.008 seconds, Whisper base is about 0.08 seconds, Whisper small is about 0.23 seconds.

## 9. Things decided after review (the designer’s judgment can be overturned by the maintainer)

The reviewers have asked the question of 6 from the perspective of the implementer, and the designer has determined it in accordance with the current code, and wrote the corresponding subsections:

1. The speech pack model is stored in a directory snapshot and is not generated on a temporary basis; the selection is kept while the file is absent and the label "needs to be downloaded" (§ 5.5).
2. The selected voice bag is deleted and returned to Auto, without setting the existing rule for deleting the model "Close" (§5.5).
3. The first version of the call does not use a speech kit (§5.5).
4. This machine recognizes its own timeout (almost 30 seconds, excluding loading) and does not remember a network error (§ 5.4).
5. The downloads are not bound by Wi-Fi, and the traffic-based network confirms that SOCKS agents are available on a regular basis (§ 5.2).
6. "Auto" does not use the aid chain.

Three additional amendments were made by code:
- Language codes are changed to `zh-Hans`, `id`.
- The failed classification of this machine has been changed to a clear map, instead of "just as it is now."
- The downloader needs to be modified, not just extracted.

## 10. Leave it to the implementer to decide

- How to extract the universal downloader from `about/`, and in which package it is placed (app layer, such as `net/` or `download/`).
- Whether the AAR is put into the warehouse or built from source.
- Naming rules of Release attachments, breakpoint resumption, remaining space, idle release time, and number of identification threads.
- Specific interactions when importing: select a single zip or multiple files.
- The specific layout of the package card, using existing components such as `ListRow(…)`.

## 11. Documentation

- Update `docs/dev/architecture.md` §16 "Voice Input" on realization: Add offline source, list of voice packages, download and import, Auto order.
- Add sherpa-onnx and three models to `licenses/THIRD_PARTY_NOTICES.md`.
- The user files a "offline speech package": where to download, how to import, how much space to spend.
