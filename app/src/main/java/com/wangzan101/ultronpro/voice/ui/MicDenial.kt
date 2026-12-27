package com.wangzan101.ultronpro.voice.ui

import android.Manifest
import com.wangzan101.ultronpro.ui.components.PermissionDenial

/**
 * A sign that recording permission has been denied (see [PermissionDenial] for general practice). Each entry is recorded in its own prefs file ([InputBar] press and hold to talk, [Call] to talk),
 * The keys are all `mic_denied`; the file name and key already exist on the user’s phone and cannot be changed.
 */
internal object MicDenial {
    val InputBar = PermissionDenial("voice_input", "mic_denied", Manifest.permission.RECORD_AUDIO)
    val Call = PermissionDenial("voice_call", "mic_denied", Manifest.permission.RECORD_AUDIO)
}
