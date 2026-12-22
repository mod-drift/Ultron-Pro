package com.wangzan101.ultronpro.cap.phone

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult

/**
 * Volume and media keys (see [com.wangzan101.ultronpro.core.screen.uistate.PressKeys.DEVICE]): handed over to the system audio service for processing, and the entire machine takes effect.
 * There is no need to open an app or the injection permission of the built-in assistant. Android general interface: The volume is adjusted according to the current sound that the system should adjust (playing, incoming call ringtone...),
 * And display the system volume bar; the media keys are sent to the player that is playing.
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
