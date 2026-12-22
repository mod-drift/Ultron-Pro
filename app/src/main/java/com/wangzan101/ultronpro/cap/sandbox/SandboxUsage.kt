package com.wangzan101.ultronpro.cap.sandbox

import java.nio.file.Files

/**
 * How much a workspace (conversation or project) occupies: [dirName] is its directory name under `work/`; [conversationId], [projectId], [title]
 * Identifies the conversation or project it belongs to (null when it has been deleted or cannot be recognized); when [busy] is true, there are tasks running or queued and cannot be cleared.
 */
data class WorkspaceUsage(
    val dirName: String,
    val conversationId: String?,
    val title: String?,
    val bytes: Long,
    val busy: Boolean,
    val projectId: String? = null,
)

/** The conversation to which the workspace belongs: number, title, and project (independent conversations are null). */
data class WorkspaceConversation(val id: String, val title: String, val projectId: String? = null)

/** The project to which the workspace belongs: number and name. */
data class WorkspaceProject(val id: String, val name: String)

/** The space occupied by files and computing environment: running environment, skills, and each workspace (larger first). */
data class SandboxUsage(val runtime: Long, val skills: Long, val workspaces: List<WorkspaceUsage>) {
    val workspacesTotal: Long get() = workspaces.sumOf { it.bytes }
    val total: Long get() = runtime + skills + workspacesTotal
}

/**
 * Read and clear the workspace of each conversation/project. The size is calculated as an ordinary file in the directory tree, and links are not followed (commands in the workspace can create links, but pointing to anywhere will not be counted);
 * When clearing, delete by handle through the file gate, do not follow the link, hold the exclusive permission of the tree lock ([SandboxDirs.exclusiveWrite]), and are mutually exclusive with commands and other writes;
 * It is unclear ([active]) when there are tasks running or queuing in the conversation or project to which it belongs, so as not to delete the files being used by the tasks. The operating environment and skills come with the App and are not explained here.
 */
class SandboxUsageReader(
    private val dirs: SandboxDirs,
    /** The saved conversation (number, title and project). */
    private val conversations: () -> List<WorkspaceConversation>,
    /** Dialogue with tasks running or queued. */
    private val active: () -> Collection<String>,
    /** List of saved items (number and name). */
    private val projects: () -> List<WorkspaceProject> = { emptyList() },
    private val resolveWorkspace: ((String) -> WorkspaceKey)? = null,
) {
    /** Read the disk; there may be many files in the workspace, which need to be adjusted in the background thread. */
    fun read(): SandboxUsage {
        val projList = projects()
        val projIds = projList.map { it.id }.toSet()
        val projByDir = projList.associateBy { dirs.workspace(WorkspaceKey.Project(it.id)).name }
        val convList = conversations()
        val convByDir = convList
            .filter { it.projectId == null || it.projectId !in projIds }
            .associateBy { dirs.workspace(WorkspaceKey.Conversation(it.id)).name }
        val busy = busyDirs(convList, projIds)
        val workspaces = dirs.work.listFiles().orEmpty().filter { !Files.isSymbolicLink(it.toPath()) && it.isDirectory }.map { dir ->
            val p = projByDir[dir.name]
            if (p != null) {
                WorkspaceUsage(dir.name, conversationId = null, p.name, AndroidSandbox.treeBytes(dir.toPath()), dir.name in busy, projectId = p.id)
            } else {
                val c = convByDir[dir.name]
                WorkspaceUsage(dir.name, c?.id, c?.title, AndroidSandbox.treeBytes(dir.toPath()), dir.name in busy)
            }
        }.sortedByDescending { it.bytes }
        return SandboxUsage(AndroidSandbox.treeBytes(dirs.rootfs.toPath()), AndroidSandbox.treeBytes(dirs.skills.toPath()), workspaces)
    }

    /** Clear the workspace named [dirName] under `work/`; if there are tasks that are unclear when running, return false. */
    suspend fun clear(dirName: String): Boolean = dirs.exclusiveWrite {
        // The tree permit and the cut to IO can be hung: check later, not before the waiting.
        if (dirName in busyDirs()) return@exclusiveWrite false
        dirs.deleteWorkDir(dirName)
        true
    }

    /** Clear all unused workspaces; return the number left because there are tasks running. */
    suspend fun clearAll(): Int = dirs.exclusiveWrite {
        val names = dirs.work.listFiles().orEmpty().map { it.name }
        var busy = 0
        for (name in names) {
            // The former workspace may be deleted for a long time: every workspace will be re-examined before it is deleted.
            if (name in busyDirs()) busy++
            else runCatching { dirs.deleteWorkDir(name) }
        }
        busy
    }

    private fun busyDirs(
        convList: List<WorkspaceConversation> = conversations(),
        projIds: Set<String> = projects().map { it.id }.toSet(),
    ): Set<String> {
        val resolver = resolveWorkspace
        if (resolver != null) {
            return active().map { dirs.workspace(resolver(it)).name }.toSet()
        }
        val projectOfConv = convList.associate { it.id to it.projectId }
        return active().map { convId ->
            val key = projectOfConv[convId]?.takeIf { it in projIds }?.let(WorkspaceKey::Project)
                ?: WorkspaceKey.Conversation(convId)
            dirs.workspace(key).name
        }.toSet()
    }
}
