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
/** When PRoot fails to run the command (loader/exec fails), the exit code left by the launcher: the command's own 255 is indistinguishable from it, so it can only be judged as "no output." */
private const val EXIT_START_FAILED = 255
/** The launcher has its own time limit; Kotlin waited so long and still hadn't finished and was forced to kill him. */
private const val FALLBACK_GRACE_MS = 10_000L
private const val DESTROY_GRACE_MS = 3_000L
private const val READER_GRACE_MS = 2_000L
private const val TIMEOUT_SLACK_MS = 500L
private const val SIZE_CACHE_MS = 60_000L
internal val FALLBACK_DNS = listOf("1.1.1.1", "8.8.8.8")
private const val TAG = "AndroidSandbox"
internal const val SHARE_MAX_FILES = 20
internal const val SHARE_MAX_BYTES = 500L shl 20
/** Minimum remaining space required before opening the user terminal (consistent with run_command). */
private const val MIN_FREE_BYTES = 500L shl 20

/**
 * Export quota for one task (one Android Sandbox), share_file shared with `ultronpro share`.
 * Reserve file size before copying, settle based on actual bytes after copying; Export failure does not count toward the quota.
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
 * Dedicated threads that start sandbox processes, which remain throughout the process's lifetime. The launcher is set to PR_SET_PDEATHSIG,
 * It follows forking the thread that produces it: when the thread pool recycles an idle thread, the command initiated by that thread is treated as "ULTRON-PRO dead" and killed.
 * The coroutine scheduler passes an exception from start() back to the caller, so the thread itself does not exit due to the exception.
 */
private val launcherThread = Executors.newSingleThreadExecutor { r -> Thread(r, "ultronpro-sandbox-launcher").apply { isDaemon = true } }
    .asCoroutineDispatcher()

