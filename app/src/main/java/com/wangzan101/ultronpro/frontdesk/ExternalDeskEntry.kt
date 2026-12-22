package com.wangzan101.ultronpro.frontdesk

import android.net.Uri
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.chat.AndroidBranchWorkspace
import com.wangzan101.ultronpro.chat.BranchWorkspace
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.chat.WorkspaceResolver
import com.wangzan101.ultronpro.chat.ui.ChatReduce
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.cap.sandbox.ShareRules
import com.wangzan101.ultronpro.core.frontdesk.DeskEvent
import com.wangzan101.ultronpro.core.frontdesk.DeskFeed
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.core.frontdesk.DeskSurface
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import com.wangzan101.ultronpro.core.frontdesk.DeskTranscript
import com.wangzan101.ultronpro.core.remote.ClientHolds
import com.wangzan101.ultronpro.core.remote.ExternalDesk
import com.wangzan101.ultronpro.core.remote.RemoteUploads
import com.wangzan101.ultronpro.core.remote.Upload
import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * The words passed by other AI through MCP ([ExternalDesk]) are on the other end of the mobile phone: the words are handed over to the front desk of the conversation ([DeskTurns], the same as the chat page and the same reply queue),
 * What is returned to the other party is the text ([DeskTranscript]) and cursor ([DeskFeed]) written in that conversation.
 *
 * How to pick up a conversation: If the other party brings the conversation number, pick up the dialogue number; if not, pick up the dialogue that the AI recently talked to, no matter how long it has been; only open a new one when the other party says to start a new one.
 * The next paragraph has been deleted on the phone, open a new one, and say that the previous paragraph has been deleted.
 *
 * Notification: When the other party follows a conversation in [read], here it receives the report from the front desk (written into the conversation, without sending a notification, it will tell the user by itself);
 * If the user is required to take action on the mobile phone, the notification will be sent to Doudi as usual. When it is not following, it will not receive anything. Reports will be written into conversations and notifications will be sent as usual.
 */
