package com.wangzan101.ultronpro.cap.phone.shell

/**
 * The judgment of swapping out and restoring the clipboard does not touch the system clipboard, which is convenient for single testing.
 * Read the clipboard may be squeaked: the contents are empty, but the "doesn't have content" "content description" indicates yes. It's not clear at this point that "it was empty."
 * And "with content but not seen" can't be read, can't be empty or covered.
 */
internal object ShellClip {
    enum class Read {
        /** It is indeed empty (the content, presence, and description all say no). */
        Empty,
        /** Read the content. */
        Has,
        /** There is content but cannot be read. */
        Unreadable,
    }

    fun read(clipPresent: Boolean, hasPrimaryClip: Boolean, descriptionPresent: Boolean): Read = when {
        clipPresent -> Read.Has
        hasPrimaryClip || descriptionPresent -> Read.Unreadable
        else -> Read.Empty
    }

    /** Restore the current clipboard appearance. */
    enum class Now { Ours, Empty, Other, Unreadable }

    enum class Restore {
        /** Put the user back. */
        PutBack,
        /** It turns out to be empty, clear ULTRON-PRO. */
        Clear,
        /** Unmoved: The user copied something else midway, or cannot read it at the moment. */
        Leave,
    }

    /**
     * [priorEmpty] is true, which means that what is read before swapping out is indeed empty (if it cannot be read, it will not be swapped out at all).
     * The clipboard has been cleared by others (for example, the system automatically clears it regularly) and the original content is put back: the empty clipboard is not something newly copied by the user.
     * Putting it back does not cover the user; without putting it back, the user loses the original.
     */
    fun restore(priorEmpty: Boolean, now: Now): Restore = when (now) {
        Now.Ours -> if (priorEmpty) Restore.Clear else Restore.PutBack
        Now.Empty -> if (priorEmpty) Restore.Leave else Restore.PutBack
        Now.Other, Now.Unreadable -> Restore.Leave
    }
}
