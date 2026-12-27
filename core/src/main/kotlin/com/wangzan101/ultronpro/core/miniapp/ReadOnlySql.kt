package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.model.TokenEstimate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Query results rendered to the model: [text] first row column name, followed by one line after another; [shown] entered [text], totaling [total]. */
data class RenderedRows(val text: String, val shown: Int, val total: Int, val truncated: Boolean)

/**
 * Read-only SQL precheck and result rendering.
 * Checking is only the first hurdle: if you really can't write it, read-only connections guarantee it. Here, you're responsible for providing an understandable reason for rejection as early as possible.
 */
object ReadOnlySql {
    private val FORBIDDEN = Regex(
        "(?<![A-Za-z0-9_$])(ATTACH|DETACH|PRAGMA|INSERT|UPDATE|DELETE|REPLACE|CREATE|DROP|ALTER|VACUUM|REINDEX)(?![A-Za-z0-9_$])",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_WORD = Regex("^[A-Za-z0-9_$]+")
    private const val INTERNAL = "_ultronpro_"
    private const val MAX_VALUE_CHARS = 200

    /** null means executable; Otherwise, error codes multiple_statements / not_select / forbidden_keyword / internal_table. */
    fun check(sql: String): String? {
        // If literal quantity, identifier, or block comment is not enabled: the statement itself is incomplete and will not be approved
        val scanned = strip(sql) ?: return "not_select"
        val code = scanned.code.trim().removeSuffix(";").trimEnd()
        if (';' in code) return "multiple_statements"
        val first = FIRST_WORD.find(code)?.value?.uppercase()
        if (first != "SELECT" && first != "WITH") return "not_select"
        if (FORBIDDEN.containsMatchIn(code)) return "forbidden_keyword"
        // The content in quotes also counts: SQLite recognizes '_ultronpro_log' and '_ultronpro_log' as table names, and pragma_table_info('_ultronpro_log') can also read structures;
        // Literally, write _ultronpro_ (e.g., LIKE '%_ultronpro_%') and then reject it, which is acceptable, but comments do not count
        if ((listOf(code) + scanned.quoted).any { INTERNAL in it.lowercase() }) return "internal_table"
        return null
    }

    /** [code] is the statement after removing comments, single quote literals, and double quote identifiers (all replaced with spaces); [quoted] is the content inside single and double quotes. */
    private class Scanned(val code: String, val quoted: List<String>)

    /** According to SQLite's lexical, remove `--` line comments, block comments, single-quote literals, and double-quoted identifiers (double quotes combined are escaping); Returns null if not closed. */
    private fun strip(sql: String): Scanned? {
        val code = StringBuilder(sql.length)
        val quoted = mutableListOf<String>()
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            when {
                c == '-' && sql.startsWith("--", i) -> {
                    val end = sql.indexOf('\n', i)
                    // Line comments are left until the end of the line, keeping the line breaks themselves
                    i = if (end < 0) sql.length else end
                    code.append(' ')
                }
                c == '/' && sql.startsWith("/*", i) -> {
                    val end = sql.indexOf("*/", i + 2)
                    if (end < 0) return null
                    i = end + 2
                    code.append(' ')
                }
                c == '\'' || c == '"' -> {
                    val body = StringBuilder()
                    var j = i + 1
                    while (true) {
                        if (j >= sql.length) return null
                        if (sql[j] == c) {
                            if (j + 1 < sql.length && sql[j + 1] == c) {
                                body.append(c)
                                j += 2
                                continue
                            }
                            break
                        }
                        body.append(sql[j])
                        j++
                    }
                    quoted += body.toString()
                    i = j + 1
                    code.append(' ')
                }
                else -> {
                    code.append(c)
                    i++
                }
            }
        }
        return Scanned(code.toString(), quoted)
    }

    /**
     * Render to a compact table: first row column names are connected by ` | `, followed by one row per line; Up to [maxRows] lines, with the entire segment not exceeding [maxTokens] tokens.
     * If a single value exceeds 200 characters, truncate and add `…`; Write line breaks in values as `\n`, without shuffling one line by line.
     */
    fun render(rows: ActionResult.Rows, maxRows: Int = 50, maxTokens: Int = 2_000): RenderedRows {
        val header = rows.columns.joinToString(" | ")
        val text = StringBuilder(header)
        var tokens = TokenEstimate.of(header)
        var shown = 0
        for (row in rows.rows.take(maxRows)) {
            val line = "\n" + row.joinToString(" | ") { cell(it) }
            // The line-by-line incremental estimate will only be slightly higher than the overall estimate and will not exceed the budget
            val cost = TokenEstimate.of(line)
            if (tokens + cost > maxTokens) break
            text.append(line)
            tokens += cost
            shown++
        }
        val total = maxOf(rows.total, rows.rows.size)
        return RenderedRows(text.toString(), shown, total, truncated = shown < total)
    }

    /** JSON null shows as empty; Strings, numbers, and booleans display the content itself; Objects and arrays display compact JSON. */
    private fun cell(v: JsonElement): String {
        val raw = when (v) {
            is JsonNull -> ""
            is JsonPrimitive -> v.content
            else -> v.toString()
        }
        val flat = raw.replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n")
        if (flat.length <= MAX_VALUE_CHARS) return flat
        var cut = MAX_VALUE_CHARS
        // Don't split a proxy pair in half
        if (flat[cut - 1].isHighSurrogate()) cut--
        return flat.substring(0, cut) + "…"
    }
}
