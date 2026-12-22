# Doubao Streaming Speech Recognition 2.0

## Entrance and configuration

Settings › Model › Voice › The two lines of "speech-and-speech" in voice input are: "The bean-package speech recognition model." 2.0"and "Thousands of Real-Time Voice." [live-asr.md](live-asr.md). The bean bag line is not supported by a "no set" label, and click on a separate settings page (or a single setup page).`app/voice/ui/SpeechModelScreen.kt`; select the circle after saving. The right "set" goes in and replaces the certificate, the billing method or deletes. Sets the top of the page to switch to the new console (voice service) API Key) and old console (App ID + Access Token) On a billing basis, hourly version `volc.seedasr.sauc.duration` Or a side-page. `volc.seedasr.sauc.concurrent`, you need an account number to open the corresponding service. Only the billing method is changed and the stored documents are used when you do not refill the documents.

Saves only the online service, without calling online services or placing configurations as authentication. The connection and the audio are set up by pressing the microphone, which may cost the service. The certificate can be deleted separately; the voice input is closed when the bean bag currently in use is deleted. The system recognizes, the entire part of the audio is used to keep the path and does not automatically switch to the fee service.

Use of existing documentation `KeyCipher` / Android Keystore Independence alias Encryption, Select JSON Only resources ID. The input box does not return the key, does not use the durable Compose Status. Diagnosis records only engines and resources. ID; the service-end error message is not displayed directly, avoiding unexpected replay of the document or audio content.

## Real-time path

`SpeechChoice.Doubao` → `SpeechResolver` → `VoiceInput` → `DoubaoSpeech`. Chat input and suspension capsule share the same entry.

- `PcmRecorder(streaming = true)` provides 16 kHz, mono, PCM16 samples in real time, and the original non-streaming mode can still return the entire recording.
- `DoubaoTransport` uses a standalone OkHttp WebSocket client to connect to `wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async`. Credentials are only sent to fixed official endpoints; production clients do not follow redirects.
- After the handshake, send gzip JSON initialization first, wait for the first confirmation from the server, and then send the audio. 50 ms sample blocks are combined into 200 ms audio packets; buffered audio is also sent at 200 ms intervals. PCM uses little endian, and protocol length and optional sequence numbers use big endian.
- Audio sending is done in parallel with result reception. Request `result_type=full`, each `Partial` covers the previous full text, and does not splice to cause duplication. `definite` is a clause stabilization flag and cannot be used as the end condition of the entire session.
- Stop recording when unwinding, keep the queued sampling and send the last package (flag 2,Insisted 200 ms , and continue waiting for the service end final flag/Negative serial number, re-issue. `Final`. The disconnection but confiscation to the end of the package fails and does not treat incomplete texts as final.
- Cancellation closes events, audio streams, and connections, suppressing late results. The recording ends automatically and the final packet is also sent. The handshake/initialization time is 10 seconds each, the waiting time is up to 10 seconds after the final packet is sent, and the total session is up to 75 seconds; the original UI’s press and hold recording limit is still 60 seconds.
- The maximum audio queue is about 5 seconds, and the network send queue and response queue are also capped. When the upper limit is exceeded, it fails and releases the microphone without silently losing sound. gzip decoded responses are limited to 1 MiB.

Do not send devices, IMEI/MAC, history chats, or pictures. The two-way interface handles language according to the service default recognition capability, and does not plug in `audio.language`, which is supported by a one-way interface.

## Verification and restrictions

Add `DoubaoProtocolTest`, `DoubaoSpeechTest`, `DoubaoTransportTest`, `DoubaoTransportTest`, `DoubaoSettingsTest`, overwhelm protocol templates, real time upload, full text replacement, tailing, timeout, cancellation, two-generation request head, K4KT failure, AES/GCM saves / to restore / to delete. All fixtures are simulated sampling and false documents; WebSocket tests only connect to the machine MockWebServer.

Normal Android development environment is run:

```sh
./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.voice.*'
./gradlew :app:assembleDebug
```

The rights, charges, delays and accuracy of the real volcanic account require the verification of the account number; only the setting of the page, the preservation and deletion of the supporting document and the failure hint are recognized when there is no account number.

## Source of information and implementation

2026-11-01 reconciliation official protocol:

- [Large Model Streaming Speech Recognition API (Binary Frame)](https://docs.volcengine.com/docs/doubao-voice/large-model-streaming-automatic-speech-recognition-api-1?lang=zh)
- [Real-time speech recognition (current parameters and 2.0 resources)](https://docs.volcengine.com/docs/doubao-voice/bidirectional-streaming-automatic-speech-recognition-websocket?lang=zh)
