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
 * The sandbox directory on the host: root filesystem, workspace, skills, /proc stand-in under `files/sandbox/`; The temporary directory of PRoot is in the cache;
 * Executable files are only available in [nativeDir] (files in the Android 10 data directory cannot be execve).
 */
class SandboxDirs internal constructor(
    val root: File, val tmp: File, val nativeDir: File,
    /** The host side reads and writes these directories (accessible by the sandbox) and passes through it; On the phone, it is [AndroidFdSys.gate], the JVM test copy of the path passed. */
    val gate: WorkspaceFileGate,
    /** Writing to this tree requires its permission first; On the phone, it's the one in the process ([SandboxOwner]), and the test provides a copy yourself. No default: a private copy cannot lock others away. */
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
    /** Shared by all workspaces, sandbox-writable MCP package cache (installed npm/pypi packages, non-user data). */
    val mcpCache: File get() = File(root, "mcp-cache")
    /** User home directory (/root in the sandbox): Placed outside the root file system, remains unchanged when switching environments; Delete along with `files/sandbox/` during reset. */
    val home: File get() = File(root, "home")

    /** One workspace corresponds to one directory: projects are 'p-<ID>', dialogs are 'c-<ID>' or 'h-<Hash>' (never duplicate 'p-'. */
    fun workspace(key: WorkspaceKey): File = File(work, dirName(key))

    fun lib(name: String): File = File(nativeDir, name)

    /**
     * Delete and replace entire directories (workspaces, runtime environments) written by commands in the sandbox go through here: with exclusive permission for [tree], you can do this in the IO thread,
     * Wait until the running commands and other writes are finished before starting. Before finishing, new commands and imports are also ready to avoid deleting while others write to it.
     * Price: The longer it takes to delete a large directory, the longer it takes to have sandbox commands for all conversations. When you wait for permission, the situation may change (for example, the dialogue has a quest again),
     * The conditions you need to check can be checked after obtaining permission in [block].
     */
    suspend fun <T> exclusiveWrite(block: suspend () -> T): T = tree.exclusive { withContext(Dispatchers.IO) { block() } }

    /** Delete the entire workspace corresponding to [key] (delete by handle, do not follow links, see [exclusiveWrite]). */
    suspend fun deleteWorkspace(key: WorkspaceKey) = deleteWorkDir(workspace(key).name)

    /**
     * Delete the workspace named [[[1] under `work/`. If you never wrote anything in it (or have written anything there), just return it without obtaining an exclusive license:
     * To obtain an exclusive license, you have to revoke all leases ([SandboxTree.lease]), other conversations on terminals and running stdio MCP servers will be suspended, but here you don't need to delete anything.
     * This check is outside the license: writing (commands, importing attachments, saving screen) to directories that have already obtained shared licenses but not yet created will no longer wait for it to finish.
     * The workspace it creates will remain, and in the settings "Spaces Used," it will be listed as "Deleted Conversations" and can be cleared.
     */
    suspend fun deleteWorkDir(dirName: String) {
        if (withContext(Dispatchers.IO) { !Files.exists(File(work, dirName).toPath(), LinkOption.NOFOLLOW_LINKS) }) return
        exclusiveWrite { gate.deleteTree(work, dirName) }
    }

    /**
     * Before binding, create all directories to be bound: if the source directory does not exist, PRoot will write a warning for standard errors,
     * When a standard error is added to the command output, the model will see it. If the skill directory hasn't synced yet, it's empty.
     */
    fun ensureBindSources(workspace: File) {
        for (d in listOf(workspace, skills, tmp, mcpCache)) d.mkdirs()
        ensureHome()
    }

    /**
     * If you haven't created [home] yet: move the entire /root file from the root file system (rename the same partition, only move this once), leaving an empty directory as the mount point.
     * If you can't move it, keep it as is and don't block the command: [home] If not present, [ProcRunner.argv] is not bound; the command still uses /root in the root file system.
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
            // If another order is moved first or can't be moved, everything will be executed as it is on the current board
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
