# Qianwen real-time speech recognition: self-built service and Alibaba Cloud Bailian

This document is divided into two parts:

- ** wants to deploy its own identification service, ** (this is where the "deployment instructions" page is opened): look at the "self-built services" below.
- ** wants to know or modify the App piece of **: From "entry and configuration" to the back.

## How to deploy self-built services

App has only one requirement for self-built services: the WebSocket message in the "self-built service" section, and the mobile phone is connected (usually a machine with a graphic card in the local area network). The account number and key are not required.

### Supported models

| Model | How? |
|---|---|
| Fun-ASR-Nano（`FunAudioLLM/Fun-ASR-Nano-2512`） | Real-time service with a Fun-ASR warehouse, open the box |
| Qwen3-ASR（`Qwen/Qwen3-ASR-1.7B`） | Without a ready-made protocol service, put yourself in front of vLLM |

Two fillers are found in App: Self-built subpages fill "host: port" with "connect and use" points. App does not distinguish between models across the other side, and the interface is called "Tuan asked" (self-built).

### Fun-ASR-Nano

Use the LD0KL to start service with the KK0KT, which is installed in the docs/realtime_demo.md. The port is automatically filled with the host when the default port 10095, App is filled with the host.

### Qwen3-ASR + vLLM

Three steps: vLLM hosting model, change a dialogue template to a level that goes up front to the front of the message set that says KK1KT. The following parameter runs through vLLM 0.25.1.

**Step 1: Build the model**

```sh
vllm serve Qwen/Qwen3-ASR-1.7B --host 127.0.0.1 --port 10098 \
  --max-model-len 4096 --gpu-memory-utilization 0.2 --chat-template chat_template.jinja
```

- `--max-model-len`: Defaults to 65536 when not added. If the video memory quota is small, it cannot be used. 4096 can play about 5 minutes of audio (about 13 tokens per second), and a maximum of 60 seconds is enough for a paragraph.
- `--gpu-memory-utilization`: The weight occupies about 4 GB of video memory, and the rest is the cache for concurrent requests, which is determined by the size of the graphics card.
- Only monitor the local machine; the external one is the front end of the third step.

** Step 2: Let the dialogue template support ** "What Starts with Response"

`chat_template.jinja` is the dialogue template with the model (the content of chat_template.json in the weight directory) plus two: the text of assistant messages is also stored in the cycle where system texts are collected; the original text of assistant messages is written as the beginning, unterminated of the response when it ends.

```jinja
{%- elif m.role == "assistant" -%}
  {%- set ns.has_prefix = true -%}
  {%- set ns.prefix = ns.prefix + m.content -%}
{# system, user, both of which are graph-on-model writings... #}
{%- if ns.has_prefix -%}
{{- "<|im_start|>assistant\n" + ns.prefix -}}
{%- elif add_generation_prompt -%}
{{- "<|im_start|>assistant\n" -}}
{%- endif -%}
```

Request to bring `"add_generation_prompt": false, "continue_final_message": true`, and the last message will be placed in the initial text of assistant, and only words attached to it will return.

**Step 3: Write the front end**

The front-end version of the message to App about "self-built service" completes the interface with the vLLM to talk to (/v1/chat/completions, audio integrator). It does these things:

1. ** break **: Cut out the voice segment with a current VAD. One sentence (stop, receipt of `STOP`, or no stop for 60 seconds) is inserted into `sentences`.
2. ** preview of ** (about a second-span of `partial`): Redeave this segment to the current audio whole; remove the last result about 5 and the model only starts with a follow-up; the first two without a start for each paragraph. This is the flow solution for the model official SDK, and the previous word does not change. `partial_start_ms` remains the starting point for this paragraph.
3. ** finalizes **: The result is used without beginning and re-combining the entire paragraph after the end of the paragraph.
4. ** language **: The model's response starts with a "language language name" plus a `<asr_text>` tag and is to be removed; the language name is None indicating that you did not hear the word, but empty. Let the model judge its language, unlike the `LANGUAGE:` designation, before putting the language tag in the response first to be resolved (first mandatory language, silence is decompositioned as a linguistic).
5. ** Thermal word **: `HOTWORDS:` is inserted in system message.
6. ** does not eat ** because it's the words of the speaker, and it's the same little bit that's been turning the model for decades.
7. **'s rest is protocol **: `START` can start over again; `LANGUAGE:`, `HOTWORDS:` may come around `START`; `STOP` without voice only goes back to `stopped`; model service is disconnected and does not allow App to wait until time is out.

