package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.model.ListedModel

/**
 * Think about the gear. The provider list specifies the tier model, and all four protocols (Chat Completions, Messages, GenerateContent, Responses) follow it
 * (The Anthropic list lists each model by item specifying the tiers and ways of thinking supported by each model; see ModelCatalog; The OpenAI compatibility agreement is supplemented with official documentation `none`, see [withDocumentedOff]);
 * If not specified: the Responses family uses the general manual range, while the OpenAI compatibility protocol first uses the level specified in the official preset documentation (see [ProviderPreset.reasoningLevels]),
 * If it doesn't match the default third-party gateway, a general manual mode is also provided—both come with prompts, actual support is based on the server side, and fields are not sent by default; Other agreements are not speculated:
 * Each model recognizes different tiers and formats; if you guess wrong, every request is rejected.
 */
data class ReasoningOptions(val levels: List<String>, val fromProvider: Boolean) {
    companion object {
        // If the list does not specify the tier, it is manual selection and does not claim to support every model; The interface will indicate that by default, it is never specified.
        private val manualLevels = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

        fun of(config: ProviderConfig, listed: ListedModel?): ReasoningOptions? {
            listed?.reasoningEfforts?.let { declared ->
                // The package interface model directory once listed Ultra, which the server did not accept, as optional. The directory is also an external input:
                // This access only shows the tier the request layer truly recognizes; bad metadata cannot turn every call into HTTP 400.
                val levels = if (config.kind == ProviderConfig.Kind.ChatGpt) declared.filter(manualLevels::contains) else declared
                return ReasoningOptions(withDocumentedOff(config, listed, levels), fromProvider = true)
            }
            // Still returns an empty option, allowing saved old gear to be restored to default on the interface.
            if (listed?.reasoning == false) return ReasoningOptions(emptyList(), fromProvider = true)
            return when (ProviderStore.adapterFor(config, listed?.endpoint).first) {
                ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt, ProviderConfig.Kind.Xai ->
                    ReasoningOptions(manualLevels, fromProvider = false)
                // The official documentation specifies the number of files in the preset as specified; Does not match the default OpenAI-compatible address (third-party gateway)
                // It also applies to general tiers and labels "Source is not service provider," allowing the entry point to render and users explicitly bear the risk; The default is still "default" field, no field is issued.
                ProviderConfig.Kind.OpenAiCompat ->
                    ProviderPresets.forBaseUrl(config.baseUrl)?.reasoningLevels
                        ?.takeIf { it.isNotEmpty() }?.let { ReasoningOptions(it, fromProvider = false) }
                        ?: ReasoningOptions(manualLevels, fromProvider = false)
                ProviderConfig.Kind.Anthropic, ProviderConfig.Kind.Gemini -> null
            }
        }

        /**
         * The list lists the selectable intensity when thinking with the engine on (DeepSeek's `effort.supported_levels` is low / high / max),
         * The official documentation also states that `none` is added at the very beginning when you close thinking, so that when you see the list, you won't be unable to close it immediately. Only fill in the `none` specified in the preset, no other levels are filled.
         */
        private fun withDocumentedOff(config: ProviderConfig, listed: ListedModel, levels: List<String>): List<String> {
            if (levels.isEmpty() || OFF in levels) return levels
            // Based on the actual interface of this model: when the list writes other protocols, it does not add supplements
            if (ProviderStore.adapterFor(config, listed.endpoint).first != ProviderConfig.Kind.OpenAiCompat) return levels
            val documented = ProviderPresets.forBaseUrl(config.baseUrl)?.reasoningLevels.orEmpty()
            return if (OFF in documented) listOf(OFF) + levels else levels
        }

        private const val OFF = "none"
    }
}

/**
 * Active capability (cheap backend calls) The upper limit and thinking level when building the model.
 *
 * Tier: Only when the service provider list specifies the model's tier ([ReasoningOptions.fromProvider]), take the lowest tier (sort by [RANK],
 * The list itself may not be sorted; Do not take unfamiliar gears); If the list doesn't specify (manual gears or preset gears), don't guess; just use the gear you use for that purpose.
 * The reply limit is only included for the Messages and generateContent protocols (see ProviderStore.buildModel), and only the two requests with short replies are given
 * (Determine and summarize the topic, see [ProactiveCall.long]): Thinking tokens are also included in the upper limit. When you can confirm that you don't think (if the level is none, or the Messages protocol doesn't select a range,
 * Thinking is not open to begin with) to [CAP]; otherwise, give a wider [CAP_THINKING] to avoid thinking that drains the cap and the recovery is empty.
 * Segmented, daily, weekly, and monthly summaries have no additional limits (null, just like regular tasks, the adapter's default is used): one set contains a dozen sentences, each sentence over a hundred words, and hundreds of tokens can't fit into it.
 * If the truncated reply can't be read, that copy will never be completed.
 */
internal object ProactiveModelSetup {
    /** A maximum of 8 items per batch are decided, each with a single reason; Summarize topics with a dozen or more short marks. Write all the reasons in the box (one word and one token each), and you can still put them down. */
    const val CAP = 2_400
    const val CAP_THINKING = 4_096
    private val RANK = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

    /** The lowest tier listed by the service provider; If not specified or if no one is recognized, it is null. */
    fun lowestDeclared(options: ReasoningOptions?): String? =
        options?.takeIf { it.fromProvider }?.levels?.filter { it in RANK }?.minByOrNull(RANK::indexOf)

    /** Actual level and recovery limit (null is not set separately). [adapter] is the protocol actually executed, [roleEffort] is the tier chosen for this purpose, and [call] is the type of request. */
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
