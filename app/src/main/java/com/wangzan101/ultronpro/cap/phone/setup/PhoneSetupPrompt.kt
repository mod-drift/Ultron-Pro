package com.wangzan101.ultronpro.cap.phone.setup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The mission was conducted by mobile phone, a built-in assistant, but did not raise his hand while running: the dialogue page was set at the end of the question and answer cycle with a line "Go set."
 * Web page and file tasks will not encounter this. Created by [com.wangzan101.ultronpro.cap.phone.PhoneServices], the task is shared with the conversation page.
 */
class PhoneSetupPrompt(context: Context) {
    /** The run where the phone is found to be not ready: the conversation it is in, and (when the running record can be opened) its number; the conversation page will hang the prompt under that wheel accordingly. */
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

    /** Auto-induction when first opened; no automatic entry after reading (completed or "later" ordered). */
    fun guideSeen(): Boolean = prefs.getBoolean(SEEN, false)

    fun markGuideSeen() {
        prefs.edit().putBoolean(SEEN, true).apply()
    }

    private companion object {
        const val PREFS = "phone_setup"
        const val SEEN = "guide_seen"
    }
}
