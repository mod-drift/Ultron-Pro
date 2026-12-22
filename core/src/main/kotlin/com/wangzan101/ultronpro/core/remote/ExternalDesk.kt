package com.wangzan101.ultronpro.core.remote

/**
 * If another AI (via MCP) is handed over to ULTRON-PRO, go here: it enters the front desk of a conversation, which is the same path and the same reply queue as the user typing in ULTRON-PRO.
 * The tasks assigned, words spoken, and files are all in that conversation. Open it on your phone and continue chatting. Implemented in app.
 * The authorized source is the owner himself: you can do the same things as on your mobile phone.
 */
interface ExternalDesk {
    /**
     * Submit a sentence [text] (user’s original words). When [conversation] is empty, it will continue the most recent conversation of this AI (when [new] is true, it will open a new one).
     * Wait for this round of front desk to finish speaking before returning, up to [waitMs] (determined by [holdMs]); when [Reply.replying] is true before finishing speaking, use [read] to continue taking it.
     * [attachments] is the upload number that has been passed. A sentence with attachments is directly assigned as a task just like in ULTRON-PRO.
     */
    suspend fun send(caller: Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): Reply

    /**
     * A new section of dialogue after the cursor [cursor]; if there is no cursor, the entire section will be given. If you have nothing new worth saying, just wait, at most [waitMs]:
     * ULTRON-PRO has spoken, has something to wait for the user, and returns immediately when it is finished; for ordinary step-by-step progress, it does not wake up separately, but will be given together with the next time, no more steps.
     */
    suspend fun read(caller: Caller, conversation: String, cursor: String?, waitMs: Long): Reply

    /** Recent conversations (including those opened on mobile phones), new ones first. */
    fun list(caller: Caller): List<Line>

    /** A file in the conversation, read a section starting from [offset]. */
    fun file(conversation: String, id: String, offset: Long): FileChunk

    /** Pass files in: same as the task API for uploading in chunks; null when the phone does not support files. */
    val uploads: RemoteUploads?

    /** The maximum length of time a call of [caller] can be held without replying (see [ClientHolds]); it is not filled in by the other party. */
    fun holdMs(caller: Caller): Long = ClientHolds.START_MS

    /** The client of [caller] gave up (closed the connection) when waiting for [afterMs] in a call. */
    fun gaveUp(caller: Caller, afterMs: Long) {}

    /** Who says: [key] who does it think it is? */
    data class Caller(val key: String, val label: String)

    /**
     * Return once: [conversation] is the conversation number; [text] is the new thing in the conversation during this period (see DeskTranscript for writing method); [cursor] will be brought back next time.
     * [note] is a sentence that should be transferred to the user as it is (for example, the previous conversation has been deleted).
     */
    data class Reply(
        val conversation: String,
        val text: String,
        val cursor: String,
        val replying: Boolean = false,
        val note: String? = null,
    )

    /** A conversation in the list: title, where it comes from (null if opened on mobile phone), time of recent change, and what is being done (those lines on the task board). */
    data class Line(val conversation: String, val title: String, val via: String?, val updatedAt: Long?, val active: String?)

    /** Reads a paragraph: [nextOffset] was read out of null; [mime] was given the whole file once in the picture, and the AI was read directly as the image. */
    class FileChunk(val name: String, val mime: String, val size: Long, val sha256: String?, val offset: Long, val data: ByteArray, val nextOffset: Long?)

    /** A sentence that can be transferred to the user as it is (no model, dialogue cannot be found...). */
    class Refused(message: String) : Exception(message)
}
