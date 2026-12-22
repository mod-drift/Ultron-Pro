package com.wangzan101.ultronpro.voice.ui

import android.Manifest
import com.wangzan101.ultronpro.ui.components.PermissionDenial

/**
 * A sign that the recording permission has been denied (see [PermissionDenial] for general practice). Each entry is recorded in its own prefs file ([InputBar] press and hold to speak, [Call] to talk),
 * Keys are all `mic_denied`; file names and keys already exist on the user phone and cannot be changed.
 */
internal object MicDenial {
    val InputBar = PermissionDenial("voice_input", "mic_denied", Manifest.permission.RECORD_AUDIO)
    val Call = PermissionDenial("voice_call", "mic_denied", Manifest.permission.RECORD_AUDIO)
}
