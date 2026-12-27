package com.wangzan101.ultronpro.cap.phone

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult

/**
 * Volume and media keys (see [com.wangzan101.ultronpro.core.screen.uistate.PressKeys.DEVICE]): Handled by the system audio service, the whole system is active,
 * No need to open any app or inject permissions from the built-in assistant. Android universal interface: Volume is set to the current system tone (currently playing, incoming call ringtone ......) Adjust,
 * and display the system's volume bar; Media keys are sent to the player currently playing.
 */
class DeviceKeys(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)

    fun press(keyCode: Int): ActionResult {
        val am = audio ?: return ActionResult.Failed("unsupported")
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> volume(am, AudioManager.ADJUST_RAISE)
            KeyEvent.KEYCODE_VOLUME_DOWN -> volume(am, AudioManager.ADJUST_LOWER)
            KeyEvent.KEYCODE_VOLUME_MUTE -> volume(am, AudioManager.ADJUST_TOGGLE_MUTE)
            else -> {
                val now = SystemClock.uptimeMillis()
                val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
                am.dispatchMediaKeyEvent(down)
                am.dispatchMediaKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
            }
        }
        return ActionResult.Ok(changed = true)
    }

    private fun volume(am: AudioManager, direction: Int) =
        am.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
}
