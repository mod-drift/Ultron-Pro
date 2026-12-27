package com.wangzan101.ultronpro.cap.phone.setup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tasks are required on a phone, but the built-in assistant doesn't raise a hand while running: the chat page has a line saying "Go to settings" below that Q&A.
 * Webpage and file-type tasks won't be encountered here. Create one by [com.wangzan101.ultronpro.cap.phone.PhoneServices], and the task is shared with the dialog page.
 */
class PhoneSetupPrompt(context: Context) {
    /** The last run when the phone was not ready: the conversation it was in and its number (when the run record was open); The conversation page then hangs the prompt below that round. */
    data class Need(val conversationId: String?, val runId: String?)

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _needed = MutableStateFlow<Need?>(null)
    val needed: StateFlow<Need?> = _needed.asStateFlow()

    fun request(conversationId: String?, runId: String?) {
        _needed.value = Need(conversationId, runId)
    }

    fun clear() {
        _needed.value = null
    }

    /** Boot automatically enters the first time it is opened; After viewing (or clicking "Later"), it will no longer enter automatically. */
    fun guideSeen(): Boolean = prefs.getBoolean(SEEN, false)

    fun markGuideSeen() {
        prefs.edit().putBoolean(SEEN, true).apply()
    }

    private companion object {
        const val PREFS = "phone_setup"
        const val SEEN = "guide_seen"
    }
}
