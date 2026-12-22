package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.action.ConfirmChoice

/**
 * Channel entry verifies the owner, question number and confirmation authority here; ordinary new messages always open new tasks, stop commands ([ChannelCommands]) and
 * The government has already been able to provide a comprehensive response to the crisis, except for the response when it is agreed (to return to 1, and to return to 1, all the others are not agreed).
 */
class ChannelGateway(
    private val owners: OwnerIdentity,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val route: Route,
) {
    interface Route {
        suspend fun newTask(peer: ChannelPeer, messageId: String, text: String)
        suspend fun answer(threadId: String, askId: String, text: String): Boolean
        suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice): Boolean
        suspend fun stop(runId: RunId)
        suspend fun cancelAsk(threadId: String)
        /**
         * The owner issued a stop command ([ChannelCommands.isStop]): Stop the running and queued tasks in this conversation, and try your best to reply.
         * Unsupported platforms will still be used as new tasks.
         */
        suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) = newTask(peer, messageId, text)
    }

    fun start(channel: Channel): AutoCloseable = channel.start(ChannelInputSink { input ->
        if (input.peer.channelId != channel.id || !owners.isOwner(input.peer)) return@ChannelInputSink
        when (input) {
            is ChannelInput.Stop -> route.stop(input.runId)
            is ChannelInput.Text -> {
                // Stop commands are not scheduled behind the stuck task (#861); those who respond explicitly to ULTRON-PRO questions will remain on the list of answers
                if (input.replyToAskId == null && ChannelCommands.isStop(input.text)) {
                    route.stopThread(input.peer, input.messageId, input.text)
                    channel.acknowledge(input.messageId)
                    return@ChannelInputSink
                }
                val ask = activeAsk(input.peer.threadId)
                // Waiting for the owner to agree (dial, reset empty): Returning to 1 is agreed, and the other responses are not agreed, and no other task is called
                if (ask?.kind == Delivery.Ask.Kind.Confirm && (input.replyToAskId == null || input.replyToAskId == ask.askId)) {
                    val approve = ChannelCommands.isApproval(input.text)
                    // That question just came to an end: "1" is over, and it's not gonna be a new assignment
                    if (route.confirm(input.peer.threadId, ask.askId, if (approve) ConfirmChoice.Once else ConfirmChoice.Deny) || approve) {
                        channel.acknowledge(input.messageId)
                    } else route.newTask(input.peer, input.messageId, input.text)
                    return@ChannelInputSink
                }
                if (input.replyToAskId != null && ask?.askId == input.replyToAskId && ask.kind == Delivery.Ask.Kind.Input) {
                    if (route.answer(input.peer.threadId, ask.askId, input.text)) channel.acknowledge(input.messageId)
                } else if (input.replyToAskId != null && input.requireMatchingAsk) {
                    channel.acknowledge(input.messageId)
                } else {
                    if (ask != null) route.cancelAsk(input.peer.threadId)
                    route.newTask(input.peer, input.messageId, input.text)
                }
            }
            is ChannelInput.Confirm -> {
                val ask = activeAsk(input.peer.threadId)
                if (ask?.askId == input.askId && ask.kind == Delivery.Ask.Kind.Confirm && channel.confirms) {
                    route.confirm(input.peer.threadId, ask.askId, input.choice)
                }
            }
        }
    })
}
