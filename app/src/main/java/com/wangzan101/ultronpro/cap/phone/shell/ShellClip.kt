package com.wangzan101.ultronpro.cap.phone.shell

/**
 * Clipboard replacement and restore judgments, without touching the system clipboard, making individual testing easier.
 * Reading the clipboard may be quietly blocked by the system: the retrieved content is empty, but the "Content Exists" and "Content Description" show yes. At this point, it's hard to tell 'it was empty'
 * and "content but not visible" are treated as unreadable and cannot be cleared or overwritten as empty.
 */
internal object ShellClip {
    enum class Read {
        /** It is indeed empty (content, existence, and description all say nothing). */
        Empty,
        /** Read the content. */
        Has,
        /** There is content but it cannot be read. */
        Unreadable,
    }

    fun read(clipPresent: Boolean, hasPrimaryClip: Boolean, descriptionPresent: Boolean): Read = when {
        clipPresent -> Read.Has
        hasPrimaryClip || descriptionPresent -> Read.Unreadable
        else -> Read.Empty
    }

    /** Restoring the clipboard to its current state. */
    enum class Now { Ours, Empty, Other, Unreadable }

    enum class Restore {
        /** Put the user's original data back. */
        PutBack,
        /** It turns out to be empty, so clear the ULTRON-PRO one. */
        Clear,
        /** Inactive: The user copies something else midway or cannot read it at this moment. */
        Leave,
    }

    /**
     * [priorEmpty] to true means that what is read before switching out is indeed empty (if it cannot be read, it will not be swapped at all).
     * If the clipboard is cleared by someone else (for example, the system automatically clears it at scheduled times), and the original content is restored: the empty clipboard is not something the user has just copied,
     * Putting it back won't overwrite the user's content; If you don't put it back, the user's original will be lost.
     */
    fun restore(priorEmpty: Boolean, now: Now): Restore = when (now) {
        Now.Ours -> if (priorEmpty) Restore.Clear else Restore.PutBack
        Now.Empty -> if (priorEmpty) Restore.Leave else Restore.PutBack
        Now.Other, Now.Unreadable -> Restore.Leave
    }
}
