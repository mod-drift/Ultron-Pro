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
 * Agreement shared by both parties when the assistant process hands over Binder to ULTRON-PRO: provider method name and Bundle key, assistant process name, startup command,
 * and inspection before retracting one side of the ULTRON-PRO.
 */
object HelperHandoff {
    const val SHELL_UID = 2000
    private const val PER_USER_RANGE = 100_000
    private const val FIRST_APP_UID = 10_000
    private const val LAST_APP_UID = 19_999
    const val METHOD_ATTACH = "attach"
    const val HELPER_CLASS = "com.wangzan101.ultronpro.shell.HelperMain"

    // Assistant, Zoom, ULTRON-PRO
    const val KEY_NONCE = "nonce"
    const val KEY_BINDER = "binder"
    const val KEY_UID = "uid"
    const val KEY_PID = "pid"
    const val KEY_APK = "apk"
    /** The record of the assistant pulling up ULTRON-PRO (see [HelperRestoreReport]); it will not be included if it is not pulled up. */
    const val KEY_RESTORED_AT = "restoredAt"
    const val KEY_RESTORES = "restores"
    const val KEY_GAVE_UP_AT = "restoreGaveUpAt"

    // ULTRON-PRO → Assistant
    const val KEY_ACCEPTED = "accepted"
    const val KEY_NEXT = "next"
    const val KEY_TOKEN = "token"
    const val KEY_REASON = "reason"

    fun authority(packageName: String) = "$packageName.helper"

    /** The process name of the assistant (--nice-name of app_process); also used to identify old assistant instances. */
    fun processName(packageName: String) = "$packageName:helper"

