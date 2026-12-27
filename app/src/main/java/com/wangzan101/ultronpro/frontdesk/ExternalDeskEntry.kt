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
 * Other AIs passing messages via MCP ([ExternalDesk]) on the other end of the phone: the conversation is passed to the front desk of the conversation ([DeskTurns], the same line and the same reply queue on the chat page),
 * What is returned to the other party is the text written in that conversation ([[DeskTranscript]) and the cursor ([[DeskFeed]).
 *
 * How to respond to dialogue: If the other person brings a dialogue number, pick up that segment; When not wearing it, continue the recent part of the AI speaking, no matter how much time passes; The other party said to open a new one, so only open a new one.
 * The next part was deleted from the phone, a new one was created, and the previous one was deleted.
 *
 * Notification: When the other party is following a conversation in [read], this is where the front desk reports (write into the conversation, no notification sent, it will inform the user itself);
 * If users need to do it on their phones, they can still hand it over to Hou Hou to send notifications. When it wasn't following up, it didn't respond to anything, just wrote reports into conversations and sent notifications as usual.
 */
class ExternalDeskEntry(
    private val app: UltronProApp,
    /** Files submitted by the computer are first uploaded here (uploaded in the same block as the task interface); The phone is null when not receiving files. */
    override val uploads: RemoteUploads?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ExternalDesk {
    private val conversations: ConversationStore get() = app.conversations
    private val latest = LatestConversations(File(app.filesDir, "external-desk/latest.json"))
    private val pending = PendingDeskReplies(conversations)

    /** How long each AI can hold on a single call: record it as long as it actually quits learning. */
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
        // The previous cycle that failed after waiting for a timeout before writing failed has not yet been reported: before starting a new cycle, claim and reject it, so the old failure doesn't appear until the next read.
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
            // A sentence with attachments, just like in ULTRON-PRO, is sent directly as a new task without going through the front end model; Put the file into this conversation first, then copy it into that task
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
            // If the first write fails, there is no conversation file; the true cause of failure is reported first.
            checkWrite(caller, conversation)
            throw ExternalDesk.Refused(tr(R.string.external_conversation_gone))
        }
        val since = DeskFeed.Cursor.decode(cursor)
        val deadline = System.currentTimeMillis() + waitMs
        // During this period, I handled the report for the other party: writing it into the conversation, but not notifying it; Other entry points (chat pages, calls) are not rushed to the next level
        val surface = Follower(conversation)
        var handle: AutoCloseable? = null
        var desk: com.wangzan101.ultronpro.core.frontdesk.FrontDesk? = null
        try {
            while (true) {
                // If you don't build a frontline before the first round of replies is settled or the front desk is built: if you keep not being able to write it, you'll end up with a permanent front desk with nowhere to collect.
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
                // Waiting for the dialogue to enter a new round, or if there are changes in ongoing work; Ordinary progress is saved and given together when the time comes or something urgent is needed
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

    /** The conversation to be continued, the sentence to be forwarded to the user as is (the previous paragraph has been deleted), and the initial snapshot; All three belong to the same generation of dialogue. */
    private class Target(val line: DeskLine, val note: String?, val before: Snapshot)

    /** Select the conversation to pick up and capture the starting snapshot; If the dialogue between checks has been deleted, replace it with a new one and explain it. Invoke on IO. */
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

    /** For the same generation [DeskLine]: first record the generation and then check if it exists. After building the entrance, verify again. If deleted during this period, abandon it. */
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

    /** One thing in a conversation and how to read it: files handed to users are read by address, generated images and audio and video are read by workspace paths (either from the conversation or the tasks it assigns). */
    internal class Located(
        val turn: Int, val item: DeskTranscript.Item, val uri: String? = null, val path: String? = null, val workspaces: List<String> = emptyList(),
    ) {
        companion object {
            /** Each file, image, video, and audio in a conversation is numbered by where it is and what it is called (the same item has the same number each time). */
            fun items(conversation: String, records: List<Pair<Turn, List<SharedFile>>>): List<Located> = records.flatMapIndexed { i, (turn, files) ->
                val workspaces = listOf(conversation) + turn.deskTasks
                // The report line's graphs, videos, and audio come from subtasks, and the main session may have old files with the same name.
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
                // Files handed to users are read by address: If the file is removed or cleared externally, or if the app data is wiped and reinstalled, the system may no longer approve this rule
                // MediaStore address (it is not SAF authorized, so reapplication cannot be achieved). In such cases, downgrade to 'File no longer exists'—don't take it
                // SecurityException/FileNotFoundException impersonated the caller (#1382).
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

    /** The uploaded file is placed in the /workspace/inbox/ of this conversation, returning (sandbox path, bytes). */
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

    /** Just like the chat page: copy these files from the inbox of this conversation into the new task [child]; One achievement without copiing is null. */
    private suspend fun copyInto(parent: String, child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = AndroidBranchWorkspace(app).copyInboxForRetry(parent, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * When the other party follows in [read], connect to the front end: write the final report photo as a backup in the conversation (no notification, the other party will inform the user);
     * Users who need to manually hand over the safety net on their phones will receive notifications as usual; Start, queue, progress, and questions are not written separately; the other party can see this from the tasks they are doing.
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

        /** How often before the first round of replies is closed? Check if there is a new front desk. */
        const val DESK_RECHECK_MS = 100L

        /** Read a paragraph starting from [offset] (up to [CHUNK] bytes). */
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

/** The most recent conversation each AI spoke to (press [ExternalDesk.Caller.key]) is stored in a small file, which resumes after rebooting. */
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
            // I can't remember but still continue this conversation, but after restarting, I don't know which part to pick up
        }
    }

    private fun load(): MutableMap<String, String> = map ?: runCatching {
        json.decodeFromString<Map<String, String>>(file.readText()).toMutableMap()
    }.getOrDefault(mutableMapOf()).also { map = it }
}
