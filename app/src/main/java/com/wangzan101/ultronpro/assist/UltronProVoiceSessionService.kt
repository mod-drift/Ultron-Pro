package com.wangzan101.ultronpro.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.wangzan101.ultronpro.assistant.AssistantSession

/** Every time the system calls the default digital assistant, it asks for a session; the interface and logic are all in [AssistantSession]. The full name in the list cannot be changed. */
class UltronProVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistantSession(this)
}
