package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.cap.phone.shell.HelperHub
import com.wangzan101.ultronpro.core.device.shell.A11yObservation
import com.wangzan101.ultronpro.core.device.shell.RecoveryCapability
import com.wangzan101.ultronpro.core.device.shell.RecoveryConsent
import com.wangzan101.ultronpro.core.device.shell.RestoreWish
import com.wangzan101.ultronpro.core.device.shell.RestoreWishSender
import com.wangzan101.ultronpro.shell.IUltronProShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/**
 * Assign the "Pull Up ULTRON-PRO After Killing" ([RestoreWish]) to the built-in assistant: Capsule Mode, Running Tasks, "Open Accessibility for Me",
 * If ULTRON-PRO accessibility services are listed in the system list, any changes or assistant changes will be submitted again through [IUltronProShell.setRestoreWish].
 * The assistant cannot read ULTRON-PRO's settings; after ULTRON-PRO dies, it only acts according to the last one submitted.
 */
class RestoreWishSync(
    private val hub: HelperHub,
    /** The capsule is set to be displayed continuously. */
    private val capsuleAlways: Flow<Boolean>,
    private val taskRunning: Flow<Boolean>,
    private val consent: Flow<RecoveryConsent>,
    private val accessibility: Flow<A11yObservation>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sender = RestoreWishSender<IUltronProShell> { shell, wish ->
        runCatching { shell.setRestoreWish(wish.flags) }
            .onFailure { UltronProLog.w(TAG, "cannot hand the restore wish to the helper", it) }
            .isSuccess
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        var lastOn: Boolean? = null
        // If the ULTRON-PRO service is missing from the list, it will take a while to hand it over: if a process is forcibly stopped, the system will remove it first, so you can't let that happen to change your wish;
        // It never (the user turned it off in system settings) so I didn't write it back for him
        val accessibilityOn = accessibility.map { it.enabled }.distinctUntilChanged().mapLatest { on ->
            if (!on && lastOn == true) delay(OFF_SETTLE_MS)
            lastOn = on
            on
        }
        val wishes = combine(capsuleAlways, taskRunning, consent, accessibilityOn) { always, busy, c, on ->
            RestoreWish.of(always, busy, c.wants(RecoveryCapability.Accessibility), on)
        }.distinctUntilChanged()
        scope.launch { combine(hub.shell, wishes, ::Pair).collect { (shell, wish) -> sender.update(shell, wish) } }
    }

    private companion object {
        const val TAG = "UltronProRestoreWish"
        const val OFF_SETTLE_MS = 3_000L
    }
}
