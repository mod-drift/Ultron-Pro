package com.wangzan101.ultronpro.cap.sandbox

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.net.ConnectivityManager
import com.wangzan101.ultronpro.cap.OutputCollector
import com.wangzan101.ultronpro.core.cap.sandbox.CommandResult
import com.wangzan101.ultronpro.core.workspace.GatedFile
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import com.wangzan101.ultronpro.core.workspace.SandboxError
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import com.wangzan101.ultronpro.settings.NetProxyStore
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxPort
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxProcess
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxShell
import com.wangzan101.ultronpro.core.cap.sandbox.PhoneCommandHandler
import com.wangzan101.ultronpro.core.cap.sandbox.SANDBOX_WORKSPACE_MAX_BYTES
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.learn.knowledge.ScriptEntry
import com.wangzan101.ultronpro.core.learn.knowledge.ScriptManifest
import com.wangzan101.ultronpro.core.cap.sandbox.ShareRules
import com.wangzan101.ultronpro.core.workspace.WorkspacePathCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val EXIT_TIMEOUT = 124
private const val EXIT_LAUNCHER_ERROR = 125
private const val EXIT_SIGKILL = 128 + 9
/** PRoot failed to run the command (the loader /exec failed) leaving the trigger exit code: commanding its own 255 to separate from it, but only to combine "no output" judgement. */
private const val EXIT_START_FAILED = 255
/** The trigger has its own time frame; the Kotlin side has been waiting for so long to kill. */
private const val FALLBACK_GRACE_MS = 10_000L
private const val DESTROY_GRACE_MS = 3_000L
private const val READER_GRACE_MS = 2_000L
private const val TIMEOUT_SLACK_MS = 500L
private const val SIZE_CACHE_MS = 60_000L
internal val FALLBACK_DNS = listOf("1.1.1.1", "8.8.8.8")
private const val TAG = "AndroidSandbox"
internal const val SHARE_MAX_FILES = 20
internal const val SHARE_MAX_BYTES = 500L shl 20
/** The minimum remaining space required before opening the user terminal (consistent with run_command). */
private const val MIN_FREE_BYTES = 500L shl 20

/**
 * The export quota of a task (an AndroidSandbox), share_file is shared with `ultronpro share`.
 * Reserve according to file size before copying, and settle according to actual bytes after copying; export failure will not account for the quota.
 */
internal class ShareQuota(private val maxFiles: Int = SHARE_MAX_FILES, private val maxBytes: Long = SHARE_MAX_BYTES) {
    private var files = 0
    private var bytes = 0L

    @Synchronized fun reserve(size: Long) {
        if (files + 1 > maxFiles || bytes + size > maxBytes) {
            throw SandboxError("share_limit", "One task can share at most $maxFiles files and ${maxBytes shr 20} MB in total.", recoverable = false)
        }
        files++
        bytes += size
    }

    @Synchronized fun settle(reserved: Long, actual: Long) { bytes += actual - reserved }

    @Synchronized fun release(reserved: Long) {
        files--
        bytes -= reserved
    }
}

/**
 * Start a dedicated thread for the sandbox process, which will remain active while the process is alive. The launcher sets PR_SET_PDEATHSIG,
 * It follows the line that fork takes out: when the thread pool recovers the free line, the order that the thread starts is killed as "ULTRON-PRO dead."
 * The coroutine scheduler returns the exception in start() to the caller, and the thread itself will not exit due to exception.
 */
private val launcherThread = Executors.newSingleThreadExecutor { r -> Thread(r, "ultronpro-sandbox-launcher").apply { isDaemon = true } }
    .asCoroutineDispatcher()

