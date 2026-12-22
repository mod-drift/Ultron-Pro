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

/** If the same original sentence (the entire sentence after verification) is sent again within such a long time, it will be regarded as a repetition and the first mission will be returned. */
const val DISPATCH_DEDUPE_MS = 30_000L

/**
 * Execute the front desk call. All four tools have user-names(words),First. [words](The code check is what the user said.),If you're not right, you're not.;
 * What is handed over to the backend and recorded in the ledger is the entire sentence in which this paragraph is located, not the fragment picked up by the frontend. Therefore, only one sentence is sent: if the background gets the whole sentence, it will handle all the things in it.
 * One more in the same sentence (even if the front desk is taking another paragraph, with a different title) will simply re-do the whole sentence, and then the first. Cancel the original phrase of the user-only round.
 * The task number only recognizes those sent in this conversation in [ledger]. The dispatched task is hung under [conversationId] and handed over to [onDispatched] after being started or queued. [DeskTools.ASK_OWNER] is handled by the phone adaptation layer itself and will not be answered here;
 * Other unknown tool names (including removed query tools) will be returned as unsupported.
 *
 * Task results are not truncated: what the front desk sees is the answer (conclusion and key points) written by the task to the user, and long materials are in the document it hands to the user; [DeskTools.READ_RESULT]
 * The entire text gives the results and the document. The results of the assignment are put before the original words as quoted "your previous answer" when the sheet, the extra word is on [DeskTools.RESULT_OF]
 * Hand it over without being copied by the front desk; the files handed over to the user when dispatching orders are also put into the workspace of the new task.
 */
class DeskToolExecutor(
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val words: DeskWords,
    private val clock: () -> Long,
    private val conversationId: String,
    private val onDispatched: (DeskTaskEntry) -> Unit = {},
) {
    /** Duplicate checking and registration must be done continuously, otherwise the same sentence will be sent out twice. */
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

    /** The complete result of a completed task and the file it handed over to the user (text document with full text), given in its entirety, without segmentation. */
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

    /** The complete result after the task [id] assigned by this conversation is completed (remove the leading and trailing blanks, the same as the line written back to the session); it is null when it is not completed and there is no result. */
    private fun result(id: String): String? =
        (tasks.state(id)?.value as? TaskState.Succeeded)?.answer?.trim()?.ifEmpty { null }

    /**
     * When [DeskTools.RESULT_OF] is provided, the complete result of the task is quoted in front of the original sentence; the second item is the processing result of this item (when not provided, it is null,
     * If you bring it but don’t know it and there is no result, it is called not_found. In this case, just submit the original words as usual).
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
        // Name by [ModelName]: Not like a name (over long, answering or explaining) not to take it back to the user, not to quote a model
        val title = ModelName.accept(args.scalar("title"), ModelName.Task) ?: fragment.trim()
        return dispatching.withLock {
            val now = clock()
            // Look at the whole sentence that has been handed over to the back: the same sentence is already in place and it is already doing everything in the entire sentence.
            // When the previous one has ended (or the port no longer recognizes it), it is not counted as a duplicate, and a new task is sent.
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
     * A sentence sent by the user with a file in the input box: directly dispatched as a new task without going through the front-end model (the front-end tool does not accept files). [typed] is the entire sentence typed by the user,
     * It still needs to be checked when it is not empty (only files, and when there is no writing, only the file lines written by the code are handed over to the background); [prepare] See [DeskTaskPort.dispatchWithFiles].
     * The result is the same as dispatch_task. No duplication checking: the documents you bring are different each time. As long as the dispatch lock is not occupied while the file is being placed, the front desk can still dispatch it.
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
        // The name of the one sent on the list: re-opening the conversation, and then the thing was called that one more time
        tasks.named(entry.taskId, entry.title)
        onDispatched(entry)
    }

    private fun isUnfinished(taskId: String): Boolean = tasks.state(taskId)?.value?.let { it !is TaskState.Terminal } ?: false

    private inline fun withVerifiedTask(args: JsonObject, action: (String, String) -> JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val words = verifiedWords(args) ?: return wordsRejected()
        return action(id, words)
    }

    /** To stop a task: the number must be assigned, and the original words must be what the user said this round (reports and words on the task board cannot stop it). */
    private fun cancel(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::saidNow) ?: return wordsRejected()
        return accepted(tasks.cancel(id))
    }

    private fun knownTask(args: JsonObject): String? = args.scalar("task_id")?.takeIf { ledger.get(it) != null }

    /** The whole sentence that has been checked: If the paragraph given by the front desk falls within the sentence said by the user, please submit that sentence. */
    private fun verifiedWords(args: JsonObject): String? = args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::said)

    private fun accepted(ok: Boolean) = status(if (ok) "ok" else "not_accepted")

    private fun wordsRejected() = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }

    private fun status(value: String) = buildJsonObject { put("status", value) }
}
