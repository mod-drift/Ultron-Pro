package com.wangzan101.ultronpro.voice

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.Provider

/**
 * Sets the pure logic of the "speak-to-text" in the › model: how to group the pages to the service provider, what to write to the right of the useful card.
 * It does not touch the interface and network, so it can be tested directly.
 */
object SpeechOptions {
    /**
     * Select a group in the page: [models] to only include speech models. There is another manual entry under each group (the interface is responsible):
     * The list of models by service providers is often incomplete, and voice models are particularly vulnerable to leakage and may not be available at all.
     */
    data class Group(val provider: Provider, val models: List<String>)

    /** There are one group of service providers that can transcribe; the models are listed as they are in the list given by the service provider, and the purpose is not guessed by name. */
    fun groups(providers: List<Provider>): List<Group> =
        providers.filter(Transcriber::supports).map { provider ->
            Group(provider, provider.models.orEmpty().map { it.id })
        }

    /** Two lines on the right of the card: [title] is what it chooses, [sub] is complementary (possibly not), [subOk] supplements the "available" green for real. */
    data class Summary(val title: String, val sub: String?, val subOk: Boolean)

    fun summary(choice: SpeechChoice, system: SystemCapability, providers: List<Provider>): Summary {
        val unset = Summary(tr(R.string.settings_not_set), null, false)
        // The system says yes, tried but didn't respond
        val silent = Summary(tr(R.string.speech_system), tr(R.string.speech_system_silent), false)
        return when (choice) {
            SpeechChoice.Off -> Summary(tr(R.string.models_off), null, false)
            is SpeechChoice.Doubao -> Summary(tr(R.string.speech_doubao_model), tr(R.string.speech_doubao_provider), false)
            is SpeechChoice.FunAsr -> Summary(tr(R.string.speech_funasr_model), FunAsrProtocol.hostOf(choice.url), false)
            is SpeechChoice.Bailian -> Summary(
                choice.model,
                tr(R.string.speech_bailian_provider) + " · " + tr(if (choice.region == BailianRegion.Singapore) R.string.speech_bailian_singapore else R.string.speech_bailian_beijing),
                false,
            )
            SpeechChoice.Auto -> when {
                system.usable -> systemSummary(system)
                system.available -> silent
                else -> unset
            }
            SpeechChoice.System -> when {
                // I've clearly chosen my cell phone, but I can't use it now: to be honest, no one's ever changed
                system.usable -> systemSummary(system)
                system.available -> silent
                else -> Summary(tr(R.string.speech_system), tr(R.string.speech_system_gone), false)
            }
            is SpeechChoice.Provider -> {
                val p = providers.firstOrNull { it.id == choice.providerId } ?: return unset
                Summary(choice.model, p.name, false)
            }
        }
    }

    /** The statement when the chat-and-transfer service fails to connect in the settings page; without the original words of the server. */
    fun probeFailure(e: Throwable): String = when {
        e is ModelError.Auth || e is LiveAsrError && e.auth -> tr(R.string.speech_live_auth)
        e is LiveAsrError -> tr(R.string.speech_live_refused, e.code)
        e is ModelError.RateLimited -> tr(R.string.speech_live_refused, "429")
        e is ModelError.Server -> tr(R.string.speech_live_refused, e.status.toString())
        else -> tr(R.string.speech_live_unreachable)
    }

    private fun systemSummary(system: SystemCapability) = Summary(
        tr(R.string.speech_system),
        tr(if (system.onDevice) R.string.speech_system_offline else R.string.speech_system_online),
        subOk = system.onDevice,
    )
}
