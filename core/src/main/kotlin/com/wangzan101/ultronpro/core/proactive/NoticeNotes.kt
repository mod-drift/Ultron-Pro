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

/** The verified sentence is summarized in segments: [entries] is the paragraphs of notifications it is based on (at least one subscript in this batch), [text] is the cleaned sentence. */
data class NoteSignal(val entries: List<Int>, val text: String)

/** The reason why a sentence was discarded (only counting, not content). */
enum class NoteDrop {
    /** [LearnTuning.NOTES_MAX] more. */
    OverLimit,
    /** Not an object, or no text. */
    Malformed,
    /** The referenced notification id is not in this batch (if there is one in this sentence, it will be recorded once). */
    UnknownId,
    /** There is no valid notification id: don’t use it if you can’t tell the basis. */
    NoIds,
    /** Cannot pass sensitive information levels (passwords, verification codes, card numbers, etc.). */
    Sensitive,
}

sealed interface NotesResult {
    data class Noted(val notes: List<NoteSignal>, val dropped: Map<NoteDrop, Int>) : NotesResult
    /** [unreachable]: The model is not connected at all, so this batch will be kept; otherwise, this batch will be considered done (no longer distributed). The same meaning as [LearnResult.Failed]. */
    data class Failed(val unreachable: Boolean = false) : NotesResult
    data object BudgetExhausted : NotesResult
}

/**
 * The 1 level summarized in the same day's message: the original text of the App (up to the [LearnTuning.NOTES_BATCH_MAX] paragraph) was a few words "what happened."
 * Each sentence must point to the paragraphs of notifications it is based on (the IDs in this batch), and do not point to the ones that cannot be pointed to: the upper levels (day, week) are only done on these sentences,
 * Only when you have evidence can you check back. Only add new sentences, do not rewrite previous ones (rewriting the same summary multiple times will spread the error further). Purely logical, the model is given by the caller.
 *
 * Anti-injection is the same as [NoticeLearn]: only requested once, the tool list is empty, and there is a timeout; notification texts are all in [Untrusted]; there is only one App in a batch;
 * The reply only recognizes the JSON value at the end ([ReplyJson]), which is strictly verified. Leave the URL, tracking number, and phone number in the sentence as they are;
 * The entire sentence that cannot pass [SensitiveFilter] is not required.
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

        /** Input sent to the model: language, package name, and then listed paragraph by paragraph (the time, group chat or private chat is our own, outside of the untrustworthy part). */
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
         * Strict Read Reply: The JSON at the end is worth `{"notes":[…]}` or a direct array; other writings, too long to read (null, whole batch failed).
         * Each sentence: must have at least one notification id in this batch, and must have text; text cleaning, cut off to [LearnTuning.NOTE_MAX].
         */
        fun parse(raw: String, entryCount: Int): NotesResult.Noted? =
            CitedLines.parse(raw, "notes", "e", entryCount, LearnTuning.NOTES_MAX, LearnTuning.NOTE_MAX)?.let { NotesResult.Noted(it.lines, it.dropped) }
    }
}
