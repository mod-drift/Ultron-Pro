package com.wangzan101.ultronpro.cap.sandbox

import com.wangzan101.ultronpro.cap.OutputCollector
import com.wangzan101.ultronpro.core.cap.sandbox.SANDBOX_WORKSPACE_MAX_BYTES
import com.wangzan101.ultronpro.core.net.LocalHosts
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

/** The original result of a single process run; [[timedOut] only means the time limit for the Kotlin side is up. */
internal class ProcOutcome(val exitCode: Int, val output: ByteArray, val droppedBytes: Long, val timedOut: Boolean, val durationMs: Long)

/** Pinpin: Launcher + PRoot command line and environment variables. */
object ProcRunner {
    const val OUTPUT_LIMIT = 1 shl 20
    const val PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    /** When using a proxy, local and LAN addresses remain connected directly as usual (identical to ULTRON-PRO's own connections, see [LocalHosts]). */
    const val NO_PROXY = LocalHosts.NO_PROXY
    /** Explicitly appended environment variable name format (consistent with the env target of the preset). */
    private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    /** Keys filled in by ULTRON-PRO in the basic allowlist cannot be overridden by the parsed environment. */
    private val RESERVED_ENV = setOf(
        "PROOT_LOADER", "PROOT_TMP_DIR", "HOME", "PATH", "LANG", "TMPDIR", "TZ",
        "ULTRONPRO_BRIDGE", "ULTRONPRO_TOKEN", "ULTRONPRO_CONVERSATION", "TERM", "HISTFILE",
        "http_proxy", "https_proxy", "all_proxy", "no_proxy",
        "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY",
    )

    /** User and configuration names that can be added to the sandbox environment: formatted legally and not filled in by ULTRON-PRO itself. */
    fun isAllowedEnvName(name: String): Boolean = ENV_NAME.matches(name) && name !in RESERVED_ENV

    /**
     * [cwd]: Relative paths under `/workspace`, empty string is `/workspace`; [standIns]:[`files/sandbox/proc/`
     * Each bound to /proc/<Name>. /dev only binds devices listed in [ProotDevices] (not the entire /dev, see instructions there).
     * [timeoutSec] is 0 and is not limited; [pty] When set to true, give the command a pseudo-terminal (for user terminals);
     * [ptySizePath] is a small file in the running window that can be resized (the content is "column row", read by ultronrun every 200ms).
     * [maxFileMb] is the maximum number of single files a command can write (RLIMIT_FSIZE), matching the workspace limit in the settings.
     */
    fun argv(
        dirs: SandboxDirs, workspace: File, cwd: String, timeoutSec: Int, network: Boolean, standIns: List<String>, command: List<String>,
        devices: List<String> = ProotDevices.bindArgs(),
        pty: Boolean = false, ptyCols: Int = 80, ptyRows: Int = 24, ptySizePath: File? = null,
        maxFileMb: Long = SANDBOX_WORKSPACE_MAX_BYTES shr 20,
    ): List<String> = buildList {
        add(dirs.lib("libultronrun.so").path)
        if (timeoutSec > 0) addAll(listOf("--timeout", timeoutSec.toString()))
        addAll(listOf("--net", if (network) "on" else "off"))
        addAll(listOf("--max-file-mb", maxFileMb.toString()))
        if (pty) addAll(listOf("--pty", "--pty-cols", ptyCols.toString(), "--pty-rows", ptyRows.toString()))
        if (pty && ptySizePath != null) addAll(listOf("--pty-size", ptySizePath.path))
        add("--")
        add(dirs.lib("libproot.so").path)
        addAll(listOf("--kill-on-exit", "--link2symlink", "-0", "-r", dirs.rootfs.path))
        addAll(devices)
        addAll(listOf("-b", "/proc", "-b", "/sys"))
        for (s in standIns) addAll(listOf("-b", "${File(dirs.procStandIns, s).path}:/proc/$s"))
        // Home directory outside the root file system ([SandboxDirs.ensureHome]); Before removing, don't bind it; just use /root in the root file system as usual
        if (Files.isDirectory(dirs.home.toPath(), LinkOption.NOFOLLOW_LINKS)) addAll(listOf("-b", "${dirs.home.path}:${SandboxPaths.HOME}"))
        addAll(
            listOf(
                "-b", "${workspace.path}:${SandboxPaths.WORKSPACE}",
                "-b", "${dirs.skills.path}:${SandboxPaths.SKILLS}",
                "-b", "${dirs.mcpCache.path}:${SandboxPaths.MCP_CACHE}",
                "-w", if (cwd.isEmpty()) SandboxPaths.WORKSPACE else "${SandboxPaths.WORKSPACE}/$cwd",
            ),
        )
        addAll(command)
    }

