package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.RunDeliveryIds

/**
 * The "stop" of the list of cancelled channels that are missing is the "thinking" position that was given to the channel when it was registered, according to the mission
 * Only deleted when the results and questions are delivered; the canceled ones in the queue will not start or finish the race, and will remain until this space is filled.
 * The number contains the task number ([RunDeliveryIds.result]). The platform finds and deletes it according to the registration confirmation rules; the statement is the same as that of being stopped after starting.
 */
internal fun queuedCancelDelivery(peer: ChannelPeer, runKey: String, threadId: String): Delivery.Result =
    TaskService.resultDelivery(RunDeliveryIds.result(runKey), threadId, TaskState.Cancelled, null)
