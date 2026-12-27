package com.wangzan101.ultronpro.calls

/**
 * Whether the voices of both parties are normal or not, users no longer need to test it themselves before checking: they will be asked once after the first call made by the AI (only asked once per installation,
 * If you ask, record it as [CallSettings.claimAudioCheck]). If you answer "not normal", turn off automatic answering, and add "mobile phone call audio" to the preparation list.
 */
internal fun CallRuntime.askAudioCheckOnce(callId: String) {
    if (settings.claimAudioCheck()) notifications.audioCheck(callId)
}

/** The answer in the notification: "Abnormal" turns off automatic answering (background standby is stopped along with the setting), "Normal" only closes the notification. */
fun CallRuntime.answerAudioCheck(ok: Boolean) {
    if (!ok) runCatching { synchronized(settings) { settings.save(settings.state.value.copy(autoAnswer = false, audioCheckFailed = true)) } }
    notifications.audioCheckAnswered(turnedOff = !ok)
}
