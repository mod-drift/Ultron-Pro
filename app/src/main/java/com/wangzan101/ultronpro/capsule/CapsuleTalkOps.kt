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

// Capacitors: Press the speech and the results, the tip
/** The video is a good example of the way the world works, and it is not a "you" one, but a sound input that is not a setup. */
internal fun CapsuleController.canTalk(): Boolean = panelWindow != null && !isBar() && !edgeHidden &&
    (context.applicationContext as UltronProApp).speech.choice.value != SpeechChoice.Off

/** The fan "talk" is listening: there is no finger on the panel and there is a little "cancellation" ([cancelTalk]) on the panel. */
internal fun CapsuleController.talkCancellable(): Boolean = talk.active && !talk.byTouch && !talk.released && talkInto != null

/** The fan "talk" panel has been set up with a "cancellation": this part is dropped, it is not haired and it is not open (showed to unleashing). */
internal fun CapsuleController.cancelTalk() {
    if (!talkCancellable()) return
    talk.finish(CapsuleVoice.Drop.Cancel)
    talkIdle?.cancel()
    talkIdle = null
    talkInto = null
}

/** Read the screen "talk": Start without saying (no finger, only send) and start with saying. */
internal fun CapsuleController.toggleTalk() {
    if (talk.active && !talk.byTouch && !talk.released) talk.finish(CapsuleVoice.Drop.Send)
    else beginTalk(byTouch = false)
}

/**
 * Start talking. Talk about the card that will be expanded by pressing [expand] (on the idle icon, read the most recent conversation first, and then change it after reading the sentence at the top of the panel);
 * The fan "talk" gave [into] the chat card (new conversation when the mission was in progress), and it was written on [talkInto] and sent to it.
 * There is no recording permission (the capsule cannot pop up the permission box), and the voice input will not be recorded when it is not available. Say something on the capsule and click to open ULTRON-PRO.
 */
internal fun CapsuleController.beginTalk(byTouch: Boolean, into: CardView.Chat? = null) {
    val v = view ?: return
    // When you release, you can re-press the previous paragraph by talk.begin
    if (capturing || (talk.active && !talk.released) || !canTalk()) return
    wake()
    clearNote()
    val loading = if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) scope.async { loadIdle() } else null
    when (val b = talk.begin(CapsuleVoice.title(into ?: CapsuleCards.of(model.cardRuns(), follow, idle)), byTouch)) {
        CapsuleTalk.Begin.Started -> {
            // Each part is rewritten: the long, read-screen "talk" without [into], without the last fan of the "talk" target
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

/** Finished: Press the release point to send or open the card; if you don’t hear clearly or make an error, the capsule will say something (the statement is the same as the input field). */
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
                // The missing is the recognition service: it's not clear on the capsule, and it's in ULTRON-PRO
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
 * Release: The conversation in the card that was sent to [expand] (and the same message screen) was "Plugged / has answered / has sent out:..."
 * That card didn't enter the frame.(You're gonna take over, you're gonna take over.)It's not going to happen.,Expand Card,Words first entered in the input box. Yes [into](Fan "Saying")Send it now.,No more picking.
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

/** Drag to "change" release: expand the card (the one given by [into]), pop up in the input box, and change the keyboard to send it. */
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
