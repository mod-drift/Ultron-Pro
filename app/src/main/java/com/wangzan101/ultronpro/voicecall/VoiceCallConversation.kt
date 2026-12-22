package com.wangzan101.ultronpro.voicecall

/** Which conversation a call should be hung on: each time it is opened, it must fall into the same conversation. Only the previous call can be connected. */
object VoiceCallConversation {
    /**
     * [showing] is the conversation currently open on the chat page. The task session sent by the front desk ([parentOf] gives the foreground session) does not answer the call and picks up its foreground session;
     * When the chat page is blank and there is a new conversation, [claim] occupies the next one (the chat page also stops at this one). It will still be the same one when it is opened next time, and a new one will not be opened every time.
     */
    fun pick(showing: String?, parentOf: (String) -> String?, claim: () -> String): String =
        showing?.let { parentOf(it) ?: it } ?: claim()
}
