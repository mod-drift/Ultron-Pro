package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.ModelFacts
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * An optional model in the list. [capabilities] are the merged capabilities: if the interface is provided, the default value will be used; if the interface is not provided, the default initial value will be used;
 * [toolCallsKnown], [visionKnown], write down which interfaces are clearly stated (with this label "unrecognised" on the interface).
 * [chat] is an interface, but it does not say that it is a conversation model (see [ListedModel.chat]), and it is null if it does not say.
 * [typed] is a hand-filled user (interface topscript "hand-filled") that is not really in the listed model.
 * [visionByUser] indicates whether the user can view pictures (see [Provider.visionOverrides]). If it is not stated, it is null; if it is stated, it is included in [capabilities].
 */
data class ModelOption(
    val id: String,
    val capabilities: Capabilities,
    val toolCallsKnown: Boolean,
    val visionKnown: Boolean,
    val contextKnown: Boolean,
    val displayName: String = "",
    val chat: Boolean? = null,
    val typed: Boolean = false,
    val visionByUser: Boolean? = null,
) {
    /** Capability flags for reference; users do not filter by them when selecting models. */
    val canBeMain: Boolean get() = capabilities.toolCalls
}

object ModelOptions {
    /**
     * Merge listed models with preset abilities. The main model can be placed at the front of the queue, and the rest can remain in the order given by the service provider.
     * For models that only write interface protocols that ULTRON-PRO does not speak about (see [ListedModel.usable]), the dialogue call will inevitably fail and will not be listed by default;
     * Also listed when [includeUnsupported] is true (see the full catalog for service provider details and sound models).
     */
    fun merge(listed: List<ListedModel>, base: Capabilities, includeUnsupported: Boolean = false): List<ModelOption> =
        listed.filter { includeUnsupported || it.usable }.map { m ->
            ModelOption(
                id = m.id,
                capabilities = base.copy(
                    toolCalls = m.toolCalls ?: base.toolCalls,
                    vision = m.vision ?: base.vision,
                    contextTokens = m.contextTokens ?: base.contextTokens,
                    reasoning = m.reasoning ?: base.reasoning,
                    // I'm sure you'll have to check the map. The new company's all unverified
                    groundingVerified = false,
                ),
                toolCallsKnown = m.toolCalls != null,
                visionKnown = m.vision != null,
                contextKnown = m.contextTokens != null,
                displayName = m.displayName,
                chat = m.chat,
            )
        }.sortedBy { if (it.canBeMain) 0 else 1 }

    /**
     * The order of using it as the main model and trying to call it: as long as it can be used as the main model and does not have other uses (see [looksNonChat]);
     * First (the model name or display name contains words in [familyTokens], see [ProviderPreset.familyTokens]),
     * The interface clearly states that the tool can be called; in the same file of your own, the version in the model name is the latest one (see [ModelVersion]:
     * The official version of the same version comes first, the version that cannot be read is listed after the one that can be read), and the rest are in the order of the list.
     * The order of the service provider list is usually with older models first, which may have been offline; models from other companies each have their own version numbers and are not compared together.
     */
    fun candidates(options: List<ModelOption>, familyTokens: List<String> = emptyList()): List<String> =
        options.filter { it.canBeMain && !looksNonChat(it) }
            .map { Triple(it, inFamily(it, familyTokens), ModelVersion.of(it.id)) }
            .sortedWith(
                compareBy<Triple<ModelOption, Boolean, ModelVersion>>({ if (it.second) 0 else 1 }, { if (it.first.toolCallsKnown) 0 else 1 })
                    .thenComparator { a, b -> if (a.second) ModelVersion.NEWEST_FIRST.compare(a.third, b.third) else 0 },
            )
            .map { it.first.id }

    /** The main model selected by default: the first one in [candidates]; if there is no one, the first one that can be used as the main model is selected. */
    fun defaultMain(options: List<ModelOption>, familyTokens: List<String> = emptyList()): String? =
        candidates(options, familyTokens).firstOrNull() ?: options.firstOrNull { it.canBeMain }?.id

    /** The default own model word with a matching address; if the address is not recognized, it is empty. */
    fun familyOf(baseUrl: String): List<String> = ProviderPresets.forBaseUrl(baseUrl.trim())?.familyTokens.orEmpty()

    private fun inFamily(o: ModelOption, tokens: List<String>): Boolean =
        tokens.any { t -> o.id.contains(t, ignoreCase = true) || o.displayName.contains(t, ignoreCase = true) }

