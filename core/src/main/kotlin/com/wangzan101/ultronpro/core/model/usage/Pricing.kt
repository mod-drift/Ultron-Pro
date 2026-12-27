package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.Usage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import okhttp3.OkHttpClient
import java.math.BigDecimal
import java.time.Instant

/**
 * Cost estimate for a single task: [min]–[[max] Retain original precision as [currency] (interval if the time period is uncertain); if no estimated calls are made, the amount is null;
 * [partial]: Calls were made but not included (usage not reported, this model is not in the price list, service providers have no price ......).
 * The old record only shows DeepSeek's RMB amount (minCny / maxCny), which is read as usual.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TaskCost(
    @JsonNames("minCny") val min: String? = null,
    @JsonNames("maxCny") val max: String? = null,
    val partial: Boolean = false,
    val currency: String = "CNY",
)

/** Unit price per million tokens: cached hits and unhits, outputs. */
data class Rates(val hit: BigDecimal, val miss: BigDecimal, val output: BigDecimal) {
    fun cost(hitTokens: Long, missTokens: Long, outputTokens: Long): BigDecimal =
        (hit * hitTokens.toBigDecimal() + miss * missTokens.toBigDecimal() + output * outputTokens.toBigDecimal()).movePointLeft(6)
}

/** A price item: the possible lowest and highest unit prices for a model during a certain period ([Tariff.bucket]); No model is null. */
fun interface PriceTable {
    fun rates(model: String, bucket: Int): Pair<Rates, Rates>?
}

/**
 * How does a service provider price: which interface addresses are recognized, what currency is used, which pricing period the call falls during (price range is the same for the same period), and where the price list comes from.
 * Add an implementation and registration to the new service provider and enter [Tariffs.all].
 */
interface Tariff {
    val id: String
    val currency: String
    /** [baseUrl] is the official interface of this service provider (only official address: transfer prices differ). */
    fun matches(baseUrl: String): Boolean
    fun bucket(time: Instant): Int = 0
    /** Source of the price list; Null when unreadable. */
    fun source(http: OkHttpClient): PriceSource
}

fun interface PriceSource {
    suspend fun table(): PriceTable?
}

object Tariffs {
    val all: List<Tariff> = listOf(DeepSeekTariff)

    fun forEndpoint(baseUrl: String): Tariff? = all.firstOrNull { it.matches(baseUrl) }
}

/** Each company's price list is sourced, with one copy per process (each cached separately). */
class PriceBook(http: OkHttpClient) {
    private val sources = Tariffs.all.associate { it.id to it.source(http) }

    suspend fun table(tariffId: String): PriceTable? = sources[tariffId]?.table()
}

/** Usage for a single task: only accumulated numbers based on pricing, model, and time period; no data for long tasks is retained for repeated calls. */
class RunCost {
    private data class Key(val tariff: String, val model: String, val bucket: Int)
    private data class Tokens(var hit: Long = 0, var miss: Long = 0, var output: Long = 0)
    private val calls = mutableMapOf<Key, Tokens>()
    private var currency: String? = null
    private val tariffs = linkedSetOf<String>()
    private var partial = false

    /** [tariff] is null: The service provider called this time has no price, so it is recorded as not included. */
    @Synchronized
    internal fun add(tariff: Tariff?, model: String, time: Instant, usage: Usage?, httpAttempts: Int) {
        if (httpAttempts <= 0) return
        if (tariff == null) {
            partial = true
            return
        }
        // A single task is counted by one currency type, and calls to other currencies are not counted
        if (currency != null && currency != tariff.currency) {
            partial = true
            return
        }
        currency = tariff.currency
        tariffs += tariff.id
        if (httpAttempts > 1) partial = true
        if (usage == null || usage.outputTokens < 0 || usage.cachedInputTokens !in 0..usage.inputTokens) {
            partial = true
            return
        }
        val tokens = calls.getOrPut(Key(tariff.id, model, tariff.bucket(time))) { Tokens() }
        tokens.hit += usage.cachedInputTokens.toLong()
        tokens.miss += (usage.inputTokens - usage.cachedInputTokens).toLong()
        tokens.output += usage.outputTokens.toLong()
    }

    /** There is pricing for the included quantities (you need to get their price list). */
    @Synchronized
    fun tariffsWithUsage(): Set<String> = calls.keys.mapTo(linkedSetOf()) { it.tariff }

    /** [tables]: Pricing → Price list (if not selected, null). If you haven't used a paid service provider, use null. */
    @Synchronized
    fun estimate(tables: Map<String, PriceTable?>): TaskCost? {
        val unit = currency ?: return null
        var low: BigDecimal? = null
        var high: BigDecimal? = null
        var incomplete = partial
        for ((key, tokens) in calls) {
            val rates = tables[key.tariff]?.rates(key.model, key.bucket)
            if (rates == null) {
                incomplete = true
                continue
            }
            val a = rates.first.cost(tokens.hit, tokens.miss, tokens.output)
            val b = rates.second.cost(tokens.hit, tokens.miss, tokens.output)
            low = (low ?: BigDecimal.ZERO) + minOf(a, b)
            high = (high ?: BigDecimal.ZERO) + maxOf(a, b)
        }
        return TaskCost(low?.stripTrailingZeros()?.toPlainString(), high?.stripTrailingZeros()?.toPlainString(), incomplete, unit)
    }
}