/** Android implementation of [SandboxPort]: Launcher + PRoot runs commands, and file operations directly read and write the host directory. */
class AndroidSandbox internal constructor(
    private val dirs: SandboxDirs,
    private val currentStatus: () -> SandboxStatus,
    private val dnsServers: () -> List<String>,
    /** Open a bridge session for each run; if there is no Android socket in the JVM test, pass false. */
    private val bridges: Boolean = false,
    private val version: String = "",
    /** Save to "Download /ULTRON-PRO" (file verified through pass, save name) Exported file; cannot be exported for space. */
    private val exporter: (suspend (GatedFile, String) -> SharedFile)? = null,
    /** Put it in the dialogue: (document verified through the pass, save name) → Files in the dialogue; all submissions when empty (no dialogue) are stored to "download /ULTRON-PRO". */
    private val keeper: (suspend (GatedFile, String) -> SharedFile)? = null,
    /** Notify the task (file card) after the export is successful. */
    private val onShared: (SharedFile) -> Unit = {},
    /** Preparations made before each run (check the skill directory into the packaged copy). */
    private val sync: suspend () -> Unit = {},
    /** The skill script packaged with the App (relative path under the skills directory → content); both the manifest and the script shall be subject to it. */
    private val skillFiles: () -> Map<String, ByteArray> = { emptyMap() },
    /** Start (or get the ongoing) running environment preparation; no preparation is needed to be null. */
    private val startPreparing: () -> Job? = { null },
    /** user ' s network settings; in position when not given. */
    private val allowNetwork: (() -> Boolean)? = null,
    /** Network proxy (Settings › Network proxy, see [NetProxyStore]); the empty string is not used. Only given in commands that allow networking. */
    private val proxy: () -> String = { "" },
    /** The bridge client in the APK; the existing running environment must also be updated with the APK. */
    private val clientScript: () -> ByteArray? = { null },
    override val folderFiles: com.wangzan101.ultronpro.core.cap.sandbox.FolderFiles? = null,
    /** The maximum size of each workspace (Settings › Task Run › Maximum limit for a single workspace); the single file that can be written by the command is also calculated based on this. Get cash every time you run. */
    private val workspaceMax: () -> Long = { SANDBOX_WORKSPACE_MAX_BYTES },
    /** The commands in this workspace all carry environment variables (project level, see [com.wangzan101.ultronpro.chat.ProjectEnvStore]); only enter the sandbox through the environment. */
    private val workspaceEnv: (workspace: String) -> Map<String, String> = { emptyMap() },
) : SandboxPort {
    override val tree get() = dirs.tree

    /** [keeper] places files for users in the dialogue; it is not stored in "downloading /ULTRON-PRO" from time to time. */
    constructor(
        context: Context, state: SandboxState,
        keeper: (suspend (GatedFile, String) -> SharedFile)? = null,
        onShared: (SharedFile) -> Unit = {},
    ) : this(
        SandboxDirs(context), { state.status.value }, { dns(context) }, bridges = true, version = versionOf(context),
        exporter = ShareExporter(context)::export,
        keeper = keeper,
        onShared = onShared, sync = { SkillsSync.sync(SandboxDirs(context)) { state.status.value is SandboxStatus.Ready } },
        skillFiles = { SkillsSync.bundled },
        startPreparing = { RuntimePreparer.ensure(context, retryFailed = true) },
        allowNetwork = { state.networkAllowed },
        proxy = { NetProxyStore.get(context).get() },
        clientScript = { context.assets.open("sandbox/ultronpro").use { it.readBytes() } },
        folderFiles = GrantedFolderFiles(context.applicationContext),
        workspaceEnv = { ws -> (context.applicationContext as? com.wangzan101.ultronpro.UltronProApp)?.workspaceEnv(ws).orEmpty() },
    )

    override fun workspaceMaxBytes(): Long =
        runCatching { workspaceMax() }.getOrDefault(SANDBOX_WORKSPACE_MAX_BYTES).coerceAtLeast(1L)

    /** The RLIMIT_FSIZE of the launcher (the upper limit of a single file, MB); is consistent with the upper limit of the workspace. One file can occupy the entire workspace at most. */
    private fun maxFileMb(): Long = (workspaceMaxBytes() shr 20).coerceIn(1L, 1_048_576L)

    private val quota = ShareQuota()

    private class SizeEntry(val bytes: Long, val at: Long)
    private val sizes = ConcurrentHashMap<String, SizeEntry>()

    private fun dir(workspace: String): File = dirs.workspace(WorkspaceKey.parse(workspace))

    /** The environment variable that comes with the workspace; if it cannot be read, it will not be included and the command will not be blocked. */
    private fun envOf(workspace: String): Map<String, String> = runCatching { workspaceEnv(workspace) }.getOrDefault(emptyMap())

    override fun status(): SandboxStatus = currentStatus()

    override fun networkAllowed(): Boolean = allowNetwork?.invoke() ?: super.networkAllowed()

    override suspend fun awaitReady(timeoutMs: Long): SandboxStatus {
        val s = status()
        if (s is SandboxStatus.Ready || s is SandboxStatus.Unsupported) return s
        val job = startPreparing() ?: return status()
        withTimeoutOrNull(timeoutMs) { job.join() }
        return status()
    }

    override suspend fun run(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long,
        onProgress: (String) -> Unit): CommandResult = runWithPhone(workspace, argv, cwd, timeoutMs, onProgress, null)

    override suspend fun runWithPhone(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long, onProgress: (String) -> Unit,
        phone: PhoneCommandHandler?): CommandResult {
        val network = (status() as? SandboxStatus.Ready)?.network == true
        // Caller to cwd. Check again: must be standardized and remain in the workspace
        val rel = cwd?.takeIf { it.isNotEmpty() }?.let { c ->
            val n = SandboxPaths.normalize(c)?.takeIf(SandboxPaths::isWritable)
                ?: throw SandboxError("path_outside_workspace", "cwd must be a directory inside /workspace.", recoverable = true)
            n.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        }.orEmpty()
        // Skill scripts don't synchronize and block orders: when scripts don't run, run_bundled_script will tell the truth
        prepare()
        val timeoutSec = ((timeoutMs + 999) / 1000).coerceIn(1, 3600).toInt()
        // The catalogue is in the license until the end of the command: the order is also written in the workspace, and the reset is to be deleted after it has run
        val o = tree.shared {
            val ws = withContext(Dispatchers.IO) {
                dir(workspace).also {
                    dirs.ensureBindSources(it)
                    syncClientScript()
                    // If cwd does not exist in the workspace, build it (section by section, without following links); if it cannot be built, do not build it, and let PRoot report an error by itself.
                    rel.takeIf { c -> c.isNotEmpty() }?.let { c -> runCatching { files.mkdirs(it, c) } }
                    if (network) writeResolvConf()
                }
            }
            val cmd = ProcRunner.argv(dirs, ws, rel, timeoutSec, network, standIns(), argv, maxFileMb = maxFileMb())
            // The bridge is closed when the order is terminated (including timeout, killing, cancellation): the old name and token are no longer usable
            val session = if (bridges) bridgeFor(workspace, network, onProgress, phone).open() else null
            try {
                launch(cmd, ProcRunner.env(dirs, session?.name, session?.token, workspace, if (network) proxy() else "", extra = envOf(workspace)), timeoutSec * 1000L + FALLBACK_GRACE_MS)
            } finally {
                session?.close()
            }
        }
        sizes.remove(dir(workspace).name)
        val text = String(o.output, Charsets.UTF_8)
        if (o.exitCode == EXIT_LAUNCHER_ERROR) {
            val reason = text.trimEnd().lineSequence().lastOrNull().orEmpty()
            if (reason.startsWith("ULTRON:  network isolation unavailable")) {
                throw SandboxError("sandbox_network_isolation_unavailable",
                    "The sandbox cannot cut off the network on this device, so commands are refused while network access is off. ($reason)")
            }
        }
        if (launcherFailedToStart(o.exitCode, text)) {
            throw SandboxError("sandbox_launcher_failed",
                "The Linux environment cannot start commands on this device (the launcher exited with code 255 and no output, so the command never ran). File tools still work. Do the task without run_command, and tell the user this device cannot run sandbox commands.")
        }
        val timedOut = o.timedOut || launcherTimedOut(o.exitCode, o.durationMs, timeoutSec)
        return CommandResult(
            exitCode = if (o.timedOut) EXIT_TIMEOUT else o.exitCode, timedOut = timedOut,
            killedBySystem = !timedOut && o.exitCode == EXIT_SIGKILL, durationMs = o.durationMs,
            output = text, droppedBytes = o.droppedBytes, network = network,
        )
    }

    /**
     * Start the resident stdio process in the sandbox. Just like the one-time command, first prepare the operating environment, build a workspace, and write resolv.conf; no mobile tool bridge is provided
     * (stdio server only takes its own stdin/stdout).
     *
     * During the survival of the process, the lease of the tree ([SandboxTree.lease]) is held, which is not an ordinary shared: it needs to be exclusive (change the root file system, reset, clear the workspace)
     * Stop the process and withdraw the permission as soon as it comes, so that the server that is open in a task will not be blocked for an hour; if you adjust the process later, it will report that the connection has been disconnected.
     * Take another short shared from the time you create the directory to startup. The exclusive one will not be deleted until it is completed. Check again after startup to see if it has been reclaimed.
     */
    override suspend fun openProcess(workspace: String, argv: List<String>, cwd: String?, environment: Map<String, String>): SandboxProcess {
        val network = (status() as? SandboxStatus.Ready)?.network == true
        val rel = cwd?.takeIf { it.isNotEmpty() }?.let { c ->
            val n = SandboxPaths.normalize(c)?.takeIf(SandboxPaths::isWritable)
                ?: throw SandboxError("path_outside_workspace", "cwd must be a directory inside /workspace.", recoverable = true)
            n.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        }.orEmpty()
        prepare()
        val started = java.util.concurrent.atomic.AtomicReference<Process?>(null)
        val lease = tree.lease(onRevoke = { started.get()?.let(::stopNow) })
        try {
            val process = tree.shared {
                val ws = withContext(Dispatchers.IO) {
                    dir(workspace).also {
                        dirs.ensureBindSources(it)
                        syncClientScript()
                        rel.takeIf { c -> c.isNotEmpty() }?.let { c -> runCatching { files.mkdirs(it, c) } }
                        if (network) writeResolvConf()
                    }
                }
                val cmd = ProcRunner.argv(dirs, ws, rel, 3600, network, standIns(), argv, maxFileMb = maxFileMb())
                val env = ProcRunner.env(dirs, null, null, workspace, if (network) proxy() else "", extra = envOf(workspace) + environment)
                val p = withContext(launcherThread + NonCancellable) {
                    sandboxProcess(cmd, env, mergeStderr = false).start()
                }
                started.set(p)
                // When the recovery fell between the lease and the registration process, onRevoke didn't see it: here to make the stop
                if (lease.revoked) {
                    stopNow(p)
                    throw SandboxError("sandbox_busy", "The sandbox is being reset; try again later.", recoverable = true)
                }
                p
            }
            return SandboxProcessHandle(process, lease)
        } catch (e: Throwable) {
            started.get()?.let(::stopNow)
            lease.close()
            throw e
        }
    }

    suspend fun openShell(key: WorkspaceKey, cols: Int = 80, rows: Int = 24): SandboxShell = openShell(key.wire, cols, rows)

    /**
     * Terminal opened by the user: Open a `/bin/sh` with a pseudo terminal in [workspace]. The same set of launchers as the one-time command,
     * The same workspace, the same network status; no mobile phone bridge is connected, no time limit is set, and it ends when the user turns it off or the tree lock is withdrawn.
     */
    override suspend fun openShell(workspace: String, cols: Int, rows: Int): SandboxShell {
        val ready = status() as? SandboxStatus.Ready
            ?: throw SandboxError("sandbox_unavailable", "The Linux environment is not ready yet.", recoverable = true)
        if (freeBytes() < MIN_FREE_BYTES) {
            throw SandboxError("storage_low", "The phone has less than 500 MB free, so the terminal cannot open.", recoverable = false)
        }
        val network = ready.network
        val c = cols.coerceIn(1, 1000)
        val r = rows.coerceIn(1, 1000)
        prepare()
        val sizeFile = File(dirs.tmp, "pty-${java.util.UUID.randomUUID()}.size")
        val started = java.util.concurrent.atomic.AtomicReference<Process?>(null)
        val revoked = MutableStateFlow(false)
        val exited = CompletableDeferred<Int>()
        val lease = tree.lease(onRevoke = {
            revoked.value = true
            started.get()?.let(::stopNow)
        })
        try {
            val process = tree.shared {
                val ws = withContext(Dispatchers.IO) {
                    sizeFile.parentFile?.mkdirs()
                    sizeFile.writeText("$c $r")
                    dir(workspace).also {
                        dirs.ensureBindSources(it)
                        syncClientScript()
                        if (network) writeResolvConf()
                    }
                }
                val cmd = ProcRunner.argv(
                    dirs, ws, "", 0, network, standIns(), listOf("/bin/sh"),
                    pty = true, ptyCols = c, ptyRows = r, ptySizePath = sizeFile, maxFileMb = maxFileMb(),
                )
                val env = ProcRunner.env(dirs, null, null, workspace, if (network) proxy() else "", pty = true, extra = envOf(workspace))
                val p = withContext(launcherThread + NonCancellable) {
                    sandboxProcess(cmd, env, mergeStderr = true).start().also(started::set)
                }
                if (lease.revoked) {
                    stopNow(p)
                    throw SandboxError("sandbox_busy", "The sandbox is being reset; try again later.", recoverable = true)
                }
                p
            }
            thread(isDaemon = true, name = "ultronpro-terminal-wait") {
                val code = runCatching { process.waitFor() }.getOrDefault(-1)
                lease.close()
                synchronized(sizeFile) { runCatching { sizeFile.delete() } }
                exited.complete(code)
            }
            return SandboxShellHandle(process, exited, revoked.asStateFlow(), sizeFile)
        } catch (e: Throwable) {
            started.get()?.let(::stopNow)
            lease.close()
            runCatching { sizeFile.delete() }
            throw e
        }
    }

    override fun hostPath(workspace: String, sandboxPath: String, forWrite: Boolean): File? {
        val p = SandboxPaths.normalize(sandboxPath) ?: return null
        return when {
            SandboxPaths.isWritable(p) -> SandboxPaths.resolveHost(dir(workspace), p.removePrefix(SandboxPaths.WORKSPACE).trimStart('/'))
            forWrite -> null
            else -> SandboxPaths.resolveHost(dirs.skills, p.removePrefix(SandboxPaths.SKILLS).trimStart('/'))
        }
    }

    override val files: WorkspaceFileGate get() = dirs.gate

    // Workspace directory is not built here: the new / at the level writes the path to the root directory (the caller then holds a SandboxTree license), and the read and check path is not built
    override fun hostRoot(workspace: String, normalized: String, forWrite: Boolean): Pair<File, String>? = when {
        SandboxPaths.isWritable(normalized) -> dir(workspace) to normalized.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        forWrite -> null
        else -> dirs.skills to normalized.removePrefix(SandboxPaths.SKILLS).trimStart('/')
    }

    fun uploadCheck(key: WorkspaceKey, sandboxPath: String): WorkspacePathCheck = uploadCheck(key.wire, sandboxPath)

    /** Path check for web_upload: Only ordinary documents that pass through the area; skills catalogue and outside the area are considered to be crossing the border. */
    fun uploadCheck(workspace: String, sandboxPath: String): WorkspacePathCheck {
        hostPath(workspace, sandboxPath, forWrite = true) ?: return WorkspacePathCheck.Outside
        val n = SandboxPaths.normalize(sandboxPath) ?: return WorkspacePathCheck.Outside
        val (root, rel) = hostRoot(workspace, n, forWrite = false) ?: return WorkspacePathCheck.Outside
        return try {
            files.openRead(root, rel).close()
            WorkspacePathCheck.Ok
        } catch (e: SandboxError) {
            if (e.code == WorkspaceFileGate.OUTSIDE) WorkspacePathCheck.Outside else WorkspacePathCheck.NotFound
        }
    }

    /**
     * [file] has been checked by ShareRules by workspace; it is opened once through the gateway when exporting (the root directory is the workspace where it is located), and the amount is calculated based on the size of the handle.
     * Copies also read from this handle. Unexpected errors are only recorded on the ULTRON-PRO side, and only the error code and a sentence are handed over, without the private path of ULTRON-PRO.
     */
    override suspend fun share(file: File, name: String, download: Boolean): String {
        val keep = keeper.takeIf { !download }
        val export = keep ?: exporter ?: throw SandboxError("share_unavailable", "Saving files to Downloads is not available in this version.")
        val (within, rel) = withContext(Dispatchers.IO) { workspaceOf(file) }
            ?: throw SandboxError("path_outside_workspace", "Only files inside /workspace can be shared.", recoverable = true)
        val opened = withContext(Dispatchers.IO) { files.openRead(within, rel) }
        return opened.use { g ->
            val reserved = g.size
            quota.reserve(reserved)
            val shared = try {
                export(g, name)
            } catch (e: Throwable) {
                quota.release(reserved)
                throw mapExportError(e)
            }
            quota.settle(reserved, shared.size)
            onShared(shared)
            if (keep != null) shared.name else shared.savedAs
        }
    }

    private fun mapExportError(e: Throwable): Throwable = when (e) {
        is CancellationException, is SandboxError -> e
        is FileTooLarge -> SandboxError("file_too_large", "At most ${ShareRules.MAX_BYTES shr 20} MB can be shared.", recoverable = true)
        is Exception -> {
            UltronProLog.w(TAG, "export to Downloads failed", e)
            SandboxError("share_failed", "Saving to Downloads failed.", recoverable = true)
        }
        else -> e
    }

    /** The relative path between the workspace directory where the file is located (the first level under work/) and the workspace; it is null if it is not in any workspace. */
    private fun workspaceOf(file: File): Pair<File, String>? {
        val work = dirs.work.canonicalFile
        val rel = file.canonicalFile.toRelativeString(work).takeIf { !it.startsWith("..") && it.isNotEmpty() && !File(it).isAbsolute } ?: return null
        val first = rel.substringBefore(File.separatorChar)
        return if (first == rel) null else File(work, first) to rel.substringAfter(File.separatorChar).replace(File.separatorChar, '/')
    }

    override fun freeBytes(): Long = dirs.root.takeIf { it.exists() }?.usableSpace ?: dirs.root.parentFile?.usableSpace ?: 0L

    fun workspaceBytes(key: WorkspaceKey): Long = workspaceBytes(key.wire)

    /**
     * Can this workspace still accommodate [incoming] bytes: The mobile phone should leave at least [Attachments.MIN_FREE], and the workspace should not exceed the current level ([workspaceMaxBytes]).
     * Channel pictures and files sent from the computer will be judged according to the margin; the size of a single file is governed by their respective quotas.
     */
    fun hasRoom(key: WorkspaceKey, incoming: Long = 0): Boolean =
        freeBytes() - incoming >= Attachments.MIN_FREE && workspaceBytes(key) + incoming <= workspaceMaxBytes()

    /** Accumulate without following the link; cache for one minute, and will be invalidated after the command is run in this workspace. */
    override fun workspaceBytes(workspace: String): Long {
        val ws = dir(workspace)
        val cacheKey = ws.name
        val now = System.currentTimeMillis()
        sizes[cacheKey]?.takeIf { now - it.at < SIZE_CACHE_MS }?.let { return it.bytes }
        val bytes = treeBytes(ws.toPath())
        sizes[cacheKey] = SizeEntry(bytes, now)
        return bytes
    }

    /** Create a new file in .ultronpro/ via the gateway (does not overwrite the existing one); throws when .ultronpro is replaced by a link, etc., without writing anything. */
    @Synchronized
    override fun saveOutput(workspace: String, text: String): String {
        val root = dir(workspace).apply { mkdirs() }
        var next = (files.list(root, ".ultronpro").mapNotNull { OUT_NAME.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0) + 1
        repeat(100) {
            val rel = ".ultronpro/out-$next.txt"
            try {
                files.createNew(root, rel, under = ".ultronpro").use { it.write(text.toByteArray(Charsets.UTF_8)) }
                return "${SandboxPaths.WORKSPACE}/$rel"
            } catch (e: SandboxError) {
                if (e.code != WorkspaceFileGate.FILE_EXISTS) throw IOException("cannot save output: ${e.code}")
                next++
            }
        }
        throw IOException("cannot save output: too many files")
    }

    /** Read the list packaged with the app: the commands in the sandbox can be changed, so you can’t believe it. */
    override fun scriptManifest(skillPath: String): List<ScriptEntry> {
        val bytes = skillFiles()["$skillPath/scripts/manifest.json"] ?: return emptyList()
        return ScriptManifest.parse(bytes.toString(Charsets.UTF_8))
    }

    override suspend fun prepare() {
        try { sync() } catch (e: CancellationException) { throw e } catch (e: Exception) { UltronProLog.w(TAG, "skill sync failed", e) }
    }

    private val bundledClient: ByteArray? by lazy(clientScript)

    /** The installed root filesystem version may not have changed, but the bridge client in the APK has been updated. */
    private fun syncClientScript() {
        val expected = bundledClient ?: return
        val rel = "usr/local/bin/ultronpro"
        val matches = runCatching {
            dirs.gate.openRead(dirs.rootfs, rel).use { it.size == expected.size.toLong() && it.read(0, expected.size).contentEquals(expected) }
        }.getOrDefault(false)
        if (!matches || !File(dirs.rootfs, rel).canExecute()) dirs.gate.replace(dirs.rootfs, rel, expected, mode = 493 /* 0755 */)
    }

    override suspend fun verifyScript(skillPath: String, file: String): Boolean {
        val rel = "$skillPath/$file"
        val expected = skillFiles()[rel] ?: return false
        if (withContext(Dispatchers.IO) { SkillsSync.matches(dirs, rel, expected) }) return true
        prepare()
        return withContext(Dispatchers.IO) { SkillsSync.matches(dirs, rel, expected) }
    }

    /** `ultronpro share` and share_file follow the same set of path rules. */
    private fun bridgeFor(workspace: String, network: Boolean, onProgress: (String) -> Unit, phone: PhoneCommandHandler?): SandboxBridge {
        return SandboxBridge(
        onProgress = onProgress,
        onShare = { path, name ->
            val (f, n) = withContext(Dispatchers.IO) { ShareRules.check(this@AndroidSandbox, workspace, path, name) }
            // `ultronpro share` saved to Download /ULTRON-PRO, as usual
            share(f, n, download = true)
        },
        info = {
            buildJsonObject { put("version", version); put("network", network); put("workspace", SandboxPaths.WORKSPACE) }
        },
        onPhone = phone?.let { handler -> { tool, args -> handler.call(tool, args) } },
        )
    }

    /**
     * The launcher timeout exit code is 124, but the command itself may also exit with 124, and the launcher does not mark it otherwise.
     * Therefore, only 124 that runs out of the time limit (leaving [TIMEOUT_SLACK_MS] margin) is considered a timeout; those that exit with 124 in advance will be counted as the actual exit code of the command.
     */
    internal fun launcherTimedOut(exitCode: Int, durationMs: Long, timeoutSec: Int): Boolean =
        exitCode == EXIT_TIMEOUT && durationMs >= timeoutSec * 1000L - TIMEOUT_SLACK_MS

    /**
     * The starter is sending 255 from PRoot and there is no output in any line: PRoot failed to run the command (the loader /execKT failed) and then back off
     * Not command yourself to exit 255 (the kind that will output, or at least run a simple command such as `echo`). When the command is really exit 255 and there is no output
     * It's a little bit more like a startup failure, but it's a lot closer to the truth than a "order-out code" for a start-up failure.
     */
    internal fun launcherFailedToStart(exitCode: Int, output: String): Boolean =
        exitCode == EXIT_START_FAILED && output.isBlank()

    private fun standIns(): List<String> = dirs.procStandIns.list()?.sorted().orEmpty()

    /** When connecting to the Internet, write the DNS of the current network into the root file system: replace the entire file through the gateway (the commands in the root file system can be changed, but the original links are only replaced). */
    private fun writeResolvConf() {
        val servers = runCatching(dnsServers).getOrNull().orEmpty().ifEmpty { FALLBACK_DNS }
        files.replace(dirs.rootfs, "etc/resolv.conf", servers.joinToString("") { "nameserver $it\n" }.toByteArray())
    }

    internal companion object {
        private val OUT_NAME = Regex("^out-(\\d+)\\.txt$")

        private fun versionOf(context: Context): String =
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

        internal fun dns(context: Context): List<String> {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
            val lp = cm.getLinkProperties(cm.activeNetwork ?: return emptyList()) ?: return emptyList()
            return lp.dnsServers.mapNotNull { it.hostAddress }
        }

        internal fun treeBytes(root: Path): Long {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return 0
            var total = 0L
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) total += attrs.size()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
            })
            return total
        }

        /**
         * Start() on the dedicated thread, and the rest on the IO thread: read output (upper limit 1 MB), etc. to end. If [limitMs] is reached and the game is still not over, kill by force.
         * When canceling the coroutine, first SIGTERM (the launcher clears the entire process tree after receiving it), and then SIGKILL after [DESTROY_GRACE_MS].
         */
        internal suspend fun launch(
            cmd: List<String>, env: Map<String, String>, limitMs: Long,
            start: (ProcessBuilder) -> Process = ProcessBuilder::start,
        ): ProcOutcome {
            val begin = System.nanoTime()
            // The start is not canceled. withContext will lose the result if it is cancelled when it is returned to the original program
            // So the process is written down in the block: lost results and know who to kill
            var started: Process? = null
            try {
                withContext(launcherThread + NonCancellable) {
                    started = start(sandboxProcess(cmd, env, mergeStderr = true))
                }
            } catch (e: CancellationException) {
                started?.let(::abandon)
                throw e
            }
            val p = started!!
            // Read output with normal thread: blocked read cannot be cancelled, and cancel will be kept waiting in the co-ordinated process
            val collector = OutputCollector(ProcRunner.OUTPUT_LIMIT)
            val reader = thread(isDaemon = true, name = "ultronpro-sandbox-output") { runCatching { p.inputStream.use(collector::drain) } }
            try {
                // The start-up period has been canceled: throw it here, kill the process just started by the next catch
                currentCoroutineContext().ensureActive()
                p.outputStream.close()
                val finished = runInterruptible(Dispatchers.IO) { p.waitFor(limitMs, TimeUnit.MILLISECONDS) }
                if (!finished) p.destroyForcibly()
                val code = runInterruptible(Dispatchers.IO) { p.waitFor() }
                // The whole process tree was cleared before the launcher exited at normal times, and the pipe was shut; if there were future generations who held the pipe, there was no limit to the same
                runInterruptible(Dispatchers.IO) { reader.join(READER_GRACE_MS) }
                // And the next generation is in the pipeline: turn off our end and the readout is over
                if (reader.isAlive) runCatching { p.inputStream.close() }
                val (bytes, dropped) = collector.snapshot()
                return ProcOutcome(code, bytes, dropped, !finished, (System.nanoTime() - begin) / 1_000_000)
            } catch (e: CancellationException) {
                abandon(p)
                throw e
            }
        }

        /** First SIGTERM (the launcher clears the entire process tree after receiving it), [DESTROY_GRACE_MS] and then SIGKILL. */
        private fun abandon(p: Process) {
            p.destroy()
            reapAsync(p, "ultronpro-sandbox-reaper")
        }
    }
}

