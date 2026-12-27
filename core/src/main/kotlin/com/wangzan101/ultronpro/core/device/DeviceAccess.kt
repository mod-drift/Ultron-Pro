package com.wangzan101.ultronpro.core.device

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Home screen status, unrelated to the agent's virtual screen. If the status cannot be read, the port will report an error and will not assume the device is unlocked. */
data class DeviceState(val interactive: Boolean, val keyguardShowing: Boolean, val deviceLocked: Boolean,
    val secure: Boolean, val helperAvailable: Boolean, val userUnlocked: Boolean) {
    val ready: Boolean get() = interactive && !keyguardShowing && !deviceLocked && userUnlocked
}

enum class CredentialKind { Pin, Password }

/** The result of a single screen scan that was triggered. Diagnostics only include limited technical attributes and do not include on-screen text or credentials. */
data class CredentialProbe(val ready: Boolean, val detectedKind: CredentialKind? = null,
    val diagnostics: List<String> = emptyList())

/** Credentials only exist briefly within the local deterministic process; No toString with original text is provided. Wipe after use. */
class DeviceCredential(val kind: CredentialKind, val value: CharArray, val revision: String = "") : AutoCloseable {
    override fun close() { value.fill('\u0000') }
    override fun toString() = "DeviceCredential($kind, redacted)"

    companion object {
        fun valid(kind: CredentialKind, value: CharArray): Boolean = when (kind) {
            CredentialKind.Pin -> value.size in 4..16 && value.all { it in '0'..'9' }
            CredentialKind.Password -> value.size in 4..64 && value.all { it in ' '..'~' }
        }
    }
}

/** Platform adaptation: wake-up, display system credentials page, confirm input target, input. Never change the system lock screen credentials. */
interface DeviceAccessPort {
    suspend fun state(): DeviceState
    /** Try your best to send a screen request. The return value only reflects whether the request was sent and whether the screen lights up is determined by the caller reading [state]. */
    suspend fun wake(): Boolean
    suspend fun dismiss(): Boolean
    /**
     * When the system lock screen panel exposes explicit credential navigation actions (AOSP lock screen panel roll-up = showPrimaryBouncer, no touch injection),
     * You can try once before dismiss changes the panel; If the credential page is not recognized, it will be retried in polling (dismiss may have switched to a page that only waits for fingerprints).
     * Returning true only means the action has been sent; the credential page still appears and is checked by scanning.
     */
    suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean = false
    /** When the security lock screen is still on the notifications/fingerprint page, try a general system navigation to reveal the credentials page; Does not recognize text, does not enter credentials. */
    suspend fun revealCredential(): Boolean = false
    /** After swiping up, if the page still remains a biometric priority page and there is no credential box, perform a general rollback click (click the largest clickable target); If you can't find a target, don't move. */
    suspend fun revealCredentialFallback(): Boolean = false
    /** Read-only: The lock screen already displays a recognizable credential input area (the user has pulled up the password page, etc.). At this point, don't do any navigation to avoid cutting it off. */
    suspend fun credentialShowing(): Boolean = false
    /** Confirm the target using the same scan, while retaining recognition results and diagnostics; Returns null when the screen or lock screen is no longer active. */
    suspend fun probeCredential(kind: CredentialKind): CredentialProbe?
    suspend fun enter(credential: DeviceCredential): Boolean
    /**
     * [enter] After just failing, ask: Did the system reject key injection due to lack of permissions (not a single key entered the lock screen)?
     * Some systems have a separate debug safety switch in developer options, so when disabled, the shell does not have permission to inject keys; This isn't about entering the wrong credentials; you shouldn't leave a "possibly wrong" slot.
     */
    suspend fun keysRefused(): Boolean = false
}

