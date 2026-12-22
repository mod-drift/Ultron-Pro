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
 * For the parts of the front desk that have nothing to do with the interface, press the dialogue line [DeskLine]: the chat page and the external entrance (if other AIs are handed in via MCP) use the same line.
 * Therefore, there is only one reply queue for the same conversation, and only one copy of what was said and whether it was titled or not is recorded. Things on the interface (bubbles, cards, stop keys) are done by each entrance.
 * [DeskTurnSink] knows where this round is and what is sent.
 * After a conversation is deleted, its corresponding number will also be discarded; when the number is reused after deletion, a new one will be used even if the deletion notification has not yet arrived.
 */
class DeskTurns(
    private val store: ConversationStore,
    /** The front-end tool executor of this conversation; [DeskWords] is given here (check that this paragraph is indeed what the user said in this conversation, and hand over the entire sentence). */
    private val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /** Title the first sentence of a conversation that does not have a title and has not been saved for a round. */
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

    /** The frontend of the same generation session shares one round. When the number is reused after deletion, the old entry will not be used even if the deletion notice has not yet arrived. */
    fun line(conversationId: String): DeskLine {
        val epoch = store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskLine(conversationId, epoch, store, executor, title, scope, io).also { lines[conversationId] = it }
        }
    }
}

/** Things you need to know about the entrance in the front desk round; if you don’t need it, don’t implement it. */
interface DeskTurnSink {
    /** I replied with another paragraph: [now] is all I have said so far. */
    suspend fun said(now: String) {}

    /** Sent a task. */
    fun dispatched(taskId: String) {}

    /** Add, reply, and cancel existing tasks ([tool] is which front-end tool). */
    fun handled(tool: String, taskId: String?) {}

    /** This round is over, before leaving the warehouse. [stopped]: stopped (the part that was spoken is still retained); [failure]: the reason why it was not completed. */
    fun finished(spoken: String, failure: String?, stopped: Boolean) {}
}

/** The result of the round: what was said, the reasons why it was not completed, and the tasks sent out in this round. */
data class DeskTurnOutcome(val spoken: String, val failure: String?, val tasks: List<String>)

/**
 * One dialogue round in the foreground. Replies and reports come one by one: they are all queued in [queue], and the next sentence is not replied until the previous sentence is answered.
 * The original words handed over to the backend by the front desk need to be checked: only the words the user said in this conversation (this sentence or the previous one, the whole sentence or a paragraph) are recognized, and the whole sentence is handed over to the backend;
 * Cancel to only recognize the sentence that the user is replying to. The report was not made by the user, and the tools at the front desk did not accept the original words.
 *
 * The front desk follows the dialogue: every round, a new front desk is created according to the current model, and the round saved by this dialogue is used as a pad ([prepare]).
 * So the next sentence is already taken from the other entry, the reporting, the model in the setup, and the words from elsewhere are used as the user's words.
 */