/** ProcessBuilder of the sandbox process: only use [env] for environment variables (does not inherit from ULTRON-PRO); when [mergeStderr] is true, standard error will be merged into standard output. */
private fun sandboxProcess(cmd: List<String>, env: Map<String, String>, mergeStderr: Boolean): ProcessBuilder =
    ProcessBuilder(cmd).redirectErrorStream(mergeStderr).apply {
        environment().clear()
        environment().putAll(env)
    }

/**
 * Start a new daemon thread [name] to check: [DESTROY_GRACE_MS]. If [p] has not retreated, SIGKILL, and then (regardless of success or failure) call [after].
 * Do not send SIGTERM: the caller decides the order (the terminal must first set up the cover and then destroy).
 */
private fun reapAsync(p: Process, name: String, after: () -> Unit = {}) {
    thread(isDaemon = true, name = name) {
        try {
            if (!p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)) p.destroyForcibly()
        } finally {
            after()
        }
    }
}

/** First SIGTERM the launcher (it will clear the entire process tree), then SIGKILL if [DESTROY_GRACE_MS] does not exit; block until the process is gone. */
private fun stopNow(p: Process) {
    runCatching { p.outputStream.close() }
    p.destroy()
    if (!p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)) {
        p.destroyForcibly()
        p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)
    }
}

