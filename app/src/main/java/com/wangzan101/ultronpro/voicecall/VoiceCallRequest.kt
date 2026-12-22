package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.core.frontdesk.DeskWords

/** Echo window capacity: Only the most recent words spoken by the assistant are retained, and earlier content will no longer participate in echo determination. */
const val ECHO_WINDOW_CAPACITY_CHARS = 500

/**
 * Voice requests enforcement of security gates: the user ' s words (words) that are used in the phone calls to model the front desk tools must be preceded by these rules before execution is permitted.
 *
 * ① No rotation → Reject (Exception: The server never responded to any transcription results in this session - for example, the compatible service did not turn on transcoding - and the user spoke again,
 * If there is no transcription to check, just accept the original words given by the model, so that the tool will never pass the gate); ② callId has been seen (including cross-wheel replay) → Reject;
 * ③ utterance is not retelling when rewriting ([DeskWords.matches]: tolerate rewriting - the real-time model listens to the voice, not the rewriting, digital writing,
 * Omitted words, punctuation, and language variations will be different; if you add a large paragraph that the user did not say, or say another thing, it will be rejected) → Reject;
 * ④ When the whole sentence is transcribed, most of it is what the assistant just said in the echo window (the broadcast echoes into user transcribing) → Reject. Judgment will be based on the entire sentence, not fragments extracted from the model:
 * The user chooses an option from the question just read ( "7 or 8 o'clock?") and does not answer; too short a sentence (not enough)
 * [ECHO_MIN_CHARS] characters) cannot tell whether it is an echo or a short answer, and it does not count;
 * 5 Pass Accept (user whole sentence). The sentence is always given backstage - model clips are used only to check, to remove negative words, and to change the user ' s meaning.
 * Several things can be done in one sentence: release without consumption is transcribed, each call in the same round contains the entire sentence, and which part of each task is explained by the title and remarks at the front desk;
 * When the user opens the next round of writing ([onUserTurnStart]) or registers a new transfer, the previous round of transfer will be invalidated.
 *
 * It is also the original word verification ([DeskWords]) of this call to the front-end executor: when passing the gate, the words have been replaced by the whole sentence, and it is checked again during execution to show that it has been released.
 *
 * @param echoWindow The assistant has said the content of the ring buffer, capacity [ECHO_WINDOW_CAPACITY_CHARS] words.
 */
class VoiceCallRequest(
    private val echoWindow: RingBuffer<String> = RingBuffer(ECHO_WINDOW_CAPACITY_CHARS),
) : DeskWords {
    /** The offered callId is immediately invalid: even if it is rejected at the time, subsequent replays with the same callId will be rejected. */
    private val seenCallIds = mutableSetOf<String>()

    /** When the user transcribes in the current round, only the latest one will be retained; it will be invalidated when the user speaks in the next round. */
    private var currentTranscript: String? = null

    /** In this session, the server responds to the transcription results (with words, empty words, and failures are all counted): if it responds, it means it is translating, and if it does not transcribe in the current round, it rejects it. */
    private var transcribing = false

    /** The user has spoken (the server has reported it and started talking). */
    private var userSpoke = false

    /** The original words that have been released recently (the transliteration of the gate, the words typed by the user) will be checked accordingly when the front-end tool is executed; only the most recent [ACCEPTED_KEPT] entries will be retained. */
    private val accepted = ArrayDeque<String>()

    /** This sentence is the original sentence of the user who has been released recently and is returned as it is (the sentence is complete when passing the gate). */
    @Synchronized
    override fun said(fragment: String): String? = fragment.takeIf { it in accepted }

    /** Cancel only recognizes the most recently released sentence: what the user said at this moment, not earlier. */
    @Synchronized
    override fun saidNow(fragment: String): String? = fragment.takeIf { it == accepted.lastOrNull() }

    /** The text typed by the user is his own statement (the gate prevents model forgery), and is directly recorded as the original words that have been released. */
    @Synchronized
    fun acceptTyped(text: String) {
        remember(text)
    }

    private fun remember(text: String) {
        if (accepted.lastOrNull() == text) return
        accepted.addLast(text)
        while (accepted.size > ACCEPTED_KEPT) accepted.removeFirst()
    }

    /** The user spoke again: the previous round of transcription can no longer authorize any calls. */
    @Synchronized
    fun onUserTurnStart() {
        currentTranscript = null
        userSpoke = true
    }

    /** The server returns a transcription result (final, empty, and failure are all counted). */
    @Synchronized
    fun onTranscriptionObserved() {
        transcribing = true
    }

    /** Register the final+complete user transcription of the current round; the new round overwrites the old transcription. [fromProvider] is false, which means the words are typed by the user, which does not mean that the server is translating. */
    @Synchronized
    fun onUserTranscript(text: String, fromProvider: Boolean = true) {
        currentTranscript = text
        if (fromProvider) transcribing = true
    }

    @Synchronized
    fun offer(callId: String, utterance: String): VoiceCallDecision {
        if (!seenCallIds.add(callId)) return VoiceCallDecision.Reject
        // The service never returns a transfer without a check. The original words from the model are the only records of this round
        val transcript = currentTranscript
            ?: utterance.takeIf { !transcribing && userSpoke && it.isNotBlank() }
            ?: return VoiceCallDecision.Reject
        if (!DeskWords.matches(transcript, utterance)) return VoiceCallDecision.Reject
        val normalizedTranscript = normalizeForMatch(transcript)
        val echo = normalizeForMatch(echoWindow.snapshot().joinToString(""))
        if (isMostlyEcho(normalizedTranscript, echo)) return VoiceCallDecision.Reject
        remember(transcript)
        return VoiceCallDecision.Accept(transcript)
    }

    private companion object {
        const val ACCEPTED_KEPT = 16
    }
}