    /** Clear the environment first, giving only these things; No ULTRONPRO_BRIDGE / ULTRONPRO_TOKEN when the bridge is closed. [pty] TERM and empty history files for the terminal. */
    fun env(
        dirs: SandboxDirs, bridgeName: String?, token: String?, conversationId: String,
        /** Network proxy for containers; An empty string means it is not used (see NetProxyStore). Calling parties are not allowed to provide empty strings when networked. */
        proxy: String = "",
        pty: Boolean = false,
        /** The explicit environment (stdio secrets enter the process here); Only append, do not overwrite base items; key/value is validated. */
        extra: Map<String, String> = emptyMap(),
    ): Map<String, String> = buildMap {
        put("PROOT_LOADER", dirs.lib("libproot_loader.so").path)
        put("PROOT_TMP_DIR", dirs.tmp.path)
        put("HOME", SandboxPaths.HOME)
        put("PATH", PATH)
        put("LANG", "C.UTF-8")
        put("TMPDIR", "/tmp")
        // Each startup reads the phone's current time zone; Alpine's libc does not read Android's system time zone.
        put("TZ", timezone())
        bridgeName?.let { put("ULTRONPRO_BRIDGE", it) }
        token?.let { put("ULTRONPRO_TOKEN", it) }
        put("ULTRONPRO_CONVERSATION", conversationId)
        if (pty) {
            put("TERM", "xterm-256color")
            // The history of the shell is managed by the app in memory; Do not write commands you have entered (possibly with keys) into rootfs.
            put("HISTFILE", "/dev/null")
        }
        // Proxies are only used for commands inside containers: Common tools recognize these variables (some only recognize uppercase); Local addresses do not use proxies
        if (proxy.isNotBlank()) {
            for (name in listOf("http_proxy", "https_proxy", "all_proxy")) {
                put(name, proxy)
                put(name.uppercase(), proxy)
            }
            put("no_proxy", NO_PROXY)
            put("NO_PROXY", NO_PROXY)
        }
        // The parsed explicit environment is appended only on top of the allowlist and does not override any underlying items; Secret values don't enter argv, nor do I write logs.
        extra.forEach { (name, value) ->
            require(isAllowedEnvName(name)) { "Invalid environment variable name" }
            require(!value.contains('\u0000')) { "Environment values cannot contain NUL" }
            put(name, value)
        }
    }

    /**
     * The phone's time zone is written as ZZ in the sandbox. Region names (such as Asia/Shanghai) are provided as-is, parsed by the runtime's built-in tzdata, preserving historical offsets and daylight saving time;
     * Fixed offsets (like GMT+08:00) cannot be given as-is: the symbol in POSIX's TZ is the opposite of it. On the hour, replace it with a tzdata name like etc/GMT-8,
     * The rest are written in POSIX form `<+0545>-05:45`; Use UTC when the time zone cannot be read.
     */
    internal fun timezone(zone: () -> ZoneId = ZoneId::systemDefault): String {
        val z = runCatching(zone).getOrNull() ?: return "UTC"
        val fixed = z as? ZoneOffset ?: z.id.takeIf { it.startsWith("GMT") || it.startsWith("UT") }?.let { z.normalized() as? ZoneOffset }
        val s = fixed?.totalSeconds ?: return z.id
        if (s == 0) return "UTC"
        if (s % 3600 == 0 && s / 3600 in -12..14) return "Etc/GMT" + (if (s > 0) "-" else "+") + abs(s / 3600)
        val a = abs(s)
        val hm = String.format(Locale.ROOT, "%02d%02d", a / 3600, a / 60 % 60)
        val posix = String.format(Locale.ROOT, "%02d:%02d", a / 3600, a / 60 % 60) +
            (if (a % 60 != 0) String.format(Locale.ROOT, ":%02d", a % 60) else "")
        return if (s > 0) "<+$hm>-$posix" else "<-$hm>$posix"
    }

    /** Read until the stream ends, and the result is shown in [OutputCollector]. */
    internal fun collect(input: InputStream, limit: Int = OUTPUT_LIMIT): Pair<ByteArray, Long> =
        OutputCollector(limit).apply { drain(input) }.snapshot()
}
