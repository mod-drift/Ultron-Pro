package com.wangzan101.ultronpro.core.device.shell

import com.wangzan101.ultronpro.core.device.adb.AdbConnectPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The agreement shared by both parties when the assistant process hands over the binder to ULTRON-PRO: provider's method name and Bundle key, assistant's process name, and startup commands,
 * And the ULTRON-PRO side accepts the checks that were previously required.
 */
object HelperHandoff {
    const val SHELL_UID = 2000
    private const val PER_USER_RANGE = 100_000
    private const val FIRST_APP_UID = 10_000
    private const val LAST_APP_UID = 19_999
    const val METHOD_ATTACH = "attach"
    const val HELPER_CLASS = "com.wangzan101.ultronpro.shell.HelperMain"

    // Assistant → ULTRON-PRO
    const val KEY_NONCE = "nonce"
    const val KEY_BINDER = "binder"
    const val KEY_UID = "uid"
    const val KEY_PID = "pid"
    const val KEY_APK = "apk"
    /** Record of the assistant pulling up the ULTRON-PRO (see [HelperRestoreReport]); If you haven't pulled it, don't bring it. */
    const val KEY_RESTORED_AT = "restoredAt"
    const val KEY_RESTORES = "restores"
    const val KEY_GAVE_UP_AT = "restoreGaveUpAt"

    // ULTRON-PRO → assistant
    const val KEY_ACCEPTED = "accepted"
    const val KEY_NEXT = "next"
    const val KEY_TOKEN = "token"
    const val KEY_REASON = "reason"

    fun authority(packageName: String) = "$packageName.helper"

    /** Assistant process name (app_process's --nice-name); Also used to recognize old assistant instances. */
    fun processName(packageName: String) = "$packageName:helper"

