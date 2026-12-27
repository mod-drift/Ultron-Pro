package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.FailureCode
import com.wangzan101.ultronpro.core.agent.FailureTexts
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.agent.UserWords
import com.wangzan101.ultronpro.core.frontdesk.DeskBrain
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.DeskWords
import com.wangzan101.ultronpro.core.frontdesk.ReplyContext
import com.wangzan101.ultronpro.core.model.ModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext

/**
 * In the front end, for parts unrelated to the interface, click a conversation [[DeskLine]: the chat page and external entry (if other AIs are handed over via MCP), use the same link.
 * So there is only one reply queue for the same conversation, and the words said and whether the title was created are recorded in one copy. Tasks on the interface (bubbles, cards, stop buttons) are handled by each entry point,
 * [DeskTurnSink] knows exactly where this round was said and what was sent.
 * After deleting a dialogue, discard all its entries; When reusing the number after deletion, even if the deletion notice has not yet arrived, a new entry is used.
 */
class DeskTurns(
    private val store: ConversationStore,
    /** The foreground tool executor for this conversation; [DeskWords] Given here (verify that this passage was indeed said by the user in this conversation, hand over the full sentence). */
    private val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /** For conversations that haven't been titled or saved for a round, start the title by the first sentence. */
    private val title: suspend (conversationId: String, first: String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    private val lines = HashMap<String, DeskLine>()

    init {
        scope.launch {
            store.deletions.collect { id ->
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != store.epoch(id)) synchronized(lines) { if (lines[id] === line) lines.remove(id) }
            }
        }
    }

    /** One frontend per turn of the same generation session is shared. When reusing the number after deletion, even if the deletion notice has not yet arrived, the old entry will not be used. */
    fun line(conversationId: String): DeskLine {
        val epoch = store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskLine(conversationId, epoch, store, executor, title, scope, io).also { lines[conversationId] = it }
        }
    }
}

/** Things to know at the entrance of the front desk round; What is unnecessary doesn't need to be implemented. */
interface DeskTurnSink {
    /** He retorted with another passage: [now] is all that has been said up to this moment. */
    suspend fun said(now: String) {}

    /** Assigned a mission. */
    fun dispatched(taskId: String) {}

    /** Adding calls, replying to existing tasks, and canceling them becomes ([tool] which frontend tool is it?). */
    fun handled(tool: String, taskId: String?) {}

    /** That's all for this round, before the booklet. [stopped]: Stopped (the part spoken is still retained); [failure]: The reason it wasn't explained. */
    fun finished(spoken: String, failure: String?, stopped: Boolean) {}
}

/** The result of a round of speeches: what was said, reasons for not being stated, and the tasks assigned this round. */
data class DeskTurnOutcome(val spoken: String, val failure: String?, val tasks: List<String>)

/**
 * A conversation at the front desk is one round. Replies and reports are delivered one by one: they are all lined up in [queue], and only after the previous sentence is answered do the next.
 * The original message handed from the front end to the backend must be verified: only the words the user said in this conversation (this sentence or before, the whole sentence or part of a section) are recognized; the whole sentence is passed to the backend;
 * Cancel the phrase that only recognizes the user's current reply. The round of reports wasn't just from the user, and the front-end tools refused to take the exact words at all.
 *
 * Front desk follows dialogue: For each round, create a new front desk based on the current model, using the saved turn from this dialogue to pad ([prepare]]),
 * So the rounds entered from other entries, reports written in the backlog, and models changed in settings are all counted in the next sentence; Words spoken elsewhere are also recognized as the user's own words.
 */
