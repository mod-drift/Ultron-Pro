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
 * Column value conversion: action parameter (JSON) → value stored in the library, value in the library → JSON for the interface and model (Design Draft §6.3).
 * Storage method: money integer minutes, time milliseconds, date yyyy-MM-dd, bool 0/1, json compact text, relative path under file data/files/.
 * JSON null will always store NULL; required fields are checked by the action and are not ignored here.
 */
object Values {
    /**
     * Convert [v] to the value to be stored in the [col] column. When failed, the message is an English sentence, starting with the column name [name], such as `amount: expected a number`.
     * The ISO local time of time is interpreted according to [zone], "now" is [nowMs]; the "today" of date is the day of [nowMs] in [zone].
     */
    fun toDb(name: String, col: ColumnDecl, v: JsonElement, nowMs: Long, zone: ZoneId): Result<Any?> {
        if (v is JsonNull) return Result.success(null)
        if (col.type == ColType.json) return Result.success(Json.encodeToString(JsonElement.serializer(), v))
        val p = v as? JsonPrimitive
        val text = p?.content?.trim()
        val value: Any? = when (col.type) {
            ColType.text -> p?.content
            ColType.number -> text?.let(::decimal)?.toDouble()?.takeIf { it.isFinite() }
            // The number of places in the square is not as high as the number of places in the square, but the number of places in the square is not as high as the number of places in the square
            // movePointRight will fill the negative decimal places into integers (1e100000000 is hundreds of millions of digits)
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

    /** The value in the library is converted back to JSON; money outputs the element, bool outputs true/false, and json is parsed back to the original structure. If the type does not match (old data), the original value is given. */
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
     * The same [toDb] that was written by the value already stored in the other library (imported data.db) goes over: restore it to the action parameter that it gives, first by saving it
     * Then convert it to the value to be saved. The storage type is wrong, the enumeration is not in the options, bool is not 0/1, the date or JSON is written bad, and the file path is out of bounds. It all fails;
     * The date must be written in the standard way ("today" in the library is not a date). Messages start with the column name [name] like [toDb].
     */
    fun fromStored(name: String, col: ColumnDecl, v: Any?): Result<Any?> {
        if (v == null) return Result.success(null)
        val input: JsonElement? = when (col.type) {
            ColType.text, ColType.date, ColType.enum, ColType.file -> (v as? String)?.let(::JsonPrimitive)
            ColType.json -> (v as? String)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            // Save points, restore the original decimals to avoid the loss of precision through Double
            ColType.money -> (v as? Long)?.let { JsonPrimitive(BigDecimal.valueOf(it, 2).toPlainString()) }
            ColType.number -> (v as? Number)?.let(::JsonPrimitive)
            ColType.bool, ColType.time, ColType.ref -> (v as? Long)?.let(::JsonPrimitive)
        }
        val fail = { Result.failure<Any?>(IllegalArgumentException("$name: ${expected(col)}")) }
        if (input == null) return fail()
        // Time and date are all stored, no time zone, no time zone; fixed in 0 and UTC, and the result is the same as the device
        val out = toDb(name, col, input, 0L, ZoneOffset.UTC)
        return if (col.type == ColType.date && out.getOrNull() != v) fail() else out
    }

    /**
     * The default value of the column declaration is replaced by the value stored in the library; if not written, the default value is null. The default value itself is illegal (such as enum changed values)
     * If an IllegalArgumentException is thrown, the migration will be rolled back as a whole. "today" is calculated as [zone].
     */
    fun defaultOf(col: ColumnDecl, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Any? =
        col.default?.let { toDb("default", col, it, nowMs, zone).getOrThrow() }

    /**
     * Whether the default value of [col] changes with the time of writing ("now", "today" for time, "today" for date). No additional keywords:
     * Convert each time according to two different times. It has the same origin as the recognized writing method of [time] and [date]. There is an additional expression recognized there and it will automatically follow here.
     * When the default value is illegal, it is thrown like [defaultOf].
     */
    fun defaultDependsOnNow(col: ColumnDecl, zone: ZoneId): Boolean =
        col.default != null && defaultOf(col, 0L, zone) != defaultOf(col, TWO_DAYS_MS, zone)

    /** [defaultDependsOnNow] The second moment of comparison: two days apart, "today" falls on another day in any time zone. */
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

    /** Numbers or numeric strings; BigDecimals such as NaN and Infinity are not recognized and will be rejected. */
    private fun decimal(s: String): BigDecimal? = s.toBigDecimalOrNull()

    /**
     * Rounded to Long, or null if it cannot fit. First block by order of magnitude: short strings like 1e100000000 can be directly setScale
     * It will create an integer with hundreds of millions of digits (it will take tens of seconds before the memory overflows), and 1e-100000000 will need to be divided by 10 to the power of hundreds of millions.
     */
    private fun roundToLong(d: BigDecimal): Long? {
        val intDigits = d.precision() - d.scale()
        return when {
            intDigits > 19 -> null
            // Absolute value less than 0.1, rounded to the nearest 0
            intDigits < 0 -> 0L
            else -> runCatching { d.setScale(0, RoundingMode.HALF_UP).longValueExact() }.getOrNull()
        }
    }

    /**
     * Only values for date (2026-12-01, "today"): when giving a time column, it says that whole day. The caller accordingly sets the upper bound to the end of that day ([ActionEngine] filtering);
     * is null if it is not a string or contains a time.
     */
    fun dayOnly(v: JsonElement, nowMs: Long, zone: ZoneId): LocalDate? {
        val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return runCatching { LocalDate.parse(s) }.getOrNull()
    }

    /**
     * Time: milliseconds, "now", "ISO" local time (by [zone]) or time-zone time; space is also collected for writing spaces between dates and times, only given to date (or "today") at point 0 on that day.
     * Time parameters and date parameters are all passed here, and several common writing methods for models and interfaces are collected in one place.
     */
    private fun time(s: String, nowMs: Long, zone: ZoneId): Long? {
        if (s == "now") return nowMs
        // Date line recognition "today", time line recognition: as with date only, today's point for 0
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        decimal(s)?.let { return roundToLong(it) }
        instant(s, zone)?.let { return it }
        return runCatching { LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    /** The time when ISO is written (locally by [zone], or time zone); the "2026-11-30 12:00" is also recognized as a single hour in a space, and "9:00" is not a time for null. */
    private fun instant(s: String, zone: ZoneId): Long? {
        val iso = DATE_TIME.matchEntire(s)?.let { "${it.groupValues[1]}T${it.groupValues[2].padStart(2, '0')}${it.groupValues[3]}" } ?: s
        return try {
            LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            // Also receive writings for time zones (2026-11-30T04:00:00Z, +08:00)
            runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
        }
    }

    /** Date: yyyy-MM-dd, "today", or a time (whichever day it is in [zone]). */
    private fun date(s: String, nowMs: Long, zone: ZoneId): String? {
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toString()
        runCatching { LocalDate.parse(s).toString() }.getOrNull()?.let { return it }
        return instant(s, zone)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
    }

    /** Date, separation (T or space), hour, and the rest; the one-digit hour is supplemented with two digits, and LocalDateTime only recognizes two digits. */
    private val DATE_TIME = Regex("""(\d{4}-\d{2}-\d{2})(?:T| +)(\d{1,2})(:\d{2}.*)""")

    /** Only relative paths under data/files/ are collected: they cannot start with / and cannot have .. segments or empty segments. */
    private fun isRelativePath(s: String): Boolean =
        s.isNotEmpty() && !s.startsWith("/") && '\\' !in s && s.split('/').none { it.isEmpty() || it == "." || it == ".." }
}
