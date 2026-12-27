package com.wangzan101.ultronpro.core.remote

/**
 * If other AIs (via MCP) are handed over to ULTRON-PRO, go here: entering the foreend of a conversation, the same route and reply queue as the user typing in ULTRON-PRO,
 * Assigned tasks, conversations, and files are all in that conversation; open it on your phone and continue chatting. Implemented in the app.
 * The authorized source is the owner themselves: they can do the same things as on the phone.
 */
interface ExternalDesk {
    /**
     * Submit a sentence [text] (the user's original words). If [conversation] is empty, continue with the most recent conversation of this AI (if [new] is true, open a new one).
     * Wait until the front desk finishes speaking this round before returning, at most [waitMs] (determined by [holdMs]); If you haven't finished speaking, set [Reply.replying] to true, then use [read] to continue.
     * [attachments] is the uploaded number, and a sentence with attachments is assigned directly as a task, just like in ULTRON-PRO.
     */
    suspend fun send(caller: Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): Reply

    /**
     * A dialogue after the cursor [cursor]; If you don't bring a cursor, you get the whole segment. If there's nothing new to say, just wait, at most [waitMs]:
     * ULTRON-PRO speaks, waits for users when needed, and returns immediately after finishing; Ordinary step-by-step progress doesn't wake you up individually; it happens together with the next one, so every step is not enough.
     */
    suspend fun read(caller: Caller, conversation: String, cursor: String?, waitMs: Long): Reply

    /** Recent conversations (including those opened on the phone), with the newest ones coming first. */
    fun list(caller: Caller): List<Line>

    /** A file in a conversation, starting from [offset], read a segment. */
    fun file(conversation: String, id: String, offset: Long): FileChunk

    /** Upload files in: upload in blocks with the task API; The phone is null when the file is not supported. */
    val uploads: RemoteUploads?

    /** [caller] is the maximum time a call is held without a reply (see [ClientHolds]); Not filled out by the other party. */
    fun holdMs(caller: Caller): Long = ClientHolds.START_MS

    /** The client of [caller] abandoned (closed the connection) after waiting for [[afterMs] during a single call. */
    fun gaveUp(caller: Caller, afterMs: Long) {}

    /** Who is saying: [key] which AI (picking up its most recent conversation), [label] is the name for people to see ("through Claude"). */
    data class Caller(val key: String, val label: String)

    /**
     * Return once: [conversation] is the conversation number; [text] is something new in this conversation (see DeskTranscript for instructions); [cursor] Bring it back next time.
     * [note] is a sentence to be forwarded to the user as is (for example, the previous conversation has been deleted).
     */
    data class Reply(
        val conversation: String,
        val text: String,
        val cursor: String,
        val replying: Boolean = false,
        val note: String? = null,
    )

    /** A conversation in the list: title, where it came from (null on mobile), recent changes in moments, and ongoing tasks (those few lines on the task board). */
    data class Line(val conversation: String, val title: String, val via: String?, val updatedAt: Long?, val active: String?)

    /** Read a segment: [nextOffset] is read when it is null; [mime] When it is an image, the entire file is presented at once, and the other party's AI treats it directly as an image. */
    class FileChunk(val name: String, val mime: String, val size: Long, val sha256: String?, val offset: Long, val data: ByteArray, val nextOffset: Long?)

    /** A sentence that can be redirected to the user as is (no model, can't find ...... in the dialogue). */
    class Refused(message: String) : Exception(message)
}
