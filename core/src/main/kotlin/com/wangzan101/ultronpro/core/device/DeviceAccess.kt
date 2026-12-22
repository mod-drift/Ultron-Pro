package com.wangzan101.ultronpro.core.device

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The main screen status has nothing to do with the Agent’s virtual screen. When the status cannot be read, an error is reported by the port and it is not presumed to be unlocked. */
data class DeviceState(val interactive: Boolean, val keyguardShowing: Boolean, val deviceLocked: Boolean,
    val secure: Boolean, val helperAvailable: Boolean, val userUnlocked: Boolean) {
    val ready: Boolean get() = interactive && !keyguardShowing && !deviceLocked && userUnlocked
}

enum class CredentialKind { Pin, Password }

/** The result of a bright screen scan. Diagnostics contain only limited technical attributes and no on-screen text or credentials. */
data class CredentialProbe(val ready: Boolean, val detectedKind: CredentialKind? = null,
    val diagnostics: List<String> = emptyList())

/** Credentials only exist briefly within the native deterministic process; no toString with original text is provided. Erase when finished. */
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

/** Platform adaptation: wake up, display system credentials page, confirm input target, input. Never change system lock screen credentials. */
interface DeviceAccessPort {
    suspend fun state(): DeviceState
    /** Make a best effort to issue a bright screen request. The return value only reflects whether the request is issued, and whether the screen is lit is determined by the caller reading [state]. */
    suspend fun wake(): Boolean
    suspend fun dismiss(): Boolean
    /**
     * When the system lock screen exposes visible proof navigation actions(AOSP Lock screen barrier rolls up = showPrimaryBouncer,I'm not gonna touch it.),
     * You can try dismiss before changing the panel; if the credential page is not recognized, you will try again in polling (dismiss may be changed to a page that only waits for fingerprints).
     * Returning true only means that the action has been sent, and the appearance of the credential page will still be judged by scanning.
     */
    suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean = false
    /** When the security lock screen is still stuck on the notification/fingerprint page, try a general system navigation to expose the credentials page; the text is not recognized and the credentials are not entered. */
    suspend fun revealCredential(): Boolean = false
    /** When the biometric priority page is still on the biometric priority page after sliding up and there is no credentials box, make a general back click (click on the largest clickable target); if the target is not found, it will not move. */
    suspend fun revealCredentialFallback(): Boolean = false
    /** Read-only: The recognized certificate input area (the user has drawn out the password page, etc.) is shown on the lock screen. This is not a navigational exercise, so it is not cut off. */
    suspend fun credentialShowing(): Boolean = false
    /** Use the same scan to confirm the target, and retain the recognition results and diagnosis; return null when the screen or lock screen is no longer active. */
    suspend fun probeCredential(kind: CredentialKind): CredentialProbe?
    suspend fun enter(credential: DeviceCredential): Boolean
    /**
     * [enter] Just after the failure, I asked: Did the system reject key injection due to lack of permission (not a single key entered the lock screen).
     * Some systems set a debug security switch in the developers option, and when it is closed, shell does not have the permission to inject keys; this is not a loss or error on the basis of the evidence, and should not leave a "possible error" position.
     */
    suspend fun keysRefused(): Boolean = false
}

/** Permissions and credentials come from the phone settings and cannot be modified by the computer. The placeholder is persisted before input and will no longer be automatically retried after failure/cancellation/crash. */
interface DeviceAccessStore {
    val enabled: Boolean
    /** An independent switch for local tasks, independent of [enabled]; the default is off. */
    val localEnabled: Boolean get() = false
    val credentialConfigured: Boolean
    val attemptBlocked: Boolean
    fun credential(): DeviceCredential?
    fun beginAttempt(credential: DeviceCredential): Boolean
    /** The native task enters its own placeholder before entering credentials; returns false when the switch is off or paused. */
    fun beginLocalAttempt(): Boolean = false
    fun completeAttempt(credential: DeviceCredential)
    /** After the placeholder, not a single key was sent to the lock screen (the key was rejected by the system): Remove the placeholder placed this time, and the credentials have not been tried. */
    fun releaseAttempt(local: Boolean) {}
}

data class DeviceAccessResult(val status: String, val state: DeviceState?, val enabled: Boolean,
    val credentialConfigured: Boolean, val attemptBlocked: Boolean,
    val storedKind: CredentialKind? = null, val detectedKind: CredentialKind? = null,
    val keyguardDiagnostics: List<String> = emptyList(),
    /** This process really takes the phone from screen off/locked to usable (waking it up, swiping up, or injecting credentials); it does not count if the user unlocks it by himself midway. */
    val performedUnlock: Boolean = false)

