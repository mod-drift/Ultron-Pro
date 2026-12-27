package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.HttpSupport
import com.wangzan101.ultronpro.core.model.ModelError
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Pricing for the official DeepSeek interface: RMB; During peak hours on Beijing Standard Time weekdays, the peak price may be used, and the time period may be recorded as [PEAK]. */
object DeepSeekTariff : Tariff {
    override val id = "deepseek"
    override val currency = "CNY"
    const val OFF_PEAK = 0
    const val PEAK = 1
    private val china = ZoneId.of("Asia/Shanghai")
    private val peakWindows = listOf(LocalTime.of(9, 0) to LocalTime.of(12, 0), LocalTime.of(14, 0) to LocalTime.of(18, 0))

    override fun matches(baseUrl: String) = DeepSeekPriceTable.isOfficialEndpoint(baseUrl)

    override fun bucket(time: Instant): Int {
        val local = time.atZone(china)
        // Nominal peak hours on weekdays may also be statutory holidays, calculated separately at two prices.
        val peak = local.dayOfWeek.value <= 5 && peakWindows.any { (from, to) -> local.toLocalTime() >= from && local.toLocalTime() < to }
        return if (peak) PEAK else OFF_PEAK
    }

    override fun source(http: OkHttpClient): PriceSource = DeepSeekPriceCache(http).let { cache -> PriceSource { cache.prices() } }
}

class DeepSeekPriceTable private constructor(private val models: Map<String, Pair<Rates, Rates>>) : PriceTable {
    /** During free periods, only free prices are available; Possible peak periods are between the idle price and the peak price. */
    override fun rates(model: String, bucket: Int): Pair<Rates, Rates>? = models[model]?.let { (offPeak, peak) ->
        if (bucket == DeepSeekTariff.PEAK) offPeak to peak else offPeak to offPeak
    }

    companion object {
        private val directUrls = setOf("https://api.deepseek.com", "https://api.deepseek.com/v1", "https://api.deepseek.com/anthropic")
        private val modelId = Regex("(deepseek-[a-z0-9-]+)(?:\\([0-9]+\\))?")
        private val yuan = Regex("([0-9]{1,7}(?:\\.[0-9]{1,8})?)\u5143")
        private val peakPolicy = Regex("\u5317\u4eac\u65f6\u95f4\u5468\u4e00\u81f3\u5468\u4e94[\uff08(]\u4e0d\u542b\u4e2d\u56fd\u6cd5\u5b9a\u8282\u5047\u65e5[\uff09)]9:00[-\u2013]12:00\u300114:00[-\u2013]18:00\u4e3a\u9ad8\u5cf0\u65f6\u6bb5")

        fun isOfficialEndpoint(baseUrl: String): Boolean = baseUrl.trim().toHttpUrlOrNull()?.toString()?.trimEnd('/') in directUrls

        internal fun parse(markdown: String): DeepSeekPriceTable? {
            val compact = markdown.filterNot(Char::isWhitespace)
            if (!peakPolicy.containsMatchIn(compact)) return null
            val rows = markdown.lineSequence().filter { it.trimStart().startsWith('|') }.map { row ->
                row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim().trim('`') }
            }.toList()
            val header = rows.firstOrNull { it.size >= 4 && it.take(3).all { cell -> cell == "Model" } } ?: return null
            val ids = header.drop(3).map { modelId.matchEntire(it)?.groupValues?.get(1) ?: return null }
            if (ids.distinct().size != ids.size) return null
            val prices = mutableMapOf<Pair<Boolean, Int>, List<BigDecimal>>()
            for (row in rows.filter { it.firstOrNull()?.startsWith("Price") == true }) {
                if (row.size != header.size) return null
                val category = row[1].filterNot(Char::isWhitespace)
                val meter = when {
                    category.startsWith("Millions of tokens input") && "Cache missed" in category -> 1
                    category.startsWith("Millions of tokens input") && "Cache hit" in category -> 0
                    category == "Millions of tokens output" -> 2
                    else -> return null
                }
                val peak = when (row[2]) {
                    "During peak hours" -> true
                    "Downtime" -> false
                    else -> return null
                }
                val amounts = row.drop(3).map { yuan.matchEntire(it)?.groupValues?.get(1)?.toBigDecimalOrNull() ?: return null }
                if (prices.put(peak to meter, amounts) != null) return null
            }
            if (prices.size != 6) return null
            val rates = ids.mapIndexed { i, id ->
                fun at(peak: Boolean) = Rates(
                    prices.getValue(peak to 0)[i], prices.getValue(peak to 1)[i], prices.getValue(peak to 2)[i],
                )
                id to (at(false) to at(true))
            }.toMap().toMutableMap()
            rates["deepseek-flash"]?.let { flash ->
                if ("Billed at Flash rates" in compact) {
                    for (alias in listOf("deepseek-v4-flash", "deepseek-v4-flash-vision-exp")) {
                        if ("`$alias`" in markdown) rates.putIfAbsent(alias, flash)
                    }
                }
            }
            return DeepSeekPriceTable(rates)
        }
    }
}

/** The price list is published on the official website. When a single read fails, the verified price list is reused for a short time. */
class DeepSeekPriceCache(http: OkHttpClient, private val now: () -> Instant = Instant::now) {
    private val http = http.newBuilder().followRedirects(false).callTimeout(1500, TimeUnit.MILLISECONDS).build()
    private val mutex = Mutex()
    private var attemptedAt: Instant? = null
    private var snapshot: Pair<Instant, DeepSeekPriceTable>? = null

    suspend fun prices(): DeepSeekPriceTable? = mutex.withLock {
        val time = now()
        fun recent(at: Instant, maxAge: Duration): Boolean = !time.isBefore(at) && time.isBefore(at.plus(maxAge))
        snapshot?.takeIf { recent(it.first, Duration.ofHours(1)) }?.let { return@withLock it.second }
        if (attemptedAt?.let { recent(it, Duration.ofMinutes(1)) } != true) {
            attemptedAt = time
            val response = try {
                HttpSupport.execute(http, Request.Builder().url(PRICE_URL).build())
            } catch (_: ModelError) {
                null
            }
            if (response?.status == 200) {
                DeepSeekPriceTable.parse(response.body)?.let { snapshot = time to it }
            }
        }
        snapshot?.takeIf { recent(it.first, Duration.ofHours(24)) }?.second
    }

    companion object {
        private const val PRICE_URL = "https://api-docs.deepseek.com/zh-cn/quick_start/pricing.md"
    }
}
