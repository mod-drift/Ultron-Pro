package com.wangzan101.ultronpro.cap.sandbox

import android.content.Context
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import java.io.File
import java.io.IOException
import java.nio.file.StandardCopyOption
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The directory of the sandbox on the host: the root file system, workspace, skills, /proc substitute under `files/sandbox/`; the temporary directory of PRoot is in the cache;
 * Executable files are only in [nativeDir] (files in the data directory cannot be execve since Android 10).
 */
class SandboxDirs internal constructor(
    val root: File, val tmp: File, val nativeDir: File,
    /** The host side can read and write these directories (reachable by the sandbox) through it; on the mobile phone, it is [AndroidFdSys.gate], the copy of the path passed by the JVM test. */
    val gate: WorkspaceFileGate,
    /** Before writing to this tree, you must first obtain its permission; on the mobile phone, it is the copy in the process ([SandboxOwner]), give yourself a copy when testing. No default: a private copy cannot be locked to others. */
    val tree: SandboxTree,
) {
    constructor(context: Context) : this(
        File(context.filesDir, "sandbox"), File(context.cacheDir, "proot-tmp"), File(context.applicationInfo.nativeLibraryDir),
        AndroidFdSys.gate, SandboxOwner.of(context).sandboxTree,
    )

    val rootfs: File get() = File(root, "rootfs")
    val work: File get() = File(root, "work")
    val skills: File get() = File(root, "skills")
    val procStandIns: File get() = File(root, "proc")
    /** MCP package cache shared by each workspace and writable by the sandbox (installed npm/pypi package, non-user data). */
    val mcpCache: File get() = File(root, "mcp-cache")
    /** User home directory (/root in the sandbox): placed outside the root file system, does not change when changing the operating environment; deleted together with `files/sandbox/` during reset. */
    val home: File get() = File(root, "home")

    /** A workspace corresponds to a directory.:The item is as follows: `p-<ID>`,Dialogue as `c-<ID>` or `h-<Hash.>`(and `p-` Never be famous.)。 */
    fun workspace(key: WorkspaceKey): File = File(work, dirName(key))

    fun lib(name: String): File = File(nativeDir, name)

    /**
     * The entire directory (workspace, running environment) that can be written by deleting or replacing commands in the sandbox goes through here: do it in the IO thread with the exclusive permission of [tree],
     * Wait until the running commands and other writing are finished before starting. Also wait for new commands and imports before finishing, so as to avoid deleting while someone is writing in.
     * Cost: How long does it take to delete a large directory, and how long does it take to wait for the sandbox commands of all conversations. The situation may have changed while waiting for permission (for example, the dialogue has another task),
     * Please check the conditions after getting the permission in [block].
     */
    suspend fun <T> exclusiveWrite(block: suspend () -> T): T = tree.exclusive { withContext(Dispatchers.IO) { block() } }

    /** Delete the entire workspace corresponding to [key] (delete by handle, do not follow the link, see [exclusiveWrite]). */
    suspend fun deleteWorkspace(key: WorkspaceKey) = deleteWorkDir(workspace(key).name)

    /**
     * Delete the workspace named [dirName] under `work/`. If there is none (nothing has been written in it), return directly without obtaining an exclusive license:
     * To obtain an exclusive license, all leases ([SandboxTree.lease]) must be revoked. Terminals with other open sessions and running stdio MCP servers will be stopped, and nothing needs to be deleted here.
     * This check is outside of the permission: writing (commands, importing attachments, and saving screens) that have obtained the sharing permission and have not yet created a directory will no longer wait for it to complete.
     * The workspace it built will remain in, and will be cleared out in the "spaced" set up as "dismissed dialogue".
     */
    suspend fun deleteWorkDir(dirName: String) {
        if (withContext(Dispatchers.IO) { !Files.exists(File(work, dirName).toPath(), LinkOption.NOFOLLOW_LINKS) }) return
        exclusiveWrite { gate.deleteTree(work, dirName) }
    }

    /**
     * Create all the directories to be bound before binding: when the source directory does not exist, PRoot will write a warning to the standard error.
     * And standard error is merged into the command output, the model will see. When the skill directory has not been synchronized, it is an empty directory.
     */
    fun ensureBindSources(workspace: File) {
        for (d in listOf(workspace, skills, tmp, mcpCache)) d.mkdirs()
        ensureHome()
    }

    /**
     * Built when there is no [home] yet: Move the entire original /root in the root file system (the same partition is renamed, only move this time), leaving an empty directory in the original place as a mount point.
     * If it cannot be moved, leave it as is and do not block the command: When [home] does not exist, [ProcRunner.argv] is not bound, and the command still uses /root in the root file system.
     */
    internal fun ensureHome() {
        if (Files.isDirectory(home.toPath(), LinkOption.NOFOLLOW_LINKS) || !rootfs.isDirectory) return
        val inRootfs = File(rootfs, "root").toPath()
        try {
            if (Files.isDirectory(inRootfs, LinkOption.NOFOLLOW_LINKS)) {
                Files.move(inRootfs, home.toPath(), StandardCopyOption.ATOMIC_MOVE)
                Files.createDirectory(inRootfs)
            } else {
                Files.createDirectory(home.toPath())
            }
        } catch (_: IOException) {
            // Another one of the orders was taken, or it couldn't be moved: it was all on the disk
        }
    }

    private fun dirName(key: WorkspaceKey): String = when (key) {
        is WorkspaceKey.Project -> "p-${key.id}"
        is WorkspaceKey.Conversation -> conversationDirName(key.id)
    }

    private fun conversationDirName(id: String): String =
        if (SAFE_ID.matches(id)) "c-$id"
        else "h-" + MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    private companion object {
        val SAFE_ID = Regex("^[A-Za-z0-9_-]{1,100}$")
    }
}
