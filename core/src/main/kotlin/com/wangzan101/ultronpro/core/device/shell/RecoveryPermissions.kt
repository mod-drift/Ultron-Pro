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

/** A paired wireless debugging connection runs a command as a shell and returns its output. If the connection is broken, throw an exception. */
fun interface ShellCommandRunner {
    suspend fun exec(command: String): String
}

/**
 * Several phone operation features: enabled by default (ULTRON-PRO will fill in when connected), can be turned off in settings, and removed when unpaired.
 * [RestoreAfterReboot] and [[AutoWirelessDebugging] use the same license to modify system settings (both are only used to enable wireless debugging),
 * Both items are turned off before being retracted.
 */
enum class RecoveryCapability {
    Accessibility, BatteryWhitelist, RestoreAfterReboot,
    /** To restart the built-in assistant, enable it for the user when wireless debugging is turned off (see [WirelessDebuggingAutoOn]). */
    AutoWirelessDebugging;

    /** You need to modify the authorization set in the system. */
    val writesSecureSettings: Boolean get() = this == RestoreAfterReboot || this == AutoWirelessDebugging
}

/**
 * The two items for each capability are recorded separately: [applied] means ULTRON-PRO has enabled the user in the system and is currently active;
 * [declined] is manually turned off by the user and will no longer be automatically turned back on afterward. If neither side is present, it is "untouched" and opened by default.
 */
data class RecoveryConsent(
    val applied: Set<RecoveryCapability> = emptySet(),
    val declined: Set<RecoveryCapability> = emptySet(),
) {
    /** User wants this item: If you haven't turned it off yourself, then yes (the switch shows it). */
    fun wants(c: RecoveryCapability): Boolean = c !in declined

    fun isApplied(c: RecoveryCapability): Boolean = c in applied

    /** A few items users want but haven't taken effect yet: Connections will be added as soon as they become available. */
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
    /** The phone operation is not set up yet, and there is no usable connection. */
    data object NoRunner : PermissionResult
    /** [detail] is the reason given by the system (which command, how the system says), all the way to the settings page and diagnostic information. */
    data class Failed(val detail: String) : PermissionResult
}

/** These capabilities correspond to shell commands (original PM/cmd, deviceidle/settings). */
object PermissionCommands {
    const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
    const val READ_ACCESSIBILITY = "settings get secure enabled_accessibility_services"
    const val EXIT_MARK = "__ultronpro_exit="

    fun accessibilityService(pkg: String): String {
        // The package name (applicationId) may have a suffix (co-installed version), but the service class remains in the app's namespace: the package name is an abbreviation when the class name is used; otherwise, the full class name is used
        val service = "com.wangzan101.ultronpro.a11y.UltronProAccessibilityService"
        return "$pkg/${if (service.startsWith("$pkg.")) service.removePrefix(pkg) else service}"
    }
    fun grantWriteSecureSettings(pkg: String) = "pm grant $pkg $WRITE_SECURE_SETTINGS"
    fun revokeWriteSecureSettings(pkg: String) = "pm revoke $pkg $WRITE_SECURE_SETTINGS"
    fun whitelistAdd(pkg: String) = "cmd deviceidle whitelist +$pkg"
    fun whitelistRemove(pkg: String) = "cmd deviceidle whitelist -$pkg"

    /** Write back the entire accessibility services list. If empty, delete this item and close the main switch to avoid leaving an empty string. */
    fun writeAccessibility(list: String): List<String> =
        if (list.isEmpty()) listOf("settings delete secure enabled_accessibility_services", "settings put secure accessibility_enabled 0")
        else listOf("settings put secure enabled_accessibility_services ${quote(list)}", "settings put secure accessibility_enabled 1")

    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** If the exec service cannot obtain the exit code, add a line of marker at the end of the output. When pm or cmd fails, you usually just write one sentence in the output; you can't just check whether there is output. */
    fun checked(command: String): String = "$command 2>&1; echo $EXIT_MARK\$?"

    fun exitCode(output: String): Int? =
        output.lineSequence().map { it.trim() }.lastOrNull { it.startsWith(EXIT_MARK) }?.removePrefix(EXIT_MARK)?.toIntOrNull()

    /**
     * Reasons for failing commands: Remove exit code tags and Java call stacks (if PM fails, the entire stack will be printed), and the remaining lines will be connected into a single line;
     * Nothing was said about the Times exit code.
     */
    fun reason(output: String): String =
        output.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith(EXIT_MARK) && !it.startsWith("at ") && !it.startsWith("... ") }
            .joinToString(" ")
            .ifEmpty { "exit ${exitCode(output)}" }
}

