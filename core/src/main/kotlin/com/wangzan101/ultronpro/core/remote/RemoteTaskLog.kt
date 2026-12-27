package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Which path does the computer take to hand over tasks to the phone? */
enum class RemoteTransport { Usb, Network, Relay }

/** A note in the remote mission log: when, which route, where to come from, and what to do; [taskId] Used to retrieve records from this run. */
@Serializable
data class RemoteTaskLogEntry(
    val atMs: Long,
    val transport: RemoteTransport,
    /** LAN/private networking is the other party's IP; The gateway is the caller seen by the gateway (possibly empty); USB is empty. */
    val source: String,
    val summary: String,
    val taskId: String,
)

/**
 * Remote Task Records (#241, #315): Each time the computer opens a task on the phone, only the most recent [max] entries are recorded. It's just a record for people to see, and no requests are hindered.
 * The target text is truncated after [Redactor], and like the runtime record, it does not leave a string like a key.
 */
class RemoteTaskLog(private val file: File, private val max: Int = MAX, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(RemoteTaskLogEntry.serializer())

    /** New first. */
    @Synchronized fun list(): List<RemoteTaskLogEntry> = read().asReversed()

    /** The same task (resent on the same request_id on the computer) is only remembered the first time. */
    @Synchronized fun record(transport: RemoteTransport, source: String, goal: String, taskId: String) {
        val all = read()
        if (all.any { it.taskId == taskId }) return
        val entry = RemoteTaskLogEntry(clock(), transport, source, summary(goal), taskId)
        write((all + entry).takeLast(max))
    }

    @Synchronized fun clear() { file.delete() }

    private fun read(): List<RemoteTaskLogEntry> =
        if (!file.exists()) emptyList() else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private fun write(entries: List<RemoteTaskLogEntry>) {
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.encodeToString(serializer, entries), durable = false,
            move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)
    }

    companion object {
        const val MAX = 100
        const val SUMMARY_CHARS = 200
        const val FILE = "remote_task_log.json"

        fun summary(goal: String): String {
            val clean = Redactor.text(goal).replace(Regex("\\s+"), " ").trim()
            return if (clean.length <= SUMMARY_CHARS) clean else clean.takeWhole(SUMMARY_CHARS) + "\u2026"
        }

        /** Identify the route on request: the gateway does not have a real peer address (0.0.0.0), USB ownership is a loopback token, and the rest is a LAN/private network. */
        fun origin(req: HttpRequest): Pair<RemoteTransport, String> = when {
            req.remote.isAnyLocalAddress -> RemoteTransport.Relay to req.source.removePrefix("relay|")
            req.accessOwner == RemoteOwnership.USB -> RemoteTransport.Usb to ""
            else -> RemoteTransport.Network to (req.remote.hostAddress ?: "")
        }
    }
}

/** Only record the task when it succeeds; the rest is handed over to [delegate]. */
internal class LoggedRemoteTasks(
    private val delegate: RemoteTasks,
    private val log: RemoteTaskLog,
    private val transport: RemoteTransport,
    private val source: String,
) : RemoteTasks by delegate {
    override fun start(goal: String, conversation: String?, requestId: String?, attachments: List<String>): StartOutcome {
        val outcome = delegate.start(goal, conversation, requestId, attachments)
        if (outcome is StartOutcome.Started) runCatching { log.record(transport, source, goal, outcome.task.id) }
        return outcome
    }
}