/** Permissions and credentials come from the phone's settings and cannot be modified on the computer. Persistence before entering placeholders; after failure/cancellation/crash, no automatic retries are made. */
interface DeviceAccessStore {
    val enabled: Boolean
    /** Independent switch for local tasks, and does not operate with [enabled]; Default off. */
    val localEnabled: Boolean get() = false
    val credentialConfigured: Boolean
    val attemptBlocked: Boolean
    fun credential(): DeviceCredential?
    fun beginAttempt(credential: DeviceCredential): Boolean
    /** Local task input credentials are placed on your own slot; Returns false when the switch is off or paused. */
    fun beginLocalAttempt(): Boolean = false
    fun completeAttempt(credential: DeviceCredential)
    /** After reclaiming a slot, not a single key was sent to the lock screen (the system rejected the keys): removing the slot from this time, the credentials have not been tested. */
    fun releaseAttempt(local: Boolean) {}
}

data class DeviceAccessResult(val status: String, val state: DeviceState?, val enabled: Boolean,
    val credentialConfigured: Boolean, val attemptBlocked: Boolean,
    val storedKind: CredentialKind? = null, val detectedKind: CredentialKind? = null,
    val keyguardDiagnostics: List<String> = emptyList(),
    /** This process really brings the phone from off/lock screen to usable (wake, swipe up, or inject credentials); Items users unlock midway do not count. */
    val performedUnlock: Boolean = false)

