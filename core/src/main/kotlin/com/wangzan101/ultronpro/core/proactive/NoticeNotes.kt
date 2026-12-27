package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import com.wangzan101.ultronpro.core.prompt.Prompts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** A checked sentence summarized by section: [entries] refers to the several notices it is based on (at least one subscript in this batch), [text] is the cleaned sentence. */
data class NoteSignal(val entries: List<Int>, val text: String)

/** A reason for being discarded (counting only, not content). */
enum class NoteDrop {
    /** Extra [LearnTuning.NOTES_MAX]. */
    OverLimit,
    /** Not an object, or no text. */
    Malformed,
    /** The cited notification ID is not in this batch (if there is one in this sentence, it is recorded once). */
    UnknownId,
    /** There is no valid notification ID: if you can't provide a valid reason, don't. */
    NoIds,
    /** Unable to pass sensitive information barriers (passwords, verification codes, card numbers, etc.). */
    Sensitive,
}

sealed interface NotesResult {
    data class Noted(val notes: List<NoteSignal>, val dropped: Map<NoteDrop, Int>) : NotesResult
    /** [unreachable]: The model was never connected at all, this batch is kept in stock; Otherwise, this batch counts as completed (no further distribution). and [LearnResult.Failed] in the same sense. */
    data class Failed(val unreachable: Boolean = false) : NotesResult
    data object BudgetExhausted : NotesResult
}

/**
 * Level 1 of the day's message summary: A batch of notifications from the same app (up to [LearnTuning.NOTES_BATCH_MAX] paragraphs) → a few sentences of "What happened."
 * Each sentence must point to the notification it is based on (the ID in this batch); don't point to it: the above levels (current day, week) only apply to these sentences,
 * Only with evidence can you go back and verify. Only add new sentences, do not rewrite previous ones (repeatedly rewriting the same summary will spread errors further and further). Pure logic, with the model provided by the caller.
 *
 * Anti-injection is the same as [NoticeLearn]: only one request, tool list empty, timeout; The notification text is in [Untrusted]; A batch has only one app;
 * Only the JSON value at the end of the reply ([ReplyJson]) is recognized and strictly validated. The website, tracking number, and phone number in the sentence are kept as they are;
 * If you can't get through [SensitiveFilter], don't do it.
 */
class NoticeNotes(private val model: ChatModel, private val language: String, private val timeoutMs: Long = LearnTuning.TIMEOUT_MS) {
    suspend fun note(packageName: String, entries: List<NoticeEntry>, zone: ZoneId): NotesResult {
        require(entries.isNotEmpty() && entries.size <= LearnTuning.NOTES_BATCH_MAX) { "batch size ${entries.size}" }
        require(entries.all { it.packageName == packageName }) { "one app per batch" }
        val messages = listOf(Message(Role.User, listOf(Part.Text(buildInput(packageName, entries, language, zone))), Author.UltronPro))
        val reply = try {
            withTimeoutOrNull(timeoutMs) { model.complete(Prompts.role(PROMPT), messages, emptyList()) }
                ?: return NotesResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return NotesResult.BudgetExhausted
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return NotesResult.Failed()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            return NotesResult.Failed(unreachable = e is ModelError.Network || e is ModelError.Proxy)
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        return parse(text, entries.size) ?: NotesResult.Failed()
    }

    companion object {
        const val PROMPT = "notice_notes"

        fun entryId(index: Int): String = CitedLines.id("e", index)

        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        /** Input sent to the model: language, package name, then listed paragraph by paragraph (points, group chat, or private chat are our own, outside the untrusted section). */
        fun buildInput(packageName: String, entries: List<NoticeEntry>, language: String, zone: ZoneId): String = buildString {
            appendLine("Language for notes: $language")
            appendLine("App package: $packageName")
            appendLine()
            appendLine("Notifications (oldest first):")
            entries.forEachIndexed { i, e ->
                appendLine()
                appendLine("[${entryId(i)}] time: ${TIME.format(Instant.ofEpochMilli(e.atMs).atZone(zone))}")
                e.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)
                val said = NoticeFilter.clean(listOfNotNull(e.sender?.takeIf(String::isNotBlank), e.text).joinToString(": "), LearnTuning.TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (said.isNotEmpty()) appendLine("text: ${untrusted(said)}")
            }
        }.trimEnd()

        /**
         * Strict read reply: the JSON at the end should be `{"notes":[…]}` or simply an array; Other writing methods or extremely long ones cannot be read (null, the entire batch counts as failed).
         * Each sentence: must have at least one notification ID from this batch and text; Text cleaning and cropping to [LearnTuning.NOTE_MAX].
         */
        fun parse(raw: String, entryCount: Int): NotesResult.Noted? =
            CitedLines.parse(raw, "notes", "e", entryCount, LearnTuning.NOTES_MAX, LearnTuning.NOTE_MAX)?.let { NotesResult.Noted(it.lines, it.dropped) }
    }
}
