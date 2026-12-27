package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.model.ModelName
import com.wangzan101.ultronpro.core.net.scalar
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.TaskState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The same original sentence (the whole sentence after verification) is sent again within such a long time, treated as a repetition, returning to the first task. */
const val DISPATCH_DEDUPE_MS = 30_000L

/**
 * Execute foreground tool calls. All four tools include the user's original words, first pass [words] (verify that this passage is indeed what the user said), and if it doesn't match, reject it;
 * The entire sentence in which this passage is handed over to the backend and recorded in the ledger, not taken by the front office. So one sentence is only assigned: the backend gets the whole sentence, and it will handle all the matters inside,
 * If you assign another item to the same sentence (even if the front desk picks a different paragraph or a different title), the entire sentence will be redone once and returned to the first item. Cancel the practice of recognizing only the user's original words for this round.
 * Task numbers only recognize those sent in [ledger] for this conversation. Assigned tasks are hung under [conversationId], and after starting or queuing, they are handed over to [onDispatched]. [DeskTools.ASK_OWNER] The phone adapter layer handles it itself, no answer here;
 * All other unrecognized tool names (including removed query tools) are reverted to unsupported.
 *
 * Task results are not truncated: the front end sees the response (conclusion and key points) written to the user in the task, with long materials in the document it gives to the user; [DeskTools.READ_RESULT]
 * The entire article provides results and documentation. When sending orders or catch-up calls with [DeskTools.RESULT_OF], the result of that task is placed before the original quote as the quoted "Your previous answer."
 * Submit it without passing it on at the front desk; When assigning orders, the files it gives users are also placed in the workspace of new tasks.
 */
