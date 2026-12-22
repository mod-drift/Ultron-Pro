package com.wangzan101.ultronpro.voice

/**
 * Generation token of playback request: Each new playback request (begin) invalidates all previous generations, and the same is true for active stop (invalidate).
 * The file writing completion callback of the old request and the MediaPlayer callback (prepared/completion/error/focus) are first compared with [owns],
 * Discard if you do not match - the old request does not string to the new request when you cross the page and quickly switch.
 * Only read and write in the main thread.
 */
internal class PlaybackTickets {
    private var generation = 0L

    /** New playback request: invalidate all previous generations and return this generation. */
    fun begin(): Long = ++generation

    /** Active stop: callbacks that have been issued and are still on the way (such as prepare is completed) will be invalidated. */
    fun invalidate() {
        generation++
    }

    /** [ticket] Is it the current generation: only if it is allowed to change the player status. */
    fun owns(ticket: Long): Boolean = ticket == generation
}
