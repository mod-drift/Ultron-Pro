package com.wangzan101.ultronpro.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.wangzan101.ultronpro.ui.MainActivity

/**
 * The system presses `ACTION_ASSIST` / `VOICE_COMMAND` and falls here when looking for the assistant interface (power button, assistant button, Bluetooth headset button, and does not hand over the voice interaction service to ULTRON-PRO,
 * Only the Activity starter system. ULTRON-PRO is being tied to the system to open the same assistant panel as the long power key when the voice is interactive, otherwise it is open to ULTRON-PRO.
 * The full name registered in the list cannot be changed.
 */
class UltronProAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!UltronProVoiceInteractionService.showSession()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