/** Android implementation of [SandboxPort]: Launcher + PRoot run commands, file operations directly read and write the host directory. */
class AndroidSandbox internal constructor(
    private val dirs: SandboxDirs,
    private val currentStatus: () -> SandboxStatus,
    private val dnsServers: () -> List<String>,
    /** Initiate one bridge session per run; There is no Android socket in the JVM test, so false is passed. */
    private val bridges: Boolean = false,
    private val version: String = "",
    /** Save to "Download/ULTRON-PRO" :(Files verified at checkpoints, save name) → Export files; Cannot export when empty. */
    private val exporter: (suspend (GatedFile, String) -> SharedFile)? = null,
    /** Put into the conversation: (Files verified at checkpoints, save name) → Files in the conversation; When empty (no dialogue), files must be saved to "Download/ULTRON-PRO". */
    private val keeper: (suspend (GatedFile, String) -> SharedFile)? = null,
    /** After successful export, notify the task (file card). */
    private val onShared: (SharedFile) -> Unit = {},
    /** Preparations made before each run (verifying the skill catalog into the packaged version). */
    private val sync: suspend () -> Unit = {},
    /** Skill scripts packaged with the app (relative paths → content in the skill directory); The list and script are based on it. */
    private val skillFiles: () -> Map<String, ByteArray> = { emptyMap() },
    /** Start (or get ongoing) runtime environment preparation; No need to prepare for null. */
    private val startPreparing: () -> Job? = { null },
    /** User network settings; If not provided, it is in a ready state. */
    private val allowNetwork: (() -> Boolean)? = null,
    /** Network Proxy (Settings › Network Proxy, see [NetProxyStore]); empty strings are not used. Only in commands that allow networking. */
    private val proxy: () -> String = { "" },
    /** Bridge client within the APK; Existing runtime environments should also be updated with the APK. */
    private val clientScript: () -> ByteArray? = { null },
    override val folderFiles: com.wangzan101.ultronpro.core.cap.sandbox.FolderFiles? = null,
    /** Maximum occupancy per workspace (Settings › Task Run › Single workspace limit); The single file that the command can write is also counted accordingly. Instant retrieval per run. */
    private val workspaceMax: () -> Long = { SANDBOX_WORKSPACE_MAX_BYTES },
    /** Commands in this workspace all come with environment variables (project-level, see [com.wangzan101.ultronpro.chat.ProjectEnvStore]); Only enter the sandbox through the process environment. */
    private val workspaceEnv: (workspace: String) -> Map<String, String> = { emptyMap() },
) : SandboxPort {
    override val tree get() = dirs.tree

    /** [keeper] Place the file handed to the user into the conversation where the task is located; If not available, save to "Download/ULTRON-PRO". */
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

    /** Launcher RLIMIT_FSIZE (single file limit, MB); Consistent with workspace limits, a single file can fill the entire workspace at most. */
    private fun maxFileMb(): Long = (workspaceMaxBytes() shr 20).coerceIn(1L, 1_048_576L)

    private val quota = ShareQuota()

    private class SizeEntry(val bytes: Long, val at: Long)
    private val sizes = ConcurrentHashMap<String, SizeEntry>()

    private fun dir(workspace: String): File = dirs.workspace(WorkspaceKey.parse(workspace))

    /** Environment variables built into the workspace; If you can't read it, don't bring it or block commands. */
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
        // The cwd provided by the caller must be checked again: it must be normalized and still in the workspace
        val rel = cwd?.takeIf { it.isNotEmpty() }?.let { c ->
            val n = SandboxPaths.normalize(c)?.takeIf(SandboxPaths::isWritable)
                ?: throw SandboxError("path_outside_workspace", "cwd must be a directory inside /workspace.", recoverable = true)
            n.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        }.orEmpty()
        // Skill scripts are not synchronized and cannot be blocked. Command: If the script fails, run_bundled_script will report as is
        prepare()
        val timeoutSec = ((timeoutMs + 999) / 1000).coerceIn(1, 3600).toInt()
        // From directory creation to command end, everything is in the license: commands are written to the workspace, and reset only after it finishes before deleting
        val o = tree.shared {
            val ws = withContext(Dispatchers.IO) {
                dir(workspace).also {
                    dirs.ensureBindSources(it)
                    syncClientScript()
                    // If cwd does not exist in the workspace, create it (segment by segment, without following links); If you can't build it, don't build it; let PRoot report errors on its own
                    rel.takeIf { c -> c.isNotEmpty() }?.let { c -> runCatching { files.mkdirs(it, c) } }
                    if (network) writeResolvConf()
                }
            }
            val cmd = ProcRunner.argv(dirs, ws, rel, timeoutSec, network, standIns(), argv, maxFileMb = maxFileMb())
            // When the command ends (including timeout, kill, cancellation), the bridge is closed: old names and tokens are no longer usable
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
     * Start the persistent stdio process in the sandbox. Just like with a one-time command, first prepare the runtime environment, create a workspace, and write resolv.conf; Mobile toolbridges are not provided
     * (The stdio server only takes its own stdin/stdout).
     *
     * During process survival, it holds the tree's lease ([SandboxTree.lease]), not a regular shared: must be exclusive (root file system, reset, workspace clear).
     * Immediately stop the process and revoke permissions, so the server running in a task won't block it for an hour; Later, calling this process again will report the connection being lost.
     * From directory creation to startup, take a short shared file again. For exclusive files, wait until it finishes before deleting. After startup, check again to see if it has been reclaimed.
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
                // When retracting between getting the lease and registering the process, onRevoke didn't see it: here is a temporary stop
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
     * User-opened terminal: Create a pseudo-terminal `/bin/sh` in [workspace]. Same set of launchers as one-time commands,
     * The same workspace, the same networked state; No phone bridge connected, no time limit, terminated by the user or retracted by the tree lock.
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

    // Workspace directories are not created here: the gateway's new/write path will create the root directory itself (the caller holds a SandboxTree license at that time), but read and lookup paths are not created
    override fun hostRoot(workspace: String, normalized: String, forWrite: Boolean): Pair<File, String>? = when {
        SandboxPaths.isWritable(normalized) -> dir(workspace) to normalized.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        forWrite -> null
        else -> dirs.skills to normalized.removePrefix(SandboxPaths.SKILLS).trimStart('/')
    }

    fun uploadCheck(key: WorkspaceKey, sandboxPath: String): WorkspacePathCheck = uploadCheck(key.wire, sandboxPath)

    /** web_upload Path Check: Only accepts ordinary files in this workspace that pass the threshold; Skill catalogs and outside the work area are considered crossing the line. */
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
     * [file] Has been checked by ShareRules by workspace; When exporting, open once through the gate (the root directory is the workspace it belongs to), and the amount is calculated according to the size on the handle.
     * Copy also read from this handle. Unexpected errors are only credited to ULTRON-PRO; only the error code and a sentence are handed over, without the ULTRON-PRO private path.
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

    /** The workspace directory where the file is located (the first level under work/) and the relative path within the workspace; Not null in any workspace. */
    private fun workspaceOf(file: File): Pair<File, String>? {
        val work = dirs.work.canonicalFile
        val rel = file.canonicalFile.toRelativeString(work).takeIf { !it.startsWith("..") && it.isNotEmpty() && !File(it).isAbsolute } ?: return null
        val first = rel.substringBefore(File.separatorChar)
        return if (first == rel) null else File(work, first) to rel.substringAfter(File.separatorChar).replace(File.separatorChar, '/')
    }

    override fun freeBytes(): Long = dirs.root.takeIf { it.exists() }?.usableSpace ?: dirs.root.parentFile?.usableSpace ?: 0L

    fun workspaceBytes(key: WorkspaceKey): Long = workspaceBytes(key.wire)

    /**
     * Can this workspace still hold [incoming] bytes: The phone should at least keep [Attachments.MIN_FREE], and the workspace must not exceed the current level ([workspaceMaxBytes]).
     * Channel images and files sent from computers are judged by this platform; The size of each file is managed by its respective quota.
     */
    fun hasRoom(key: WorkspaceKey, incoming: Long = 0): Boolean =
        freeBytes() - incoming >= Attachments.MIN_FREE && workspaceBytes(key) + incoming <= workspaceMaxBytes()

    /** Accumulate without following links; Cache for one minute; this workspace will expire after running the command. */
    override fun workspaceBytes(workspace: String): Long {
        val ws = dir(workspace)
        val cacheKey = ws.name
        val now = System.currentTimeMillis()
        sizes[cacheKey]?.takeIf { now - it.at < SIZE_CACHE_MS }?.let { return it.bytes }
        val bytes = treeBytes(ws.toPath())
        sizes[cacheKey] = SizeEntry(bytes, now)
        return bytes
    }

    /** Create a new post in .ultronpro/ via the gateway (without overwriting existing ones); .ultronpro is replaced with a link, etc., thrown out without writing anything. */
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

    /** Read the checklist bundled with the app: the command in the sandbox can be changed, but you can't trust it. */
    override fun scriptManifest(skillPath: String): List<ScriptEntry> {
        val bytes = skillFiles()["$skillPath/scripts/manifest.json"] ?: return emptyList()
        return ScriptManifest.parse(bytes.toString(Charsets.UTF_8))
    }

    override suspend fun prepare() {
        try { sync() } catch (e: CancellationException) { throw e } catch (e: Exception) { UltronProLog.w(TAG, "skill sync failed", e) }
    }

    private val bundledClient: ByteArray? by lazy(clientScript)

    /** The installed root file system version may not have changed, but the bridge client in the APK has been updated. */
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

    /** `ultronpro share` follows the same path rules as share_file. */
    private fun bridgeFor(workspace: String, network: Boolean, onProgress: (String) -> Unit, phone: PhoneCommandHandler?): SandboxBridge {
        return SandboxBridge(
        onProgress = onProgress,
        onShare = { path, name ->
            val (f, n) = withContext(Dispatchers.IO) { ShareRules.check(this@AndroidSandbox, workspace, path, name) }
            // `ultronpro share` Still save to "Download/ULTRON-PRO" (scripts and skills are written here)
            share(f, n, download = true)
        },
        info = {
            buildJsonObject { put("version", version); put("network", network); put("workspace", SandboxPaths.WORKSPACE) }
        },
        onPhone = phone?.let { handler -> { tool, args -> handler.call(tool, args) } },
        )
    }

    /**
     * The initiator's timeout exit code is 124, but commands may also exit with 124 without marking it separately.
     * So only 124 that has reached the full time limit (leaving [TIMEOUT_SLACK_MS] margin) counts as timeout; Exit code for the calculated command with 124 in advance.
     */
    internal fun launcherTimedOut(exitCode: Int, durationMs: Long, timeoutSec: Int): Boolean =
        exitCode == EXIT_TIMEOUT && durationMs >= timeoutSec * 1000L - TIMEOUT_SLACK_MS

    /**
     * The launcher relays PRoot's 255 as is and outputs no line: PRoot fails to run the command (loader/exec fails) and then reverts.
     * Not the command itself exit 255 (the kind that outputs or at least runs simple commands like [[[0]]). When the command truly exits 255 and no output
     * It will also be considered a failed startup, but that is closer to the truth and better to remedy than reporting the failure as "Command Exit Code 255."
     */
    internal fun launcherFailedToStart(exitCode: Int, output: String): Boolean =
        exitCode == EXIT_START_FAILED && output.isBlank()

    private fun standIns(): List<String> = dirs.procStandIns.list()?.sorted().orEmpty()

    /** When connecting to the network, write the current network's DNS into the root file system: replace the entire copy at the gateway (commands in the root file system can be changed; the original link is just replaced). */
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
         * Start () on the dedicated thread, and end on the IO thread: read output (up to 1 MB), etc. If it still doesn't end at [limitMs], then kill aggressively.
         * When canceling a coroutine, first SIGTERM (after the initiator receives it, it clears the entire process tree), and after [DESTROY_GRACE_MS], it still processes SIGKILL.
         */
        internal suspend fun launch(
            cmd: List<String>, env: Map<String, String>, limitMs: Long,
            start: (ProcessBuilder) -> Process = ProcessBuilder::start,
        ): ProcOutcome {
            val begin = System.nanoTime()
            // The startup itself cannot be canceled. withContext discards the result if canceled when returning the result to the original coroutine,
            // So the process is recorded in blocks: even if you lose the result, you know who to kill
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
            // Read output with a regular thread: blocked reads cannot be canceled; placing them in a coroutine will keep canceling waiting continuously
            val collector = OutputCollector(ProcRunner.OUTPUT_LIMIT)
            val reader = thread(isDaemon = true, name = "ultronpro-sandbox-output") { runCatching { p.inputStream.use(collector::drain) } }
            try {
                // Cancelled during startup: thrown here, the catch below kills the newly started process
                currentCoroutineContext().ensureActive()
                p.outputStream.close()
                val finished = runInterruptible(Dispatchers.IO) { p.waitFor(limitMs, TimeUnit.MILLISECONDS) }
                if (!finished) p.destroyForcibly()
                val code = runInterruptible(Dispatchers.IO) { p.waitFor() }
                // Under normal circumstances, before the initiator exits, the entire process tree is cleared, and the pipeline is closed; If there are still descendants occupying the pipeline, don't wait indefinitely
                runInterruptible(Dispatchers.IO) { reader.join(READER_GRACE_MS) }
                // And the descendants occupy the pipeline: shut down our end, and the read thread ends
                if (reader.isAlive) runCatching { p.inputStream.close() }
                val (bytes, dropped) = collector.snapshot()
                return ProcOutcome(code, bytes, dropped, !finished, (System.nanoTime() - begin) / 1_000_000)
            } catch (e: CancellationException) {
                abandon(p)
                throw e
            }
        }

        /** First, SIGTERM (after the initiator receives it, it clears the entire process tree), [DESTROY_GRACE_MS], and then continues to execute SIGKILL. */
        private fun abandon(p: Process) {
            p.destroy()
            reapAsync(p, "ultronpro-sandbox-reaper")
        }
    }
}

