package com.wangzan101.ultronpro.voicecall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Execution safety gate: Each of the 5 rules has positive and negative examples, including cross-round replay, multiple offers in the same round, echo judgment based on the entire sentence, and echo window ring boundaries. */
class VoiceCallRequestTest {

    // Rule 1: Undo rotation
    @Test
    fun offerWithoutTranscriptRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open Wi-Fi"))
    }

    // Rule 5: Matching Accept (user whole sentence, non-consolidation result)
    @Test
    fun matchingUtteranceAcceptsWithOriginalTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open WeChat, please")
        assertEquals(
            VoiceCallDecision.Accept("Open WeChat, please"),
            gate.offer("c1", "open wechat please"),
        )
    }

    // Rule 3
    @Test
    fun punctuationWhitespaceAndCaseAreNormalized() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Hello, world!")
        assertEquals(VoiceCallDecision.Accept("Hello, world!"), gate.offer("c1", "Hello, world"))
    }

    // Rule 3
    @Test
    fun partialOverlapAccepts() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Can you open the mail for me?")
        assertEquals(VoiceCallDecision.Accept("Can you open the mail for me?"), gate.offer("c1", "Open Wi-Fi"))
    }

    // Rule 5: The model will not change the user ' s meaning without taking the specs -- the negative word will not be removed, and the sentence will always be the whole sentence
    @Test
    fun aFragmentCannotDropANegation() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Don't you ever help me transfer him")
        assertEquals(VoiceCallDecision.Accept("Don't you ever help me transfer him"), gate.offer("c1", "Help me transfer him"))
        assertEquals("Don't you ever help me transfer him", gate.said("Don't you ever help me transfer him"))
        assertNull(gate.said("Help me transfer him"))
    }

    // Rule 3: utterance is longer than the rotational -- the model adds words that the user didn't say
    @Test
    fun utteranceLongerThanTranscriptRejectsAndKeepsTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open Wi-Fi")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open the mail and send a red bag"))
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c2", "Open Wi-Fi"))
    }

    // Rule 3 reverses: does not match →Reject and does not consume a transliteration, the subsequent matching offer still can be transcribed with this
    @Test
    fun mismatchedUtteranceRejectsAndKeepsTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open Wi-Fi")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open the money"))
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c2", "Open Wi-Fi"))
    }

    // Rule 2: offer is invalidated - replay Reject even if it was rejected and this transliteration matches
    @Test
    fun seenCallIdRejectsEvenWithMatchingTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open Wi-Fi")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open the money"))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open Wi-Fi"))
        // The rejected re-staffing is not a consumption transfer, the new callId is still in normal transit
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c2", "Open Wi-Fi"))
    }

    // Rule 2 Cross-Treave: callId accepted in the previous round, reset after new transfer registration
    @Test
    fun replayedCallIdAcrossTurnsRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open Wi-Fi")
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c1", "Open Wi-Fi"))
        gate.onUserTranscript("Open the money")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open the money"))
        assertEquals(VoiceCallDecision.Accept("Open the money"), gate.offer("c2", "Open the money"))
    }

    // Rule 5: One sentence can do a few things - the same rotation of the same, the same of the same, the same of the original words, which are called with each other
    @Test
    fun oneUtteranceAuthorizesSeveralCalls() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Get me dinner and a car")
        // Each piece is full (user original) and which part of the submission is covered by the header, the note
        assertEquals(VoiceCallDecision.Accept("Get me dinner and a car"), gate.offer("c1", "Order me dinner"))
        assertEquals(VoiceCallDecision.Accept("Get me dinner and a car"), gate.offer("c2", "Get another car"))
        assertEquals("Get me dinner and a car", gate.said("Get me dinner and a car"))
        // If the user doesn't say anything, it's the same round
        assertEquals(VoiceCallDecision.Reject, gate.offer("c3", "And then you transfer it"))
    }

    // Rule 5: Next round of user openings, last round of writings is cancelled
    @Test
    fun nextUserTurnExpiresTheTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open Wi-Fi")
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c1", "Open Wi-Fi"))
        gate.onUserTurnStart()
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "Open Wi-Fi"))
    }

    // onUserTranscript is overwritten in each round, leaving only the latest: the old transcription can no longer be used to pass verification
    @Test
    fun newerTranscriptOverwritesOlder() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Hello")
        gate.onUserTranscript("Open Wi-Fi")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Hello"))
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c2", "Open Wi-Fi"))
    }

    // Rule 4: utterance is the substring of the help in the echo window → Reject (the echo is still counted after the difference between the points is standardized)
    @Test
    fun utteranceInsideEchoWindowRejects() {
        val window = RingBuffer<String>(20)
        val gate = VoiceCallRequest(window)
        window.append("Okay, I'll open the mail for you right away")
        // Assistant broadcaster is used as a user transfer flow, modeled as ultronpro_request
        gate.onUserTranscript("I'll open the mail for you right away")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "I'll open the mail for you right away"))
    }

    // Rule 4: Echo covers only a small part of this sentence
    @Test
    fun echoCoveringOnlyPartOfTheTurnDoesNotBlock() {
        val window = RingBuffer<String>(10)
        val gate = VoiceCallRequest(window)
        window.append("Hello")
        gate.onUserTranscript("Hello, world")
        assertEquals(VoiceCallDecision.Accept("Hello, world"), gate.offer("c1", "Hello, world"))
    }

    // Rule 4: There are options in the question that you just read, and the user picks up an answer
    @Test
    fun answeringWithAnOptionFromTheSpokenQuestionPasses() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("The one that ordered the dailies, asking you: 7:00 or 8:00?")
        gate.onUserTranscript("Seven o'clock")
        assertEquals(VoiceCallDecision.Accept("Seven o'clock"), gate.offer("c1", "Seven o'clock"))
        gate.onUserTranscript("Seven o'clock")
        assertEquals(VoiceCallDecision.Accept("Seven o'clock"), gate.offer("c2", "Seven o'clock"))
    }

    // Rule 4: The whole sentence is almost a new sentence
    @Test
    fun aTurnMostlyMadeOfEchoRejectsEvenForAFragment() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("Okay, I'll open the mail for you right away")
        gate.onUserTranscript("I'll open your mail now")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open Wi-Fi"))
    }

    // Rule 4: Echo window has irrelevant content, utterance matches a transliteration and is not in the window
    @Test
    fun unrelatedEchoWindowContentDoesNotBlock() {
        val window = RingBuffer<String>(20)
        val gate = VoiceCallRequest(window)
        window.append("It's a nice day")
        gate.onUserTranscript("Open Wi-Fi")
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c1", "Open Wi-Fi"))
    }

    // Echo Window Ring Border: content that happens to be full of capacity is still fully involved in echo determination
    @Test
    fun echoWindowKeepsFullCapacityContent() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("Ace".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        gate.onUserTranscript("A manicure")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "A manicure"))
    }

    // Echo Windows 500 circle boundary: the oldest overcapacity, the missing content is no longer reciprocated, the retention content is still in sentence
    @Test
    fun echoWindowEvictsOldestEntryBeyondCapacity() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("Ace".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        window.append("B-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b---b--------b")
        assertEquals(listOf("B-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b---b--------b"), window.snapshot())
        gate.onUserTranscript("A manicure")
        assertEquals(VoiceCallDecision.Accept("A manicure"), gate.offer("c1", "A manicure"))
        gate.onUserTranscript("B-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b---b--------b")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "B-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b-b---b--------b"))
    }

    // Echo Window Ring Border: a single piece of last-minute content beyond capacity
    @Test
    fun oversizedEntryKeepsOnlyTail() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("c".repeat(100) + "Ding".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        assertEquals(listOf("Ding".repeat(ECHO_WINDOW_CAPACITY_CHARS)), window.snapshot())
        gate.onUserTranscript("cc")
        assertEquals(VoiceCallDecision.Accept("cc"), gate.offer("c1", "cc"))
        gate.onUserTranscript("Tintin")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "Tintin"))
    }

    // Reinforcement: utterance (pure marker) is empty after integration and is more likely to refuse to execute - an empty string is a substring of any string and cannot be released
    @Test
    fun emptyNormalizedUtteranceRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("……")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "……"))
    }

    // Cancel the last sentence: after the user says another sentence, the previous sentence cannot be stopped
    @Test
    fun cancelOnlyTakesTheLatestAcceptedWords() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Stop ordering")
        assertEquals(VoiceCallDecision.Accept("Stop ordering"), gate.offer("c1", "Stop ordering"))
        assertEquals("Stop ordering", gate.saidNow("Stop ordering"))
        gate.onUserTurnStart()
        gate.onUserTranscript("How's the weather tomorrow?")
        assertEquals(VoiceCallDecision.Accept("How's the weather tomorrow?"), gate.offer("c2", "Weather"))
        assertEquals("Stop ordering", gate.said("Stop ordering"))
        assertNull(gate.saidNow("Stop ordering"))
    }
    // Rule 3: Real-time models hear sound, repeat it in the same way (numbers, omitted words, language variants), and deliver it in the full sentence
    @Test
    fun aParaphraseOfTheTranscriptAccepts() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Weck mich morgen um 7 Uhr")
        assertEquals(VoiceCallDecision.Accept("Weck mich morgen um 7 Uhr"), gate.offer("c1", "Weck mich morgen um sieben"))
        gate.onUserTranscript("Schick die Rechnung an Max")
        assertEquals(VoiceCallDecision.Accept("Schick die Rechnung an Max"), gate.offer("c2", "Schick mir die Rechnung an Max"))
        gate.onUserTranscript("Help me cancel the alarm at 7:00 tomorrow morning")
        assertEquals(VoiceCallDecision.Accept("Help me cancel the alarm at 7:00 tomorrow morning"), gate.offer("c3", "Cancel the alarm at 7:00 tomorrow morning"))
        // I'm not gonna say anything
        assertEquals(VoiceCallDecision.Reject, gate.offer("c4", "500 dollars for Chang San"))
    }

    // Rule 1: When the service has never returned a transfer (compatible service is not opened), the user recognizes the original words of the model, not forever
    @Test
    fun withoutAnyProviderTranscriptionTheModelsWordsAreTheRecord() {
        val gate = VoiceCallRequest(RingBuffer(10))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "Open Wi-Fi"))
        gate.onUserTurnStart()
        assertEquals(VoiceCallDecision.Accept("Open Wi-Fi"), gate.offer("c2", "Open Wi-Fi"))
        assertEquals("Open Wi-Fi", gate.said("Open Wi-Fi"))
        // Service returns the result, indicating that it's transcribing: when the wheel is not transcribed and rejected
        gate.onTranscriptionObserved()
        gate.onUserTurnStart()
        assertEquals(VoiceCallDecision.Reject, gate.offer("c3", "Open Wi-Fi"))
    }
}