/** The resident process of [AndroidSandbox.openProcess]: When shutting down, first SIGTERM the launcher (it will clear the entire process tree), then SIGKILL, and return the lease. */
private class SandboxProcessHandle(
    private val process: Process,
    private val lease: com.wangzan101.ultronpro.core.workspace.SandboxTree.Lease,
) : SandboxProcess {
    override val stdin: java.io.OutputStream get() = process.outputStream
    override val stdout: java.io.InputStream get() = process.inputStream
    override val stderr: java.io.InputStream get() = process.errorStream

    override fun awaitExit(timeoutMs: Long): Int? =
        if (process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) process.exitValue() else null

    override fun close() {
        runCatching { process.outputStream.close() }
        runCatching { process.destroy() }
        // Process tree is clean before lease is returned: it should not be hit by a replacement (replacement will take over, process will stop on its own, not here)
        reapAsync(process, "ultronpro-sandbox-stdio-reaper") { lease.close() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
    }
}

/** When closing, first SIGTERM the launcher, then SIGKILL. The waiting thread hands back the lease after the process exits. */
private class SandboxShellHandle(
    private val process: Process,
    override val exited: Deferred<Int>,
    override val revoked: StateFlow<Boolean>,
    private val sizeFile: File,
) : SandboxShell {
    override val input: java.io.OutputStream get() = process.outputStream
    override val output: java.io.InputStream get() = process.inputStream

    override fun resize(cols: Int, rows: Int) {
        if (cols !in 1..1000 || rows !in 1..1000) return
        synchronized(sizeFile) {
            if (process.isAlive) runCatching { sizeFile.writeText("$cols $rows") }
        }
    }

    override fun close() {
        // Android's destroy() signals the process before closing its pipes, but it can
        // still wait on a writer during stream cleanup. Arm the watchdog before calling it.
        reapAsync(process, "ultronpro-terminal-reaper")
        runCatching { process.destroy() }
        runCatching { process.outputStream.close() }
        runCatching { process.inputStream.close() }
    }
}
