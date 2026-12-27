package com.wangzan101.ultronpro.calls

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

interface CallRealtimeSession : AutoCloseable {
    val events: Flow<VolcRealtimeEvent>
    val playbackTruncation: CallPlaybackTruncation? get() = null
    val inputSampleRate: Int get() = VolcRealtimeClient.INPUT_SAMPLE_RATE
    val outputSampleRate: Int get() = VolcRealtimeClient.OUTPUT_SAMPLE_RATE
    /** The upper limit of the audio to be played; according to the real-time generated protocol, 20 seconds is enough, and it should be relaxed if it is faster than real-time (OpenAI). */
    val playbackBufferBytes: Int get() = CallPlaybackQueue.MAX_PENDING_BYTES
    val inputChunkBytes: Int get() = VolcRealtimeClient.INPUT_CHUNK_BYTES
    fun sendPcm16(bytes: ByteArray, byteCount: Int = bytes.size): Boolean
    fun sendGreeting(text: String): Boolean
    fun setMuted(muted: Boolean): Boolean
    fun sendToolResult(callId: String, result: JsonObject): Boolean = false
    /**
     * There is a message from the background task: wait until the sentence in hand is finished and the user is not talking before speaking, without interrupting; if it cannot be said, it returns false (the caller takes another route).
     * The received message must be replied to last time [ended]: true when the message is finished; false when interrupted by an interruption or the call ended before it was the turn to speak.
     */
    fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit = {}): Boolean = false
    /**
     * A tip for the model (not what the other person said, nor how it was read): After the model reads it, continue it in his own words. Queuing, the convention of [ended] is the same as [sendNotice].
     * If the protocol does not allow the model to respond to text input, it returns false, and the caller takes another path.
     */
    fun sendCue(text: String, ended: (spoken: Boolean) -> Unit = {}): Boolean = false

    /** Just give the model a hint as a background: add context and don't let it speak for it; return false if the protocol does not have such input. */
    fun sendContext(text: String): Boolean = false

    /** Does the session require the player to report the real playback progress ([playbackPending])? It does not require a protocol that is generated in real time and does not estimate the playback progress by itself. */
    val tracksPlayback: Boolean get() = false

    /** Report from the player: The sound sent after the latest clearing has not been actually played (queued in the bridge queue, pipe or play track) for [ms] milliseconds. */
    fun playbackPending(ms: Long) {}

    /** The sentence you want to say next can be prepared first (synthesize it first, and don’t wait until you say it); the protocol generates the sound by itself and does nothing. */
    fun prepareSpeech(text: String) {}

    /** What the user types is treated as a sentence; returning false is not supported. */
    fun sendUserText(text: String): Boolean = false
    override fun close()
}

interface CallRealtimeProvider {
    /** Local validation only: invalid config must fail before an outgoing carrier call is placed. */
    fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean = false) {}

    suspend fun connect(
        profile: CallVoiceProfile,
        credentials: VolcRealtimeCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean = false,
        /** The language used for the phone tool description is the same as [systemPrompt]; null means Chinese. */
        languageTag: String? = null,
    ): CallRealtimeSession
}

class ProfileRealtimeProvider : CallRealtimeProvider {
    private fun config(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean, languageTag: String? = null): VolcRealtimeConfig {
        return VolcRealtimeConfig(systemPrompt = systemPrompt, speaker = profile.speaker, model = profile.model, enablePhoneDtmf = enablePhoneDtmf, protocol = profile.protocol, languageTag = languageTag)
    }

    override fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean) {
        config(profile, systemPrompt, enablePhoneDtmf)
    }

    override suspend fun connect(
        profile: CallVoiceProfile,
        credentials: VolcRealtimeCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean,
        languageTag: String?,
    ): CallRealtimeSession {
        return VolcRealtimeClient(endpoint = profile.endpoint).connect(credentials, config(profile, systemPrompt, enablePhoneDtmf, languageTag))
    }
}