/** The entire process shares one copy. Concurrent calls are serialized, and success depends on system state rather than key or command return codes. */
class DeviceAccess(private val port: DeviceAccessPort, private val store: DeviceAccessStore,
    private val pollMs: Long = 150, private val waitMs: Long = 5_000,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val mutex = Mutex()

    suspend fun state(): DeviceAccessResult {
        val s = read()
        return result(if (s == null) "device_unavailable" else "state", s)
    }

    suspend fun wake(): DeviceAccessResult = mutex.withLock {
        prepare(local = false) { true }?.let { return@withLock it }
        val before = read() ?: return@withLock result("device_unavailable")
        if (before.interactive) return@withLock result("awake", before)
        // wake() returns only whether the bright screen request was sent out, not whether the screen is on: whatever is returned, it waits for the system status to light up before deciding.
        port.wake()
        val after = await { it.interactive }
        result(if (after?.interactive == true) "awake" else "wake_failed", after)
    }

    /** Unlocking of remote source (connected to computer): Only remote switches are recognized. */
    suspend fun unlock(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = false, authorized)

    /** Unlocking of local tasks (interface initiated/scheduled): Only the local switch is recognized, and it does not interfere with the remote switch. */
    suspend fun unlockLocal(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = true, authorized)

    /** Source authorization can only further narrow the corresponding switches; After waiting for the lock and system interface, recheck before each operation. */
    private suspend fun unlockUsing(local: Boolean, authorized: () -> Boolean): DeviceAccessResult = mutex.withLock {
        fun allowed() = (if (local) store.localEnabled else store.enabled) && authorized()
        prepare(local, authorized)?.let { return@withLock it }
        var now = read() ?: return@withLock result("device_unavailable")
        if (now.ready) return@withLock result("unlocked", now)
        var woke = false
        if (!now.interactive) {
            if (!allowed()) return@withLock result("disabled", now)
            port.wake() // Same as above: The return value is not treated as screen state; below is interactive, etc
            woke = true
            now = await { !allowed() || it.interactive } ?: return@withLock result("device_unavailable")
            if (!allowed()) return@withLock result("disabled", now)
            if (!now.interactive) return@withLock result("wake_failed", now)
        }
        if (!allowed()) return@withLock result("disabled", now)
        val wasSecure = now.secure
        // Sharing one budget starting from dismiss. Synchronous system calls that have already been issued may return late, but after expiration, no new scans or navigation will be initiated.
        val budget = WaitBudget()
        val steps = linkedMapOf<String, NavigationStep>()
        suspend fun navigate(name: String, action: suspend () -> Boolean): Boolean {
            val started = budget.elapsedMillis()
            val sent = action()
            steps[name] = NavigationStep(sent, budget.elapsedMillis() - started, (steps[name]?.attempts ?: 0) + 1)
            return sent
        }
        fun navigationDiagnostics() = steps.map { (name, step) ->
            "$name[sent=${step.sent},elapsed_ms=${step.elapsedMillis},attempts=${step.attempts}]"
        }
        // The credentials page already displays (user-created): panel actions and dismiss switches back to the biometric page on some systems, without any moves.
        val alreadyShowing = wasSecure && budget.hasTime() && allowed() &&
            navigate("credential_showing", port::credentialShowing)
        // The panel action "Sent Out" does not mean the credentials page is out: the skipped dismiss is saved for when the credential page is not recognized below.
        val panelRevealed = wasSecure && !alreadyShowing && budget.hasTime() && allowed() &&
            navigate("reveal_credential_from_lockscreen") {
                port.revealCredentialFromLockscreen(woke) { budget.hasTime() && allowed() }
            }
        if (!alreadyShowing && !panelRevealed && !retrying(budget, enabled = woke, ::allowed) { navigate("dismiss", port::dismiss) }) {
            if (!allowed()) return@withLock result("disabled", now)
            return@withLock result("dismiss_failed", read() ?: now, keyguardDiagnostics = navigationDiagnostics())
        }
        now = await(budget, now) { !allowed() || it.ready || it.secure && it.keyguardShowing }
            ?: return@withLock result("device_unavailable")
        if (!allowed()) return@withLock result("disabled", now)
        // Non-security lock screen is unlocked by swiping up this process, or the screen is awakened by this process: this process is considered unlocked; The security lock screen opens without entering credentials, and the user unlocks it simultaneously
        if (now.ready) return@withLock result("unlocked", now, performedUnlock = woke || !wasSecure)
        if (!now.secure) return@withLock result("unlock_failed", now)
        // Remote triage checks the slot before loading credentials, saving one decryption attempt; Independent placeholders of local shunts are atomically checked by beginLocalAttempt before input
        if (!local && store.attemptBlocked) return@withLock result("attempt_blocked", now)
        val credential = store.credential() ?: return@withLock result("credential_required", now)
        credential.use {
            if (!DeviceCredential.valid(it.kind, it.value)) return@withLock result("credential_unavailable", now)
            var targetReady = false
            // If you can't recognize the credential page, try each step in order, then scan again after a polling cycle:
            // Fill in the dismiss → the panel action that skipped the beginning of the process (dismiss on the AOSP under-display fingerprint sensor is replaced with a fingerprint-only page,
            // It directly pulls up the password page; When syncing touch to the dynamic wallpaper on the lock screen, directional touch will be rejected) → Universal swipe up → Backtap tap.
            // If a step isn't sent out (can't find the target, injection rejected), try the next step on the spot—no waste.
            // When the credential page is recognized at the beginning, no navigation is given: the focus or type is not accurately identified and the reason is not removed.
            val navigation = ArrayDeque<Pair<String, suspend () -> Boolean>>()
            if (!alreadyShowing) navigation.apply {
                if (panelRevealed) add("dismiss" to port::dismiss)
                add("reveal_credential_from_lockscreen" to {
                    port.revealCredentialFromLockscreen(false) { budget.hasTime() && allowed() }
                })
                add("reveal_credential" to port::revealCredential)
                add("reveal_credential_fallback" to port::revealCredentialFallback)
            }
            var lastProbe: CredentialProbe? = null
            var nextNavigationAt = budget.elapsedMillis() + pollMs
            while (!targetReady && budget.hasTime()) {
                val current = read() ?: return@withLock result("device_unavailable")
                now = current
                if (current.ready) return@withLock result("unlocked", current)
                if (!allowed()) return@withLock result("disabled", current)
                if (!current.helperAvailable) return@withLock result("helper_unavailable", current)
                if (!current.interactive || !budget.hasTime()) break
                val probe = port.probeCredential(it.kind)
                if (probe != null) lastProbe = probe
                if (!budget.hasTime()) break
                targetReady = probe?.ready == true
                // After dismissing, first give the system credentials page a polling cycle; Only navigate once when you still can't recognize it, avoiding unnecessary swiping on already available PIN pages.
                if (!targetReady) {
                    if (!allowed()) return@withLock result("disabled", current)
                    if (probe != null && budget.elapsedMillis() >= nextNavigationAt) {
                        while (navigation.isNotEmpty() && budget.hasTime() && allowed()) {
                            val (name, action) = navigation.removeFirst()
                            if (navigate(name, action)) break
                        }
                        nextNavigationAt = budget.elapsedMillis() + pollMs
                    }
                    budget.pause()
                }
            }
            if (!targetReady) {
                // During the final scanning cycle, the user may have unlocked themselves: reported as it was at the end
                read()?.let { now = it }
                if (now.ready) return@withLock result("unlocked", now)
                if (!allowed()) return@withLock result("disabled", now)
                val active = now.interactive && now.keyguardShowing && now.deviceLocked
                val detected = lastProbe?.detectedKind?.takeIf { active }
                val diagnostics = navigationDiagnostics() +
                    (lastProbe?.diagnostics ?: if (active) emptyList() else listOf("keyguard_not_active"))
                if (detected != null && detected != it.kind) {
                    return@withLock result("credential_kind_mismatch", now, it.kind, detected, diagnostics)
                }
                return@withLock result("unsupported_keyguard", now, keyguardDiagnostics = diagnostics)
            }
            if (!allowed()) return@withLock result("disabled", read())
            val reserved = if (local) store.beginLocalAttempt() else store.beginAttempt(it)
            if (!reserved) return@withLock result("attempt_blocked", read())
            // From this moment on, interrupts also retain placeholders and do not re-enter repeatedly. Only when the system has unlocked or the key is rejected (not a single key is entered) will it be cleared.
            if (!allowed()) return@withLock result("disabled", read())
            if (!port.enter(it)) {
                val after = read()
                if (after?.ready == true) { store.completeAttempt(it); return@withLock result("unlocked", after) }
                // If the key is rejected by the system: credentials are not locked on the screen, so it is not considered a possible typo error, and the slot is removed; After changing the toggle in developer options, try again next time
                if (port.keysRefused()) { store.releaseAttempt(local); return@withLock result(KEYS_REFUSED, after) }
                return@withLock result("input_failed", after)
            }
            now = await { s -> s.ready } ?: return@withLock result("device_unavailable")
            if (now.ready) { store.completeAttempt(it); result("unlocked", now, performedUnlock = true) }
            else result("unlock_failed", now)
        }
    }

    private suspend fun prepare(local: Boolean, authorized: () -> Boolean): DeviceAccessResult? {
        val on = if (local) store.localEnabled else store.enabled
        if (!on || !authorized()) return result("disabled", read())
        val s = read() ?: return result("device_unavailable")
        if (!s.userUnlocked) return result("first_unlock_required", s)
        if (!s.helperAvailable) return result("helper_unavailable", s)
        return null
    }

    private suspend fun read(): DeviceState? = try { port.state() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    private suspend fun await(budget: WaitBudget = WaitBudget(), previous: DeviceState? = null,
        done: (DeviceState) -> Boolean): DeviceState? {
        var latest = previous
        while (budget.hasTime()) {
            latest = read() ?: return null
            if (done(latest)) break
            budget.pause()
        }
        return latest
    }
    private suspend fun retrying(budget: WaitBudget, enabled: Boolean, allowed: () -> Boolean, action: suspend () -> Boolean): Boolean {
        while (budget.hasTime() && allowed()) {
            if (action()) return true
            if (!enabled || !allowed()) break
            budget.pause()
        }
        return false
    }

    private data class NavigationStep(val sent: Boolean, val elapsedMillis: Long, val attempts: Int)

    private inner class WaitBudget {
        private val start = monotonicMillis()
        fun elapsedMillis() = monotonicMillis() - start
        fun hasTime() = elapsedMillis() < waitMs
        suspend fun pause() {
            val remaining = waitMs - elapsedMillis()
            if (remaining > 0) delay(minOf(pollMs, remaining))
        }
    }
    private fun result(status: String, s: DeviceState? = null, storedKind: CredentialKind? = null, detectedKind: CredentialKind? = null,
        keyguardDiagnostics: List<String> = emptyList(), performedUnlock: Boolean = false) =
        DeviceAccessResult(status, s, store.enabled, store.credentialConfigured, store.attemptBlocked, storedKind, detectedKind,
            keyguardDiagnostics, performedUnlock)

    companion object {
        /** The credential page is ready, but the system refuses to press the key due to lack of permission (not a single key enters the lock screen); No reserved spots, next time as usual. */
        const val KEYS_REFUSED = "key_inject_denied"
    }
}
