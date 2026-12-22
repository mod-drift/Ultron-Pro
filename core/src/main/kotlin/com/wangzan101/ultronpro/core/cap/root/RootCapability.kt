package com.wangzan101.ultronpro.core.cap.root

import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext

internal const val ROOT = "root"

/** Here. root Port of the running command:Already root The phone's on the phone. The user has turned on "Absolutely." UltronPro Implementation root Command when App Give,Or you won't.(And the tools are not registered.)。 */
interface RootPort {
    /** Run [command] as root, up to [timeoutMs]. Will block and switch to the IO thread by itself. */
    suspend fun run(command: String, timeoutMs: Long): RootRun
}

/** The end of a root command. */
sealed interface RootRun {
    /**
     * ran away. [stdout] and [stderr] can keep up to 1 MB each, and any excess will be discarded and included in [droppedBytes]; [timedOut]: The time limit is over.
     */
    data class Done(
        val exitCode: Int, val timedOut: Boolean, val stdout: String, val stderr: String, val droppedBytes: Long, val durationMs: Long,
    ) : RootRun

    /** su rejected (the user revoked authorization in the root manager). */
    data object Denied : RootRun

    /** su did not reply. */
    data object NoAnswer : RootRun

    /** su cannot be found on the phone. */
    data object Unavailable : RootRun
}

/**
 * root command: a tool [RootRunCommand]. It is installed only when the user opens it and the App provides a port; it does not move the screen and does not close it (there is only one tool).
 * Ask the user first when asking for commands that will change things (tools are declared by parameters, see [RootRunCommand.approvalRisk]).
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
