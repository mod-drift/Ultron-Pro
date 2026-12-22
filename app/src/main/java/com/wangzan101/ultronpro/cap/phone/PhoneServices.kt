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
 * The services of mobile phone capabilities in the ULTRON-PRO process are created by the App and given by the [Owner]: built-in assistant (handover, pairing and watchdog,
 * Autorestore with authorization, task and start to restore shared shell connection, pairing process, "go set" hint.
 * The helper process (HelperMain, ShellService) runs under the shell identity, does not have an App object, and does not pass here.
 */
class PhoneServices(context: Context) {
    private val app = context.applicationContext

    /** The assistant hands over the Binder placement point: the assistant only recognizes one placement point in a process. */
    val hub = HelperHub(app)

    /** Pairing, adbd startup assistant, watchdog. */
    val shellManager = BuiltinShellManager(app, hub) { recoverySettings.consent.value }

    /** The built-in assistant itself (status, pairing, retry, unpairing). */
    val shellControl: BuiltinShellControl get() = shellManager.engine

    /** Automatic recovery and authorization switch settings. */
    val recoverySettings: RecoverySettings by lazy { RecoverySettings(RecoverySettings.prefs(app)) }

    /** Automatic recovery and those authorization switches. */
    val recovery: BuiltinShellRecovery by lazy { BuiltinShellRecovery(app, shellManager.commandRunner, recoverySettings, shellControl) }

    /** The shell connection shared by the task and startup recovery. */
    val sharedShell = SharedShell { BuiltinShellConnection(hub) { shellManager.need() } }

    /** The whole process of pairing. */
    val pairing: PairingCoordinator by lazy { PairingCoordinator(app, shellControl) }

    /** Prompt when the task requires the use of mobile phone or assistant but is not running. */
    val setupPrompt = PhoneSetupPrompt(app)

    /** Gives the Application in the process. */
    interface Owner {
        val phone: PhoneServices
    }

    companion object {
        fun of(context: Context): PhoneServices = (context.applicationContext as? Owner)?.phone
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement PhoneServices.Owner to give the phone's shared services")
    }
}
