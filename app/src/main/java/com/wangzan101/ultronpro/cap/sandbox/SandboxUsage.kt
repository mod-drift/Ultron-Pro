package com.wangzan101.ultronpro.cap.sandbox

import java.nio.file.Files

/**
 * How much a workspace (dialogue or project) occupies: [dirName] is its directory name under `work/`; [conversationId]、[projectId]、[title]
 * Identify the conversation or project it belongs to (all deleted or unrecognized as null); [busy] is set to true when there are tasks running or queuing, so it cannot be cleared.
 */
data class WorkspaceUsage(
    val dirName: String,
    val conversationId: String?,
    val title: String?,
    val bytes: Long,
    val busy: Boolean,
    val projectId: String? = null,
)

/** Dialogue to which the workspace belongs: number, title, and project (null for standalone dialogs). */
data class WorkspaceConversation(val id: String, val title: String, val projectId: String? = null)

/** Workspace project to belong: number and name. */
data class WorkspaceProject(val id: String, val name: String)

/** Files and computing environment space: runtime environment, skills, each workspace (large first). */
data class SandboxUsage(val runtime: Long, val skills: Long, val workspaces: List<WorkspaceUsage>) {
    val workspacesTotal: Long get() = workspaces.sumOf { it.bytes }
    val total: Long get() = runtime + skills + workspacesTotal
}

/**
 * Read and clear the workspaces of each dialogue/project. Size is calculated based on regular files in the directory tree, without following links (commands in the workspace can create links, but no point is included);
 * During clearing, the file gate deletes by handle without following links, holding exclusive permission for tree locks ([SandboxDirs.exclusiveWrite]), commands, and other writes mutually exclusive;
 * If the conversation or project has tasks that are unclear during running or queuing ([active]), you may want to delete files currently in use by the task. The runtime environment and skills come with the app, so you won't clear them here.
 */
class SandboxUsageReader(
    private val dirs: SandboxDirs,
    /** Existing dialogues (number, title, and affiliated item). */
    private val conversations: () -> List<WorkspaceConversation>,
    /** Dialogue with tasks running or queued. */
    private val active: () -> Collection<String>,
    /** List of existing items (numbers and names). */
    private val projects: () -> List<WorkspaceProject> = { emptyList() },
    private val resolveWorkspace: ((String) -> WorkspaceKey)? = null,
) {
    /** Read the disk once; The workspace may have many files that need to be accessed by background threads. */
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

    /** Clear the workspace named [[[1] under `work/`; Some tasks are unclear while running, returning false. */
    suspend fun clear(dirName: String): Boolean = dirs.exclusiveWrite {
        // Waiting for tree permission and switching to IO may both cause pending: check after getting it, avoid using busy snapshots before waiting.
        if (dirName in busyDirs()) return@exclusiveWrite false
        dirs.deleteWorkDir(dirName)
        true
    }

    /** Clear all unused workspaces; Returns the number left due to ongoing tasks. */
    suspend fun clearAll(): Int = dirs.exclusiveWrite {
        val names = dirs.work.listFiles().orEmpty().map { it.name }
        var busy = 0
        for (name in names) {
            // Previous workspaces may take a long time to delete: each workspace is rechecked before deletion.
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
