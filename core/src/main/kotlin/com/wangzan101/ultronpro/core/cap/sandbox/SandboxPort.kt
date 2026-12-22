package com.wangzan101.ultronpro.core.cap.sandbox

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import com.wangzan101.ultronpro.core.learn.knowledge.ScriptEntry
import com.wangzan101.ultronpro.core.workspace.SandboxError
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/** When the sandbox command requests the mobile tool, return the action execution entry of this task. */
fun interface PhoneCommandHandler {
    suspend fun call(tool: String, args: JsonObject): JsonObject
}

sealed interface SandboxStatus {
    data class Unsupported(val reason: String) : SandboxStatus
    data object NotInstalled : SandboxStatus
    data class Installing(val percent: Int, val step: String) : SandboxStatus
    data class Ready(val network: Boolean) : SandboxStatus
    data class Broken(val reason: String) : SandboxStatus
}

/** The default file limit for a single workspace (4 GiB); the default file size in the settings and the default upper limit for attachment import all use this value. */
const val SANDBOX_WORKSPACE_MAX_BYTES = 4L shl 30

/** Agent is the only entrance to the Linux sandbox; the paths are all paths in the sandbox ([SandboxPaths]). */
interface SandboxPort {
    val folderFiles: FolderFiles? get() = null

    /** Tree lock of sandbox directory: everything written to the workspace is written in its permission. */
    val tree: SandboxTree

    fun status(): SandboxStatus

    /** Whether the user allows the sandbox to connect to the Internet (it will also be known when the running environment is not ready yet); by default, it is in the ready state. */
    fun networkAllowed(): Boolean = (status() as? SandboxStatus.Ready)?.network == true

    /** [cwd]: Relative path under `/workspace`, null is `/workspace` itself. */
    suspend fun run(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long, onProgress: (String) -> Unit): CommandResult

    /**
     * Start a resident command (stdio MCP server), and stdin/stdout/stderr is directly connected to the process. Not supported by default;
     * The implementation must lock the process in a sandbox and cannot let it access the App private directory. [environment] is the environment that is explicitly appended
     * (The secret enters the process here, not argv), realizes merging according to allowlist, and does not inherit the host/App environment.
     */
    suspend fun openProcess(workspace: String, argv: List<String>, cwd: String? = null, environment: Map<String, String> = emptyMap()): SandboxProcess =
        throw SandboxError("sandbox_stdio_unsupported", "This device cannot run stdio MCP servers.", recoverable = true)

    /**
     * Terminal opened by the user: open a shell with a pseudo terminal in [workspace]. It does not belong to any task and does not go through the model.
     * Nor does it write running records; just like [run], it is executed according to the current network settings. Not supported by default.
     */
    suspend fun openShell(workspace: String, cols: Int = 80, rows: Int = 24): SandboxShell =
        throw SandboxError("sandbox_shell_unsupported", "This device cannot open a terminal.", recoverable = true)

    /** When the current task provides the mobile tool entrance, the command can be called through the bridge; the old implementation can still only implement [run]. */
    suspend fun runWithPhone(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long,
        onProgress: (String) -> Unit, phone: PhoneCommandHandler?): CommandResult =
        run(workspace, argv, cwd, timeoutMs, onProgress)

    /** The host file corresponding to the sandbox path; when it goes out of bounds (including symbolic links pointing outside) or is not in the workspace during [forWrite], null is returned. Only used for judgment, reading and writing [files]. */
    fun hostPath(workspace: String, sandboxPath: String, forWrite: Boolean): File?

    /** Reading and writing files in the sandbox directory on the host side goes through this process: open it once, verify it on the handle, and then read and write it on this handle. */
    val files: WorkspaceFileGate

    /** The normalized sandbox path → (host root directory, relative path under the root), handed to [files]; the skill directory is read-only, and is null when out of bounds. Create the workspace directory if it does not exist. */
    fun hostRoot(workspace: String, normalized: String, forWrite: Boolean): Pair<File, String>?

    /**
     * Hand the file to the user: put this dialog (file card, opened in ULTRON-PRO) by default and return the file name;
     * [download] Really?(Users need to save their cell phones.)Save to Download/UltronPro」,Back "Download/UltronPro/<Name>"。
     * The blog also has a list of the most important topics that can be used to create a new environment for the community.
     */
    suspend fun share(file: File, name: String, download: Boolean = false): String

    fun freeBytes(): Long
    fun workspaceBytes(workspace: String): Long

    /**
     * The maximum size of a workspace (Settings › Task Run › Maximum limit for a single workspace). A single file that can be written by the sandbox command is also counted.
     * So it is allowed to produce a file as large as the upper limit in the workspace. Default [SANDBOX_WORKSPACE_MAX_BYTES].
     */
    fun workspaceMaxBytes(): Long = SANDBOX_WORKSPACE_MAX_BYTES

    /**
     * Save the complete output to /workspace/.ultronpro/out-<n>.txt and return the sandbox path. Created via [files] (an exception will be thrown when .ultronpro is replaced by a link, etc., and nothing will be written).
     */
    fun saveOutput(workspace: String, text: String): String

    /** [skillPath]: The skill directory (relative path) under `/opt/ultronpro/skills`; read the list packaged with the App, and it will not be empty. */
    fun scriptManifest(skillPath: String): List<ScriptEntry>

    /**
     * When the running environment is not ready yet (unpacking is being started for the first time, or has not yet started): start preparation and wait for it, up to [timeoutMs]; return to the state after waiting.
     * For unsupported devices, return as soon as possible when preparation fails. The default implementation is not equal.
     */
    suspend fun awaitReady(timeoutMs: Long): SandboxStatus = status()

    /** Check `/opt/ultronpro/skills` to the package that goes with App: All over, missing, modified is re-synchronised. Failures are recorded, not dropped. */
    suspend fun prepare() {}

    /** The [file] under [skillPath] is the same as the packaged copy byte by byte; if it is different, resynchronize it and check again. If it is still different, it will be false. */
    suspend fun verifyScript(skillPath: String, file: String): Boolean = true
}

/** The resident process returned by [SandboxPort.openProcess]; the entire process tree ends when closed. */
interface SandboxProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream

    /** Wait for the process to exit at most [timeoutMs] (0 means not equal), and return the exit code; it is still running or the implementation is not known to be null. */
    fun awaitExit(timeoutMs: Long): Int? = null
}

/**
 * User terminal session: [input] is written to stdin of the shell, [output] is the combined output of stdout and stderr.
 * The entire process tree ends when it is closed; [revoked] becomes true when the tree lock is reset/cleaned up.
 */
interface SandboxShell : Closeable {
    val input: OutputStream
    val output: InputStream

    /** The exit code when the shell exits; killed by a signal is 128 + signal. */
    val exited: Deferred<Int>

    /** This is true after the exclusive permission of [SandboxTree] is revoked (reset, clear workspace). */
    val revoked: StateFlow<Boolean>

    /** Change the window size; do nothing if the implementation does not support it. */
    fun resize(cols: Int, rows: Int) {}
}
