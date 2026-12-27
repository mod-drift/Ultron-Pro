package com.wangzan101.ultronpro.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession

/**
 * Allows ULTRON-PRO to be selected as the default digital assistant for Android (System Settings › Default Apps › Digital Assistant). Once selected, the system keeps it bound; Users press and hold the power button / home button,
 * When swiping up from the bottom corner, the system presses `res/xml/voice_interaction.xml` to start a session ([[UltronProVoiceSessionService]).
 * When the system switches to the `ACTION_ASSIST` startup interface ([[UltronProAssistActivity]), the instance still bound here can still be used to start the conversation.
 * The full name registered in the list cannot be changed (it is saved in the system settings).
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

        /** The system is linked to ULTRON-PRO and opens an assistant session during voice interaction service, sharing the same panel as long-pressing the power button; Returns false without binding. */
        fun showSession(): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(Bundle(), VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
            }.isSuccess
        }
    }
}