/** Sandbox process's ProcessBuilder: environment variables only use [env] (does not inherit ULTRON-PRO); [mergeStderr] is a standard error when true, parallel standard output. */
private fun sandboxProcess(cmd: List<String>, env: Map<String, String>, mergeStderr: Boolean): ProcessBuilder =
    ProcessBuilder(cmd).redirectErrorStream(mergeStderr).apply {
        environment().clear()
        environment().putAll(env)
    }

/**
 * Start a new daemon thread [name] as a backup: [[DESTROY_GRACE_MS] and before [p] has not quit, SIGKILL, then (regardless of success or failure) set [after].
 * No SIGTERM: the caller decides the order (the terminal must be backed before destroying).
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

/** First, SIGTERM initiator (it will clear the entire process tree), and if you don't exit inside [DESTROY_GRACE_MS], SIGKILL is executed; Blocking until the process is gone. */
private fun stopNow(p: Process) {
    runCatching { p.outputStream.close() }
    p.destroy()
    if (!p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)) {
        p.destroyForcibly()
        p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)
    }
}

/** [AndroidSandbox.openProcess] persistent process: When shutting down, first use the SIGTERM launcher (which clears the entire process tree), then backend SIGKILL and return the lease. */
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
        // Only return the lease after the process tree is completely removed: processes still writing workspaces should not run into resets (resets will be recalled first, then the process will stop itself, no need to wait here).
        reapAsync(process, "ultronpro-sandbox-stdio-reaper") { lease.close() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
    }
}

/** When closing, first run the SIGTERM launcher, then use SIGKILL as a backup. Wait for the thread to return the lease after the process exits. */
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
