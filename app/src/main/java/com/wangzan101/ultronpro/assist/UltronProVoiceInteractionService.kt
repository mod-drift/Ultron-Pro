package com.wangzan101.ultronpro.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession

/**
 * Enable ULTRON-PRO to be selected as the default digital assistant on Android (System Settings › Default Apps › Digital Assistant). After selecting it, the system will always bind it; the user long presses the power button/home button,
 * When swiping up from the bottom corner, the system presses `res/xml/voice_interaction.xml` to open a session ([UltronProVoiceSessionService]).
 * The system has been modified to use `ACTION_ASSIST` when starting the interface ([UltronProAssistActivity]), and the session is still opened with the instance still bound here.
 * The full name registered in the list cannot be changed (it is stored in the system settings).
 */
class UltronProVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
    }

    override fun onShutdown() {
        if (active === this) active = null
        super.onShutdown()
    }

    companion object {
        @Volatile private var active: UltronProVoiceInteractionService? = null

        /** The system is binding ULTRON-PRO when the voice interaction service opens an assistant session, and the same panel as long pressing the power button; returns false if not binding. */
        fun showSession(): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(Bundle(), VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
            }.isSuccess
        }
    }
}