/** The entire process shares one copy. Concurrent calls are serialized, and success is based on system status, not on keystrokes or command return codes. */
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
        // The return of wake() only indicates whether the bright screen request has been sent, not whether the screen is on or not: no matter what is returned, wait for it to light up according to the system status before judging.
        port.wake()
        val after = await { it.interactive }
        result(if (after?.interactive == true) "awake" else "wake_failed", after)
    }

    /** Unlocking from remote source (connected to computer): only remote switch is recognized. */
    suspend fun unlock(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = false, authorized)

    /** Unlocking of local tasks (interface initiation/timing): only recognizes the local switch, and does not affect each other with the remote switch. */
    suspend fun unlockLocal(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = true, authorized)

    /** Source authorization can only further narrow the corresponding switch; wait for the lock and system interface, and recheck before each operation. */
    private suspend fun unlockUsing(local: Boolean, authorized: () -> Boolean): DeviceAccessResult = mutex.withLock {
        fun allowed() = (if (local) store.localEnabled else store.enabled) && authorized()
        prepare(local, authorized)?.let { return@withLock it }
        var now = read() ?: return@withLock result("device_unavailable")
        if (now.ready) return@withLock result("unlocked", now)
        var woke = false
        if (!now.interactive) {
            if (!allowed()) return@withLock result("disabled", now)
            port.wake() // Id: return value not considered screen state, press interactive etc
            woke = true
            now = await { !allowed() || it.interactive } ?: return@withLock result("device_unavailable")
            if (!allowed()) return@withLock result("disabled", now)
            if (!now.interactive) return@withLock result("wake_failed", now)
        }
        if (!allowed()) return@withLock result("disabled", now)
        val wasSecure = now.secure
        // Share a budget from dismiss. Synchronization system calls that have been issued may return late, but no new scans or navigations will be initiated after expiration.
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
        // The proof pages are already shown (as the user has drawn): panel actions and dismiss will cut back to the only biometric page on some systems, and they won't move.
        val alreadyShowing = wasSecure && budget.hasTime() && allowed() &&
            navigate("credential_showing", port::credentialShowing)
        // The panel action "sended" does not mean that it came out on the sheet: the dismiss that jumped at that time was left behind until it was recognized that the sheet was not available.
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
        // The unsafe lock was broken by slip or the process woke up: this time it was solved; the security screen was opened without input, and the user solved it at the same time
        if (now.ready) return@withLock result("unlocked", now, performedUnlock = woke || !wasSecure)
        if (!now.secure) return@withLock result("unlock_failed", now)
        // Remote diversion takes place before loading the proof, saves one declassified position; independent location of the current diversion is checked by beginLocalAttempt atom before entering
        if (!local && store.attemptBlocked) return@withLock result("attempt_blocked", now)
        val credential = store.credential() ?: return@withLock result("credential_required", now)
        credential.use {
            if (!DeviceCredential.valid(it.kind, it.value)) return@withLock result("credential_unavailable", now)
            var targetReady = false
            // Each step is followed by a cycle of interviews, each of which is done in order of the certificate page, which is not recognized:
            // The first of these is a panel action (dismiss, which is replaced by a single print-printing page on the AOSP screen) that has been inserted without touching
            // It pulls out the password page; the touch is rejected when the lock synchronises the touch to the dynamic wallpaper.
            // One step without a target being found, the injection being rejected, the next step on the spot, and so on.
            // The proof page was recognized at the beginning without a step of navigation: the focus or type of time report was not recognized and the pages from which the user was transferred were not cut.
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
                // After dismissing, give the system credentials page a polling cycle; do a navigation only when it is still unrecognizable to avoid unnecessary sliding on the already available PIN page.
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
                // The user may have unlocked the lock during the last scan: press the end-of-the-state report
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
            // From now on, interrupts will also retain placeholders and will not be entered repeatedly. It will only be cleared if the system is unlocked or the keys are rejected by the system (not a single key is entered).
            if (!allowed()) return@withLock result("disabled", read())
            if (!port.enter(it)) {
                val after = read()
                if (after?.ready == true) { store.completeAttempt(it); return@withLock result("unlocked", after) }
                // Keys rejected by the system: failure to access the lock screen is not a risk of failure, and the position is removed; the switch is changed to the developer option and the next try is done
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
        /** The certificate page is ready, but the system has denied the key (one key is not locked); no position is left and the next attempt is made. */
        const val KEYS_REFUSED = "key_inject_denied"
    }
}
