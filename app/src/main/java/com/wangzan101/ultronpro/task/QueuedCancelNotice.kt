package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.RunDeliveryIds

/**
 * The channel task that was canceled in the queue owes a "stopped" message to the channel: a "Thinking" placeholder was sent when the channel task was registered, and the placeholder is recorded as a task.
 * It will only be deleted when the results and questions are delivered; the canceled ones in the queue will not start or finish the run, and will be kept until the space is filled.
 * The number contains the task number ([RunDeliveryIds.result]), and the platform finds and deletes it according to the registration confirmation rules; the statement is the same as that of being stopped after starting.
 */
internal fun queuedCancelDelivery(peer: ChannelPeer, runKey: String, threadId: String): Delivery.Result =
    TaskService.resultDelivery(RunDeliveryIds.result(runKey), threadId, TaskState.Cancelled, null)
