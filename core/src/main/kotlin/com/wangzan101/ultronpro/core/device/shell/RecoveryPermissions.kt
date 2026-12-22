package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** With a paired wireless debugging connection, run a command as a shell and return its output. An exception is thrown when the connection is broken. */
fun interface ShellCommandRunner {
    suspend fun exec(command: String): String
}

/**
 * Several capabilities of mobile phone operation: turned on by default (ULTRON-PRO will make up for it when the connection is available), can be turned off in the settings, and taken back together when unpairing.
 * [RestoreAfterReboot] and [AutoWirelessDebugging] use the same authorization to modify system settings (both are only used to enable wireless debugging),
 * Only withdraw when both items are turned off.
 */
enum class RecoveryCapability {
    Accessibility, BatteryWhitelist, RestoreAfterReboot,
    /** To restart the built-in assistant, turn wireless debugging on for the user when it is turned off (see [WirelessDebuggingAutoOn]). */
    AutoWirelessDebugging;

    /** Requires authorization to modify system settings. */
    val writesSecureSettings: Boolean get() = this == RestoreAfterReboot || this == AutoWirelessDebugging
}

/**
 * Two things for each ability are recorded separately: [applied] means that ULTRON-PRO has been opened in the system for the user and is effective at the moment;
 * [declined] was turned off by the user, and then it was not automatically opened. The only thing that was left is "not moving" on either side, by default.
 */
data class RecoveryConsent(
    val applied: Set<RecoveryCapability> = emptySet(),
    val declined: Set<RecoveryCapability> = emptySet(),
) {
    /** Whether the user wants this item: he wants it without turning it off personally (it is what the switch displays). */
    fun wants(c: RecoveryCapability): Boolean = c !in declined

    fun isApplied(c: RecoveryCapability): Boolean = c in applied

    /** Several items that users want but have not taken effect yet: add them as soon as the connection is available. */
    val pending: List<RecoveryCapability> get() = RecoveryCapability.entries.filter { wants(it) && !isApplied(it) }

    fun chose(c: RecoveryCapability, on: Boolean): RecoveryConsent = copy(declined = if (on) declined - c else declined + c)

    fun withApplied(c: RecoveryCapability, on: Boolean): RecoveryConsent = copy(applied = if (on) applied + c else applied - c)
}

interface RecoveryConsentStore {
    val consent: StateFlow<RecoveryConsent>
    fun save(consent: RecoveryConsent)
}

sealed interface PermissionResult {
    data object Done : PermissionResult
    /** The mobile phone operation has not been set up yet, and there is no usable connection. */
    data object NoRunner : PermissionResult
    /** [detail] is the reason given by the system (which command, what the system said), and is brought all the way to the settings page and diagnostic information. */
    data class Failed(val detail: String) : PermissionResult
}

/** The shell commands corresponding to these capabilities (the original writing method of pm / cmd deviceidle / settings). */
object PermissionCommands {
    const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
    const val READ_ACCESSIBILITY = "settings get secure enabled_accessibility_services"
    const val EXIT_MARK = "__ultronpro_exit="

    fun accessibilityService(pkg: String): String {
        // Package name (applicationId) may have suffix (with installed version), but service class is still in the namespace of App: a package name is short when a class prefix is used, otherwise a full class name is written
        val service = "com.wangzan101.ultronpro.a11y.UltronProAccessibilityService"
        return "$pkg/${if (service.startsWith("$pkg.")) service.removePrefix(pkg) else service}"
    }
    fun grantWriteSecureSettings(pkg: String) = "pm grant $pkg $WRITE_SECURE_SETTINGS"
    fun revokeWriteSecureSettings(pkg: String) = "pm revoke $pkg $WRITE_SECURE_SETTINGS"
    fun whitelistAdd(pkg: String) = "cmd deviceidle whitelist +$pkg"
    fun whitelistRemove(pkg: String) = "cmd deviceidle whitelist -$pkg"

    /** Write back the entire list of accessibility services. If it is empty, delete this item and turn off the main switch to avoid leaving an empty string. */
    fun writeAccessibility(list: String): List<String> =
        if (list.isEmpty()) listOf("settings delete secure enabled_accessibility_services", "settings put secure accessibility_enabled 0")
        else listOf("settings put secure enabled_accessibility_services ${quote(list)}", "settings put secure accessibility_enabled 1")

    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** The exec service cannot get the exit code: add a line of markers at the end of the output. When pm or cmd fails, they will probably just write a sentence in the output, not just see whether there is output. */
    fun checked(command: String): String = "$command 2>&1; echo $EXIT_MARK\$?"

