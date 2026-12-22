package com.wangzan101.ultronpro.channel

import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.RunDeliveryIds
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * The "thinking" message from the remote channel is in place
 * It will also be listed above the progress and pictures halfway through), and delete the placeholder for this task after sending it out. Note by task ([RunDeliveryIds]) instead of conversation,
 * Several tasks lined up in the same conversation were deleted; the result was to clear the record of the mission. [T] is the channel's own message number.
 */
class ChannelPlaceholders<T : Any> {
    private val byRun = ConcurrentHashMap<String, T>()

    /** [delivery] Just sent with [messageId]; it is recorded when registering and confirming. */
    fun sent(delivery: Delivery, messageId: T?) {
        if (messageId == null || !RunDeliveryIds.isAccepted(delivery)) return
        RunDeliveryIds.runKey(delivery)?.let { byRun[it] = messageId }
    }

    /** The result or question has been sent as a new message: delete the placeholder for this task. If you cannot delete it, keep it. */
    suspend fun retire(delivery: Delivery, delete: suspend (T) -> Unit) {
        if (delivery !is Delivery.Result && delivery !is Delivery.Ask) return
        val id = RunDeliveryIds.runKey(delivery)?.let(byRun::remove) ?: return
        try {
            delete(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}
