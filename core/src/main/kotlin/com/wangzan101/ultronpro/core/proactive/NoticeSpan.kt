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
 * The 3 level (week) and 4 level (month) summarized in the current day: the following sentence is combined with one of the last (month) weeks - the weekly input is summarized on those days
 *The input for the monthly summary is the weekly summary for those weeks. Only the sentences of the next level (written by the model and verified) were put into the request, and the original text was not notified, and there was no further lower level.
 * The sentence is traced back to the words written by others, so it is still applied [Untrusted], without tools, and only requested once; the output of each sentence must point to the sentences it is based on,
 * Don’t use it if you can’t point it out (see [CitedLines] for pronunciation).
 *
 * The relative "Friday" term is often used in the next sentence, which is not true for a week, a month: each sentence is written in the front of the sentence, which day it originated (which week)
 * That was written by ourselves (not in the untrustworthy section), and the prompt word requires that the output should always be written as date. The name of the App is read from the system by the caller according to the package name ([appLabel]).
 */
class NoticeSpan(private val model: ChatModel, private val language: String, private val timeoutMs: Long = LearnTuning.SPAN_TIMEOUT_MS) {
    /** [start] is Monday of this week and the first of this month (epoch day). The result looks the same as the day summary ([DayResult]). */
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
         * Input sent to the model: language, which days of the week (month) it is, and then listed sentence by sentence. The date and App name are our own, and the sentences are in the untrustworthy section.
         * Each sentence of the weekly summary states which day it comes from; each sentence of the monthly summary states which week it comes from (Monday to Sunday).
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
