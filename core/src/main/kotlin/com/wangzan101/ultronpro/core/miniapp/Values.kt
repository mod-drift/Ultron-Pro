package com.wangzan101.ultronpro.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Column value conversion: Action Parameters (JSON) → values stored in the database, database values → JSON for interfaces and models (Design Draft §6.3).
 * Storage methods: money integer minutes, time milliseconds, date yyyy-MM-dd, bool 0/1, json compact text, file data/files/ relative path.
 * JSON null is always stored as NULL; Required fields are checked by actions, but that's not a problem here.
 */
object Values {
    /**
     * Convert [v] to the value to be stored in the [col] column. The failure message is an English sentence starting with the column name [name], such as `amount: expected a number`.
     * The local ISO time of time is interpreted as [zone], and "now" is taken as [nowMs]; The "today" in date is the day in [zone] and [nowMs].
     */
    fun toDb(name: String, col: ColumnDecl, v: JsonElement, nowMs: Long, zone: ZoneId): Result<Any?> {
        if (v is JsonNull) return Result.success(null)
        if (col.type == ColType.json) return Result.success(Json.encodeToString(JsonElement.serializer(), v))
        val p = v as? JsonPrimitive
        val text = p?.content?.trim()
        val value: Any? = when (col.type) {
            ColType.text -> p?.content
            ColType.number -> text?.let(::decimal)?.toDouble()?.takeIf { it.isFinite() }
            // Convert the original decimal text to the score to avoid binary errors like 1.005; Changing only the decimal places with scaleByPowerOfTen,
            // movePointRight fills negative decimal places into integers (at 1e1000000000, that's hundreds of millions of places).
            ColType.money -> text?.let(::decimal)?.let { roundToLong(it.scaleByPowerOfTen(2)) }
            ColType.bool -> when (text) {
                "true", "1" -> 1L
                "false", "0" -> 0L
                else -> null
            }
            ColType.time -> text?.let { time(it, nowMs, zone) }
            ColType.date -> text?.let { date(it, nowMs, zone) }
            ColType.enum -> text?.takeIf { p.isString && it in col.values }
            ColType.ref -> text?.let(::decimal)?.let { runCatching { it.longValueExact() }.getOrNull() }
            ColType.file -> text?.takeIf { p.isString && isRelativePath(it) }
            ColType.json -> error("handled above")
        }
        return if (value != null) Result.success(value) else Result.failure(IllegalArgumentException("$name: ${expected(col)}"))
    }

    /** Convert the values in the database back to JSON; money outputs the meta, bool outputs true/false, and json parses back to the original structure. If the type does not match (old data), the original value is used. */
    fun fromDb(col: ColumnDecl, v: Any?): JsonElement = when {
        v == null -> JsonNull
        col.type == ColType.money && v is Number -> JsonPrimitive(v.toLong() / 100.0)
        col.type == ColType.bool && v is Number -> JsonPrimitive(v.toLong() != 0L)
        (col.type == ColType.time || col.type == ColType.ref) && v is Number -> JsonPrimitive(v.toLong())
        col.type == ColType.number && v is Number -> JsonPrimitive(v.toDouble())
        col.type == ColType.json && v is String ->
            runCatching { Json.parseToJsonElement(v) }.getOrElse { JsonPrimitive(v) }
        v is Number -> JsonPrimitive(v)
        v is ByteArray -> JsonPrimitive("<${v.size} bytes>")
        else -> JsonPrimitive(v.toString())
    }

    /**
     * Values already stored in someone else's database (imported data.db) are rewritten as the same set as when written [toDb]]: first restore them as stored to the behavior parameters as given,
     * Then convert it to the value to be stored. Incorrect storage type, enumeration not in options, bool not 0/1, date or JSON written badly, file path overstepping boundaries all fail;
     * The date must already be written in standard writing (the "today" in the database is not a date). Messages start with the column name [[name], just like [toDb].
     */
    fun fromStored(name: String, col: ColumnDecl, v: Any?): Result<Any?> {
        if (v == null) return Result.success(null)
        val input: JsonElement? = when (col.type) {
            ColType.text, ColType.date, ColType.enum, ColType.file -> (v as? String)?.let(::JsonPrimitive)
            ColType.json -> (v as? String)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            // What is stored is the points, restoring the original decimal text of the original Chengyuan to avoid losing precision after double
            ColType.money -> (v as? Long)?.let { JsonPrimitive(BigDecimal.valueOf(it, 2).toPlainString()) }
            ColType.number -> (v as? Number)?.let(::JsonPrimitive)
            ColType.bool, ColType.time, ColType.ref -> (v as? Long)?.let(::JsonPrimitive)
        }
        val fail = { Result.failure<Any?>(IllegalArgumentException("$name: ${expected(col)}")) }
        if (input == null) return fail()
        // Times and dates are already established methods, so "now" and time zones are no longer needed; Fixed to 0 and UTC, with results not changing with the device
        val out = toDb(name, col, input, 0L, ZoneOffset.UTC)
        return if (col.type == ColType.date && out.getOrNull() != v) fail() else out
    }

