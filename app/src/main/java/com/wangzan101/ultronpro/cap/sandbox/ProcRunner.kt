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

/** The original result of a process run; [timedOut] only means that the time limit on the Kotlin side has expired. */
internal class ProcOutcome(val exitCode: Int, val output: ByteArray, val droppedBytes: Long, val timedOut: Boolean, val durationMs: Long)

/** The command line and environment variables of the launcher + PRoot. */
object ProcRunner {
    const val OUTPUT_LIMIT = 1 shl 20
    const val PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    /** The current local and local area network addresses (as well as the ULTRON-PRO's own connections, see [LocalHosts]) are used. */
    const val NO_PROXY = LocalHosts.NO_PROXY
    /** The format of explicitly appended environment variable names (consistent with the env target of preset). */
    private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    /** The keys filled in by ULTRON-PRO itself in the basic allowlist must not be overwritten by the parsed environment. */
    private val RESERVED_ENV = setOf(
        "PROOT_LOADER", "PROOT_TMP_DIR", "HOME", "PATH", "LANG", "TMPDIR", "TZ",
        "ULTRONPRO_BRIDGE", "ULTRONPRO_TOKEN", "ULTRONPRO_CONVERSATION", "TERM", "HISTFILE",
        "http_proxy", "https_proxy", "all_proxy", "no_proxy",
        "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY",
    )

    /** User and configuration names that can be added to the sandbox environment: the format is legal and not those filled in by ULTRON-PRO itself. */
    fun isAllowedEnvName(name: String): Boolean = ENV_NAME.matches(name) && name !in RESERVED_ENV

    /**
     * [cwd]: Relative path under `/workspace`, empty string is `/workspace`; [standIns]: Stand-in file name in `files/sandbox/proc/`,
     * Tie them up. /proc/<Name>。/dev Tie it up. [ProotDevices] Listed Devices(Not the whole thing. /dev,See the instructions there.)。
     * When [timeoutSec] is 0, there is no time limit; when [pty] is true, a pseudo terminal is given to the command (for user terminals);
     * [ptySizePath] is a small file (content " rows " , ultronrun read every 200 ms) that can be resized from the window.
     * [maxFileMb] is the upper limit of a single file that the command can write (RLIMIT_FSIZE), which is consistent with the upper limit of the workspace in the settings.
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
        // Home directory outside the root file system ([SandboxDirs.ensureHome]); unlaced before moving; used as used in the root file system /root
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

    /** Clear the environment first and only give these; ULTRONPRO_BRIDGE / ULTRONPRO_TOKEN will not be given when the bridge is not open. [pty] TERM and empty history files for terminal use. */
    fun env(
        dirs: SandboxDirs, bridgeName: String?, token: String?, conversationId: String,
        /** The network proxy of the container; an empty string means not using it (see NetProxyStore). The caller is not allowed to give an empty string when connected to the Internet. */
        proxy: String = "",
        pty: Boolean = false,
        /** Explicit environment parsed (stdio secret is processed here); only appended, not overwritten basic items, key/value verified. */
        extra: Map<String, String> = emptyMap(),
    ): Map<String, String> = buildMap {
        put("PROOT_LOADER", dirs.lib("libproot_loader.so").path)
        put("PROOT_TMP_DIR", dirs.tmp.path)
        put("HOME", SandboxPaths.HOME)
        put("PATH", PATH)
        put("LANG", "C.UTF-8")
        put("TMPDIR", "/tmp")
        // Read the current time zone of the mobile phone every time it is activated; the Alpine libc does not read the system time zone of Android.
        put("TZ", timezone())
        bridgeName?.let { put("ULTRONPRO_BRIDGE", it) }
        token?.let { put("ULTRONPRO_TOKEN", it) }
        put("ULTRONPRO_CONVERSATION", conversationId)
        if (pty) {
            put("TERM", "xterm-256color")
            // The history of the shell is managed by the App in memory; do not write the entered commands (which may have keys) into rootfs.
            put("HISTFILE", "/dev/null")
        }
        // The proxy is only used for commands in the container: common tools recognize these variables (some only recognize uppercase letters); the local address does not go through the proxy
        if (proxy.isNotBlank()) {
            for (name in listOf("http_proxy", "https_proxy", "all_proxy")) {
                put(name, proxy)
                put(name.uppercase(), proxy)
            }
            put("no_proxy", NO_PROXY)
            put("NO_PROXY", NO_PROXY)
        }
        // The parsing of the visible environment is only added to allowlist without covering any foundation; secret values are not argv and no logs are written.
        extra.forEach { (name, value) ->
            require(isAllowedEnvName(name)) { "Invalid environment variable name" }
            require(!value.contains('\u0000')) { "Environment values cannot contain NUL" }
            put(name, value)
        }
    }

    /**
     * The mobile time zone is written as TZ in the sandbox. The region name (such as Asia/Shanghai) is given as it is, parsed by the tzdata that comes with the running environment, and historical offsets and daylight saving time are retained;
     * Fixed offsets (GMT+08:00, etc.) cannot be given the same symbol as: POSIX TZ. The whole point is replaced by a name of Etc/GMT-8, such as tzdata,
     * The rest is written in POSIX format `<+0545>-05:45`; when the time zone cannot be read, UTC is used.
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

    /** Read the end of the stream, and see the result in [OutputCollector]. */
    internal fun collect(input: InputStream, limit: Int = OUTPUT_LIMIT): Pair<ByteArray, Long> =
        OutputCollector(limit).apply { drain(input) }.snapshot()
}