    fun exitCode(output: String): Int? =
        output.lineSequence().map { it.trim() }.lastOrNull { it.startsWith(EXIT_MARK) }?.removePrefix(EXIT_MARK)?.toIntOrNull()

    /**
     * Reasons for showing when the command fails: remove the exit code mark and Java call stack (when pm fails, the entire stack will be typed out), and the remaining lines are connected into one line;
     * Exit code when nothing is said.
     */
    fun reason(output: String): String =
        output.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith(EXIT_MARK) && !it.startsWith("at ") && !it.startsWith("... ") }
            .joinToString(" ")
            .ifEmpty { "exit ${exitCode(output)}" }
}

/** `enabled_accessibility_services` is a colonly separated component; the component name is used in both the terms "package name /." and "package name /" (full class name). */
object AccessibilityList {
    fun entries(raw: String?): List<String> {
        val v = raw?.trim().orEmpty()
        if (v == "null") return emptyList() // `settings get` for unwritten output null
        return v.split(':').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun contains(raw: String?, component: String): Boolean = entries(raw).any { same(it, component) }

    fun with(raw: String?, component: String): String {
        val list = entries(raw)
        return (if (list.any { same(it, component) }) list else list + component).joinToString(":")
    }

    fun without(raw: String?, component: String): String = entries(raw).filterNot { same(it, component) }.joinToString(":")

    private fun same(a: String, b: String) = expand(a) == expand(b)

    private fun expand(c: String): String {
        if ('/' !in c) return c
        val pkg = c.substringBefore('/')
        val cls = c.substringAfter('/')
        return if (cls.startsWith('.')) "$pkg/$pkg$cls" else c
    }
}

/**
 * Opens or takes back these capabilities according to user selection.(shell Identity)To change the system setup.,[runner] Yes null It's just that there's no connection yet.
 * The user selection ([RecoveryConsent.declined]) and whether it is effective in the system ([RecoveryConsent.applied]) are recorded separately:
 * If the open selection is not connected, note it down first and wait for [applyPending] to make up for it; when the command fails, both will remain the same and the interface will be displayed faithfully.
 * Several entries are executed in series, and automatic filling and user-toggle switches will not overlap.
 */
class RecoveryPermissions(
    private val runner: () -> ShellCommandRunner?,
    private val store: RecoveryConsentStore,
    private val packageName: String,
) {
    private val lock = Mutex()
    private val _autoFailed = MutableStateFlow<Map<RecoveryCapability, String>>(emptyMap())

    /** Several items that failed to be automatically added and the reasons given by the system (don’t bother the user, just say one sentence under the item on the settings page); remove them if successful. */
    val autoFailed: StateFlow<Map<RecoveryCapability, String>> = _autoFailed.asStateFlow()

    /** User dials switch: Opens the direct execution without any further confirmation; closes off and takes back and records "Users turn off" with their own hands. */
    suspend fun set(capability: RecoveryCapability, on: Boolean): PermissionResult = lock.withLock {
        val now = store.consent.value
        val shell = runner()
        if (shell == null) {
            return@withLock when {
                // Make a note first, and it will be automatically added when the connection is available; the interface prompts to complete the settings first.
                on -> PermissionResult.NoRunner.also { store.save(now.chose(capability, true)) }
                // It didn't work. It didn't work
                !now.isApplied(capability) -> PermissionResult.Done.also { store.save(now.chose(capability, false)) }
                else -> PermissionResult.NoRunner
            }
        }
        val result = run(shell, listOf(capability), on)
        if (result == PermissionResult.Done) {
            store.save(store.consent.value.chose(capability, on).withApplied(capability, on))
            _autoFailed.update { it - capability }
        }
        result
    }

    /**
     * Adjust when the connection is just available: open several items that the user has not turned off and have not yet taken effect. Play nothing; failure is logged as [autoFailed],
     * Try again the next time a connection is available. Does nothing without connection.
     */
    suspend fun applyPending(): PermissionResult = lock.withLock {
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        var failure: PermissionResult? = null
        for (c in store.consent.value.pending) {
            val r = run(shell, listOf(c), on = true)
            if (r == PermissionResult.Done) store.save(store.consent.value.withApplied(c, true))
            else if (failure == null) failure = r
            _autoFailed.update { if (r is PermissionResult.Failed) it + (c to r.detail) else it - c }
        }
        failure ?: PermissionResult.Done
    }

    /** Keep looking at the status of the built-in assistant: [applyPending] every time it becomes running (the connection has just become available). */
    suspend fun applyWhenRunning(status: Flow<BuiltinShellStatus>) {
        status.collect { state ->
            if (state == BuiltinShellStatus.Running) applyPending()
        }
    }

    /**
     * When unpairing, use: Take back every item that ULTRON-PRO has opened here, plus the authorization to modify the system settings (receive it once regardless of the record, and it is harmless to receive non-existing authorizations).
     * The user's own barrier-free or white list is not given here. "Entry in effect" is empty: these capabilities are no longer valid after the match is over;
     * User choice: Several of the unturned matches are automatically opened and the hand-off remains closed.
     */
    suspend fun revokeAll(): PermissionResult = lock.withLock {
        val now = store.consent.value
        // The two authorizations for modifying system settings are shared. It is enough to collect them once: only the RestoreAfterReboot one is left.
        val granted = now.applied.filterNot { it.writesSecureSettings }.toSet() + RecoveryCapability.RestoreAfterReboot
        store.save(now.copy(applied = emptySet()))
        _autoFailed.value = emptyMap()
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        run(shell, granted.toList(), on = false)
    }

    /**
     * Re-run the service that is accessible to ULTRON-PRO (services are not used while running, see [AccessibilityRepair]), and no other service is moved:
     * If there is no ULTRON-PRO in the list, just add it directly; if it is but not bound, remove it first, wait for [gapMs] to be processed by the system, and then re-read the list and add it back.
     * After being removed, it will be added back, even if it is canceled midway, so as not to leave the service in a closed state; when the add back fails, the original list will be written back and a failure will still be reported. Unchanged [RecoveryConsent]: This is not an open or withdraw capability.
     */
    suspend fun restartAccessibility(gapMs: Long): PermissionResult = lock.withLock {
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        val me = PermissionCommands.accessibilityService(packageName)
        try {
            val current = shell.exec(PermissionCommands.READ_ACCESSIBILITY)
            // Not in the list (the system will remove it when it is forcibly stopped): add it directly; it is in the list but not bound: remove it and add it back, and the system will rebind it.
            if (!AccessibilityList.contains(current, me)) return@withLock runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.with(current, me)))
            val removed = runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.without(current, me)))
            if (removed != PermissionResult.Done) return@withLock removed
            withContext(NonCancellable) {
                delay(gapMs)
                val now = shell.exec(PermissionCommands.READ_ACCESSIBILITY)
                val back = runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.with(now, me)))
                // Add the original list (with the total switch) when it failed: rather than go back to "there is but there is no binding" and not let ULTRON-PRO disappear from the list
                // It's just a cover-up. This time, it's still a failure
                // (Read it as it is with line breaks; it already has ULTRON-PRO, with just organize it into a clean list, the content remains unchanged)
                if (back != PermissionResult.Done) runCatching { runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.with(current, me))) }
                back
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PermissionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Each item is executed independently, and the failure of one item does not block the subsequent ones; return to the first failure. */
    private suspend fun run(shell: ShellCommandRunner, capabilities: List<RecoveryCapability>, on: Boolean): PermissionResult {
        var failure: PermissionResult? = null
        for (c in capabilities) {
            val r = try {
                runAll(shell, commands(shell, c, on))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PermissionResult.Failed(e.message ?: e.javaClass.simpleName)
            }
            if (r != PermissionResult.Done && failure == null) failure = r
        }
        return failure ?: PermissionResult.Done
    }

    private suspend fun commands(shell: ShellCommandRunner, c: RecoveryCapability, on: Boolean): List<String> = when (c) {
        RecoveryCapability.RestoreAfterReboot, RecoveryCapability.AutoWirelessDebugging -> when {
            on -> listOf(PermissionCommands.grantWriteSecureSettings(packageName))
            // The other one is to use this authorization: just write it off and not take it back
            RecoveryCapability.entries.any { it != c && it.writesSecureSettings && store.consent.value.isApplied(it) } -> emptyList()
            else -> listOf(PermissionCommands.revokeWriteSecureSettings(packageName))
        }
        RecoveryCapability.BatteryWhitelist ->
            listOf(if (on) PermissionCommands.whitelistAdd(packageName) else PermissionCommands.whitelistRemove(packageName))
        RecoveryCapability.Accessibility -> {
            val current = shell.exec(PermissionCommands.READ_ACCESSIBILITY)
            val me = PermissionCommands.accessibilityService(packageName)
            PermissionCommands.writeAccessibility(if (on) AccessibilityList.with(current, me) else AccessibilityList.without(current, me))
        }
    }

    private suspend fun runAll(shell: ShellCommandRunner, commands: List<String>): PermissionResult {
        for (cmd in commands) {
            val out = shell.exec(PermissionCommands.checked(cmd))
            if (PermissionCommands.exitCode(out) != 0) return PermissionResult.Failed("$cmd: ${PermissionCommands.reason(out)}")
        }
        return PermissionResult.Done
    }
}