class DeskLine internal constructor(
    val conversationId: String,
    /** Generation of this conversation when created: Deleted old entry delayed write return with it, checked and discarded by runEpoch of [[ConversationStore.append]. */
    val epoch: Long,
    private val store: ConversationStore,
    private val executorOf: (String, DeskWords) -> DeskToolExecutor,
    private val title: suspend (String, String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    /** Reply queue: Every round of responses, reports, and orders with attachments in this conversation are listed here. */
    val queue = Mutex()

    private var executor: DeskToolExecutor? = null

    /** Actuator used for reporting a round: does not recognize any original words (see [DeskWords.None]). */
    private var reportExecutor: DeskToolExecutor? = null

    /** Words the user said in this conversation: saved (reread before each round, including those from other entries) and sent in this process. */
    private val said = CopyOnWriteArrayList<String>()

    /** The front desk is replying to this sentence (the part the user said themselves); Not null when replying. Cancel recognizing only it. */
    @Volatile private var current: String? = null

    /** Have you ever done the task of creating a title? */
    @Volatile private var named = false

    /** Original Word Check: Placed in which sentence the user has said (first look at the current reply, then press [DeskWords.matches]) from near to farthest to submit the entire sentence. */
    val words = object : DeskWords {
        override fun said(fragment: String): String? {
            current?.takeIf { DeskWords.matches(it, fragment) }?.let { return it }
            return said.lastOrNull { DeskWords.matches(it, fragment) }
        }

        override fun saidNow(fragment: String): String? = current?.takeIf { DeskWords.matches(it, fragment) }
    }

    /**
     * Note what the user said themselves in this sentence ([UserWords.saidToDesk]): the ULTRON-PRO response, screen and page descriptions, and attachment lines are all omitted.
     * The front desk couldn't verify the order with them. Return the one you noted down (may be empty).
     */
    fun remember(text: String): String =
        UserWords.saidToDesk(text).also { if (it.isNotBlank()) said += it }

    /**
     * The first sentence of this conversation: Please give the model a title for the conversation (if there is a title or rounds have been saved, ensure to skip it yourself).
     * Parallel to replying, before this round of inventory, I had already checked "no rounds have been deposited"; Just try once; no more words will be added.
     */
    fun name(first: String) {
        if (named) return
        named = true
        scope.launch(io) {
            try {
                title(conversationId, first)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // If you can't get a title, don't remember it; the interface still uses the first sentence
            }
        }
    }

    /**
     * A user says a sentence [[text] (with a quote attached) and handed it to the front desk [brain], which replies with [sink] segment by segment, and after speaking, saves it as a round of `status = desk`.
     * Bring the missions dispatched this round. The caller is already queued in [queue]. The part spoken when stopped is still saved, then canceled again.
     * [via]: Which other AI did this sentence come from? (In ULTRON-PRO, it's called null), record it in this round.
     */
    suspend fun reply(brain: DeskBrain, text: String, runId: String, startedAt: Long, sink: DeskTurnSink, via: String? = null): DeskTurnOutcome {
        val reply = StringBuilder()
        val tasks = mutableListOf<String>()
        var failure: String? = null
        try {
            prepare(brain)
            current = UserWords.saidToDesk(text).ifBlank { null }
            withContext(store.meter(conversationId)) {
                brain.reply(text, context(reply, tasks, executor(words), sink))
            }
        } catch (e: CancellationException) {
            current = null
            // Stopped: Keep what you've already said to wrap up this round
            val spoken = reply.toString()
            sink.finished(spoken, null, stopped = true)
            // Missions sent out must be recorded in this round, and only when you open the dialogue next time can you pick them up
            withContext(NonCancellable) { persist(Turn(text, spoken, DeskTurn.STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, via = via)) }
            throw e
        } catch (e: Exception) {
            failure = (e as? ModelError)?.let { FailureTexts.text(FailureCode.of(it)) } ?: e.message ?: e::class.simpleName ?: "error"
        }
        current = null
        val spoken = reply.toString()
        sink.finished(spoken, failure, stopped = false)
        persist(Turn(text, spoken, DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks, via = via))
        return DeskTurnOutcome(spoken, failure, tasks.toList())
    }

    /**
     * The front desk says a sentence [notice] (about the task [taskId]): The tool for reporting a round doesn't take the exact words. Reply to [sink] given; Return to the words spoken and the tasks involved in this round
     * (The first item is [taskId], with the front desk conveniently dispatched at the back). Not storing warehouses: whether it is said or not kept depends on the input. The caller has been queued in [queue].
     */
    suspend fun notice(brain: DeskBrain, notice: String, taskId: String, reply: StringBuilder, tasks: MutableList<String>, sink: DeskTurnSink) {
        if (taskId !in tasks) tasks.add(0, taskId)
        prepare(brain)
        withContext(store.meter(conversationId)) {
            brain.notice(notice, context(reply, tasks, executor(DeskWords.None), sink))
        }
    }

    /**
     * A sentence with attachments that skips the front-end model is sent directly to a new backend task: [attach] Put the file into the sub-dialog, and return the sentence given to it (if it doesn't become null, the whole thing will not be sent).
     * Return the assigned task (not assigned to empty) and the reason for not being assigned.
     */
    suspend fun dispatchFiles(typed: String, title: String, attach: suspend (child: String) -> String?): Pair<List<String>, String?> {
        val result = try {
            executor(words).dispatchWithFiles(typed, title, attach)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val status = result?.string("status")
        val taskId = result?.string("task_id")?.takeIf { status == "started" || status == "queued" }
        val failure = if (taskId == null) result?.string("reason") ?: status ?: "dispatch_error" else null
        return listOfNotNull(taskId) to failure
    }

    /** Background task [taskId] (its sub-dialogue) Recent round of files and mini-apps: Report the line that is, then output file cards and mini-app cards. */
    suspend fun taskOutput(taskId: String): TaskOutput = withContext(io) { DeskNotifier.taskOutput(store, taskId) }

    /**
     * The chat page already has on-site replies and is not tossed away if not saved (the saved version will be used for re-read); The external entrance can only read the dialogue of the market session,
     * If the write fails or the conversation is deleted (the subscript expires and the text is not included), it must be handed over to the caller, who then reports it to the external AI.
     */
    suspend fun persist(turn: Turn, files: List<SharedFile> = emptyList()) {
        // Queued replies may only start after deletion, and the final call still uses the sending's generation.
        withContext(io) {
            try {
                val saved = store.append(conversationId, turn, files, runEpoch = epoch)
                if (!saved && turn.via != null) throw java.io.IOException("Conversation was deleted before the reply could be saved")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turn.via != null) throw e as? java.io.IOException ?: java.io.IOException("Could not save the external reply", e)
            }
        }
    }

    private fun context(reply: StringBuilder, tasks: MutableList<String>, exec: DeskToolExecutor, sink: DeskTurnSink) = object : ReplyContext {
        /** A new step begins, and before it speaks: as soon as it speaks, it replaces what was said in previous steps (each round only leaves one reply, see [ReplyContext.nextRound]). */
        private var fresh = false

        override suspend fun nextRound() {
            fresh = reply.isNotEmpty()
        }

        override suspend fun say(delta: String) {
            if (fresh && delta.isNotBlank()) {
                reply.setLength(0)
                fresh = false
            }
            if (fresh) return
            reply.append(delta)
            sink.said(reply.toString())
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            val result = exec.execute(name, arguments)
            val status = result.string("status")
            val taskId = result.string("task_id")
            if (name == DeskTools.DISPATCH && taskId != null && (status == "started" || status == "queued")) {
                tasks += taskId
                sink.dispatched(taskId)
            } else if (name != DeskTools.DISPATCH && status == "ok") {
                sink.handled(name, arguments.string("task_id"))
            }
            return result
        }
    }

    /** Before each round of replies and reports: reread the rounds saved in the conversation (other entries are also included), advance to the newly created front desk for this round, and note what the user said. */
    private suspend fun prepare(brain: DeskBrain) {
        val prior = withContext(io) { runCatching { store.turns(conversationId) }.getOrDefault(emptyList()) }
        said.addAllAbsent(prior.map { UserWords.saidToDesk(it.userText) }.filter { it.isNotBlank() })
        brain.seed(prior)
    }

    /** Tool executors for sharing ledgers with the front desk: [check] is used for one round of user initiation [words] or [DeskWords.None]] for reporting a round; each built once. */
    private suspend fun executor(check: DeskWords): DeskToolExecutor {
        val report = check === DeskWords.None
        synchronized(this) { if (report) reportExecutor else executor }?.let { return it }
        val made = withContext(io) { executorOf(conversationId, check) }
        return synchronized(this) {
            if (report) reportExecutor ?: made.also { reportExecutor = it } else executor ?: made.also { executor = it }
        }
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}
