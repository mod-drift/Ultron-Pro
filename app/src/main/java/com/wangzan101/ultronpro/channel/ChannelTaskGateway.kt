package com.wangzan101.ultronpro.channel

import android.content.Context
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.ChannelGateway
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.OwnerIdentity
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.task.replyStopped

/**
 * A unified entrance for remote channels to enter the task system: start tasks with new messages, answer questions, stop, and reply when paused [TaskService]
 * and application task status. Each channel only hands over its own [Channel] and owner identity, and no longer writes the same route.
 */
fun channelTaskGateway(context: Context, owners: OwnerIdentity, channel: () -> Channel): ChannelGateway {
    val app = context.applicationContext as UltronProApp
    return ChannelGateway(
        owners,
        { threadId -> app.taskState.asking(threadId)?.activeAsk },
        object : ChannelGateway.Route {
            override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String) {
                ChannelActivity.touch(context, peer.channelId)
                TaskService.startChannel(context, peer, messageId, text)
            }

            override suspend fun answer(threadId: String, askId: String, text: String): Boolean {
                ChannelActivity.touch(context, channel().id)
                return app.taskState.asking(threadId)?.answerFromChannel(text, askId) == true
            }

            override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice): Boolean {
                ChannelActivity.touch(context, channel().id)
                return app.taskState.asking(threadId)?.confirmFromChannel(choice, askId) == true
            }
            override suspend fun stop(runId: RunId) = TaskService.cancel(context, runId.value)
            override suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) =
                replyStopped(app.outbox, channel(), peer, messageId, TaskService.stopChannelThread(context, peer))

            override suspend fun cancelAsk(threadId: String) {
                val run = app.taskState.asking(threadId) ?: return
                run.activeAsk?.askId?.let(run::cancelAsk)
            }
        },
    )
}