class DeskToolExecutor(
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val words: DeskWords,
    private val clock: () -> Long,
    private val conversationId: String,
    private val onDispatched: (DeskTaskEntry) -> Unit = {},
) {
    /** Plagiarism checks and registration must be done continuously; otherwise, the same sentence will be sent out twice at the same meeting. */
    private val dispatching = Mutex()

    suspend fun execute(name: String, args: JsonObject): JsonObject = when (name) {
        DeskTools.DISPATCH -> dispatch(args)
        DeskTools.ADD -> withVerifiedTask(args) { id, words ->
            val passed = withResult(words, args)
            withResultStatus(accepted(tasks.steer(id, passed.first)), passed.second)
        }
        DeskTools.ANSWER -> withVerifiedTask(args) { id, words -> accepted(tasks.answer(id, words)) }
        DeskTools.CANCEL -> cancel(args)
        DeskTools.READ_RESULT -> readResult(args)
        else -> status("unsupported")
    }

    /** The complete result of a completed task and the file it handed over to the user (the full text of the document is provided) is provided in full, without segmentation. */
    private suspend fun readResult(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val full = result(id)
        val documents = withContext(Dispatchers.IO) { tasks.documents(id) }
        if (full == null && documents.isEmpty()) return status("no_result")
        return buildJsonObject {
            put("status", "ok")
            full?.let { put("text", it) }
            if (documents.isNotEmpty()) put("documents", buildJsonArray {
                documents.forEach { d -> add(buildJsonObject { put("name", d.name); d.text?.let { put("text", it) } }) }
            })
        }
    }

    /** Complete results of the tasks assigned in this conversation [id] (remove the blank lines at the beginning and end, just like the line written back to the conversation); If not finished or unresolved, it is null. */
    private fun result(id: String): String? =
        (tasks.state(id)?.value as? TaskState.Succeeded)?.answer?.trim()?.ifEmpty { null }

    /**
     * When carrying [DeskTools.RESULT_OF], the full result of that task is quoted before the original text; The second item is the result of handling this item (if not included, it is null,
     * If you bring it but don't recognize it or have no results, it's not_found; in this case, just submit the original text as usual).
     */
    private fun withResult(words: String, args: JsonObject): Pair<String, String?> {
        val ref = args.scalar(DeskTools.RESULT_OF)?.trim()?.ifEmpty { null } ?: return words to null
        val full = ref.takeIf { ledger.get(it) != null }?.let(::result) ?: return words to "not_found"
        return QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, full), words, max = Int.MAX_VALUE) to "attached"
    }

    private fun withResultStatus(result: JsonObject, passed: String?): JsonObject =
        if (passed == null) result else JsonObject(result + (DeskTools.RESULT_OF to JsonPrimitive(passed)))

    private suspend fun dispatch(args: JsonObject): JsonObject {
        val fragment = args.scalar("words").orEmpty()
        val words = verifiedWords(args) ?: return wordsRejected()
        val note = args.scalar("note").orEmpty()
        // Names are collected by [ModelName]: If the name is not like (very long, answering or explaining), it will not be accepted; it will be returned to the user's original words, without a short segment of the model's words to fill the gap
        val title = ModelName.accept(args.scalar("title"), ModelName.Task) ?: fragment.trim()
        return dispatching.withLock {
            val now = clock()
            // Plagiarism check looks at the entire sentence handed over to the backend: the same sentence already has one item in progress, and it is already handling every matter in the entire sentence.
            // If the previous task has ended (or the port no longer recognizes it), it is not considered a repeat when a new task is sent.
            ledger.find(words, since = now - DISPATCH_DEDUPE_MS)?.takeIf { isUnfinished(it.taskId) }?.let {
                return@withLock buildJsonObject { put("status", "already_dispatched"); put("task_id", it.taskId) }
            }
            val passed = withResult(words, args)
            val outcome = try {
                tasks.dispatch(passed.first, note, conversationId, resultOf = args.scalar(DeskTools.RESULT_OF)?.trim()?.takeIf { passed.second == "attached" })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "dispatch_error")
            }
            when (outcome) {
                is DispatchOutcome.Started -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now))
                    withResultStatus(buildJsonObject { put("status", "started"); put("task_id", outcome.taskId) }, passed.second)
                }
                is DispatchOutcome.Queued -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now))
                    withResultStatus(buildJsonObject { put("status", "queued"); put("task_id", outcome.taskId); put("position", outcome.position) }, passed.second)
                }
                is DispatchOutcome.Failed -> buildJsonObject { put("status", "failed"); put("reason", outcome.reason) }
            }
        }
    }

    /**
     * A message from the user in the input box with a file: 'No frontend model, just assign a new task directly (the frontend tool does not accept files). [typed] is the full sentence typed by the user,
     * Even when not free, verification is still required (only files; when no messages are written, only the code lines are handed to the backend); [prepare] See [DeskTaskPort.dispatchWithFiles].
     * The result is identical to dispatch_task. No plagiarism check: Each time you bring a different file. If the file is not locked during the assignment period, the front desk can still assign documents.
     */
    suspend fun dispatchWithFiles(typed: String, title: String, prepare: suspend (child: String) -> String?): JsonObject {
        val words = if (typed.isBlank()) typed else this.words.said(typed) ?: return wordsRejected()
        val outcome = try {
            tasks.dispatchWithFiles(conversationId, prepare)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "dispatch_error")
        }
        val name = title.trim().ifBlank { words }
        return when (outcome) {
            is DispatchOutcome.Started -> {
                record(DeskTaskEntry(outcome.taskId, name, words, clock()))
                buildJsonObject { put("status", "started"); put("task_id", outcome.taskId) }
            }
            is DispatchOutcome.Queued -> {
                record(DeskTaskEntry(outcome.taskId, name, words, clock()))
                buildJsonObject { put("status", "queued"); put("task_id", outcome.taskId); put("position", outcome.position) }
            }
            is DispatchOutcome.Failed -> buildJsonObject { put("status", "failed"); put("reason", outcome.reason) }
        }
    }

    private fun record(entry: DeskTaskEntry) {
        ledger.add(entry)
        // Save the name when assigning the order: reopen the conversation, and after restarting, the event will still be called that name, no new one will be created
        tasks.named(entry.taskId, entry.title)
        onDispatched(entry)
    }

    private fun isUnfinished(taskId: String): Boolean = tasks.state(taskId)?.value?.let { it !is TaskState.Terminal } ?: false

    private inline fun withVerifiedTask(args: JsonObject, action: (String, String) -> JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val words = verifiedWords(args) ?: return wordsRejected()
        return action(id, words)
    }

    /** Pause a task: The number must be the assigned one, and the original words must be spoken by the user during this round (reports and messages on the task board must not be stopped). */
    private fun cancel(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::saidNow) ?: return wordsRejected()
        return accepted(tasks.cancel(id))
    }

    private fun knownTask(args: JsonObject): String? = args.scalar("task_id")?.takeIf { ledger.get(it) != null }

    /** Checked whole sentences: the paragraph given by the front desk falls within the same sentence the user said, and the same sentence is delivered. */
    private fun verifiedWords(args: JsonObject): String? = args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::said)

    private fun accepted(ok: Boolean) = status(if (ok) "ok" else "not_accepted")

    private fun wordsRejected() = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }

    private fun status(value: String) = buildJsonObject { put("status", value) }
}
