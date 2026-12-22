package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.model.TokenEstimate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Query results rendered to the model: [text] first row name, followed by one row per row; [shown] items enter [text], totaling [total] items. */
data class RenderedRows(val text: String, val shown: Int, val total: Int, val truncated: Boolean)

/**
 * Read-only SQL pre-checking and result rendering.
 * Inspection is only the first step: the real write failure is guaranteed by the read-only connection. Here we are responsible for giving understandable reasons for rejection as early as possible.
 */
object ReadOnlySql {
    private val FORBIDDEN = Regex(
        "(?<![A-Za-z0-9_$])(ATTACH|DETACH|PRAGMA|INSERT|UPDATE|DELETE|REPLACE|CREATE|DROP|ALTER|VACUUM|REINDEX)(?![A-Za-z0-9_$])",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_WORD = Regex("^[A-Za-z0-9_$]+")
    private const val INTERNAL = "_ultronpro_"
    private const val MAX_VALUE_CHARS = 200

    /** null means it can be executed; otherwise it is an error code multiple_statements / not_select / forbidden_keyword / internal_table. */
    fun check(sql: String): String? {
        // Text, identifier or block comment is not closed: statement is incomplete and not released
        val scanned = strip(sql) ?: return "not_select"
        val code = scanned.code.trim().removeSuffix(";").trimEnd()
        if (';' in code) return "multiple_statements"
        val first = FIRST_WORD.find(code)?.value?.uppercase()
        if (first != "SELECT" && first != "WITH") return "not_select"
        if (FORBIDDEN.containsMatchIn(code)) return "forbidden_keyword"
        // The quotes also count: SQLite recognizes '_ultronpro_log', '_ultronpro_log' as a token, and pragma_table_info ('_ultronpro_log') can read structures;
        // Textually, _ultronpro_ (e. g. LIKE '%_ultronpro_%') is rejected. Accepted, not a note
        if ((listOf(code) + scanned.quoted).any { INTERNAL in it.lowercase() }) return "internal_table"
        return null
    }

    /** [code] is the statement after removing comments, single-quote literals, and double-quote identifiers (replaced with spaces); [quoted] is the content in single and double quotes. */
    private class Scanned(val code: String, val quoted: List<String>)

    /** Remove `--` line comments, block comments, single quote literals and double quote identifiers according to SQLite lexicon (two quotes are escaped); if there are any, null is returned. */
    private fun strip(sql: String): Scanned? {
        val code = StringBuilder(sql.length)
        val quoted = mutableListOf<String>()
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            when {
                c == '-' && sql.startsWith("--", i) -> {
                    val end = sql.indexOf('\n', i)
                    // The line notes are left at the end of the line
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
     * Render into a compact table: the first column name is connected with ` | `, and then one row per row; the maximum number is [maxRows] rows, and the entire section does not exceed [maxTokens] tokens.
     * A single value exceeding 200 by word-break plus `…`; a line-breaker of the value is `\n` without disrupting a line.
     */
    fun render(rows: ActionResult.Rows, maxRows: Int = 50, maxTokens: Int = 2_000): RenderedRows {
        val header = rows.columns.joinToString(" | ")
        val text = StringBuilder(header)
        var tokens = TokenEstimate.of(header)
        var shown = 0
        for (row in rows.rows.take(maxRows)) {
            val line = "\n" + row.joinToString(" | ") { cell(it) }
            // The cumulative estimate will only be slightly higher than the full estimate and will not exceed the budget
            val cost = TokenEstimate.of(line)
            if (tokens + cost > maxTokens) break
            text.append(line)
            tokens += cost
            shown++
        }
        val total = maxOf(rows.total, rows.rows.size)
        return RenderedRows(text.toString(), shown, total, truncated = shown < total)
    }

    /** JSON null displays as empty; strings, numbers, and Boolean display the content itself; objects and arrays display compact JSON. */
    private fun cell(v: JsonElement): String {
        val raw = when (v) {
            is JsonNull -> ""
            is JsonPrimitive -> v.content
            else -> v.toString()
        }
        val flat = raw.replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n")
        if (flat.length <= MAX_VALUE_CHARS) return flat
        var cut = MAX_VALUE_CHARS
        // I'm not gonna split a proxy into two
        if (flat[cut - 1].isHighSurrogate()) cut--
        return flat.substring(0, cut) + "…"
    }
}