class ExternalDeskEntry(
    private val app: UltronProApp,
    /** Files handed over from the computer are uploaded here first (uploaded in the same chunk as the task interface); it is null when the mobile phone does not receive files. */
    override val uploads: RemoteUploads?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ExternalDesk {
    private val conversations: ConversationStore get() = app.conversations
    private val latest = LatestConversations(File(app.filesDir, "external-desk/latest.json"))
    private val pending = PendingDeskReplies(conversations)

    /** How long each AI call lasts: based on how long it actually gives up learning, recorded in the file. */
    private val holds = ClientHolds(File(app.filesDir, "external-desk/holds.json"))
    private val writes = DeskWriteFailures()

    private fun saveFailed(): Nothing = throw ExternalDesk.Refused(tr(R.string.external_save_failed))

    private fun checkWrite(caller: ExternalDesk.Caller, id: String, run: String? = null) {
        if (writes.take(caller.key, id, run)) saveFailed()
    }

    override fun holdMs(caller: ExternalDesk.Caller): Long = holds.holdMs(caller.key)

    override fun gaveUp(caller: ExternalDesk.Caller, afterMs: Long) {
        holds.gaveUp(caller.key, afterMs)
    }

    override suspend fun send(
        caller: ExternalDesk.Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long,
    ): ExternalDesk.Reply {
        if (text.isBlank() && attachments.isEmpty()) throw ExternalDesk.Refused(tr(R.string.external_nothing_to_send))
        val target = withContext(Dispatchers.IO) { target(caller, conversation, new) }
        val line = target.line
        val id = line.conversationId
        // The old round, which had been waiting to write before the time was passed, had not been reported: it had been collected and rejected before the new round had started, and should not have been left behind until read had appeared.
        checkWrite(caller, id)
        val note = target.note
        val before = target.before
        val brain = if (attachments.isEmpty()) {
            textDeskBrain(app, id, conversations.runMainChoice(id), via = caller.label)
                ?: throw ExternalDesk.Refused(tr(R.string.external_no_model))
        } else null
        latest.remember(caller.key, id)
        line.remember(text)
        line.name(text.ifBlank { attachments.joinToString() })
        val runId = DeskTurn.RUN_PREFIX + UUID.randomUUID()
        val startedAt = System.currentTimeMillis()
        val write = if (brain != null) {
            writes.launch(scope, caller.key, id, runId) {
                line.queue.withLock { line.reply(brain, text, runId, startedAt, object : DeskTurnSink {}, via = caller.label) }
            }
        } else {
            // A sentence with attachments and a new task without a front-office model; file in this dialogue and copy in the task
            val files = withContext(Dispatchers.IO) { importUploads(id, attachments) }
            val goal = ChatReduce.withAttachments(text, files)
            writes.launch(scope, caller.key, id, runId) {
                val (tasks, failure) = line.dispatchFiles(line.remember(text), text.ifBlank { files.first().first.substringAfterLast('/') }) { child ->
                    copyInto(id, child, files)?.let { ChatReduce.withAttachments(text, it) }
                }
                line.queue.withLock {
                    line.persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks, via = caller.label))
                }
            }
        }
        pending.track(id, line.epoch, write.job)
        val done = withTimeoutOrNull(waitMs) { write.job.join() } != null
        if (done) {
            if (write.failed) {
                writes.take(caller.key, id, runId)
                saveFailed()
            }
            checkWrite(caller, id, runId)
        }
        val after = withContext(Dispatchers.IO) { snapshot(id) }
        val delta = DeskFeed.since(after.rows, after.views, before.cursor)
        return ExternalDesk.Reply(id, delta.text, delta.cursor.encode(), replying = !done, note = note)
    }

    override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
        if (!withContext(Dispatchers.IO) { pending.available(conversation) }) {
            // The first round of failure in writing also had no dialogue paper, and priority was given to reporting on the real causes of failure.
            checkWrite(caller, conversation)
            throw ExternalDesk.Refused(tr(R.string.external_conversation_gone))
        }
        val since = DeskFeed.Cursor.decode(cursor)
        val deadline = System.currentTimeMillis() + waitMs
        // The period followed: no calls, no conversations; no other access points (chats, calls) followed by no robberies
        val surface = Follower(conversation)
        var handle: AutoCloseable? = null
        var desk: com.wangzan101.ultronpro.core.frontdesk.FrontDesk? = null
        try {
            while (true) {
                // The first round of responses was left unturned and the front desk was not built: never going to fit in would leave the empty permanent desk.
                if (desk == null) {
                    desk = withContext(Dispatchers.IO) {
                        app.desks.existing(conversation)
                            ?: if (conversations.exists(conversation)) app.desks.desk(conversation) else null
                    }
                }
                val currentDesk = desk
                if (handle == null && currentDesk != null && currentDesk.attached.value == null) handle = currentDesk.attach(surface)
                val now = withContext(Dispatchers.IO) { snapshot(conversation) }
                checkWrite(caller, conversation)
                val delta = DeskFeed.since(now.rows, now.views, since)
                val left = deadline - System.currentTimeMillis()
                if (delta.urgent || left <= 0) {
                    return ExternalDesk.Reply(conversation, delta.text, delta.cursor.encode(), replying = pending.replying(conversation))
                }
                // And when the conversation moves into a new round or changes in the way it is done, ordinary progress is saved and then together, at point or point
                val changes = conversations.changes.filter { it == conversation }.map { }
                val failureChanges = writes.changes(caller.key, conversation)
                if (currentDesk != null) {
                    withTimeoutOrNull(left) {
                        merge(changes, currentDesk.active.filter { it != now.views }.map { }, failureChanges).first()
                    }
                } else {
                    withTimeoutOrNull(minOf(left, DESK_RECHECK_MS)) { merge(changes, failureChanges).first() }
                }
            }
        } finally {
            handle?.close()
        }
    }

    override fun list(caller: ExternalDesk.Caller): List<ExternalDesk.Line> =
        conversations.listPage(0, LIST_SIZE).map { s ->
            val turns = runCatching { conversations.turns(s.id) }.getOrDefault(emptyList())
            ExternalDesk.Line(
                s.id, s.title, turns.firstOrNull()?.via, s.updatedAt,
                app.desks.existing(s.id)?.active?.value?.let(DeskTranscript::active),
            )
        }

    override fun file(conversation: String, id: String, offset: Long): ExternalDesk.FileChunk {
        val item = Located.items(conversation, records(conversation)).firstOrNull { it.item.id == id }
            ?: throw ExternalDesk.Refused(tr(R.string.external_file_gone))
        return item.read(app, offset)
    }

    /** The conversation to be picked up, the sentence to be transferred to the user as it is (the previous paragraph has been deleted) and the starting snapshot; the three belong to the same generation of conversation. */
    private class Target(val line: DeskLine, val note: String?, val before: Snapshot)

    /** Select the conversation to be answered and take a starting snapshot; if the conversation has been deleted between checks, replace it with a new one and explain. Called on IO. */
    private fun target(caller: ExternalDesk.Caller, asked: String?, new: Boolean): Target {
        val existing = when {
            asked != null -> asked.takeIf { conversations.deskParent(it) == null }
            new -> null
            else -> latest.of(caller.key)
        }
        if (existing != null) {
            existingLine(existing)?.let { line ->
                snapshotIfCurrent(line)?.let { return Target(line, null, it) }
            }
            return freshTarget(caller, tr(R.string.external_conversation_replaced))
        }
        return freshTarget(caller, if (asked != null) tr(R.string.external_conversation_replaced) else null)
    }

    /** [DeskLine] of the same generation: first record the generation and then check whether it exists. After establishing the entrance, check again. If it is deleted during the period, give up. */
    private fun existingLine(id: String): DeskLine? {
        val epoch = conversations.epoch(id)
        if (!pending.available(id)) return null
        val line = app.deskTurns.line(id)
        return line.takeIf { it.epoch == epoch && conversations.epoch(id) == epoch }
    }

    private fun snapshotIfCurrent(line: DeskLine): Snapshot? {
        val id = line.conversationId
        if (conversations.epoch(id) != line.epoch) return null
        val snap = snapshot(id)
        return snap.takeIf { conversations.epoch(id) == line.epoch }
    }

    private fun freshTarget(caller: ExternalDesk.Caller, note: String?): Target {
        val line = app.deskTurns.line(fresh(caller))
        return Target(line, note, snapshot(line.conversationId))
    }

    private fun fresh(caller: ExternalDesk.Caller): String = conversations.newConversation().also { latest.remember(caller.key, it) }

    private class Snapshot(val rows: List<DeskTranscript.Row>, val views: List<DeskTaskView>) {
        val cursor get() = DeskFeed.cursor(rows, views)
    }

    private fun snapshot(conversation: String): Snapshot {
        val records = records(conversation)
        val rows = Located.items(conversation, records).groupBy { it.turn }.let { byTurn ->
            records.mapIndexed { i, (turn, _) -> DeskTranscript.Row(turn, byTurn[i].orEmpty().map { it.item }) }
        }
        val views = app.desks.existing(conversation)?.active?.value.orEmpty()
        return Snapshot(rows, views)
    }

    private fun records(conversation: String): List<Pair<Turn, List<SharedFile>>> =
        runCatching { conversations.records(conversation) }.getOrDefault(emptyList())

    /** One thing in the conversation, and how to read it: the files handed to the user are read according to the address, and the generated images, audio and video are read according to the workspace path (for this conversation or the tasks it sends). */
    internal class Located(
        val turn: Int, val item: DeskTranscript.Item, val uri: String? = null, val path: String? = null, val workspaces: List<String> = emptyList(),
    ) {
        companion object {
            /** The files, pictures, videos, and audios brought in each round of the conversation are numbered according to where they are and what they are called (the same thing is numbered the same every time). */
            fun items(conversation: String, records: List<Pair<Turn, List<SharedFile>>>): List<Located> = records.flatMapIndexed { i, (turn, files) ->
                val workspaces = listOf(conversation) + turn.deskTasks
                // Charts, videos and audio from reporting lines are derived from subtasks and the main session may have older files with the same name.
                val reportWorkspaces = if (turn.status == DeskTurn.REPORT_STATUS && turn.deskTasks.isNotEmpty()) turn.deskTasks else workspaces
                files.map { f -> Located(i, DeskTranscript.Item(idOf("f", f.uri), f.name, f.size, kindOf(f.name)), uri = f.uri) } +
                    turn.photos.map { located(i, "image", it.path, reportWorkspaces) } +
                    turn.videos.map { located(i, "video", it.path, reportWorkspaces) } +
                    turn.audios.map { located(i, "audio", it.path, reportWorkspaces) }
            }

            private fun located(turn: Int, kind: String, path: String, workspaces: List<String>) =
                Located(turn, DeskTranscript.Item(idOf(kind.take(1), path + workspaces.joinToString()), path.substringAfterLast('/'), null, kind), path = path, workspaces = workspaces)
        }

        fun read(app: UltronProApp, offset: Long): ExternalDesk.FileChunk {
            val mime = mimeOf(item.name)
            val whole = mime.startsWith("image/")
            uri?.let { u ->
                val size = item.size ?: 0
                //Files handed to the user are read according to the address: the system may no longer release this file after the file is moved/cleared externally, or the App data is cleared and reinstalled.
                // MediaStore address (it is not a SAF mandate, not available). This situation is downgraded by "document is no longer available"
                // SecurityException/FileNotFoundException thrown at the caller (#1382).
                val bytes = runCatching {
                    app.contentResolver.openInputStream(Uri.parse(u))?.use { input ->
                        if (whole) input.readBytes() else chunk(input, offset)
                    }
                }.getOrNull() ?: throw ExternalDesk.Refused(tr(R.string.external_file_gone))
                val from = if (whole) 0 else offset
                val next = (from + bytes.size).takeIf { !whole && it < size }
                return ExternalDesk.FileChunk(item.name, mime, size, null, from, bytes, next)
            }
            val dirs = SandboxDirs(app)
            val rel = path!!.removePrefix("/workspace/")
            workspaces.forEach { ws ->
                val read = runCatching {
                    dirs.gate.openRead(dirs.workspace(WorkspaceResolver.resolveFor(app, ws)), rel).use { f ->
                        val from = if (whole) 0 else offset
                        val len = if (whole) f.size else minOf(CHUNK.toLong(), (f.size - from).coerceAtLeast(0))
                        val bytes = f.read(from, len.toInt())
                        ExternalDesk.FileChunk(item.name, mime, f.size, null, from, bytes, (from + bytes.size).takeIf { !whole && it < f.size })
                    }
                }.getOrNull()
                if (read != null) return read
            }
            throw ExternalDesk.Refused(tr(R.string.external_file_gone))
        }
    }

    /** Put the uploaded file into /workspace/inbox/ of this conversation and return (sandbox path, number of bytes). */
    private fun importUploads(conversation: String, ids: List<String>): List<Pair<String, Long>> {
        val dirs = SandboxDirs(app)
        val root = dirs.workspace(WorkspaceResolver.resolveFor(app, conversation))
        return uploadsOrRefuse().consume(ids) { list: List<Upload> ->
            kotlinx.coroutines.runBlocking {
                dirs.tree.shared {
                    list.map { u ->
                        val (name, out) = dirs.gate.createNumbered(root, INBOX, ShareRules.fitName(u.name.takeIf(ShareRules::plainName) ?: "file"))
                        out.use { g -> u.path.inputStream().use { "/workspace/$INBOX/$name" to it.copyTo(g.output()) } }
                    }
                }
            }
        }
    }

    private fun uploadsOrRefuse(): RemoteUploads = uploads ?: throw ExternalDesk.Refused(tr(R.string.external_no_files))

    /** Same as the chat page: the files in the inbox of this conversation are copied into the new task [child]; if one is not copied, the entire achievement will not be sent (null). */
    private suspend fun copyInto(parent: String, child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = AndroidBranchWorkspace(app).copyInboxForRetry(parent, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * When the other party follows in [read], connect to the entrance of the front desk: the final report is written into the conversation as if it were in full (without sending a notification, the other party will tell the user);
     * The user is required to hand over the details manually on the mobile phone and send notifications as usual; start, queue, progress, and ask questions do not need to be written separately, and the other party can see it from what is being done.
     */
    private inner class Follower(private val conversation: String) : DeskSurface {
        private val rows = DeskNotifier(conversations) { }

        override suspend fun deliver(report: DeskReport): Boolean {
            if (report.event is DeskEvent.NeedsAction) return false
            runCatching { rows.record(conversation, report) }.onFailure { UltronProLog.w(TAG, "could not write a report row", it) }
            return true
        }
    }

    private companion object {
        const val TAG = "UltronProExternalDesk"
        const val INBOX = "inbox"
        const val CHUNK = 128 * 1024
        const val LIST_SIZE = 20

        /** When the first round of replies has not yet been placed, how often should you check to see if there is a new front desk. */
        const val DESK_RECHECK_MS = 100L

        /** Read a section starting from [offset] (up to [CHUNK] bytes). */
        fun chunk(input: java.io.InputStream, offset: Long): ByteArray {
            var skip = offset
            while (skip > 0) {
                val n = input.skip(skip)
                if (n <= 0) { if (input.read() < 0) return ByteArray(0); skip-- } else skip -= n
            }
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (out.size() < CHUNK) {
                val n = input.read(buf, 0, minOf(buf.size, CHUNK - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        fun idOf(prefix: String, key: String): String =
            prefix + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

        fun kindOf(name: String): String = when {
            mimeOf(name).startsWith("image/") -> "image"
            mimeOf(name).startsWith("video/") -> "video"
            mimeOf(name).startsWith("audio/") -> "audio"
            else -> "file"
        }

        fun mimeOf(name: String): String =
            android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    }
}

/** The conversation that each AI recently spoke (by [ExternalDesk.Caller.key]) is stored in a small file and will continue after restarting. */
private class LatestConversations(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private var map: MutableMap<String, String>? = null

    @Synchronized fun of(key: String): String? = load()[key]

    @Synchronized fun remember(key: String, conversation: String) {
        val m = load()
        if (m[key] == conversation) return
        m[key] = conversation
        try {
            file.parentFile?.mkdirs()
            com.wangzan101.ultronpro.core.workspace.AtomicFiles.write(file, json.encodeToString(MapSerializer(String.serializer(), String.serializer()), m), durable = false)
        } catch (_: java.io.IOException) {
            // I can't remember what this conversation is about, but I don't know which part to take after we reboot
        }
    }

    private fun load(): MutableMap<String, String> = map ?: runCatching {
        json.decodeFromString<Map<String, String>>(file.readText()).toMutableMap()
    }.getOrDefault(mutableMapOf()).also { map = it }
}
