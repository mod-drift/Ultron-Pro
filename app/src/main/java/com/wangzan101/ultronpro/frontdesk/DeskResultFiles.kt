package com.wangzan101.ultronpro.frontdesk

import android.content.Context
import android.net.Uri
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.WorkspaceResolver
import com.wangzan101.ultronpro.core.cap.sandbox.ShareRules
import com.wangzan101.ultronpro.core.frontdesk.DeskDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A file assigned to a user for a task (the most recent subsession is recorded in [DeskNotifier.taskOutput]), and two places used by the front end:
 * When users ask for detailed results, the front desk reads the entire text document ([documents]); Then, when assigning a new task as a result, place these files into the new task's workspace ([[carry]).
 */
internal object DeskResultFiles {
    /** Documents read to the front desk by text; Others (images, table files, compressed files, ......) Only give names. */
    private val TEXT = setOf("md", "markdown", "txt", "csv", "tsv", "json", "html", "htm", "xml", "yaml", "yml", "log")

    fun documents(context: Context, conversations: ConversationStore, taskId: String): List<DeskDocument> =
        DeskNotifier.taskOutput(conversations, taskId).files.map { f ->
            val text = if (f.name.substringAfterLast('.', "").lowercase() in TEXT) {
                runCatching { context.contentResolver.openInputStream(Uri.parse(f.uri))?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            } else null
            DeskDocument(f.name, text)
        }

    /** Copy the file assigned to the user with task [sourceTask] into /workspace/inbox/ in [child], and return the stored (sandbox path, bytes); Skip the unreadable parts. */
    suspend fun carry(context: Context, conversations: ConversationStore, sourceTask: String, child: String): List<Pair<String, Long>> {
        val files = DeskNotifier.taskOutput(conversations, sourceTask).files
        if (files.isEmpty()) return emptyList()
        val dirs = SandboxDirs(context)
        val root = dirs.workspace(WorkspaceResolver.resolveFor(context, child))
        return dirs.tree.shared {
            withContext(Dispatchers.IO) {
                files.mapNotNull { f ->
                    runCatching {
                        val input = context.contentResolver.openInputStream(Uri.parse(f.uri)) ?: return@runCatching null
                        input.use {
                            val (name, out) = dirs.gate.createNumbered(root, INBOX, ShareRules.fitName(f.name.takeIf(ShareRules::plainName) ?: "file"))
                            out.use { g -> "/workspace/$INBOX/$name" to it.copyTo(g.output()) }
                        }
                    }.getOrNull()
                }
            }
        }
    }

    private const val INBOX = "inbox"
}