    /**
     * It doesn’t look like a dialogue model (vector, rearrangement, speech, drawing, review...): The interface says it should be based on the interface, but it doesn’t say look at the paragraphs of the model name separated by punctuation and slashes.
     * It counts if a paragraph starts with the words in [NON_CHAT_WORDS].
     */
    fun looksNonChat(o: ModelOption): Boolean =
        o.chat?.not() ?: o.id.lowercase().split(Regex("[^a-z0-9]+")).any { part -> NON_CHAT_WORDS.any { part.startsWith(it) } }

    private val NON_CHAT_WORDS = listOf(
        "embed", "rerank", "tts", "whisper", "transcribe", "speech", "audio", "realtime", "image", "dall", "moderation", "ocr", "asr",
    )

    /** Short form of context length: 64K, 1M. */
    fun contextLabel(tokens: Int): String = when {
        tokens >= 1_000_000 && tokens % 1_000_000 < 50_000 -> "${tokens / 1_000_000}M"
        tokens >= 1_000_000 -> String.format("%.1fM", tokens / 1_000_000.0)
        tokens >= 1000 -> if (tokens % 1024 == 0) "${tokens / 1024}K" else "${(tokens + 500) / 1000}K"
        else -> "$tokens"
    }

    /**
     * Whether a model can be used to view pictures when working with it: What the user has said on this model ([userSaid]) shall prevail; if it has not been said, it can also be used to view pictures ([usedForVision]:
     * Pick it as a model.,Or see the "Main Model")It's just that the user said it could be seen.;I didn't even press it. [stored](List,It's not written. It's a preset start.)。
     */
    fun seesImages(stored: Boolean, userSaid: Boolean?, usedForVision: Boolean): Boolean = userSaid ?: (usedForVision || stored)

    /** Service provider's initial capacity: address is predefined for predefined use, otherwise it is " customised " . */
    fun baseOf(p: Provider): Capabilities = (ProviderPresets.forBaseUrl(p.baseUrl) ?: ProviderPresets.custom).capabilities

    /**
     * All models available for a service provider: memorized list (merge initial value of capabilities; if already configured, use the capabilities in the configuration),
     * In addition, models that have been configured but are not in the list (such as those filled in manually), and those that have been filled in manually but have not been configured yet ([Provider.typedModels]).
     * When [includeTts] is true, the model of the interface protocol that ULTRON-PRO does not speak is also listed in the list (see the complete catalog for service provider details).
     * The user said it was possible to read the map by user.
     */
    fun ofProvider(p: Provider, configs: List<ProviderConfig>, includeTts: Boolean = false): List<ModelOption> =
        listedOf(p, configs, includeTts).mapNotNull { o ->
            val said = p.visionOverrides[o.id] ?: return@mapNotNull o
            o.copy(capabilities = o.capabilities.copy(vision = said), visionByUser = said)
        }

    private fun listedOf(p: Provider, configs: List<ProviderConfig>, includeTts: Boolean): List<ModelOption> {
        val saved = configs.filter { it.providerId == p.id }
        val byModel = saved.associateBy { it.model }
        val base = baseOf(p)
        // The capabilities not given in the list are supplemented by built-in model information and then dropped to the preset opening value
        val listed = merge(p.models.orEmpty().map { ModelFacts.fill(p.baseUrl, it) }, base, includeUnsupported = includeTts).map { o -> byModel[o.id]?.let { o.copy(capabilities = it.capabilities) } ?: o }
        val rest = saved.filter { c -> listed.none { it.id == c.model } }.map {
            // The one that couldn't show the model, the model was hand-written; the one that had the list, which was not hand-written, was not
            val typed = it.model in p.typedModels || p.models?.isEmpty() == true
            ModelOption(it.model, it.capabilities, toolCallsKnown = false, visionKnown = false, contextKnown = false, typed = typed)
        }
        val options = listed + rest
        val knownIds = options.mapTo(mutableSetOf()) { it.id }
        // Hand-filled, not used for which (no configuration): listed as a whole, with the capacity at the starting value of the family
        val typed = p.typedModels.filter { it !in knownIds }.sorted().map {
            ModelOption(it, base, toolCallsKnown = false, visionKnown = false, contextKnown = false, typed = true)
        }
        return options + typed
    }
}

/**
 * The version read from the model name is only used to rank models from the same company, not to judge which one (flash, pro, lite...) is better.
 * The model name is cut into segments according to `-` `_` `:` `/` (lowercase, retain decimal point):
 * - [numbers] is the first segment like a version number: 1–2 digits, with decimals (`2.5`, `3.1`), letters in front (`qwen3`, `v3.2`, `k2`, `x4`),
 * Can be followed by a letter (`4o`, `1v`); what ends with b / k / m is the parameter amount or context length (`72b`, `8k`), which is not counted.
 * The following 1–2 digit pure numeric fields are concatenated into minor versions (`claude-3-5` → 3.5, `seed-1-6` → 1.6).
 * - [date] is the date or snapshot number composed of the remaining pure numeric fields: a 4-digit year, month and day (`-2025-08-07`, `-09-2025`),
 * Otherwise, the written number (`-0827`, `-20241022`, `-001`; the 6-digit number is regarded as the date with two digits in the year); if not, it is null.
 * - [stage]:0 Official version; 1 `latest` This type of alias will change; 2 Preview, experiment (`preview`, `exp`, `beta`, `alpha`, `rc`...).
 * If there is neither version number nor date, it cannot be read ([parsed] is false).
 */
