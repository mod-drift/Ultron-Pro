package com.wangzan101.ultronpro.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.wangzan101.ultronpro.ui.MainActivity

/**
 * When the system presses `ACTION_ASSIST` / [`VOICE_COMMAND` to find the assistant interface, it ends up here (power button, assistant button, Bluetooth headset button, and not handing voice interaction services to ULTRON-PRO,
 * Start the assistant's system only by pressing Activity). ULTRON-PRO is tied to the system and is on the same assistant panel when voice interaction is enabled; otherwise, open ULTRON-PRO.
 * The full name registered on the list cannot be changed.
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