    /**
     * Replace the default declared values in the column with the values stored in the database; No written default value is null. The default value itself is invalid (e.g., enum changes values)
     * Throw IllegalArgumentException when migrating, and roll back the entire migration. "Today" is calculated as [zone].
     */
    fun defaultOf(col: ColumnDecl, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Any? =
        col.default?.let { toDb("default", col, it, nowMs, zone).getOrThrow() }

    /**
     * Whether the default value of [col] changes with the time of writing ("now" or "today" for time, "today" for date). No additional keywords listed:
     * Convert it once at two different moments, which shares the same origin as [time], [[date], and the 'recognize' term will automatically follow here.
     * If the default value is invalid, it is tossed just like [defaultOf].
     */
    fun defaultDependsOnNow(col: ColumnDecl, zone: ZoneId): Boolean =
        col.default != null && defaultOf(col, 0L, zone) != defaultOf(col, TWO_DAYS_MS, zone)

    /** [defaultDependsOnNow] The second moment of the comparison: two days apart, "today" falls on another day in any time zone. */
    private const val TWO_DAYS_MS = 2 * 86_400_000L

    private fun expected(col: ColumnDecl): String = when (col.type) {
        ColType.text -> "expected a string"
        ColType.number, ColType.money -> "expected a number"
        ColType.bool -> "expected true, false, 0 or 1"
        ColType.time -> "expected milliseconds, \"now\", a local time like 2026-11-30T12:00, a date like 2026-11-30 or \"today\""
        ColType.date -> "expected a date like 2026-11-30 or \"today\""
        ColType.enum -> "expected one of ${col.values.joinToString(", ")}"
        ColType.ref -> "expected an integer row id"
        ColType.file -> "expected a relative path under data/files/"
        ColType.json -> "expected JSON"
    }

    /** Numbers or numeric strings; NaN and Infinity are not accepted by BigDecimal, so I just reject them. */
    private fun decimal(s: String): BigDecimal? = s.toBigDecimalOrNull()

    /**
     * Rounded to the nearest long, null when you can't put it down. First, block by order of magnitude: 1e1000000000 is a short string like setScale
     * It generates integers with hundreds of millions of digits (after a few dozen seconds before memory overflows), and 1e-100000000 is divided by 10 to the power of hundreds of millions.
     */
    private fun roundToLong(d: BigDecimal): Long? {
        val intDigits = d.precision() - d.scale()
        return when {
            intDigits > 19 -> null
            // If the absolute value is less than 0.1, rounding will be zero
            intDigits < 0 -> 0L
            else -> runCatching { d.setScale(0, RoundingMode.HALF_UP).longValueExact() }.getOrNull()
        }
    }

    /**
     * Only the value of the date (2026-12-01, "today"): when given to the time column, it says the entire day. The caller then sets the upper bound to the end of that day (filtering [ActionEngine]);
     * Not a string or null when accompanied by a time.
     */
    fun dayOnly(v: JsonElement, nowMs: Long, zone: ZoneId): LocalDate? {
        val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return runCatching { LocalDate.parse(s) }.getOrNull()
    }

    /**
     * Time: milliseconds, "now", ISO local time (press [zone]), or time with time zone; Spaces written between date and time are also accepted; if only the date (or "today") is given, it is 0:00 that day.
     * Time parameters and date parameters are all handled here, and several common model and interface formats are all gathered in one place.
     */
    private fun time(s: String, nowMs: Long, zone: ZoneId): Long? {
        if (s == "now") return nowMs
        // The date column is labeled "today", and the time column is also recognized: just like giving only the date, it is 0:00 today
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        decimal(s)?.let { return roundToLong(it) }
        instant(s, zone)?.let { return it }
        return runCatching { LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    /** ISO time (locally as [zone], or with time zone); Hours with spaces in the middle like "2026-11-30 12:00" and "9:00" with single-digit numbers are also accepted. Not always null. */
    private fun instant(s: String, zone: ZoneId): Long? {
        val iso = DATE_TIME.matchEntire(s)?.let { "${it.groupValues[1]}T${it.groupValues[2].padStart(2, '0')}${it.groupValues[3]}" } ?: s
        return try {
            LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            // Writing with time zone (2026-11-30T04:00:00Z, +08:00) is also accepted
            runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
        }
    }

    /** Date: yyyy-MM-dd, "today", or a moment (take which day it is in [zone]. */
    private fun date(s: String, nowMs: Long, zone: ZoneId): String? {
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toString()
        runCatching { LocalDate.parse(s).toString() }.getOrNull()?.let { return it }
        return instant(s, zone)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
    }

    /** Date, separator (T or space), hour, rest; Hours with a single digit are replaced with two digits; LocalDateTime only recognizes two digits. */
    private val DATE_TIME = Regex("""(\d{4}-\d{2}-\d{2})(?:T| +)(\d{1,2})(:\d{2}.*)""")

    /** Only accept relative paths under data/files/: cannot start with /, cannot have a following: Paragraph or empty paragraph. */
    private fun isRelativePath(s: String): Boolean =
        s.isNotEmpty() && !s.startsWith("/") && '\\' !in s && s.split('/').none { it.isEmpty() || it == "." || it == ".." }
}
