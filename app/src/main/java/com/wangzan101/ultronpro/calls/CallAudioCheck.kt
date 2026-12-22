package com.wangzan101.ultronpro.calls

/**
 * Users are no longer required to test whether the voices on both sides are normal before checking: they will be asked once after the first AI call is over (only asked once per installation,
 * Asking for [CallSettings.claimAudioCheck], "unnormal" answers, you turn off the automatic phone and prepare a list of "phone calls."
 */
internal fun CallRuntime.askAudioCheckOnce(callId: String) {
    if (settings.claimAudioCheck()) notifications.audioCheck(callId)
}

/** The reply in the circular is "unnormal" and "normal" is only collected when it is off the radio (backstage standby with the setup). */
fun CallRuntime.answerAudioCheck(ok: Boolean) {
    if (!ok) runCatching { synchronized(settings) { settings.save(settings.state.value.copy(autoAnswer = false, audioCheckFailed = true)) } }
    notifications.audioCheckAnswered(turnedOff = !ok)
}
