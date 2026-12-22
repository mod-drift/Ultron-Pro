package com.wangzan101.ultronpro.voice

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The minimum interface of the recorder: [PcmRecorder] Implement it and replace the test with a fake one. */
interface Recorder {
    val level: StateFlow<Float>
    fun start(): Boolean
    fun stop(): ShortArray
    fun cancel()
}

/**
 * The service provider's route: [SpeechEvent.Level], which is recorded on time, only text [SpeechEvent.Level]; and then release [SpeechEvent.Converting], which is the only way to get rid of the technology
 * Pass the entire recording to [transcribe] (WAV in, text out, failure throws [ModelError]), giving Final or Failed (Provider).
 * Start recording when constructed; not enough [MIN_MS] to call the service provider if you do not hear it.
 * The maximum transcribing time is [timeoutMs] (default [TRANSCRIBE_TIMEOUT_MS]). When the network fails to time out, it will be Failed (Network), and the interface will not keep spinning.
 */
class ProviderSpeech(
    private val recorder: Recorder,
    private val transcribe: suspend (wav: ByteArray) -> String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val timeoutMs: Long = TRANSCRIBE_TIMEOUT_MS,
) : SpeechSession {
    private val out = SessionEvents()
    override val events: Flow<SpeechEvent> = out.flow
    override val live = false

    private var levels: Job? = null
    private var work: Job? = null
    private var released = false

    init {
        if (!recorder.start()) {
            out.finish(SpeechEvent.Failed(SpeechFailure.MicUnavailable))
        } else {
            levels = scope.launch { recorder.level.collect { out.send(SpeechEvent.Level(it)) } }
        }
    }

    @Synchronized
    override fun release() {
        if (released || out.finished || out.cancelled) return
        released = true
        levels?.cancel()
        // stop will wait for read-cycle exit (short block) and drop it backstage and not hold the main thread
        work = scope.launch {
            val pcm = recorder.stop()
            if (pcm.size < Wav.RATE * MIN_MS / 1000) {
                out.finish(SpeechEvent.Final(""))
                return@launch
            }
            out.send(SpeechEvent.Converting)
            val wav = Wav.encode(pcm)
            // Connections remain unrecovered (clients only have long reading times, no whole timeout): point varies.
            // The error is caught in the time block, and the error is handed out
            val result = withTimeoutOrNull(timeoutMs) {
                try {
                    SpeechEvent.Final(transcribe(wav))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ModelError) {
                    SpeechEvent.Failed(SpeechFailure.Provider(e))
                } catch (e: VoiceModelError) {
                    // The voice layer's own classification (this voice package is not installed, this machine is not recognized...) is submitted to the interface without "recoverable"
                    SpeechEvent.Failed(SpeechFailure.Provider(e))
                } catch (e: Exception) {
                    SpeechEvent.Failed(SpeechFailure.Provider(ModelError.BadResponse(e.message.orEmpty(), e)))
                }
            } ?: SpeechEvent.Failed(SpeechFailure.Network)
            out.finish(result)
        }
    }

    @Synchronized
    override fun cancel() {
        if (!out.cancel()) return
        levels?.cancel()
        work?.cancel()
        recorder.cancel()
    }

    companion object {
        /** Recordings shorter than this are most likely caused by accidental triggering, so just treat it as if you didn’t hear it clearly. */
        const val MIN_MS = 500

        /** The upper limit of waiting for the service provider to transcribe after releasing it; a recording of up to 60 seconds will normally be transcribed within a few seconds. */
        const val TRANSCRIBE_TIMEOUT_MS = 30_000L
    }
}
