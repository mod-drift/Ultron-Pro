package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.Usage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import okhttp3.OkHttpClient
import java.math.BigDecimal
import java.time.Instant

/**
 * Cost estimate for a task: [min]–[max] according to [currency] to retain the original accuracy (interval when the period is uncertain), and the amount is empty when there is no estimable call;
 * [partial]: There are calls that are not included (the usage is not reported, the model is not in the price list, the service provider you use does not have a price list...).
 * The old record only has DeepSeek’s RMB amount (minCny / maxCny), which is still read out.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TaskCost(
    @JsonNames("minCny") val min: String? = null,
    @JsonNames("maxCny") val max: String? = null,
    val partial: Boolean = false,
    val currency: String = "CNY",
)

/** Unit price per million tokens: cache hit input, miss input, and output. */
data class Rates(val hit: BigDecimal, val miss: BigDecimal, val output: BigDecimal) {
    fun cost(hitTokens: Long, missTokens: Long, outputTokens: Long): BigDecimal =
        (hit * hitTokens.toBigDecimal() + miss * missTokens.toBigDecimal() + output * outputTokens.toBigDecimal()).movePointLeft(6)
}

/** A price list: the possible lowest and highest unit price of a certain model in a certain period ([Tariff.bucket]); if there is no such model, it is null. */
fun interface PriceTable {
    fun rates(model: String, bucket: Int): Pair<Rates, Rates>?
}

/**
 * How does a service provider calculate prices: which interface addresses are recognized, what currency is used, which pricing period the call time falls in (the price range is the same in the same period), and where the price list comes from.
 * New service providers can add an implementation and register it in [Tariffs.all].
 */
interface Tariff {
    val id: String
    val currency: String
    /** [baseUrl] is the official interface of this service provider (only the official address is recognized: the transfer price is different). */
    fun matches(baseUrl: String): Boolean
    fun bucket(time: Instant): Int = 0
    /** Get the source of the price list; null if it cannot be read. */
    fun source(http: OkHttpClient): PriceSource
}

fun interface PriceSource {
    suspend fun table(): PriceTable?
}

object Tariffs {
    val all: List<Tariff> = listOf(DeepSeekTariff)

    fun forEndpoint(baseUrl: String): Tariff? = all.firstOrNull { it.matches(baseUrl) }
}

/** The source of each price list, one copy per process (each cached). */
class PriceBook(http: OkHttpClient) {
    private val sources = Tariffs.all.associate { it.id to it.source(http) }

    suspend fun table(tariffId: String): PriceTable? = sources[tariffId]?.table()
}

/** Usage of one task: only cumulative figures based on pricing, model and time period, no successive call data is retained for long tasks. */
class RunCost {
    private data class Key(val tariff: String, val model: String, val bucket: Int)
    private data class Tokens(var hit: Long = 0, var miss: Long = 0, var output: Long = 0)
    private val calls = mutableMapOf<Key, Tokens>()
    private var currency: String? = null
    private val tariffs = linkedSetOf<String>()
    private var partial = false

    /** [tariff] is null: The service provider called this time has no price, so it is not included in the calculation. */
    @Synchronized
    internal fun add(tariff: Tariff?, model: String, time: Instant, usage: Usage?, httpAttempts: Int) {
        if (httpAttempts <= 0) return
        if (tariff == null) {
            partial = true
            return
        }
        //A task is only totaled in one currency, and calls in other currencies are not included.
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

    /** There is pricing for the calculated usage (go to get their price list). */
    @Synchronized
    fun tariffsWithUsage(): Set<String> = calls.keys.mapTo(linkedSetOf()) { it.tariff }

    /** [tables]: Pricing → price list (null if not available). The value provider is null if it has not been used. */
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
