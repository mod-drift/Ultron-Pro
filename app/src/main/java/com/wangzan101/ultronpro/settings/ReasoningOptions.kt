package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.model.ListedModel

/**
 *Think about gears. The service provider list specifies the model of the stall, and the four protocols (Chat Completions, Messages, generateContent, and Responses) are all given according to it.
 * (The Anthropic list specifies the gears and thinking methods supported by each model item by item, see ModelCatalog; the OpenAI compatibility protocol is supplemented by `none` specified in the official document, see [withDocumentedOff]);
 * When not specified: the Responses family gives the universal manual gear, and the OpenAI compatible protocol is first given the gear specified in the official document in the default (see [ProviderPreset.reasoningLevels]),
 * The default third-party gateway also gives a universal manual gear - both have prompts. The actual support situation is subject to the server, and the fields are not sent by default; other protocols are not guessed:
 * Each model recognizes different gears and writing methods. If you guess wrong, your request will be rejected every time.
 */
data class ReasoningOptions(val levels: List<String>, val fromProvider: Boolean) {
    companion object {
        // The list does not specify the slots to be selected manually, and does not state that each model is supported; the interface will indicate that the default is never specified.
        private val manualLevels = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

        fun of(config: ProviderConfig, listed: ListedModel?): ReasoningOptions? {
            listed?.reasoningEfforts?.let { declared ->
                // The model directory of the suite interface used to list ultra not accepted by the service. The directory is also external input:
                // This access only shows the level of real knowledge on the requesting level, and it does not allow bad metadata to turn every call into HTTP 400.
                val levels = if (config.kind == ProviderConfig.Kind.ChatGpt) declared.filter(manualLevels::contains) else declared
                return ReasoningOptions(withDocumentedOff(config, listed, levels), fromProvider = true)
            }
            // Still returns an empty option so that the old saved gear can be restored to default in the interface.
            if (listed?.reasoning == false) return ReasoningOptions(emptyList(), fromProvider = true)
            return when (ProviderStore.adapterFor(config, listed?.endpoint).first) {
                ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt, ProviderConfig.Kind.Xai ->
                    ReasoningOptions(manualLevels, fromProvider = false)
                // The official file in the preset lists the files; it does not match the preset OpenAI compatible address (third-party gateway)
                // The user will also be given a generic slotting and label the "source is not a server" to allow the portal to be retroverted and the user to take risks in a visible manner; the default is still a "default" non-sentinance field.
                ProviderConfig.Kind.OpenAiCompat ->
                    ProviderPresets.forBaseUrl(config.baseUrl)?.reasoningLevels
                        ?.takeIf { it.isNotEmpty() }?.let { ReasoningOptions(it, fromProvider = false) }
                        ?: ReasoningOptions(manualLevels, fromProvider = false)
                ProviderConfig.Kind.Anthropic, ProviderConfig.Kind.Gemini -> null
            }
        }

        /**
         * The list is the strength of the choice when thinking.(DeepSeek It's... `effort.supported_levels` Yes. low / high / max),
         * The official document adds `none` to the front when turning off thinking, so as to avoid being unable to turn off thinking as soon as the list is read. Only the `none` specified in the default setting is compensated, and other gears are not supplemented.
         */
        private fun withDocumentedOff(config: ProviderConfig, listed: ListedModel, levels: List<String>): List<String> {
            if (levels.isEmpty() || OFF in levels) return levels
            // Based on the interface that this model actually moves: no additions to the list when it has written other protocols
            if (ProviderStore.adapterFor(config, listed.endpoint).first != ProviderConfig.Kind.OpenAiCompat) return levels
            val documented = ProviderPresets.forBaseUrl(config.baseUrl)?.reasoningLevels.orEmpty()
            return if (OFF in documented) listOf(OFF) + levels else levels
        }

        private const val OFF = "none"
    }
}

/**
 * Active ability (cheap call in the background) upper limit of recovery and thinking level when building a model.
 *
 * Gear: Only when the service provider list indicates the gear of this model ([ReasoningOptions.fromProvider]), take the lowest gear (ranked by [RANK],
 * The list itself may not be sorted; do not select gears that you do not know); do not guess the gears that are not specified in the list (manual gears, preset gears), just use the gear selected for this purpose.
 * Only the two protocols Messages and generateContent will support the upper limit of reply (see ProviderStore.buildModel), and only the two shorter requests will be replied to.
 * (To determine and summarize topics, see [ProactiveCall.long]): Thinking token is also counted in the upper limit, and it can be determined when not thinking (the gear is none, or the Messages protocol has no gear selected,
 * If you don’t open Thinking in the first place, give [CAP], otherwise give a wider [CAP_THINKING], so as not to eat up the upper limit and the reply will be empty.
 * There is no additional upper limit for segmentation, day, week, and month summary (null, use the default of the adapter like ordinary tasks): one copy has more than a dozen sentences, each sentence has hundreds of words, and hundreds of tokens cannot be accommodated.
 * If the truncated reply cannot be read, that part will never be completed.
 */
internal object ProactiveModelSetup {
    /** A maximum of 8 items can be determined in a batch, with one reason for each item; a maximum of a dozen short tags can be used to summarize topics. According to the reason, it is enough to write down all the reasons (one word and one and a half tokens). */
    const val CAP = 2_400
    const val CAP_THINKING = 4_096
    private val RANK = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

    /** The lowest level among the levels specified by the service provider; it is null when it is not specified or none of the levels is recognized. */
    fun lowestDeclared(options: ReasoningOptions?): String? =
        options?.takeIf { it.fromProvider }?.levels?.filter { it in RANK }?.minByOrNull(RANK::indexOf)

    /** The actual gear and recovery upper limit (null means no additional setting). [adapter] is the actual protocol, [roleEffort] is the gear selected for this purpose, and [call] is what kind of request. */
    fun of(adapter: ProviderConfig.Kind, options: ReasoningOptions?, roleEffort: String?, call: ProactiveCall): Pair<String?, Int?> {
        val effort = lowestDeclared(options) ?: roleEffort
        val noThinking = effort == "none" || (adapter == ProviderConfig.Kind.Anthropic && effort == null)
        return effort to when {
            call.long -> null
            noThinking -> CAP
            else -> CAP_THINKING
        }
    }
}