    /**
     * Command executed by adbd's exec: service (adbd runs it with [[[0]]). After one cycle, adbd kills all the processes in the sh process,
     * So the assistant uses setsid to start a new session; sh then `read` and wait until the app receives the handover and closes the stream,
     * This prevents the setsid from quitting before the 'sh' is even activated and the assistant gets killed along with it.
     *
     * Passwords do not enter the command line (processes in the same shell can read /proc/<pid>/cmdline): After the app opens the stream, it writes a line [stdinLine],
     * sh reads the variable, then uses the built-in echo to pipe it to the assistant; The standard input for the assistant is this pipeline, not the ADB stream.
     * [certPin] is the fingerprint of the ULTRON-PRO signature certificate, not a secret, and is placed in the parameters.
     */
    fun command(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "read n; (echo \"\$n\" | CLASSPATH=${quote(apkPath)} setsid app_process /system/bin " +
            "--nice-name=${quote(processName(packageName))} $HELPER_CLASS ${quote(packageName)} $appUid ${quote(certPin)} " +
            ">/dev/null 2>&1 &); read _"

    fun stdinLine(nonce: String): ByteArray = "$nonce\n".toByteArray(Charsets.UTF_8)

    const val ROOT_UID = 0

    /**
     * When the assistant runs as root (uid 0), it needs to be downgraded to shell and start from scratch: Android creates virtual screens and checks the interface "package name belongs to the caller uid"; there is no package under the root name;
     * The ULTRON-PRO handover also only accepts shells. adbd is the assistant for wireless debugging during root mode, and the UserService for Shizuku in root mode both follow this path.
     */
    fun mustDropRoot(uid: Int): Boolean = uid == ROOT_UID

    /**
     * Without going through sh, directly start the assistant's parameters (start a new session, pass the password via standard input as usual, and CLASSPATH is placed into the environment by the caller).
     * If the output is still root, the assistant entry can be downgraded to shell again (see [mustDropRoot]).
     */
    fun helperArgs(packageName: String, appUid: Int, certPin: String): List<String> =
        listOf("setsid", "app_process", "/system/bin", "--nice-name=${processName(packageName)}", HELPER_CLASS, packageName, appUid.toString(), certPin)

    /**
     * When su starts the assistant, the command given to `su 2000 -c` is: first type a line `id -u`, and the app will only write the password when it reaches 2000 (su agrees and switches to shell identity);
     * Afterwards, it is the same as [command] (password input is standard, and the app closes the flow after receiving the handover). If su doesn't agree, not a single line is left, so the password is not written.
     */
    fun rootCommand(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "id -u; " + command(apkPath, packageName, appUid, certPin)

    /** The script file name for "Start with a computer" is placed in the app's external file directory (the computer reads it as a shell via USB debugging). */
    const val USB_SCRIPT = "usb-start.sh"

    /** The external storage of the main user in the shell is also called /sdcard; Commands shown to users use this shorthand form. Other users write according to the actual path. */
    private const val PRIMARY_STORAGE = "/storage/emulated/0/"

    /**
     * The command to run on the computer. [scriptPath] is the actual path of the script on the phone.
     * First, open the local adb port `adb tcpip` (keep it open until the next reboot; when adbd reboots, it will remove the running assistant), wait for adbd to return and start the assistant;
     * After the assistant starts, ULTRON-PRO lets this port recognize its key. Afterwards, when the assistant stops or ULTRON-PRO updates, it can restart itself.
     * `adb tcpip` When returning, adbd often hasn't restarted yet, `wait-for-device` will immediately let pass, and the next line hits "closed": pause for 3 seconds
     * (bash, zsh, and PowerShell all recognize `sleep 3`). `adb tcpip` If it doesn't work, don't stop me: use semicolons to connect, and as usual, start assistants.
     */
    fun usbCommand(scriptPath: String): String =
        "adb tcpip ${AdbConnectPort.TCPIP_PORT}; sleep 3; adb wait-for-device; " + usbScriptCommand(scriptPath)

    /** Only start the assistant and don't touch the local port (use it when the script prompts "run again"). */
    fun usbScriptCommand(scriptPath: String): String =
        "adb shell sh " + (if (scriptPath.startsWith(PRIMARY_STORAGE)) "/sdcard/" + scriptPath.removePrefix(PRIMARY_STORAGE) else scriptPath)

    /**
     * Startup script run via USB debugging on the computer: it runs the same assistant with the same parameters as [command], and the password is changed to [nonce] (written in the script, see [HandoffNonces.usbNonce]).
     * As soon as the adb shell session ends (commands run and disconnect), adbd kills that group of processes: the assistant uses nohup to ignore the hang-up signal, then sets up a new session in the backend subshell
     * (After the subshell exits, it is managed by init), standard output and errors are discarded, and the stream is no longer connected to adb; The script waits a bit longer for the setsid to take effect,
     * If the assistant process is still active, just say "starting"; if it's not (usually due to expired password or ULTRON-PRO not recognizing it), ask the user to open ULTRON-PRO and run it again.
     * Most phones start this way and can continue using the assistant after unplugging the cable; Some systems will stop the assistant when unplugging the cable. In this case, reconnecting the data cable and running this command again will restore it. The script does not guarantee the service will work after unplugging.
     * Only use the commands found in the original Android sh and toybox. If you are not a shell (without running adb): ULTRON-PRO only accepts assistants provided by the shell.
     */
    fun usbScript(apkPath: String, packageName: String, appUid: Int, certPin: String, nonce: String, scriptPath: String): String {
        val name = quote(processName(packageName))
        val again = usbCommand(scriptPath)
        return """
            |#!/system/bin/sh
            |# Written by ULTRON-PRO. Starts ULTRON-PRO's phone helper from a computer: $again
            |if [ "${'$'}(id -u)" != "$SHELL_UID" ]; then
            |  echo "Run this from a computer over USB: $again"
            |  exit 1
            |fi
            |if [ ! -f ${quote(apkPath)} ]; then
            |  echo "ULTRON-PRO was updated or reinstalled. Open ULTRON-PRO once, then run this command again."
            |  exit 1
            |fi
            |n=${quote(nonce)}
            |(echo "${'$'}n" | CLASSPATH=${quote(apkPath)} nohup setsid app_process /system/bin --nice-name=$name $HELPER_CLASS ${quote(packageName)} $appUid ${quote(certPin)} >/dev/null 2>&1 &)
            |sleep 2
            |if pidof $name >/dev/null 2>&1; then
            |  echo "ULTRON-PRO helper starting... Open ULTRON-PRO to confirm phone control is ready."
            |  echo "On most phones it keeps running after you unplug the cable. After a phone restart, or if phone control stopped after unplugging, plug in and run this command again."
            |else
            |  echo "ULTRON-PRO helper did not start. Open ULTRON-PRO once, then run this command again."
            |  exit 1
            |fi
            |""".trimMargin()
    }

    /**
     * When to rewrite the "Start from Computer" script: when the assistant arrives or leaves, and when the password is completely invalidated ([HandoffNonces.resets], such as unpairing);
     * The value issued is whether the assistant is present at this moment. The latter type of assistant might never be present, and if you don't rewrite it, the script will just leave a void password.
     */
    fun usbScriptWrites(helper: Flow<Any?>, resets: Flow<Int>): Flow<Boolean> = combine(helper, resets) { h, _ -> h != null }

    /**
     * The script to write at this moment: the assistant writes [1] without a password connected to ([connected]), and doesn't even ask for the password; Otherwise, write [usbScript] with the new password.
     * [certPin], [[nonce] is only selected when writing scripts with passwords.
     */
    fun usbFile(
        connected: Boolean, apkPath: String, packageName: String, appUid: Int, certPin: () -> String, nonce: () -> String, scriptPath: String,
    ): String =
        if (connected) usbStub(packageName, scriptPath)
        else usbScript(apkPath, packageName, appUid, certPin(), nonce(), scriptPath)

    /** The assistant had already switched to the script Shi had switched: no password, just say one sentence. If the process is missing (for example, if the phone has restarted or ULTRON-PRO hasn't started), please open ULTRON-PRO first. */
    fun usbStub(packageName: String, scriptPath: String): String {
        val name = quote(processName(packageName))
        return """
            |#!/system/bin/sh
            |# Written by ULTRON-PRO. The phone helper is connected, so this file holds no start code.
            |if pidof $name >/dev/null 2>&1; then
            |  echo "ULTRON-PRO helper is already running. Nothing to do."
            |else
            |  echo "ULTRON-PRO helper is not running. Open ULTRON-PRO once, then run this command again: ${usbCommand(scriptPath)}"
            |  exit 1
            |fi
            |""".trimMargin()
    }

    /** SHA-256 fingerprint for signature certificates (DER); When multiple signers are sorted, they are connected with commas. No certificate returned null. */
    fun certPin(certs: List<ByteArray>?): String? {
        if (certs.isNullOrEmpty()) return null
        return certs.map { c -> MessageDigest.getInstance("SHA-256").digest(c).joinToString("") { "%02x".format(it) } }
            .sorted().joinToString(",")
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    enum class CallerClass { Root, Shell, ShellOtherUser, OrdinaryApp, Other }

    /** Only the caller category required for troubleshooting handoffs is retained, without writing the specific UID into the diagnostics. */
    fun callerClass(uid: Int): CallerClass {
        val appId = uid % PER_USER_RANGE
        return when {
            uid == ROOT_UID -> CallerClass.Root
            uid == SHELL_UID -> CallerClass.Shell
            appId == SHELL_UID -> CallerClass.ShellOtherUser
            appId in FIRST_APP_UID..LAST_APP_UID -> CallerClass.OrdinaryApp
            else -> CallerClass.Other
        }
    }

    enum class Reject {
        /** The caller is not a shell (uid 2000). */
        NotShell,
        /** The assistant's self-reported uid/pid does not match the caller seen by Binder. */
        IdMismatch,
        /** The assistant is not running the currently installed APK (ULTRON-PRO updated): exit it and start over. */
        StaleApk,
        NoBinder,
        BadNonce,
        /** The process Binder is in is not the one to hand over. */
        BinderElsewhere,
    }

    /** Inspections that can be done without touching Binder; By returning null. The password is also verified by [HandoffNonces]. */
    fun check(
        callingUid: Int, callingPid: Int, reportedUid: Int, reportedPid: Int,
        helperApk: String?, appApk: String, hasBinder: Boolean,
    ): Reject? = when {
        callingUid != SHELL_UID -> Reject.NotShell
        reportedUid != callingUid || reportedPid != callingPid -> Reject.IdMismatch
        helperApk != appApk -> Reject.StaleApk
        !hasBinder -> Reject.NoBinder
        else -> null
    }
}

/** Handover refusal of the current initiation attempt; The reason why the previous one is no longer shown after a new start, successful handover, or unpairing. */
class HandoffDiagnostics {
    @Volatile var lastRejection: String? = null
        private set

    @Synchronized fun launchStarted() { lastRejection = null }

    @Synchronized fun clear() { lastRejection = null }

    @Synchronized fun reject(why: HelperHandoff.Reject, callingUid: Int) {
        lastRejection = if (why == HelperHandoff.Reject.NotShell) {
            "${why.name}(caller=${HelperHandoff.callerClass(callingUid).name})"
        } else why.name
    }
}

/**
 * Several persistent passwords: [resume] for the next handover to the running assistant, [launch] for the new assistant who just started adbd,
 * [launchAt] is the issuance time of [launch] (in milliseconds since startup); [usb] Written in the script for 'Boot from Computer',
 * [usbAt] is its issuance time (milliseconds on the wall clock: scripts can still be used after reboot).
 */
data class NonceSlots(
    val resume: String? = null, val launch: String? = null, val launchAt: Long = 0,
    val usb: String? = null, val usbAt: Long = 0,
)

interface NonceStore {
    fun load(): NonceSlots
    fun save(slots: NonceSlots)
}

/**
 * ULTRON-PRO generates a one-time valid interchange order. If any one is used, several are invalidated and replaced with a new [NonceSlots.resume] to the accepted assistant;
 * It is saved so that after the ULTRON-PRO process is killed, the surviving assistant can recognize the new process when handing it over again.
 * [clock] Measure the duration of the startup password (since startup), [wallClock] measure the validity of the "Start with Computer" password.
 */
class HandoffNonces(
    private val store: NonceStore,
    private val clock: () -> Long,
    private val wallClock: () -> Long = clock,
    private val random: () -> String = ::randomNonce,
) {
    @Synchronized
    fun issueLaunch(): String = random().also { store.save(store.load().copy(launch = it, launchAt = clock())) }

    /**
     * Write the password for the "Start with Computer" script. Keep using the one you have (it's still more than half valid), so you don't get replaced while the computer is running scripts;
     * Otherwise, get another one. Like other passwords, they are invalid after one use (see [accept]).
     */
    @Synchronized
    fun usbNonce(): String {
        val s = store.load()
        val age = wallClock() - s.usbAt
        if (s.usb != null && age in 0..USB_TTL_MS / 2) return s.usb
        return random().also { store.save(s.copy(usb = it, usbAt = wallClock())) }
    }

    @Synchronized
    fun matches(nonce: String?): Boolean {
        if (nonce == null) return false
        val s = store.load()
        val age = clock() - s.launchAt
        // The activation password is only valid during the handover waiting period; Unused ones expire and become void
        val launch = s.launch?.takeIf { age in 0..LAUNCH_TTL_MS }
        // The password in the script is for users to plug in and run commands, which are longer; Expired or clock reversal is not accepted
        val usb = s.usb?.takeIf { wallClock() - s.usbAt in 0..USB_TTL_MS }
        return same(nonce, s.resume) or same(nonce, launch) or same(nonce, usb)
    }

    /** If the password is paired, use it and return the new password; if not, return null. */
    @Synchronized
    fun accept(nonce: String?): String? {
        if (!matches(nonce)) return null
        return random().also { store.save(NonceSlots(resume = it)) }
    }

    private val _resets = MutableStateFlow(0)
    /** Number of times the password was completely invalidated ([clear]): If it changes, it means the password you wrote (like the one in the script) can no longer be used. */
    val resets: StateFlow<Int> = _resets.asStateFlow()

    @Synchronized
    fun clear() {
        store.save(NonceSlots())
        _resets.value++
    }

    private fun same(a: String, b: String?) =
        b != null && MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        /** Covers the total time the app spent running streams for handover, and the engine waiting for another round of handover. */
        const val LAUNCH_TTL_MS = 30_000L
        /**
         * Duration of the "Start with Computer" password: After the script is written, the user may wait a while before plugging in to run the command (or restart and then run it again).
         * Every time ULTRON-PRO opens, the assistant is not visible, or the boot page opens, the script is rewritten, and the script is replaced halfway through.
         */
        const val USB_TTL_MS = 24 * 60 * 60_000L
        private val rng = SecureRandom()
        fun randomNonce(): String = ByteArray(32).also(rng::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
