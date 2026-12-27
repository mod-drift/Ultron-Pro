package com.wangzan101.ultronpro.core.cap.root

import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext

internal const val ROOT = "root"

/** Port for running commands as root: On a rooted phone, when the user enables "Allow ULTRON-PRO to execute root commands," the app provides it; otherwise, it is not provided (the tool does not register it). */
interface RootPort {
    /** Run [command] as root, at most [timeoutMs]. It will block, so it switches to the IO thread itself. */
    suspend fun run(command: String, timeoutMs: Long): RootRun
}

/** The ending of a root command. */
sealed interface RootRun {
    /**
     * He ran away. [stdout], [[stderr] Each can retain up to 1 MB; any excess is discarded and counted toward [droppedBytes]; [timedOut]: The time limit has ended.
     */
    data class Done(
        val exitCode: Int, val timedOut: Boolean, val stdout: String, val stderr: String, val droppedBytes: Long, val durationMs: Long,
    ) : RootRun

    /** su denied (user revoked authorization in root manager). */
    data object Denied : RootRun

    /** Su didn't reply. */
    data object NoAnswer : RootRun

    /** I can't find su on my phone. */
    data object Unavailable : RootRun
}

/**
 * root command: a tool [RootRunCommand]. Only when the user opens it and the app provides the port will it be installed; No screen moving, no stowing (only one tool).
 * When commands that modify something, first ask the user (tools declare by parameters, see [RootRunCommand.approvalRisk]).
 */
internal class RootCapability(val port: RootPort) : Capability {
    override val id = ROOT

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = RootGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (RootGroup.tools.any { it.name in env.offered }) listOf(env.gate(Prompts.capability(ROOT))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    companion object {
        val KEY = CapabilityKey<RootCapability>(ROOT)
    }
}

internal val ToolContext.rootPort: RootPort? get() = this[RootCapability.KEY]?.port