    /**
     * The adbd has been ordered by the exec: service (adbd runs it with `sh -c`). The first turn, adbd kills all the sh processes
     * So the assistant uses setsid to start a new session; sh and `read` wait until the App receives the handover and closes the stream.
     * To prevent sh from exiting before setsid takes effect, and the assistant to be killed simultaneously.
     *
     * The password does not enter the command line (the same shell process can read /proc/<pid>/cmdline): App writes a line [stdinLine] after opening the stream,
     * sh reads the variable, and then uses the built-in echo to pass it to the assistant through the pipe; the standard input of the assistant is this pipe, not the adb stream.
     * [certPin] is the fingerprint of the ULTRON-PRO signature certificate. It is not a secret and is placed in the parameters.
     */
    fun command(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "read n; (echo \"\$n\" | CLASSPATH=${quote(apkPath)} setsid app_process /system/bin " +
            "--nice-name=${quote(processName(packageName))} $HELPER_CLASS ${quote(packageName)} $appUid ${quote(certPin)} " +
            ">/dev/null 2>&1 &); read _"

    fun stdinLine(nonce: String): ByteArray = "$nonce\n".toByteArray(Charsets.UTF_8)

    const val ROOT_UID = 0

    /**
     * The assistant, running on root (uid 0), is to be reduced to shell, and then: "Paper name belongs to the caller uid" with no root under it;
     * ULTRON-PRO is only used for shell. adbd is the helper who debugged wirelessly during root, and root mode for Shizuku is followed by this.
     */
    fun mustDropRoot(uid: Int): Boolean = uid == ROOT_UID

    /**
     * Directly start the parameters of the assistant without going through sh (start a new session, the password is still passed through the standard input line, and the CLASSPATH is put into the environment by the caller).
     * If the user is still root, the assistant entrance will drop to shell again (see [mustDropRoot]).
     */
    fun helperArgs(packageName: String, appUid: Int, certPin: String): List<String> =
        listOf("setsid", "app_process", "/system/bin", "--nice-name=${processName(packageName)}", HELPER_CLASS, packageName, appUid.toString(), certPin)

    /**
     * The command given to `su 2000 -c` when su starts the assistant: type a line `id -u` first, and the App will write the password after reading 2000 (su agrees and switches to the shell identity);
     * After that, it is the same as [command] (the password goes to standard input, and the App shuts down the stream after receiving the transfer). When su does not agree, there is no line, and the password is not written.
     */
    fun rootCommand(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "id -u; " + command(apkPath, packageName, appUid, certPin)

    /** The name of the script file "Putting it on a computer" is placed in the external file directory of App (computer debugging it as shell). */
    const val USB_SCRIPT = "usb-start.sh"

    /** External storage of the main user shell Lee also called /sdcard;This short text is used for commands that are shown to users. Other users follow the actual path. */
    private const val PRIMARY_STORAGE = "/storage/emulated/0/"

    /**
     * The command to be run on the computer. [scriptPath] is the actual path of the script on the phone.
     * First use `adb tcpip` to open the local adb port (it will remain open until the next restart. When adbd restarts, it will take away the running assistant), and then wait for adbd to come back and start the assistant again;
     * After the assistant gets up, ULTRON-PRO lets this port recognize its own key. After that, if the assistant stops and ULTRON-PRO is updated, it can start again by itself.
     * adbd is often not restarted when `adb tcpip` returns, and `wait-for-device` will be released and the next closed will be hit: stop 3 in seconds
     * `adb tcpip` either.
     */
    fun usbCommand(scriptPath: String): String =
        "adb tcpip ${AdbConnectPort.TCPIP_PORT}; sleep 3; adb wait-for-device; " + usbScriptCommand(scriptPath)

    /** The part that only helps, does not move the machine's port (and is used when sending a script to run again). */
    fun usbScriptCommand(scriptPath: String): String =
        "adb shell sh " + (if (scriptPath.startsWith(PRIMARY_STORAGE)) "/sdcard/" + scriptPath.removePrefix(PRIMARY_STORAGE) else scriptPath)

    /**
     * The startup script run by the computer through USB debugging: starts with the same assistant and the same parameters as [command], and the password is changed to [nonce] (written in the script, see [HandoffNonces.usbNonce]).
     * As soon as the adb shell session ends (the command is run and the connection is unplugged), adbd kills its group of processes: the assistant uses nohup to ignore the hang-up signal, and then uses setsid to start a new session and put it in a sub-shell in the background.
     * (After the sub-shell exits, it is managed by init), the standard output and error are lost, and are no longer connected to the adb stream; the script waits for a while for setsid to take effect,
     * Seeing that the assistant process is still saying "starting" and not (mostly expired passwords or ULTRON-PRO is not) ask users to open ULTRON-PRO and run again.
     * Most mobile phones can continue to use the assistant after unplugging it after starting the assistant in this way; some systems will stop the assistant when unplugging the cable. At this time, plug the data cable back and run this command again to restore it. The script does not guarantee that it will be able to be used after unplugging the cable.
     * Only the commands in the Anjo original sh and toybox. Not when shell identity (not running through adb) is available: ULTRON-PRO only receives help from shell.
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
     * When did the "Cutting with Computer" scripts be rewritten: when the assistant came or left, and when the password was invalidated ([HandoffNonces.resets], e.g., decorated)?
     * The value is that the assistant is not present at this moment. The latter may not be present, but instead of rewriting it, the password is to be invalidated.
     */
    fun usbScriptWrites(helper: Flow<Any?>, resets: Flow<Int>): Flow<Boolean> = combine(helper, resets) { h, _ -> h != null }

    /**
     * The script to be written at this moment: If the assistant is connected ([connected]), write [usbStub] without a password, and do not ask for a password; otherwise, write [usbScript] with a new password.
     * [certPin], [nonce] are only taken when writing a script with a password.
     */
    fun usbFile(
        connected: Boolean, apkPath: String, packageName: String, appUid: Int, certPin: () -> String, nonce: () -> String, scriptPath: String,
    ): String =
        if (connected) usbStub(packageName, scriptPath)
        else usbScript(apkPath, packageName, appUid, certPin(), nonce(), scriptPath)

    /** The script to be replaced when the assistant is connected: no password, just say one sentence. If the process is no longer there (for example, the phone has been restarted and ULTRON-PRO has not been opened yet), please ask the user to open ULTRON-PRO first. */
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

    /** SHA-256 fingerprint of the signing certificate (DER); when there are multiple signers, sort them and connect them with commas. Returns null if there is no certificate. */
    fun certPin(certs: List<ByteArray>?): String? {
        if (certs.isNullOrEmpty()) return null
        return certs.map { c -> MessageDigest.getInstance("SHA-256").digest(c).joinToString("") { "%02x".format(it) } }
            .sorted().joinToString(",")
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    enum class CallerClass { Root, Shell, ShellOtherUser, OrdinaryApp, Other }

    /** Only retain the caller category required for troubleshooting handover, and do not write the specific UID into the diagnosis. */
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
        /** The caller is not a shell(uid 2000). */
        NotShell,
        /** The uid/pid reported by the assistant does not match the caller seen by Binder. */
        IdMismatch,
        /** The assistant is not running the currently installed APK (updated by ULTRON-PRO): let it exit and start a new one. */
        StaleApk,
        NoBinder,
        BadNonce,
        /** The process in which Binder is located is not the one that is here to hand over. */
        BinderElsewhere,
    }

    /** Check that can be done without touching the Binder; by returning null. Passwords are also checked by [HandoffNonces]. */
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

/** Handover rejection for the current startup attempt; the last reason will no longer be displayed after a new startup, successful handover, or unpairing. */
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
 * Several persistent passwords: [resume] is used for the next handover of the running assistant, [launch] is used for the new assistant who has just started from adbd,
 * [launchAt] is the time of issue for [launch] (ms since the start of the engine); [usb] is written in the "Cutting with a Computer" script, and the number of times the [launch] is issued is not the same as the time the [launch] is issued
 * [usbAt] is its issuance time (milliseconds on the wall clock: the script will still work across reboots).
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
 * ULTRON-PRO generates, one-time valid handover commands. If any one is used, several will be invalidated and a new one [NonceSlots.resume] will be issued to the assistant who accepted it;
 * Saved so that after the ULTRON-PRO process is killed, the surviving assistant will recognize it when it is handed over again.
 * The time limit for [clock]-volume start-up password (since the start-up), and for [wallClock]-volume "computer start-up"-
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
     * The key to the computer-starter script is written. The new one (which is more than half the time limit) is used before the computer is replaced while running the script
     * Otherwise, one will be exchanged. Like other passwords, they become invalid after being used once (see [accept]).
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
        // The trigger password is valid only during the waiting period for handover; the unused expiry date is invalidated
        val launch = s.launch?.takeIf { age in 0..LAUNCH_TTL_MS }
        // The passwords in the script are the user plug-in commands, which are longer; expired or clocks are back down
        val usb = s.usb?.takeIf { wallClock() - s.usbAt in 0..USB_TTL_MS }
        return same(nonce, s.resume) or same(nonce, launch) or same(nonce, usb)
    }

    /** If the password is correct, use it and return the new password, otherwise return null. */
    @Synchronized
    fun accept(nonce: String?): String? {
        if (!matches(nonce)) return null
        return random().also { store.save(NonceSlots(resume = it)) }
    }

    private val _resets = MutableStateFlow(0)
    /** The number of times the password has been invalidated ([clear]): if it changes, it means that the written password (such as the one in the script) cannot be used. */
    val resets: StateFlow<Int> = _resets.asStateFlow()

    @Synchronized
    fun clear() {
        store.save(NonceSlots())
        _resets.value++
    }

    private fun same(a: String, b: String?) =
        b != null && MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        /** Covers the total time for the App to open the stream and wait for the handover, and the engine to wait for another round of handover. */
        const val LAUNCH_TTL_MS = 30_000L
        /**
         * The time limit for the "computer-starter" password: After scripting, the user may not have been able to plug in the line until after (or rerun once).
         * ULTRON-PRO will rewrite the script every time it is opened, the assistant cannot be seen, and the boot page is opened, and it will be replaced with a new one after half use.
         */
        const val USB_TTL_MS = 24 * 60 * 60_000L
        private val rng = SecureRandom()
        fun randomNonce(): String = ByteArray(32).also(rng::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
