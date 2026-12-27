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
 * Migration reading entry: The model is parsed from the directory and created through the same controller/registry, with tone and speech speed retained at [settings].
 * No word limit: The entire answer is divided into sentence paragraphs and read through each paragraph. When the model can stream and the speech rate is 1.0, compose and read simultaneously; if not, the player reverts to the entire segment.
 * Silently skip when no model is selected, the master switch is off, or the text is empty; Parsing failure thrown to the caller for display.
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

/** Flow is only used at the original speed (interfaces that synthesize and read simultaneously do not have speech speed); Whether the model itself can be streamed is determined by the player. */
internal fun streamable(speed: Float): Boolean = speed == 1f

/**
 * Each paragraph is within the length of a single request by the service provider, so the answer can be read regardless of length; The first paragraph is short and starts quickly.
 * All models are segmented: models that cannot be streamed are synthesized by the player when playing one segment first.
 */
private fun speechRequests(text: String, voice: String, speed: Float): List<TtsRequest> =
    splitForSpeech(text).map { segment -> TtsRequest(segment, voice.ifBlank { null }, speed, "wav") }