sealed interface VoiceCallDecision {
    /** Release, carrying the original (unnormalized) entire sentence transliteration of the current user. */
    data class Accept(val text: String) : VoiceCallDecision

    data object Reject : VoiceCallDecision
}

/** Normalize, check the same set as the original words ([DeskWords.normalize]). */
private fun normalizeForMatch(text: String): String = DeskWords.normalize(text)

/** A sentence with at least this many words (after normalization) can be judged as an echo. */
private const val ECHO_MIN_CHARS = 4

/** To the extent that the echo covers a sentence, this sentence is considered to be a broadcast echo. */
private const val ECHO_COVER_RATIO = 0.8

/** In the normalized sentence [turn], the longest public continuous content of [echo] covers most of the sentence (and this paragraph is not too short). */
private fun isMostlyEcho(turn: String, echo: String): Boolean {
    if (turn.length < ECHO_MIN_CHARS || echo.isEmpty()) return false
    val covered = longestCommonRun(turn, echo)
    return covered >= ECHO_MIN_CHARS && covered >= turn.length * ECHO_COVER_RATIO
}

/** The length of the longest common continuous substring of two strings (dynamic programming with row scrolling). */
private fun longestCommonRun(a: String, b: String): Int {
    var best = 0
    var previous = IntArray(b.length + 1)
    for (i in 1..a.length) {
        val row = IntArray(b.length + 1)
        for (j in 1..b.length) {
            if (a[i - 1] == b[j - 1]) {
                row[j] = previous[j - 1] + 1
                if (row[j] > best) best = row[j]
            }
        }
        previous = row
    }
    return best
}

/**
 * Ring buffer with character capacity: append one by one, and discard the entire oldest one when the total number of characters exceeds [capacityChars];
 * If a single item exceeds capacity, only the latest content at the end will be retained.
 */
class RingBuffer<T : CharSequence>(private val capacityChars: Int) {
    init {
        require(capacityChars > 0) { "capacityChars must be positive" }
    }

    private val entries = ArrayDeque<T>()
    private var totalChars = 0

    @Synchronized
    fun append(item: T) {
        if (item.isEmpty()) return
        if (item.length >= capacityChars) {
            @Suppress("UNCHECKED_CAST")
            val tail = item.subSequence(item.length - capacityChars, item.length) as T
            entries.clear()
            entries.addLast(tail)
            totalChars = tail.length
            return
        }
        entries.addLast(item)
        totalChars += item.length
        while (totalChars > capacityChars) {
            totalChars -= entries.removeFirst().length
        }
    }

    @Synchronized
    fun snapshot(): List<T> = entries.toList()
}
