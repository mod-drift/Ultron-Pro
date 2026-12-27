package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.screen.uistate.PageDialog

/** Pop-up replies: The browser waits for this sentence before letting the page continue running. Each implementation is called only once. */
interface DialogReply {
    /** Determined; [text] Only for input box pop-ups (prompts). */
    fun accept(text: String?)
    fun dismiss()
}

sealed interface DialogAnswer {
    /** At this moment, there was no pop-up waiting for a reply. */
    data object NoDialog : DialogAnswer
    /** [textIgnored]: Text is given, but this popup is not an input box; the text is not used. */
    data class Answered(val dialog: PageDialog, val accepted: Boolean, val textIgnored: Boolean) : DialogAnswer
}

/**
 * A page with a label waiting for a reply (alert, confirm, prompt, leave page confirmation).
 * When a pop-up appears, just note it down; don't click on behalf of the user: the label is in the background; the model step is still unprocessed and hangs there. The next screen reading will still show it until [answer] or [[close].
 * Note that it does not occupy any threads: the browser only stops the script on this page, while the interface threads remain normal.
 * At the same time, the page will only have one pop-up box; If another (another frame) appears, you can cancel the old one and only keep the new one. Thread safety.
 */
class PageDialogs {
    private var pending: Pair<PageDialog, DialogReply>? = null

    /** The pop-up waiting for a reply at this moment; Not null. */
    val current: PageDialog? @Synchronized get() = pending?.first

    fun open(dialog: PageDialog, reply: DialogReply) {
        val old = synchronized(this) { pending.also { pending = dialog to reply } }
        old?.second?.dismiss()
    }

    /** Reply and clear the word; Do nothing when there is no reply to the pop-up box. */
    fun answer(accept: Boolean, text: String?): DialogAnswer {
        val (dialog, reply) = synchronized(this) { pending.also { pending = null } } ?: return DialogAnswer.NoDialog
        val prompt = dialog.kind == PageDialog.PROMPT
        if (!accept) reply.dismiss()
        else reply.accept(if (prompt) text ?: dialog.defaultText.orEmpty() else null)
        return DialogAnswer.Answered(dialog, accept, textIgnored = text != null && (!prompt || !accept))
    }

    /** When closing a tag or switching pages: press Cancel to revert to avoid the page freezing continuously. */
    fun close() {
        val old = synchronized(this) { pending.also { pending = null } }
        old?.second?.dismiss()
    }
}
