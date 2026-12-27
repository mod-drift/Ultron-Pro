package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import com.wangzan101.ultronpro.core.prompt.Prompts
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Level 3 (week) and level 4 (month) of the day's news summary: combine sentences from the next level into one for the week (this month)—the weekly summary inputs the daily summaries for those days,
 * The monthly induction inputs weekly inductions for those weeks. Only the next level of sentences (written and checked by the model) are included in the request; the original text is not notified, nor is there any further level of text.
 * Ultimately, the sentence comes from words written by others, so it is still applied [Untrusted], without tools, only requested once; Each output must point to the few sentences it relies on,
 * Don't point to something you can't (see [CitedLines]).
 *
 * In the next level of sentences, there are often terms like 'tomorrow' and 'Friday', but when combined with a week or a month, it's incorrect: each sentence is preceded by a date (or week),
 * That was written by us ourselves (not in the untrustworthy section), and prompts must always be written as dates in the output. The app name is read by the caller from the system according to the package name ([appLabel]).
 */
class NoticeSpan(private val model: ChatModel, private val language: String, private val timeoutMs: Long = LearnTuning.SPAN_TIMEOUT_MS) {
    /** [start] is the Monday of the week and the first day of the month (Epoch Day). The results look the same as the day's summary ([[DayResult]). */
    suspend fun digest(kind: SpanKind, start: Long, input: List<SpanInput>, appLabel: (String) -> String): DayResult {
        require(input.isNotEmpty()) { "empty input" }
        val messages = listOf(Message(Role.User, listOf(Part.Text(buildInput(kind, start, input, language, appLabel))), Author.UltronPro))
        val reply = try {
            withTimeoutOrNull(timeoutMs) { model.complete(Prompts.role(prompt(kind)), messages, emptyList()) }
                ?: return DayResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return DayResult.BudgetExhausted
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return DayResult.Failed()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            return DayResult.Failed(unreachable = e is ModelError.Network || e is ModelError.Proxy)
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        return parse(text, input.size) ?: DayResult.Failed()
    }

    companion object {
        const val PROMPT_WEEK = "notice_week"
        const val PROMPT_MONTH = "notice_month"

        fun prompt(kind: SpanKind): String = if (kind == SpanKind.Week) PROMPT_WEEK else PROMPT_MONTH

        fun lineId(index: Int): String = CitedLines.id("d", index)

        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)
        private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd (EEE)", Locale.ENGLISH)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        private fun date(day: Long): String = DATE.format(LocalDate.ofEpochDay(day))

        /**
         * Input sent to the model: language, days of the week (or month), then list sentence by sentence. The date and app name are our own; the sentence is in the untrustworthy section.
         * Every sentence summarized by Zhou says which day it originated; Each sentence in the monthly summary states which week it came from (Monday to Sunday).
         */
        fun buildInput(kind: SpanKind, start: Long, input: List<SpanInput>, language: String, appLabel: (String) -> String): String = buildString {
            appendLine("Language for the digest: $language")
            if (kind == SpanKind.Week) {
                appendLine("Week: ${date(start)} to ${date(start + 6)}")
                appendLine()
                appendLine("Lines from the daily digests of this week (oldest day first):")
            } else {
                appendLine("Month: ${DateTimeFormatter.ofPattern("yyyy-MM", Locale.ENGLISH).format(LocalDate.ofEpochDay(start))}")
                appendLine()
                appendLine("Lines from the weekly digests of this month (oldest week first):")
            }
            input.forEachIndexed { i, it ->
                appendLine()
                val whence = if (kind == SpanKind.Week) "date: ${date(it.from)}" else "week: ${date(it.from)} to ${date(it.from + 6)}"
                val apps = it.line.apps.map { p -> NoticeFilter.appName(appLabel(p), p) }.filter(String::isNotEmpty).distinct()
                appendLine("[${lineId(i)}] $whence" + if (apps.isEmpty()) "" else ", apps: ${apps.joinToString(", ")}")
                appendLine("line: ${untrusted(NoticeFilter.clean(it.line.text, LearnTuning.SPAN_LINE_MAX))}")
            }
        }.trimEnd()

        fun parse(raw: String, count: Int): DayResult.Done? =
            CitedLines.parse(raw, "lines", "d", count, LearnTuning.SPAN_LINES_MAX, LearnTuning.SPAN_LINE_MAX)?.let { DayResult.Done(it.lines, it.dropped, it.brief) }
    }
}
