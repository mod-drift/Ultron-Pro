package com.wangzan101.ultronpro.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.wangzan101.ultronpro.assistant.AssistantSession

/** Each time the system calls the default digital assistant, it requests a session; The interface and logic are both [AssistantSession]. The full name on the list cannot be changed. */
class UltronProVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistantSession(this)
}