/** `enabled_accessibility_services` is the component name separated by colons; Component names can be written in two ways: "package name/. class name" and "package name/full class name." */
object AccessibilityList {
    fun entries(raw: String?): List<String> {
        val v = raw?.trim().orEmpty()
        if (v == "null") return emptyList() // `settings get` Output null for unwritten items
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
 * These capabilities can be enabled or retracted at the user's discretion. You have to rely on the paired connection (shell identity) to change system settings. If [runner] is null, it means no connection is available.
 * Separate the user's choice ([RecoveryConsent.declined]) and whether it is effective in the system ([[RecoveryConsent.applied]):
 * If the open selection is not connected, note it first and wait for [applyPending] to fill in it; When commands fail, both remain unchanged, and the interface is displayed truthfully.
 * Several entry points are executed in sequence, with automatic completion and user toggle switches not interlocking.
 */
class RecoveryPermissions(
    private val runner: () -> ShellCommandRunner?,
    private val store: RecoveryConsentStore,
    private val packageName: String,
) {
    private val lock = Mutex()
    private val _autoFailed = MutableStateFlow<Map<RecoveryCapability, String>>(emptyMap())

    /** A few items that failed during automatic supplementation and reasons given by the system (not bothering users, just mentioned below the settings page); After that, if successful, remove it. */
    val autoFailed: StateFlow<Map<RecoveryCapability, String>> = _autoFailed.asStateFlow()

    /** User toggle switch: Enable and execute directly, no longer confirmed; Immediately retract it when closed, and note "User personally turned it off." */
    suspend fun set(capability: RecoveryCapability, on: Boolean): PermissionResult = lock.withLock {
        val now = store.consent.value
        val shell = runner()
        if (shell == null) {
            return@withLock when {
                // Note the key points first, and automatically fill in the connection when available; The interface prompts you to complete the setup first
                on -> PermissionResult.NoRunner.also { store.save(now.chose(capability, true)) }
                // It hasn't taken effect, and there are no plans to revoke it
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
     * When the connection is just available: open a few items that the user hasn't closed or activated yet. Do not play anything; Failed entries [autoFailed],
     * Try again when the connection becomes available next time. Without connections, nothing is done.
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

    /** Keep watching the status of the built-in assistant: every time it becomes running (connection just available), it just [applyPending]. */
    suspend fun applyWhenRunning(status: Flow<BuiltinShellStatus>) {
        status.collect { state ->
            if (state == BuiltinShellStatus.Running) applyPending()
        }
    }

    /**
     * When unpairing: retract every item ULTRON-PRO has opened here, plus authorization to modify system settings (regardless of the record, it is accepted once and for non-existent authorizations without harm).
     * The accessibility or whitelist created by the user in the system is not provided here, so don't move. "Active" clears regardless of success or failure: when pairings are gone, these abilities no longer apply;
     * User choices remain: when pairing again, the items left off will still be automatically enabled, while those manually turned off remain closed.
     */
    suspend fun revokeAll(): PermissionResult = lock.withLock {
        val now = store.consent.value
        // Modify the system settings for authorization and share both items; collecting once is enough: only RestoreAfterReboot is left
        val granted = now.applied.filterNot { it.writesSecureSettings }.toSet() + RecoveryCapability.RestoreAfterReboot
        store.save(now.copy(applied = emptySet()))
        _autoFailed.value = emptyMap()
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        run(shell, granted.toList(), on = false)
    }

    /**
     * Restart ULTRON-PRO's accessibility service (the service is not used during runtime, see [AccessibilityRepair]), and leave the other services untouched:
     * If ULTRON-PRO is not on the list, just add it; If there is one but not bound, remove it first, wait for [gapMs] to process it, then reload the list and add it back.
     * After removing it, it will definitely be added, and canceling midway will also be done to avoid leaving the service offline; If re-add fails, write back to the original list and still fail. Do not change [RecoveryConsent]: This is not an ability to open or retract.
     */
    suspend fun restartAccessibility(gapMs: Long): PermissionResult = lock.withLock {
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        val me = PermissionCommands.accessibilityService(packageName)
        try {
            val current = shell.exec(PermissionCommands.READ_ACCESSIBILITY)
            // If not in the list (the system will remove it if forcibly stopped): just add it; If the list is not bound: remove and add it back to the system to rebind it
            if (!AccessibilityList.contains(current, me)) return@withLock runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.with(current, me)))
            val removed = runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.without(current, me)))
            if (removed != PermissionResult.Done) return@withLock removed
            withContext(NonCancellable) {
                delay(gapMs)
                val now = shell.exec(PermissionCommands.READ_ACCESSIBILITY)
                val back = runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.with(now, me)))
                // If re-add fails, write back the original list (including the master switch): better to go back to "present but not bound" rather than let ULTRON-PRO disappear from the list;
                // Writing back is just a catch; this time it's still a failure to add back
                // (Read as is, with line breaks; It already has ULTRON-PRO, but with just organized it into a clean list with the same content)
                if (back != PermissionResult.Done) runCatching { runAll(shell, PermissionCommands.writeAccessibility(AccessibilityList.with(current, me))) }
                back
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PermissionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Each task is carried out independently; failure does not block the rest; Returned to the first failure. */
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
            // Another item requires this authorization: just note to close it, never revoke it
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
