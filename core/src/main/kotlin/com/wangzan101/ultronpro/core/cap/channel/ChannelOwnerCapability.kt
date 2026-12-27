package com.wangzan101.ultronpro.core.cap.channel

import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Deliver task results to the message channels bound by the host (WeChat, Telegram, Discord, Slack) as an exit;
 * Binding verification, deduplication, and actual sending are all on the app side; the core only recognizes this interface.
 */
interface ChannelOwnerPort {
    /** The channel ID that the owner has bound and can now receive messages; The first is the default target when no channel is specified. */
    fun channels(): List<String>

    /** [channel] Send to the default channel when empty; Specify unbound channels and report as truthful but unusable. */
    suspend fun send(text: String, channel: String? = null): ChannelOwnerResult
}

/**
 * The ending of a single push. [Uncertain] is "handed over to the channel but no confirmation received," just like failing, truthfully telling the model, and no automatic resubmission allowed;
 * [message] is the truth shown to the model (reasons for failure and unavailability), and the results are presented as-is.
 */
data class ChannelOwnerResult(val status: Status, val message: String? = null) {
    enum class Status { Delivered, Uncertain, Failed, Unavailable }
}

/**
 * Channel push capability: When the owner binds the channel and the app side has a delivery export, it provides channel_send_owner to the model; Whether to release or not is decided by the model according to the user's words.
 * When the port is empty, no tools or paragraphs are output (the assembly layer decides whether to install it accordingly; see the anonymous provider included in TaskTools).
 */
internal class ChannelOwnerCapability(private val port: ChannelOwnerPort?) : Capability {
    override val id: String = CHANNEL_OWNER

    override fun status(): CapabilityStatus =
        if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("owner push channel not bound")

    override fun tools(): List<AgentTool> = if (port == null) emptyList() else channelOwnerAgentTools

    override fun sections(env: PromptEnv): List<String> {
        if (port == null || !env.isOpen(id) || SEND_OWNER !in env.offered) return emptyList()
        val bound = port.channels()
        val where = if (bound.isEmpty()) "No channel is bound right now; a send will report unavailable. "
            else "Bound channels: ${bound.joinToString()} (default: ${bound.first()}). "
        return listOf(SECTION_HEAD + where + SECTION_TAIL)
    }

    override fun onTaskStart(ctx: ToolContext) {
        port?.let { ctx[KEY] = it }
    }

    companion object {
        const val CHANNEL_OWNER = "channel_owner"
        const val SEND_OWNER = "channel_send_owner"
        /** The maximum number of characters allowed to push the main text at once. The length of individual lines for each channel is divided by the channel itself. */
        const val TEXT_MAX = 4000
        val KEY = CapabilityKey<ChannelOwnerPort>(CHANNEL_OWNER)

        /** Code of conduct: Tools are provided with system prompts when provided. */
        private const val SECTION_HEAD = "Owner channel push: the owner's messaging chat (WeChat, Telegram, Discord or Slack) can receive this task's result. " +
            "Use it only when the user asked to get the result or be told there, in any wording or turn. "
        private const val SECTION_TAIL =
            "Call channel_send_owner once, when the task is done, with only the final result and any honest uncertainty; " +
            "pass channel only when the user named one. " +
            "A delivered status means the channel accepted the text, not that the owner has read it. " +
            "If delivery fails or is uncertain, report exactly that and never resend on your own. " +
            "Never use a messaging app or a browser chat as a substitute for this tool."
    }
}

/** The full tool of this ability; Stateless, port entered the tool context at the start of the task via [ChannelOwnerCapability.KEY]. */
internal val channelOwnerAgentTools: List<AgentTool> = listOf(ChannelSendOwner())

private class ChannelSendOwner : AgentTool {
    override val capability = ChannelOwnerCapability.CHANNEL_OWNER
    override val verb = Verb.ChannelSendOwner
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef(
        ChannelOwnerCapability.SEND_OWNER,
        Prompts.tool(ChannelOwnerCapability.SEND_OWNER),
        mapOf(
            "text" to str("Final result text to deliver to the owner's bound chat."),
            "channel" to str("Which bound channel to use; omit for the default.", listOf("wechat", "telegram", "discord", "slack")),
        ),
        listOf("text"),
    )

    /** If the capability is not in assembly (no exit), the tool is missing, double confirmation. */
    override fun available(ctx: ToolContext) = ctx[ChannelOwnerCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx[ChannelOwnerCapability.KEY]
            ?: return ToolExecution(buildJsonObject {
                put("ok", false)
                put("error", "channel_owner_unavailable")
                put("status", ChannelOwnerResult.Status.Unavailable.name.lowercase())
            })
        val text = a.str("text", min = 1, max = ChannelOwnerCapability.TEXT_MAX)!!
        val result = port.send(text, a.str("channel"))
        return ToolExecution(buildJsonObject {
            put("ok", result.status == ChannelOwnerResult.Status.Delivered)
            put("status", result.status.name.lowercase())
            result.message?.let { put("text", it) }
        })
    }
}
