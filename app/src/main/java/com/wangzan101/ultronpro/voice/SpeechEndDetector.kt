package com.wangzan101.ultronpro.voice

/**
 * The sound is over without a finger (starting with a click, like a "talk" in a capsule fan, a "talk" in a read screen, a panel-to-mike in an assistant).
 * The cell phone will be broken by its own identification, and will be given results; the voice package, the entire service provider's transliteration, flow recognition will not stop on its own and without this layer will remain on top of the cap.
 *
 * Feed the volume of [SpeechEvent.Level] (0..1, the same scale as the waveform). After hearing speech (volume to [speechLevel]),
 * If [silenceMs] is lower than [quietLevel] continuously, even if the speech is finished; no speech is heard, and it stops after [noSpeechMs] (the handover is empty, and the interface says that it is not heard clearly).
 * Only used in the main thread.
 */
class SpeechEndDetector(
    private val speechLevel: Float = SPEECH_LEVEL,
    private val quietLevel: Float = QUIET_LEVEL,
    private val silenceMs: Long = SILENCE_MS,
    private val noSpeechMs: Long = NO_SPEECH_MS,
) {
    private var startedAt = -1L
    private var heard = false
    private var quietSince = -1L

    /** Receives a volume; returning true indicates that this paragraph is finished and it is time to wrap up. */
    fun onLevel(level: Float, now: Long): Boolean {
        if (startedAt < 0) startedAt = now
        if (level >= speechLevel) {
            heard = true
            quietSince = -1L
            return false
        }
        if (!heard) return now - startedAt >= noSpeechMs
        if (level >= quietLevel) {
            quietSince = -1L
            return false
        }
        if (quietSince < 0) quietSince = now
        return now - quietSince >= silenceMs
    }

    companion object {
        const val SPEECH_LEVEL = 0.08f
        const val QUIET_LEVEL = 0.05f
        const val SILENCE_MS = 1_500L
        const val NO_SPEECH_MS = 8_000L
    }
}
