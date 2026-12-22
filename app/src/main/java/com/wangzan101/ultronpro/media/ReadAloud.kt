package com.wangzan101.ultronpro.media

import android.content.Context
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.TtsModel
import com.wangzan101.ultronpro.core.model.TtsRequest
import com.wangzan101.ultronpro.settings.VoiceChoice
import com.wangzan101.ultronpro.settings.VoiceSettings
import com.wangzan101.ultronpro.voice.splitForSpeech
import com.wangzan101.ultronpro.voice.model.TtsSelectionController
import com.wangzan101.ultronpro.voice.model.settingsProtocol

/** Check the current master switch before resolving a provider or synthesizing speech. */
internal suspend fun readAloud(
    text: String,
    settings: VoiceSettings,
    model: (VoiceChoice, TtsCapabilities) -> TtsModel?,
    play: suspend (TtsModel, List<TtsRequest>, Boolean) -> Unit,
) {
    val state = settings.state.value
    if (!state.enabled) return
    val choice = state.choice ?: return
    if (text.isBlank()) return
    val caps = settings.capabilities() ?: return
    val tts = model(choice, caps) ?: return
    play(tts, speechRequests(text, choice.voice, choice.speed), streamable(choice.speed))
}

/**
 * Migrated reading entrance: the model is parsed from the directory and created through the same controller/registry, and the timbre and speaking speed are left in [settings].
 * No word limit: The entire answer is divided into sentences and read one paragraph at a time. When the model can be streamed and the speaking speed is 1.0, it can be synthesized and read at the same time. When it cannot be streamed, the player will return to the entire synthesis.
 * Silently skip when no model is selected, the main switch is turned off or the text is empty; parsing failure is thrown to the caller for display.
 */
internal suspend fun readAloudMigrated(
    text: String,
    settings: VoiceSettings,
    context: Context,
    tts: TtsSelectionController,
    play: suspend (TtsModel, List<TtsRequest>, Boolean) -> Unit,
) {
    val state = settings.state.value
    if (!state.enabled) return
    val ref = tts.current() ?: return
    val protocol = tts.requireModel(ref).model.tts?.protocol?.settingsProtocol() ?: return
    val caps = settings.capabilities(protocol)
    if (text.isBlank()) return
    val model = tts.createSpeaker(context, ref, caps)
    play(model, speechRequests(text, state.voice, state.speed), streamable(state.speed))
}

/** Streaming is only used at original speed (the interface for reading while compositing does not have speech speed); whether the model itself can be streamed is judged by the player. */
internal fun streamable(speed: Float): Boolean = speed == 1f

/**
 * Each paragraph is within the length of a single request from the service provider, so you can read the answer no matter how long it is; the first paragraph is short and you can speak quickly.
 * All models are segmented: models that cannot be streamed will be synthesized by the player into the next segment when playing this segment.
 */
private fun speechRequests(text: String, voice: String, speed: Float): List<TtsRequest> =
    splitForSpeech(text).map { segment -> TtsRequest(segment, voice.ifBlank { null }, speed, "wav") }