class DeskLine internal constructor(
    val conversationId: String,
    /** The generation of this conversation when it was created: the late write-back of the old entry after deletion carries it, and is checked and discarded by runEpoch of [ConversationStore.append]. */
    val epoch: Long,
    private val store: ConversationStore,
    private val executorOf: (String, DeskWords) -> DeskToolExecutor,
    private val title: suspend (String, String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    /** Reply Queue: Each round of this conversation, reports, and orders with attachments are queued here. */
    val queue = Mutex()

    private var executor: DeskToolExecutor? = null

    /** Report a round of executors: do not recognize any original words (see [DeskWords.None]). */
    private var reportExecutor: DeskToolExecutor? = null

    /** What the user said in this conversation: what was saved (reread before each round, including what was said by other entries) and what was sent during this process. */
    private val said = CopyOnWriteArrayList<String>()

    /** The sentence that the front desk is replying to (the part spoken by the user); null when not replying. Cancel just acknowledge it. */
    @Volatile private var current: String? = null

    /** Have you ever done this before? */
    @Volatile private var named = false

    /** Check the original words: which sentence the user said falls in (first look at the sentence being replied, then press [DeskWords.matches] from near to far), and hand over the entire sentence. */
    val words = object : DeskWords {
        override fun said(fragment: String): String? {
            current?.takeIf { DeskWords.matches(it, fragment) }?.let { return it }
            return said.lastOrNull { DeskWords.matches(it, fragment) }
        }

        override fun saidNow(fragment: String): String? = current?.takeIf { DeskWords.matches(it, fragment) }
    }

    /**
     * Write down what the user said in this sentence ([UserWords.saidToDesk]): I don’t remember the ULTRON-PRO’s answer, the screen and page description, and the attachment line.
     * The front desk can't check them out.
     */
    fun remember(text: String): String =
        UserWords.saidToDesk(text).also { if (it.isNotBlank()) said += it }

    /**
     * The first sentence of this dialogue: Please ask the model to give a title to the dialogue (if there is already a title or a round has been saved, ensure will skip it by itself).
     * In parallel with the reply, this wheel was checked before it was dropped; it was only tried once and the rest stopped.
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
                // I don't remember without a title. The interface is the same as usual
            }
        }
    }

    /**
     * What the user said [text] (already quoted) is given to the front desk [brain], and the reply is given paragraph by paragraph through [sink]. After the words are completed, it is saved as a round of `status = desk`,
     * Take this round of dispatched tasks. The caller has been queued in [queue]. The part spoken when stopped is still saved, and then thrown and canceled.
     * [via]: From which other AI did this sentence come (it is null in ULTRON-PRO), and it will be recorded in this round.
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
            // Stopped: I've told you to keep it. This wheel ends
            val spoken = reply.toString()
            sink.finished(spoken, null, stopped = true)
            // The mission must be recorded in this round. Next time, we can open the conversation and get it back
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
     * The front desk said a report [notice] (about the task [taskId]): The tool that reported a round did not recognize the original words. Reply is given by [sink]; returns what was said and the tasks involved in this round
     * (The first thing is [taskId], and the front desk sent it to the back). Not falling into the library: whether it is said or not, whether it is stored or not is determined by the entrance. The caller has been queued in [queue].
     */
    suspend fun notice(brain: DeskBrain, notice: String, taskId: String, reply: StringBuilder, tasks: MutableList<String>, sink: DeskTurnSink) {
        if (taskId !in tasks) tasks.add(0, taskId)
        prepare(brain)
        withContext(store.meter(conversationId)) {
            brain.notice(notice, context(reply, tasks, executor(DeskWords.None), sink))
        }
    }

    /**
     * A sentence with an attachment is directly dispatched as a new background task without going through the front-end model: [attach] Put the file into the sub-dialogue and return the sentence handed to it (if it is not put, it will become null, and the whole thing will not be dispatched).
     * Return the assigned task (it becomes empty if not assigned) and the reason why it was not assigned.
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

    /** Background task [taskId] (its sub-conversation) the latest round of files and small applications: report the line followed by the file card and small application card. */
    suspend fun taskOutput(taskId: String): TaskOutput = withContext(io) { DeskNotifier.taskOutput(store, taskId) }

    /**
     * There are live replies on the chat page, and they will not be discarded if they are not saved (the saved ones will prevail when rereading next time); the external entrance can only read the dropped conversations.
     * Failure to write or the conversation has been deleted (the generation has expired and was not written) will be thrown to the caller, which will report it to the external AI.
     */
    suspend fun persist(turn: Turn, files: List<SharedFile> = emptyList()) {
        // The queue response may wait until deleted and the time of the end is still the time of dispatch.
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
        /** A new step has started, and no words have been spoken in this step: as soon as it opens, it replaces what it said in the previous steps (only one reply is left in one round, see [ReplyContext.nextRound]). */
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

    /** Before each round of conversation and report: Reread the saved rounds of this conversation (those written in by other entries are also included), add them to the newly created front desk of this round, and write down what the user said. */
    private suspend fun prepare(brain: DeskBrain) {
        val prior = withContext(io) { runCatching { store.turns(conversationId) }.getOrDefault(emptyList()) }
        said.addAllAbsent(prior.map { UserWords.saidToDesk(it.userText) }.filter { it.isNotBlank() })
        brain.seed(prior)
    }

    /** The tool implementer that shares the account book with the front desk: [check] is a user-opening round of [words], or a reporting round of [DeskWords.None]; each is built. */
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