**Why not just use the ready-made interface**

| A ready interface | Questions of a real nature |
|---|---|
| vLLM Real-time interface with the belt (/v1/realtime, model structure converted to Qwen3ASRRealtimeGeneration) | Fixed 5 seconds, unsolved paragraphs, without above, cannot specify language: every 5 seconds is written once, with a suture hyphenation, a hyphenation, and a human reading is about 30% wrong. 2026-11-18 has the same way of decorating and decorating the source code for the vLLM main dryer. |
| vLLM transcribing interface (/v1/audio/transcriptions) | Cuts the audio open and then spell it, multiples the points at the fusion. |
| Flow interface for official qwen-asr packages (streaming_transcribe etc.) | It is a Python interface in a process, without WebSocket or continuous sentences. The set of thin transformations is connected and the end result is correct, but only increases and the audio is not lost, stating that the last few minutes exceed the length of the context (a 5 minute recording could not be run out when 4096 is set in context); the silence is deflated to the aromatic words when the language is specified; the default of a preview of 2 seconds; the package (0.0.6) locks vLLM at 0.14.0. |

**Actual measurement**

The same recording, the same client, the real-time services of Fun-ASR-Nano and this type of Qwen3-ASR frontend comparison above (clear reading, oral reading, multiple chat sessions, each 30 to 50 sec):

| | Fun-ASR-Nano | Qwen3-ASR Frontend |
|---|---|---|
| Clear Read Final Results | There's no wrong word | There's no wrong word |
| Preview later than audio | 0.3 up and down | 0.1 up and down |
| Preview & Rewrite Prefix | Ten times at most | Up to one in each segment |

## Entrance and configuration

Settings › Model › Voice › The voice input group "Speaks on the side" and the line "Thousands on the side" below the bean bag. It's set up (Page)`app/voice/ui/LiveSpeechSetup.kt`Up to three sub-pages, lined up, "Self-building" "Breathe Beijing" "Beaut Singapore" with separate tube settings, and then opening at the one that is in use (or last used)`FunAsrTab.of`. No outdated point progress settings page; the last one will follow after setting the dot circle (`SpeechSettings.lastLive`: Self-built address, or model and operating space for a specific area; that type of device enters the settings page) and "set" is to the right. What is the second line in the line, for example, "Self-build"  192.168.1.10:10095"Break Beijing."  fun-asr-realtime

- **Build yourself**: Supported by page Fun-ASR-Nano and Qwen3-ASR, open this document in the "Short description " line ()`FunAsrProtocol.DEPLOY_GUIDE`. Fill in the service address. Only "host" or "host":Press on port "%1" `ws://` Complete, no port. 10095Fun-ASR In the warehouse. serve_realtime_ws.py ;The default port;`http(s)://` Replace `ws(s)://`, the address with the account code is not collected (`FunAsrProtocol.normalize`. Address is not a key. There is a choice. JSON Lee`SpeechChoice.FunAsr`) , a separate copy (`SpeechSettings.funAsrUrl`I'll have to fill it out when I get back.
- **Bainhu Beijing / Bainimarama Singapore**Beijing and Singapore API Key Not universal, one for each geographical area. Key, last model and operating space ID。Key Use `KeyCipher` Encryption is separate (same as the bean bag) Keystore alias, different keys) , do not return to fill; leave space to follow when saved, only model or business space. `fun-asr-realtime`(default)`paraformer-realtime-v2`、`qwen-audio-3.1-asr-flash-message`And I can fill it with my own hands. run-task Other models of the protocol (letters, numbers and `.-_`) Business space ID Optional: Fill in its exclusive access points `wss://<Operational space>.<Geographical>.maas.aliyuncs.com/api-ws/v1/inference`(The geographical band is `cn-beijing` or `ap-southeast-1`, document recommends) without filling in the connection points `dashscope.aliyuncs.com` / `dashscope-intl.aliyuncs.com`(Reserved);ID Take off the blanks and lowercases. `llm-` Add to prefix (in console) ID Start with it, only letters, numbers and hyphens (spelled into host name),`BailianProtocol.workspace`) The address of the meeting is shown on the page. JSON Models, geography and operational space only ID（`SpeechChoice.Bailian`) Delete a certain geographical area Key , the area is being used to turn off voice input.

