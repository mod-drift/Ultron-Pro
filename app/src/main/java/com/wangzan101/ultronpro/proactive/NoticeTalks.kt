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
 * Reminder Dialogue: When users open reminders, ULTRON-PRO writes the selected notifications as their own messages (see how to write messages).
 * [com.wangzan101.ultronpro.core.proactive.NoticeTalk]; How to recognize and treat that round depends on [NoticeTurn]).
 *
 * - One per day: Open it again on the same day and write it in the same conversation; After a day, or if the conversation is deleted by a user, a new one is created.
 *   "Which one is today" is recorded in [ProactivePrefs.hintTalk] (only the conversation ID and day).
 * - After writing, set it to 'the conversation the user is currently in' in: the floating window card picks up the message, the user replies in the card, and the task runs within that conversation;
 *   Back in ULTRON-PRO, you see the same conversation, which can continue.
 * - The notification title and body are only finalized at this moment (conversation file, like other conversations, unencrypted): don't write reminders if you haven't clicked them.
 */
class NoticeTalks(
    private val store: ConversationStore,
    private val prefs: ProactivePrefs,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * The message you want to write, and the title you use when starting a new conversation. [shown] is the number of messages actually listed (the first few of the ones handed to it):
     * Only these few items are marked as viewed. If a message can't be listed, you can't count it as a view—if the user doesn't see it, the reminder number is zero, and you won't see it again.
     */
    class Draft(val message: String, val title: String, val shown: Int)

    private val lock = Mutex()

    /**
     * The user clicked on the reminder: sent the few messages from [board] that haven't been viewed yet (new ones first) to [draft] to write a message, and put it in today's reminder conversation. These messages are marked as viewed.
     * Returns the ID of that conversation. [draft] Gives null (nothing to write): Writes nothing, returns a reminder dialog that exists today (none is null).
     *
     * Only do one at a time: tap twice, click both entrances simultaneously, and wait for the previous one to finish writing and count as viewing, so you won't write the same items twice.
     * Only count the items listed in the message as viewed ([Draft.shown]; New arrivals during writing or messages that can't be listed don't count—click again to continue listing).
     * Write the conversation file on [io]; If you can't write it, just throw it out as usual; those few points don't count as being read.
     */
    suspend fun open(board: NoticeHints, nowMs: Long, draft: (List<NoticeHint>) -> Draft?): String? = lock.withLock {
        val fresh = board.state.value.list.filter { !it.seen }
        var shown = 0
        withContext(io) {
            val d = draft(fresh) ?: return@withContext today(nowMs)
            post(d.message, d.title, nowMs).also { shown = d.shown.coerceIn(0, fresh.size) }
        }.also { board.markSeen(fresh.take(shown)) }
    }

    /** Today's reminder conversation; If it's never opened, it's already yesterday, or deleted is null. */
    @Synchronized fun today(nowMs: Long): String? =
        prefs.hintTalk?.takeIf { (id, day) -> day == dayOf(nowMs) && store.turns(id).isNotEmpty() }?.first

    /**
     * Write [message] as a round of ULTRON-PRO in the reminder dialog (if there is no user), and set this conversation as the current conversation; [title] Only used when starting a new conversation.
     * Returns the conversation ID. If you can't write it, just throw it out as usual, up to the caller (those reminders aren't considered viewed).
     */
    @Synchronized fun post(message: String, title: String, nowMs: Long): String {
        val existing = today(nowMs)
        val id = existing ?: store.newConversation()
        store.append(id, Turn("", message, "succeeded", runId = NoticeTurn.RUN_PREFIX + newId()))
        if (existing == null) {
            // If there are no users in the first round, you can't create a title (automatic naming only looks at conversations without a turn): write your own
            store.setTitle(id, title)
            prefs.hintTalk = id to dayOf(nowMs)
        }
        store.setCurrent(CurrentChat.Open(id))
        return id
    }

    private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()
}
