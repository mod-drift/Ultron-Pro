package com.wangzan101.ultronpro.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.voice.ui.VoiceCopy
import com.wangzan101.ultronpro.voice.HoldToTalk
import com.wangzan101.ultronpro.voice.SpeechChoice
import com.wangzan101.ultronpro.voice.SpeechFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.NOTE_SHORT_MS
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.NOTE_LONG_MS

// Capsule: Press and hold to speak and speak results, prompt bar
/** Can I speak on the capsule at this moment: There is a panel window, it is not the "You handle it" one, and the voice input is not set to disable. */
internal fun CapsuleController.canTalk(): Boolean = panelWindow != null && !isBar() && !edgeHidden &&
    (context.applicationContext as UltronProApp).speech.choice.value != SpeechChoice.Off

/** The fan-shaped "talk" is listening: there is no finger pressing, and there is a clickable "Cancel" ([cancelTalk]) on the panel. */
internal fun CapsuleController.talkCancellable(): Boolean = talk.active && !talk.byTouch && !talk.released && talkInto != null

/** Click "Cancel" on the fan-shaped "Speak" panel: this paragraph is discarded, not sent, and the card is not expanded (same as long-pressing to speak and dragging until Cancel is released). */
internal fun CapsuleController.cancelTalk() {
    if (!talkCancellable()) return
    talk.finish(CapsuleVoice.Drop.Cancel)
    talkIdle?.cancel()
    talkIdle = null
    talkInto = null
}

/** "Speaking" in screen reading: start when you are not speaking (no fingers, you can only speak), and speak when you are speaking. */
internal fun CapsuleController.toggleTalk() {
    if (talk.active && !talk.byTouch && !talk.released) talk.finish(CapsuleVoice.Drop.Send)
    else beginTalk(byTouch = false)
}

/**
 * Start talking. The card that will be expanded by pressing [expand] (on the idle icon, read the most recent conversation first, and then change it after reading the sentence at the top of the panel);
 * When the fan "speaks" to [into], it will be the chat card (it will be a new conversation when there is a task in progress), record it in [talkInto], and send it to it after speaking.
 * If there is no recording permission (the capsule cannot pop up the permission box) and voice input is not available, it will not be recorded. Just say something on the capsule and click to open ULTRON-PRO.
 */
internal fun CapsuleController.beginTalk(byTouch: Boolean, into: CardView.Chat? = null) {
    val v = view ?: return
    // You can press it again while it is still spinning after releasing it: the previous paragraph is discarded by talk.begin
    if (capturing || (talk.active && !talk.released) || !canTalk()) return
    wake()
    clearNote()
    val loading = if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) scope.async { loadIdle() } else null
    when (val b = talk.begin(CapsuleVoice.title(into ?: CapsuleCards.of(model.cardRuns(), follow, idle)), byTouch)) {
        CapsuleTalk.Begin.Started -> {
            // Remember each paragraph again: press and hold to speak, and the "speaking" of screen reading does not contain [into], and will not continue the fan-shaped "speaking" goal of the previous paragraph.
            talkInto = into
            talkIdle?.cancel()
            talkIdle = loading
            loading?.let {
                scope.launch {
                    val chat = it.await()
                    if (talk.active && talkIdle === it) talk.title = CapsuleVoice.title(CapsuleCards.of(model.cardRuns(), follow, chat))
                }
            }
        }
        CapsuleTalk.Begin.NoPermission -> {
            loading?.cancel()
            showNote(tr(R.string.capsule_voice_need_mic), CapsuleKind.Failed, opensUltronPro = true, NOTE_LONG_MS)
        }
        is CapsuleTalk.Begin.Unavailable -> {
            loading?.cancel()
            showNote(tr(R.string.capsule_voice_not_ready), CapsuleKind.Failed, opensUltronPro = true, NOTE_LONG_MS)
        }
    }
}

/** Finished speaking: press the release point to send or open the card; if you don’t hear clearly or make an error, the capsule will say something (the saying is the same as the input field). */
internal fun CapsuleController.spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
    val idleJob = talkIdle
    talkIdle = null
    val into = talkInto
    talkInto = null
    when (state) {
        is HoldToTalk.State.Done -> scope.launch {
            idleJob?.let { idle = it.await() }
            if (drop == CapsuleVoice.Drop.Edit) editSpoken(state.text, into) else sendSpoken(state.text, into)
        }
        is HoldToTalk.State.Problem -> {
            idleJob?.cancel()
            when (val why = state.why) {
                null -> showNote(VoiceCopy.NO_MATCH, CapsuleKind.Failed, opensUltronPro = false, NOTE_SHORT_MS)
                SpeechFailure.NoPermission -> showNote(tr(R.string.capsule_voice_need_mic), CapsuleKind.Failed, opensUltronPro = true, NOTE_LONG_MS)
                // What lacks permission is the identification service: it’s unclear on the capsule, take it to ULTRON-PRO (press and speak there and there will be an explanation and a button to go to its settings page)
                is SpeechFailure.ServiceNoPermission ->
                    showNote(tr(R.string.capsule_voice_service_need_mic), CapsuleKind.Failed, opensUltronPro = true, NOTE_LONG_MS)
                is SpeechFailure.Unavailable -> showNote(tr(R.string.capsule_voice_not_ready), CapsuleKind.Failed, opensUltronPro = true, NOTE_LONG_MS)
                else -> showNote(VoiceCopy.failure(why), CapsuleKind.Failed, opensUltronPro = false, NOTE_LONG_MS)
            }
        }
        else -> idleJob?.cancel()
    }
}

/**
 * Release and send directly: Send to [expand]. The conversation in the card will be expanded (the same as the send screen), and the capsule will flash "Interrupted/Answered/Sent:...".
 * If the card does not have an input box (requiring your acceptance and approval), do not send it. Expand the card and put the words into the input box first. Send it to [into] (fan-shaped "talk") when given, no more picking.
 */
internal fun CapsuleController.sendSpoken(text: String, into: CardView.Chat? = null) {
    val target = into ?: CapsuleCards.of(model.cardRuns(), follow, idle)
    val kind = target?.let(CapsuleCards::input)?.kind
    if (target == null || kind == null) {
        open()
        inputUi = inputUi.withSpoken(text)
        refresh()
        return
    }
    submit(target, kind, text, CapsuleCards.conversationOf(target), inputUi.followUpMode)
    showNote(CapsuleVoice.sent(kind, text), CapsuleKind.Done, opensUltronPro = false, NOTE_SENT_MS)
    refresh()
}

/** Drag to "Change" and release: Expand the card ([into] is the one you gave it), the words will pop up in the input box and the keyboard, and send it by yourself after making the changes. */
internal fun CapsuleController.editSpoken(text: String, into: CardView.Chat? = null) {
    if (into != null) pinned = into
    open()
    inputUi = inputUi.withSpoken(text)
    refresh()
    if (card?.let(CapsuleCards::input) != null) openInput()
}

internal fun CapsuleController.showNote(text: String, kind: CapsuleKind, opensUltronPro: Boolean, ms: Long) {
    note = CapsuleNote(text, kind, opensUltronPro, ++noteCount)
    wake()
    noteJob?.cancel()
    noteJob = scope.launch {
        delay(ms)
        note = null
        fade()
    }
}

internal fun CapsuleController.clearNote() {
    noteJob?.cancel()
    note = null
}
