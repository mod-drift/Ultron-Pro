package com.wangzan101.ultronpro.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Press and hold state machine: press, slide up to cancel or directly send, release, end at the point, end the conversation events, and calculate what the interface should display at the moment.
 * No touching the interface or gestures, the conversation input field and the floating capsule are shared; the session is opened by the caller and then handed in ([press]),
 * The event is received and transferred by the caller ([onEvent]), and [tick] is adjusted regularly when the caller presses and holds it (timing, ending at [maxMs]; not ending when the session is not capped).
 * The conversation ends by itself while the hand is still pressed (the phone is built-in to recognize that a sentence is finished and will not be reopened, or an error is made in the middle but the word has been heard): the result is kept first,
 * Wait for the finger to leave and then press the landing point at that time - throw it away when it stops on Cancel, otherwise it will be handed over; this will not send the word when the user wants to cancel.
 * Only raised in one thread (main thread).
 */
class HoldToTalk(private val clock: () -> Long, private val maxMs: Long = 60_000, private val minMs: Long = 500) {
    sealed interface State {
        data object Idle : State

        /**
         * Press (or just untie, cell phone belt recognition is still at the end): [stable] has already been written, and there are several words that can change at the end of [tail].
         * [ended]: The hand is still pressed, but the session has ended, and the results are waiting to be released.
         * [sendArmed]: Finger on "Leave Send" (in the "Hear" card) and release the word immediately after it is released without entering the input box.
         * [unlimited]: This time there is no cap (see [SpeechSession.unlimited]) and no countdown.
         */
        data class Listening(
            val stable: String,
            val tail: String,
            val level: Float,
            val elapsedMs: Long,
            val cancelArmed: Boolean,
            val live: Boolean,
            val ended: Boolean = false,
            val sendArmed: Boolean = false,
            val unlimited: Boolean = false,
        ) : State

        /** Service provider: Translate text after releasing. */
        data object Converting : State

        /** Use the interface to fill in the input box (sent directly during [send]), and then [reset]. */
        data class Done(val text: String, val send: Boolean = false) : State

        /** null = Didn’t hear clearly (didn’t recognize anything, or pressed too short). */
        data class Problem(val why: SpeechFailure?) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var session: SpeechSession? = null
    private var startedAt = 0L
    /** If it has been released (or reached the point), it will be handed over to the end of the session; it will not be repeated again after it is released or reached the point. */
    private var released = false
    /** The result of the session (Done or Problem(null)) has been given while the hand is still pressed. Wait for it to be released before handing it over. */
    private var pending: State? = null
    /** The finger is on "Leave Send" when it's loose: the final result comes directly. */
    private var sendOnFinal = false

    fun press(session: SpeechSession) {
        // And the last paragraph is over (frequently, as in the previous paragraph, which is still in the process): user re-click this time, last paragraph is gone
        this.session?.cancel()
        this.session = session
        startedAt = clock()
        released = false
        pending = null
        sendOnFinal = false
        _state.value = State.Listening("", "", 0f, 0, cancelArmed = false, live = session.live, unlimited = session.unlimited)
    }

    /** The finger moved up from the bottom of the presses to [upPx]; the more than [thresholdPx] is "Leave Undo" and then it's back to recovery. */
    fun drag(upPx: Float, thresholdPx: Float) = armCancel(upPx > thresholdPx)

    /** The finger is not on the "cancellation" at this time; the drop point of the suspension capsule is not the slide distance, which tells it directly here. */
    fun armCancel(armed: Boolean) = aim(cancel = armed, send = false)

    /** The position of the finger at this moment: cancel, send directly, or neither (release to fill in the input box). Both will not be true at the same time, so cancellation takes precedence. */
    fun aim(cancel: Boolean, send: Boolean) {
        val s = _state.value as? State.Listening ?: return
        if (released) return
        val sending = send && !cancel
        if (cancel != s.cancelArmed || sending != s.sendArmed) _state.value = s.copy(cancelArmed = cancel, sendArmed = sending)
    }

