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

/** When the sandbox command requests a mobile tool, it returns the action execution entry for this task. */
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

/** Default file for the maximum limit of a single workspace (4 GiB); The default level in settings and the default upper limit for attachment import both use this value. */
const val SANDBOX_WORKSPACE_MAX_BYTES = 4L shl 30

/** The only entry point for the Agent to access the Linux sandbox; All paths are in the sandbox ([[SandboxPaths]). */
interface SandboxPort {
    val folderFiles: FolderFiles? get() = null

    /** Sandbox directory tree lock: everything written to the workspace is written in its permissions. */
    val tree: SandboxTree

    fun status(): SandboxStatus

    /** Whether users are allowed to connect to the sandbox (even when the runtime environment is not yet ready); By default, it is set to the ready state. */
    fun networkAllowed(): Boolean = (status() as? SandboxStatus.Ready)?.network == true

    /** [cwd]: Relative path under `/workspace`, where null is `/workspace` itself. */
    suspend fun run(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long, onProgress: (String) -> Unit): CommandResult

    /**
     * Start a persistent command (stdio MCP server), and stdin/stdout/stderr directly connect to the process. Not supported by default;
     * The implementation must keep processes in the sandbox and not allow them to access the app's private directory. [environment] is an explicit append environment
     * (Secrets enter the process here, not argv), merge by allowlist without inheriting the host/app environment.
     */
    suspend fun openProcess(workspace: String, argv: List<String>, cwd: String? = null, environment: Map<String, String> = emptyMap()): SandboxProcess =
        throw SandboxError("sandbox_stdio_unsupported", "This device cannot run stdio MCP servers.", recoverable = true)

    /**
     * User-opened terminal: Create a shell with a fake terminal in [workspace]. It does not belong to any task, does not go through the model,
     * Nor do they write operation logs; Execute according to the network settings at the time just like [run]. Not supported by default.
     */
    suspend fun openShell(workspace: String, cols: Int = 80, rows: Int = 24): SandboxShell =
        throw SandboxError("sandbox_shell_unsupported", "This device cannot open a terminal.", recoverable = true)

    /** When the current task provides a mobile tool entry, commands can be called via bridge; The old implementation can still only implement [run]. */
    suspend fun runWithPhone(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long,
        onProgress: (String) -> Unit, phone: PhoneCommandHandler?): CommandResult =
        run(workspace, argv, cwd, timeoutMs, onProgress)

    /** Host files corresponding to sandbox paths; If out of bounds (with symbolic links pointing outside) or [forWrite] not in the workspace, returns null. It is only used for judgment, reading and writing [[files]. */
    fun hostPath(workspace: String, sandboxPath: String, forWrite: Boolean): File?

    /** Host-side read/write files in the sandbox directory go through this process: open once, verify on the handle, and then read and write on that handle. */
    val files: WorkspaceFileGate

    /** The normalized sandbox path → (host root directory, relative path below the root) is handed over to [files]; Skill catalog read-only, if out of bounds, null. Create when the workspace directory does not exist. */
    fun hostRoot(workspace: String, normalized: String, forWrite: Boolean): Pair<File, String>?

    /**
     * Hand the file to the user: by default, it is placed in this dialog (file card, opened in ULTRON-PRO), and returns the file name;
     * [download] is true (users want to save to their phone), save to "Download/ULTRON-PRO", then return "Download/ULTRON-PRO/<Name>".
     * If there is no dialogue to store (for example, in the terminal), it is also saved to "Download/ULTRON-PRO".
     */
    suspend fun share(file: File, name: String, download: Boolean = false): String

    fun freeBytes(): Long
    fun workspaceBytes(workspace: String): Long

    /**
     * Maximum size of a workspace (Settings › Task Runs › Single Workspace Limit). The sandbox command counts the individual files it can write,
     * So producing a file in the workspace as large as the upper limit is allowed. Default [SANDBOX_WORKSPACE_MAX_BYTES].
     */
    fun workspaceMaxBytes(): Long = SANDBOX_WORKSPACE_MAX_BYTES

    /**
     * Save the full output to /workspace/.ultronpro/out-<n>.txt and return the sandbox path. Create it with [files] (.ultronpro throws exceptions when replaced with links, etc., without writing anything).
     */
    fun saveOutput(workspace: String, text: String): String

    /** [skillPath]:`/opt/ultronpro/skills` skill directory (relative path); Read the list bundled with the app, not empty. */
    fun scriptManifest(skillPath: String): List<ScriptEntry>

    /**
     * When the runtime environment is not ready (in the process of first startup and unpacking, or not yet started): start preparing and wait for it, at most [timeoutMs]; Returns the state after waiting.
     * Unsupported devices or preparations fail to return as soon as possible. Default implementations vary.
     */
    suspend fun awaitReady(timeoutMs: Long): SandboxStatus = status()

    /** Verify `/opt/ultronpro/skills` to match the version bundled with the app: any additions, missing items, or changes will be resynchronized. Failure is only recorded, never thrown away. */
    suspend fun prepare() {}

    /** [skillPath] [file] is the same as the packaged byte-byte copy; If not, resynchronize and verify again, but still set to false. */
    suspend fun verifyScript(skillPath: String, file: String): Boolean = true
}

/** [SandboxPort.openProcess] Returned persistent process; The entire process tree ends when closed. */
interface SandboxProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream

    /** Wait until the process exits at most [timeoutMs] (0 means unequal), then return the exit code; Still running or implementing unknown null. */
    fun awaitExit(timeoutMs: Long): Int? = null
}

/**
 * User terminal session: [input] is written to the shell's stdin, [output] is the output after stdout and stderr are merged.
 * When shut down, the entire process tree ends; When the tree lock is reset/cleared and reclaimed, [revoked] becomes true.
 */
interface SandboxShell : Closeable {
    val input: OutputStream
    val output: InputStream

    /** The exit code when the shell exits; Killed by signal is 128+ signals. */
    val exited: Deferred<Int>

    /** Returns true after being reclaimed (reset, cleared workspace) by [SandboxTree] exclusive permission. */
    val revoked: StateFlow<Boolean>

    /** Change window size; Implement doing nothing when unsupported. */
    fun resize(cols: Int, rows: Int) {}
}
