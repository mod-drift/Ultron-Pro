package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.ModelFacts
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * An optional model in the list. [capabilities] is the merged capability: the interface uses what it provided, and the default initial value is used for what is not;
 * [toolCallsKnown], [[visionKnown] Note which are explicitly stated in the interface (marked as "unconfirmed" on the interface).
 * [chat] is the interface that says it is a dialogue model (see [[ListedModel.chat]), not null.
 * [typed] is not listed in the listed model and is manually filled in by the user (the interface is marked "Hand-filled").
 * [visionByUser] refers to whether the user can view images (see [Provider.visionOverrides]), not null; What has been said has been counted in [capabilities].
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
    /** Ability markers for reference; Users select models without filtering them. */
    val canBeMain: Boolean get() = capabilities.toolCalls
}

object ModelOptions {
    /**
     * Merge the listed models and preset capabilities. It can be the front of the main model, while the rest maintain the order provided by the service provider.
     * Models that only write interface protocols that ULTRON-PRO will not speak (see [ListedModel.usable]) will inevitably fail and are not listed by default;
     * [includeUnsupported] is also listed when true (for provider details and sound models, see the full directory).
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
                    // Checking the map to determine if positioning is accurate requires actual testing; the new company has never been verified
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
     * The order of use as the master model or trial calls: as long as it can serve as the master model but does not fit other uses (see [looksNonChat]);
     * First, your own (model name or display name contains words from [familyTokens], see [ProviderPreset.familyTokens]),
     * Then the interface clearly states that tools can be called; In the same file from our own company, the version from the model name is listed first (see [ModelVersion]):
     * The official version of the same version comes first; versions that cannot be read are placed after those that can be read; the rest are listed in order.
     * The order of service provider lists often places the old model first, and the old model may have already gone offline; Other models each have their own version numbers, so they won't be compared together.
     */
    fun candidates(options: List<ModelOption>, familyTokens: List<String> = emptyList()): List<String> =
        options.filter { it.canBeMain && !looksNonChat(it) }
            .map { Triple(it, inFamily(it, familyTokens), ModelVersion.of(it.id)) }
            .sortedWith(
                compareBy<Triple<ModelOption, Boolean, ModelVersion>>({ if (it.second) 0 else 1 }, { if (it.first.toolCallsKnown) 0 else 1 })
                    .thenComparator { a, b -> if (a.second) ModelVersion.NEWEST_FIRST.compare(a.third, b.third) else 0 },
            )
            .map { it.first.id }

    /** Default selected master model: [candidates] first of the first model; If you don't have one, just pick the first one who can be the main model. */
    fun defaultMain(options: List<ModelOption>, familyTokens: List<String> = emptyList()): String? =
        candidates(options, familyTokens).firstOrNull() ?: options.firstOrNull { it.canBeMain }?.id

    /** Preset custom model terms matching addresses; Address not recognized as empty. */
    fun familyOf(baseUrl: String): List<String> = ProviderPresets.forBaseUrl(baseUrl.trim())?.familyTokens.orEmpty()

    private fun inFamily(o: ModelOption, tokens: List<String>): Boolean =
        tokens.any { t -> o.id.contains(t, ignoreCase = true) || o.displayName.contains(t, ignoreCase = true) }

    /**
     * It looks like it's not a dialogue model (vectors, rearrangements, voice, drawing, review...): the interface says it is the interface, but it doesn't mention the paragraphs cut by punctuation or slashes in the model name.
     * There is a passage that starts with a word from [NON_CHAT_WORDS].
     */
    fun looksNonChat(o: ModelOption): Boolean =
        o.chat?.not() ?: o.id.lowercase().split(Regex("[^a-z0-9]+")).any { part -> NON_CHAT_WORDS.any { part.startsWith(it) } }

    private val NON_CHAT_WORDS = listOf(
        "embed", "rerank", "tts", "whisper", "transcribe", "speech", "audio", "realtime", "image", "dall", "moderation", "ocr", "asr",
    )

    /** Shorthand context length: 64K, 1M. */
    fun contextLabel(tokens: Int): String = when {
        tokens >= 1_000_000 && tokens % 1_000_000 < 50_000 -> "${tokens / 1_000_000}M"
        tokens >= 1_000_000 -> String.format("%.1fM", tokens / 1_000_000.0)
        tokens >= 1000 -> if (tokens % 1024 == 0) "${tokens / 1024}K" else "${(tokens + 500) / 1000}K"
        else -> "$tokens"
    }

    /**
     * Can a model be considered able to see the image when doing things: what the user has said on this model ([userSaid]) is the standard; If you haven't mentioned it, use it even when looking at the picture ([[usedForVision]:
     * Choosing it as the image model, or using the main model for image viewing, means the user says it can be viewed; If none are found, then press [stored] (the list is specified; the default value is not listed).
     */
    fun seesImages(stored: Boolean, userSaid: Boolean?, usedForVision: Boolean): Boolean = userSaid ?: (usedForVision || stored)

    /** Initial capability of service providers: if the address matches the preset, use the preset; otherwise, use the "custom" one. */
    fun baseOf(p: Provider): Capabilities = (ProviderPresets.forBaseUrl(p.baseUrl) ?: ProviderPresets.custom).capabilities

    /**
     * A full model available to a service provider: a list to remember (merging capability initials; Use the capabilities in the configuration for existing configurations),
     * Plus models that are already configured but not listed (for example, manually filled), and those manually filled but not yet configured ([Provider.typedModels]).
     * [includeTts] When true, list the model of the interface protocol that ULTRON-PRO will not mention (for service provider details, see the full directory).
     * If the user has said whether they can see the picture ([Provider.visionOverrides]), it depends on the user's request.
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
        // Abilities not provided by the list are first supplemented with built-in model data, then dropped to preset initial values
        val listed = merge(p.models.orEmpty().map { ModelFacts.fill(p.baseUrl, it) }, base, includeUnsupported = includeTts).map { o -> byModel[o.id]?.let { o.copy(capabilities = it.capabilities) } ?: o }
        val rest = saved.filter { c -> listed.none { it.id == c.model } }.map {
            // The one that couldn't list a model was filled in by hand; If there is a list, the list that disappears later does not count as hand-filled
            val typed = it.model in p.typedModels || p.models?.isEmpty() == true
            ModelOption(it.model, it.capabilities, toolCallsKnown = false, visionKnown = false, contextKnown = false, typed = typed)
        }
        val options = listed + rest
        val knownIds = options.mapTo(mutableSetOf()) { it.id }
        // Manually filled in but not yet used for any purpose (no configuration): list them as usual, stats based on this company's initial value
        val typed = p.typedModels.filter { it !in knownIds }.sorted().map {
            ModelOption(it, base, toolCallsKnown = false, visionKnown = false, contextKnown = false, typed = true)
        }
        return options + typed
    }
}

/**
 * The version read from the model name is only used to rank models from the same brand, without ranking which tier (Flash, Pro, Lite, etc.) Better.
 * Model names are cut into segments by `-` [`_` [`:` `/` (lowercase, rounding to decimal points):
 * - [numbers] is the first segment resembling a version number: 1–2 digits, can be followed by decimals ([`2.5`, [`3.1`), and can be preceded by letters (`qwen3`, [`v3.2`, [`k2`, `x4`),
 *   It can be followed by a letter (`4o`, [`1v`); Parameters ending with b/k/m are parameter quantities or context lengths ([`72b`, `8k`]), which do not count.
 *   The following 1–2 pure digit segments are connected to form a smaller version (`claude-3-5` → 3.5, `seed-1-6` → 1.6).
 * - [date] is the date or snapshot number formed by the remaining pure digit segments: year, month, day with 4 digits ([`-2025-08-07`, [`-09-2025`),
 *   Otherwise, the number to be written as it is (`-0827`, [`-20241022`, `-001`; 6 digits are treated as the year and the two digits are the date); Not null.
 * - [stage]:0 Official version; 1 `latest` This kind of alterable alias; 2 Preview, Experiment ([`preview`, [`exp`, `beta`, `alpha`, `rc`...).
 * If there is no version number or date, it cannot be read ([parsed] is false).
 */
internal data class ModelVersion(val numbers: List<Int>, val stage: Int, val date: Long?) {
    val parsed: Boolean get() = numbers.isNotEmpty() || date != null

    companion object {
        /** What can be read comes first; The larger version comes first; For the same version, official release, aliases, and preview are in order; If the date is not written (usually pointing to the latest snapshot), put first, then the newest by date comes first. */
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
                // Smaller versions separated by horizontal lines: claude-3-5, seed-1-6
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

/** Service provider's grouping rules and display names: Same interface type, same address, same name counts as the same service provider. */
object ProviderConnection {
    fun keyOf(kind: ProviderConfig.Kind, baseUrl: String, name: String) = "${kind.name}|${normalizeUrl(baseUrl)}|${name.trim()}"

    /** If you don't have a name, use the hostname of the address. */
    fun displayName(c: ProviderConfig): String = c.name.ifBlank { nameForUrl(c.baseUrl) }

    fun nameForUrl(baseUrl: String): String =
        ProviderPresets.forBaseUrl(baseUrl)?.label ?: baseUrl.trim().toHttpUrlOrNull()?.host ?: baseUrl.trim()

    fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        return Provider.cleanBaseUrl(trimmed) ?: trimmed.toHttpUrlOrNull()?.toString()?.trimEnd('/') ?: trimmed.trimEnd('/')
    }
}
