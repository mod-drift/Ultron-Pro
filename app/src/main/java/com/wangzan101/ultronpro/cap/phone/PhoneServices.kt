package com.wangzan101.ultronpro.cap.phone

import android.content.Context
import com.wangzan101.ultronpro.cap.phone.setup.BuiltinShellManager
import com.wangzan101.ultronpro.cap.phone.setup.BuiltinShellRecovery
import com.wangzan101.ultronpro.cap.phone.setup.PairingCoordinator
import com.wangzan101.ultronpro.cap.phone.setup.PhoneSetupPrompt
import com.wangzan101.ultronpro.cap.phone.shell.BuiltinShellConnection
import com.wangzan101.ultronpro.cap.phone.shell.HelperHub
import com.wangzan101.ultronpro.cap.phone.shell.SharedShell
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellControl
import com.wangzan101.ultronpro.settings.RecoverySettings

/**
 * The phone's capabilities are provided within the ULTRON-PRO process, created by the app and provided by [Owner]: built-in assistant (handover and placement, pairing and watchdog,
 * Automatic recovery and authorization), the shell connection shared by tasks and startup recovery, the pairing process, and the "Go to Settings" prompt.
 * Assistant processes (HelperMain, ShellService) run under the shell identity and do not have an App object, so it does not go through here.
 */
class PhoneServices(context: Context) {
    private val app = context.applicationContext

    /** Assistant hands over the binder's landing point: The assistant only recognizes one landing point within a process. */
    val hub = HelperHub(app)

    /** Pairing, adbd to become assistants and watchdogs. */
    val shellManager = BuiltinShellManager(app, hub) { recoverySettings.consent.value }

    /** The built-in assistant itself (status, pairing, retry, unpairing). */
    val shellControl: BuiltinShellControl get() = shellManager.engine

    /** Automatic recovery and authorization switch settings. */
    val recoverySettings: RecoverySettings by lazy { RecoverySettings(RecoverySettings.prefs(app)) }

    /** Automatically restore those authorized switches. */
    val recovery: BuiltinShellRecovery by lazy { BuiltinShellRecovery(app, shellManager.commandRunner, recoverySettings, shellControl) }

    /** The shell connection shared by the task and the startup recovery. */
    val sharedShell = SharedShell { BuiltinShellConnection(hub) { shellManager.need() } }

    /** The entire process of a single pairing. */
    val pairing: PairingCoordinator by lazy { PairingCoordinator(app, shellControl) }

    /** Tasks are required on the phone, but the assistant does not prompt during operation. */
    val setupPrompt = PhoneSetupPrompt(app)

    /** Give the application in the process. */
    interface Owner {
        val phone: PhoneServices
    }

    companion object {
        fun of(context: Context): PhoneServices = (context.applicationContext as? Owner)?.phone
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement PhoneServices.Owner to give the phone's shared services")
    }
}