internal data class ModelVersion(val numbers: List<Int>, val stage: Int, val date: Long?) {
    val parsed: Boolean get() = numbers.isNotEmpty() || date != null

    companion object {
        /** The one that can be read is first; the one with the larger version is first; the official version, alias, and preview of the same version are in order; the one without a date (mostly pointing to the latest snapshot) is first, and the new one by date is first. */
        val NEWEST_FIRST: Comparator<ModelVersion> = Comparator { a, b ->
            when {
                a.parsed != b.parsed -> if (a.parsed) -1 else 1
                !a.parsed -> 0
                else -> compareNumbers(b.numbers, a.numbers).takeIf { it != 0 }
                    ?: a.stage.compareTo(b.stage).takeIf { it != 0 }
                    ?: compareValues(b.date ?: Long.MAX_VALUE, a.date ?: Long.MAX_VALUE)
            }
        }

        fun of(id: String): ModelVersion {
            val parts = id.lowercase().split(Regex("[^a-z0-9.]+")).filter { it.isNotEmpty() }
            var numbers = emptyList<Int>()
            var at = -1
            for ((i, p) in parts.withIndex()) {
                val m = VERSION.matchEntire(p) ?: continue
                if (m.groupValues[3] in SIZE_SUFFIXES) continue
                numbers = m.groupValues[2].split('.').map { it.toInt() }
                at = i
                break
            }
            var end = at + 1
            if (at >= 0 && numbers.size == 1) {
                // Small versions separated by a line: claude-3-5, seed-1-6
                while (end < parts.size && numbers.size < 3 && MINOR.matches(parts[end])) numbers = numbers + parts[end++].toInt()
            }
            val rest = parts.filterIndexed { i, _ -> i < at || i >= end }
            val stage = when {
                rest.any { p -> PRE_RELEASE.any { p.startsWith(it) } } -> 2
                "latest" in rest -> 1
                else -> 0
            }
            return ModelVersion(numbers, stage, dateOf(rest.filter { p -> p.all { it.isDigit() } }))
        }

        private fun dateOf(digits: List<String>): Long? {
            if (digits.isEmpty()) return null
            val year = digits.firstOrNull { it.length == 4 && it.toInt() in 1990..2099 }
            if (year != null) {
                val md = (digits - year).take(2).map { it.take(2).toLong() }
                return year.toLong() * 10_000 + (md.getOrNull(0) ?: 0) * 100 + (md.getOrNull(1) ?: 0)
            }
            val joined = digits.joinToString("").take(14)
            return if (digits.size == 1 && joined.length == 6) 20_000_000 + joined.toLong() else joined.toLong()
        }

        private fun compareNumbers(a: List<Int>, b: List<Int>): Int {
            for (i in 0 until maxOf(a.size, b.size)) {
                val c = (a.getOrNull(i) ?: 0).compareTo(b.getOrNull(i) ?: 0)
                if (c != 0) return c
            }
            return 0
        }

        private val VERSION = Regex("([a-z]*)((?:0|[1-9]\\d?)(?:\\.\\d{1,3})*)([a-z]?)")
        private val MINOR = Regex("[1-9]?\\d")
        private val SIZE_SUFFIXES = setOf("b", "k", "m")
        private val PRE_RELEASE = listOf("preview", "exp", "beta", "alpha", "rc", "dev", "test")
    }
}

/** Grouping rules and display names of service providers: The same interface type, the same address, and the same name count as the same service provider. */
object ProviderConnection {
    fun keyOf(kind: ProviderConfig.Kind, baseUrl: String, name: String) = "${kind.name}|${normalizeUrl(baseUrl)}|${name.trim()}"

    /** Use the host name of the address if it is not named. */
    fun displayName(c: ProviderConfig): String = c.name.ifBlank { nameForUrl(c.baseUrl) }

    fun nameForUrl(baseUrl: String): String =
        ProviderPresets.forBaseUrl(baseUrl)?.label ?: baseUrl.trim().toHttpUrlOrNull()?.host ?: baseUrl.trim()

    fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        return Provider.cleanBaseUrl(trimmed) ?: trimmed.toHttpUrlOrNull()?.toString()?.trimEnd('/') ?: trimmed.trimEnd('/')
    }
}
