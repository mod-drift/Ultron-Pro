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
 * To hand over "ULTRON-PRO to its inner assistant after he's been killed" ([RestoreWish]): capsule model, any mission running, "Open me up" and "tweak me up."
 * If there is any accessibility service of ULTRON-PRO in the system list, if it changes or if the assistant is changed, please submit it again through [IUltronProShell.setRestoreWish].
 * The assistant cannot read the settings of ULTRON-PRO. After death, ULTRON-PRO will only act according to the last one handed to it.
 */
class RestoreWishSync(
    private val hub: HelperHub,
    /** The capsule is set to always display. */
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
        // The ULTRON-PRO service is not available until a few minutes after it is removed: the system will take it off first when the process is stopped. It cannot be changed
        // It has not been written back for him (the user has turned it off in the system settings)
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