    fun release() {
        val s = _state.value as? State.Listening ?: return
        if (released) return
        val early = pending
        val current = session
        if (current == null && early == null) return
        when {
            s.cancelArmed -> {
                current?.cancel()
                session = null
                pending = null
                _state.value = State.Idle
            }
            // It's a little bit of a misdirection: not going to turn, but not hearing
            clock() - startedAt < minMs -> {
                current?.cancel()
                session = null
                pending = null
                _state.value = State.Problem(null)
            }
            // The session has ended while the hand is still pressed: just hand over the retained results now
            early != null -> {
                pending = null
                _state.value = if (early is State.Done) early.copy(send = s.sendArmed) else early
            }
            current != null -> {
                released = true
                sendOnFinal = s.sendArmed
                current.release()
                // Service provider: The tape recorder stops for a little while before the Converting event arrives; the release is now shown in the spin before the input frame goes back to position
                if (!s.live) _state.value = State.Converting
            }
        }
    }

    /** Press and hold to adjust the time: update the time; when [maxMs] is released, the recording will stop automatically without further notification, and the last word will be lost if it is not ended. */
    fun tick() {
        val s = _state.value as? State.Listening ?: return
        if (released || (session == null && pending == null)) return
        val elapsed = clock() - startedAt
        if (!s.unlimited && elapsed >= maxMs) {
            _state.value = s.copy(elapsedMs = maxMs)
            release()
        } else if (elapsed != s.elapsedMs) {
            _state.value = s.copy(elapsedMs = elapsed)
        }
    }

    fun onEvent(e: SpeechEvent) {
        if (session == null) return
        val now = _state.value
        when (e) {
            // The server's engine may be late for a volume: only when you listen
            is SpeechEvent.Level -> if (now is State.Listening) _state.value = now.copy(level = e.value)
            is SpeechEvent.Partial -> if (now is State.Listening) _state.value = now.copy(stable = e.stable, tail = e.tail)
            SpeechEvent.Converting -> _state.value = State.Converting
            is SpeechEvent.Final -> {
                session = null
                val text = e.text.trim()
                val result = if (text.isEmpty()) State.Problem(null) else State.Done(text, send = released && sendOnFinal)
                if (released || now !is State.Listening) {
                    _state.value = result
                } else {
                    // You keep the interface as it is; you drop it when you're out or you turn it over
                    pending = result
                    _state.value = now.copy(stable = text, tail = "", level = 0f, ended = true)
                }
            }
            is SpeechEvent.Failed -> {
                session = null
                val result = State.Problem(e.why)
                // No need to wait until the error is released (no words are left on the button); only if the hand stops at the cancellation, then the release does not hint at the cancellation
                if (!released && now is State.Listening && now.cancelArmed) {
                    pending = result
                    _state.value = now.copy(level = 0f, ended = true)
                } else {
                    _state.value = result
                }
            }
        }
    }

    /** Leaving the page, turning the screen, and moving the app to the background: discard this paragraph and return to normal. Can be adjusted repeatedly. */
    fun dispose() {
        session?.cancel()
        session = null
        released = false
        pending = null
        sendOnFinal = false
        _state.value = State.Idle
    }

    /** After the interface is used up [State.Done]/[State.Problem], it returns to normal; it is still listening and spinning. */
    fun reset() {
        val s = _state.value
        if (s is State.Done || s is State.Problem) _state.value = State.Idle
    }

    companion object {
        /**
         * The words you say are connected to the existing words in the input box: directly connected when the words on both sides are Chinese, Japanese and Korean characters or full-width punctuation,
         * Otherwise, add a space in the middle (no more if the existing word ends in a space).
         */
        fun join(existing: String, spoken: String): String {
            if (existing.isEmpty()) return spoken
            if (spoken.isEmpty()) return existing
            val left = existing.last()
            if (left.isWhitespace()) return existing + spoken
            return if (isCjk(left) && isCjk(spoken.first())) existing + spoken else "$existing $spoken"
        }

        private fun isCjk(ch: Char): Boolean {
            val block = Character.UnicodeBlock.of(ch)
            if (block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
                block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
            ) return true
            return when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
                Character.UnicodeScript.HANGUL, Character.UnicodeScript.BOPOMOFO -> true
                else -> false
            }
        }
    }
}