Each of the three sub-pages has a group of "Recognition of Languages" (`AsrLanguage`): Automatic (default, not specified, judged by service), Chinese, English, Japanese, Chinese, Chinese, Korean, and one copy of each page. The `language` (unknown code automatically does not invalidate the whole selection). Self-building services recognize which languages depend on the model it runs (Fun-ASR-Nano only in Chinese, English, Japanese and Chinese, multilingual versions and Qwen3-ASR).

All three sub-pages of "connection and use" are tried once (`probeLiveAsr`): The service is connected, sent open messages, the service returns the "start" (place, access, model) and then the end of the receipt is cut off, and the service is saved and selected. The test does not send audio, and does not produce identification hours; it does not range from end-to-end responses from the service to the air recognition. The reason is not written on the page (`SpeechOptions.probeFailure`:Key was rejected, the service refused the request (with only the wrong code), the service was not connected) and the service 's original message was not shown.

## Real-time path

`SpeechChoice.FunAsr` 1KT 2KT → `SpeechResolver` → `VoiceInput` (geographicly based Key, access points by business space) → `LiveSpeech` (`app/voice/LiveAsr.kt`). The dialogue page input box and the suspension capsule share the same entrance, and then go to the same engine: the input box is sent to the user and the capsule is sent to the person. The transferred `Final` must be the full text of the service and cannot be confiscated as the intermediate result.

