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
 * A file for a task handed to the user (recorded by its sub-session in the latest round, see [DeskNotifier.taskOutput]), used in two places by the front desk:
 * When the user asks for the details of the result, the frontend reads the entire text document ([documents]); then when a new task is assigned as a result of this result, these files are put into the workspace of the new task ([carry]).
 */
internal object DeskResultFiles {
    /** Read the document to the front desk in text; for other documents (pictures, table files, compressed packages...) only give names. */
    private val TEXT = setOf("md", "markdown", "txt", "csv", "tsv", "json", "html", "htm", "xml", "yaml", "yml", "log")

    fun documents(context: Context, conversations: ConversationStore, taskId: String): List<DeskDocument> =
        DeskNotifier.taskOutput(conversations, taskId).files.map { f ->
            val text = if (f.name.substringAfterLast('.', "").lowercase() in TEXT) {
                runCatching { context.contentResolver.openInputStream(Uri.parse(f.uri))?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            } else null
            DeskDocument(f.name, text)
        }

    /** Copy the files given to the user by [sourceTask] to [child], return the drop (sandbox path, bytes); skips that cannot be read. */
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
