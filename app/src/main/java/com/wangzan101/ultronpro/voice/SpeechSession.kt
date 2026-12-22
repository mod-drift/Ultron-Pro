package com.wangzan101.ultronpro.voice

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Once you press and hold a talk session, the two engines (mobile phone built-in recognition, service provider transliteration) will have the same interface:
 * The interface only accepts [events], adjusts [release] when releasing, and adjusts [cancel] when canceling, regardless of the engine behind it.
 */
sealed interface SpeechEvent {
    /** 0..1, draw waveform. */
    data class Level(val value: Float) : SpeechEvent

    /** The full text I have heard so far: [tail] is a few words at the end that may change, and the rest is [stable]. */
    data class Partial(val stable: String, val tail: String) : SpeechEvent

    /** Service provider: transfer after releasing. */
    data object Converting : SpeechEvent

    /** Final text; empty string = didn’t hear clearly. */
    data class Final(val text: String) : SpeechEvent

    data class Failed(val why: SpeechFailure) : SpeechEvent
}

sealed interface SpeechFailure {
    data object NoPermission : SpeechFailure
    data object Busy : SpeechFailure
    data object Network : SpeechFailure
    /** The local recorder cannot be started (recording used for transcription by the service provider): it may be occupied by other applications; the identification service initialization failure will be explained separately. */
    data object MicUnavailable : SpeechFailure
    /**
     * The SMS recorded an error (ERROR_AUDIO): Recording rights are or may not be recorded, such as the system's microphones are switched on with the total switch, and the system's microphones are not allowed to record them
     * Or turn off the microphone separately in the system permission management. The interface tells you where to look.
     */
    data object AudioError : SpeechFailure
    /**
     * The identification service says it has no permission, and it turns out that it (another application) does not have the permission to record, not ULTRON-PRO (see [SpeechServiceMic]).
     * The interface is described accordingly and the user is taken to the application settings page.
     */
    data class ServiceNoPermission(val service: SpeechServiceTarget) : SpeechFailure
    data class Provider(val error: Exception) : SpeechFailure
    data class Unavailable(val why: SpeechEngineSpec.Why) : SpeechFailure
}

interface SpeechSession {
    /** Only to one collector; each event is only sent once, and the stream ends after [SpeechEvent.Final]/[SpeechEvent.Failed] or [cancel]. */
    val events: Flow<SpeechEvent>

    /** Can produce words while speaking (true for system and native streaming ASR, false for whole file transcoding). */
    val live: Boolean

    /**
     * Press and hold for as long as you want: transmit while speaking, stream recognition without saving the entire recording, no 60-second cap on holding down to speak, and no countdown.
     * Default for false (map-tape recognition, whole writing and remaining engine tops).
     */
    val unlimited: Boolean get() = false

    /** Release: wrap up and give Final. */
    fun release()

    /** Throw away; idempotent. */
    fun cancel()
}

/**
 * Session event exit: Unbounded buffering, the interface will be collected later without losing it; it will be closed after the end event is sent.
 * When canceling, throw away the items that have not been taken away - the user no longer wants this time, and late results should not appear again.
 */
internal class SessionEvents {
    private val channel = Channel<SpeechEvent>(Channel.UNLIMITED)

    @Volatile
    var cancelled = false
        private set

    @Volatile
    var finished = false
        private set

    val flow: Flow<SpeechEvent> = channel.receiveAsFlow().filter { !cancelled }

    fun send(e: SpeechEvent) {
        if (!finished && !cancelled) channel.trySend(e)
    }

    /** Send the last event and close it; do nothing if it has ended or been canceled. Return to see if it was really sent this time. */
    @Synchronized
    fun finish(e: SpeechEvent): Boolean {
        if (finished || cancelled) return false
        finished = true
        channel.trySend(e)
        channel.close()
        return true
    }

    /** Returns whether this is the first time to cancel. */
    @Synchronized
    fun cancel(): Boolean {
        if (cancelled) return false
        cancelled = true
        channel.close()
        return true
    }
}

/** Sessions that cannot be used from the beginning (no permissions, engine unavailable): only send a Failed. */
internal class FailedSession(why: SpeechFailure) : SpeechSession {
    private val out = SessionEvents().also { it.finish(SpeechEvent.Failed(why)) }
    override val events: Flow<SpeechEvent> = out.flow
    override val live = false
    override fun release() {}
    override fun cancel() { out.cancel() }
}