- Both families are text-control messages. + Binary PCM Audio:`LiveAsrProtocol` Just start, finish, and read the service. `Started` / `Text(stable, tail)` / `Ended` / `None`, the service provider's wrong-show `LiveAsrError`, only with the wrong code; connection, upload, and so on. `LiveSpeech`。
- `LiveAsrTransport` is an independent OkHttp WebSocket client: it does not follow redirects, does not set a timeout for reading, and the binary response is read as UTF-8 text; 401/403 of the handshake reports `ModelError.Auth`, 429 reports current limiting, and the rest is considered a network failure, and the original words of the server are not brought out. The request headers are only those given to it (Bailian is `Authorization: Bearer <Key>`, self-built services do not have them).
- `PcmRecorder(streaming = true)` Here. 16 kHz Mono PCM16，50 ms One piece, synthetic. 100 ms A package (small end). The service does not send audio before "start" and the recording is left in the taped recorder line (most likely). 5 Seconds. At least two packages are separated. 50 ms(official examples by real time) 100 ms One pack of audio, which is attached to the previous memory, is being pursued at twice the speed; self-building services are not fast.
- Each copy of `Text` is replaced in its entirety without splicing; `stable` is a fixed sentence, `tail` is the sentence that is still changing, and the interface is drawn according to `Partial(stable, tail)`. When spelling a sentence, fill in the spaces only if there are Latin letters or numbers before and after it (`joinAsr`).
- We'll stop recording when we release, send the rest of the audio and send the final message until the service says it's over. `Final`;disconnecting, error or ending result timed out (10 The middle result is not the final text. Shake hands and start with the same level. 10 seconds;no limit for the whole session (`SpeechSession.unlimited`: Hold it as long as you want, you can keep it quiet. 60 The second top, not counting, the recorder, while recording, without leaving the whole tape (in the end of the recorder).`PcmRecorder` It's... `unbounded`. The card goes up and drops the sentence that you have already said, and the latest word is always visible. The end result of the self-built service is the service rearranges the entire section (after the previous pause) and the service has the highest single output. 512 individual tokenThe last part of the story, which is likely to be cut short while you're still breathing, has a deal. 3 The second pause will cut the sentence and not be affected. Turning off events, recordings and connections when cancelled, the late result will not appear again.

### Messages from self-built services (`FunAsrProtocol`)

Text `START` → Service Return `{"event":"started"}`;the service provider returns the full text to the moment every half seconds after pressing down the audio. `{"sentences":[{"text","start","end"}],"partial":"…","partial_start_ms","duration_ms","is_final":false}``sentences` Yes. VAD The sentence is cut out.`partial` It's the one that's talking, and it's all in one copy; text. `STOP` → Go back. `is_final` Yes true ♪ And then I'm gonna be ♪ `partial` ♪ Together ♪ `sentences`Again. `{"event":"stopped"}`Roger that. `stopped` Only then. The service does not give the final result and returns it when no audio is sent. `stopped`I'm not hearing you.

When you specify the language,`START` First. `LANGUAGE:<Chinese Language Name>`(Chinese, English, Japanese, Chinese, Korean;Fun-ASR The service side spell it in the hint "speak to...", and the service side returns. `language_set`;does not automatically.`hotwords_set`、`language_set` . A new connection is used for each time you hold your speech down.Fun-ASR The service end model decodes the line, and many people are lined up in parallel.

**How to preview long sentences (`PartialStitch`)**

Fun-ASR service end with a long sentence and no pause in the middle (VAD is not finished), only the latest 15 second (service-end parameter `--partial-window-sec`) to decomposition `partial`, the previous word will fall out of `partial`, and the whole paragraph will not be inserted into `sentences` until this is finished. So `partial_start_ms` becomes larger and `sentences` remains unchanged, KK9KT has a component `partial` to complete the current text:

1. Find a new one that starts at what position in the displayed text: only the letters and numbers are matched by the initial 12 word by word, the maximum number of counts allowed to be rewrited; less than half or less of the values are measured in time.
2. Repeats the opening of the 8 to the words already shown (the new one starts with the front of the window, the front is blocked, the easier to solve or de-recompress), and then changes to the two words in two, which are identical, not in the English middle of the word; if the same cannot be found, the whole part of the window is replaced.
3. The service puts this in `sentences`, drops the retained word and replaces it with the service sentence.

This affects only the preview of the time, and the final text is only the end result of the service.

### News from Bailian (`BailianProtocol`)

Link it to the rear. `run-task``header.action/task_id/streaming=duplex``payload.task_group=audio, task=asr, function=recognition, model, parameters{format=pcm, sample_rate=16000}, input{}`task_id Every new generation 32 Hexadecimal, etc. `task-started` And then the audio.`result-generated` Lee. `payload.output.sentence` Press `sentence_id` The same sentence is replaced by the entire text.`sentence_end` For reality, the intermediate result of the same number that is late is not changed;`heartbeat` For real skip. Send out the audio. `finish-task`(The same one) task_idWait. `task-finished` It ends when it does not wait to lose the last sentence.`task-failed` Only `error_code`Ability, default, etc. (a)InvalidApiKeyAccessDeniedArrearage Wait for the report. Key Rejected. Read the message in a user's address.`qwen-audio-*`) Default not to intermediate results, plus it at the start `intermediate_result_enabled=true`, this is the only place to distinguish by model name (without speaking and writing). `parameters.language_hints` Only one language code (for example)zhenjayuekofun-asr-realtime I'll just say the first one, and it's not passed on.

## Verification and restrictions

`FunAsrProtocolTest``PartialStitchTest``BailianProtocolTest``LiveSpeechTest``LiveAsrTransportTest``LiveSpeechSettingsTest` Coverage: sample of two families (sample of self-built services taken from real service response, with a paragraph) 40 If you don't stop for a second, you'll have to answer everything. `app/src/test/resources/voice/funasr-long-utterance.jsonl`Preview of each entry after the drop point is the beginning of the final result, address regularization, audio-dissemination before confirmation, whole-time replacement, tailpack, only after the event is over `Final`- Disconnection and timeout failure, cancellation, trial, request for the head, handshake denied the words,Key Encrypted access and deletion, choice of reading and writing and bad data returned automatically, "deployment statement" to documents in the warehouse, and the expression "set page".WebSocket The test is only local. MockWebServer

```sh
./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.voice.*'
```

The real-time verification is done: the self-built (Fun-ASR-Nano real-time service in the local area network) press the word-speaker, unscrew the text into the input box; the Beijing Key and the business space ID pass through the test, and the same words are used to hold the word. The exact fee, delay and accuracy of the exact account is the same.

## Information

2026-11-07 check:

- [Fun-ASR repository](https://github.com/FunAudioLLM/Fun-ASR) (serve_realtime_ws.py, docs/realtime_demo.md)
- [Qwen3-ASR repository](https://github.com/QwenLM/Qwen3-ASR) (flow example examples/example_qwen3_asr_vllm_streaming.py; 2026-11-18 check)
- [Real-time voice recognition](https://help.aliyun.com/zh/model-studio/real-time-speech-recognition-user-guide)、[Fun-ASR Real-time voice recognition WebSocket API](https://help.aliyun.com/zh/model-studio/fun-asr-realtime-websocket-api)
