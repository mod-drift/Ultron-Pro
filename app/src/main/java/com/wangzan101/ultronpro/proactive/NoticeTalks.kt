package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.CurrentChat
import com.wangzan101.ultronpro.core.agent.NoticeTurn
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.proactive.NoticeHint
import com.wangzan101.ultronpro.core.proactive.NoticeHints
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reminder dialogue: When the user clicks on the reminder, ULTRON-PRO writes the selected notifications as his own message and puts them in (see how to write the message)
 * [com.wangzan101.ultronpro.core.proactive.NoticeTalk]; How to recognize and treat that round [NoticeTurn]).
 *
 * - One per day: Open it again on the same day and write it in the same conversation; after one day or the conversation is deleted by the user, open a new one.
 *   "Today is which" is written in [ProactivePrefs.hintTalk] (only talking to id and days).
 * - Write it down as "the conversation of the user at the moment": the card that is hanging the window goes on, the user goes back to the card and the mission runs in this conversation;
 * When you return to ULTRON-PRO, you will see the same dialogue, so you can continue talking.
 * - The title and text of the notification are not written until this moment (the conversation file is not encrypted like other conversations): reminders that have not been clicked will not be written.
 */
class NoticeTalks(
    private val store: ConversationStore,
    private val prefs: ProactivePrefs,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * The message to be written and the title to be used when opening a new conversation. [shown] is the number of messages actually listed (the first few of the messages handed to it):
     *Only these are marked as viewed. A message that cannot be listed cannot be counted as viewed - the user has not seen them, but the number of reminders has been reset to zero, and they can no longer be seen.
     */
    class Draft(val message: String, val title: String, val shown: Int)

    private val lock = Mutex()

    /**
     * Users have called: handing over to [draft] the unreadable items (new ones before) into today's reminder dialogue, which are recorded as being written.
     * Return the id of that conversation. [draft] For null (nothing to write): write nothing and return the reminder dialogue that exists today (nothing is null).
     *
     * Only do one at a time: click twice, click both entries at the same time, the latter one will have to wait until the previous one is finished and will be recorded as seen, so the same items will not be written twice.
     * Only those items listed in the message will be recorded as viewed ([Draft.shown]; new ones during the writing process, and messages that cannot be listed will not be counted - click again to continue listing).
     * Write the dialogue file on [io]; if it cannot be written, it will be thrown as usual, and those few items will not be counted as read.
     */
    suspend fun open(board: NoticeHints, nowMs: Long, draft: (List<NoticeHint>) -> Draft?): String? = lock.withLock {
        val fresh = board.state.value.list.filter { !it.seen }
        var shown = 0
        withContext(io) {
            val d = draft(fresh) ?: return@withContext today(nowMs)
            post(d.message, d.title, nowMs).also { shown = d.shown.coerceIn(0, fresh.size) }
        }.also { board.markSeen(fresh.take(shown)) }
    }

    /** Today’s reminder dialogue; those that have not been opened, were already yesterday, or have been deleted are null. */
    @Synchronized fun today(nowMs: Long): String? =
        prefs.hintTalk?.takeIf { (id, day) -> day == dayOf(nowMs) && store.turns(id).isNotEmpty() }?.first

    /**
     * Write [message] as a reminder of a round of ULTRON-PRO in the conversation (if there is no user), and set this conversation as the current conversation; [title] is only used when opening a new conversation.
     * Returns the conversation id. If it cannot be written, it will be thrown as usual, and it is decided by the caller (those reminders are not counted as seen).
     */
    @Synchronized fun post(message: String, title: String, nowMs: Long): String {
        val existing = today(nowMs)
        val id = existing ?: store.newConversation()
        store.append(id, Turn("", message, "succeeded", runId = NoticeTurn.RUN_PREFIX + newId()))
        if (existing == null) {
            // If you don't have a user in the first round, you can't get a title
            store.setTitle(id, title)
            prefs.hintTalk = id to dayOf(nowMs)
        }
        store.setCurrent(CurrentChat.Open(id))
        return id
    }

    private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()
}
