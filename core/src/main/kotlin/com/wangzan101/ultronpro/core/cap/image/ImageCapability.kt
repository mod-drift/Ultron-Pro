package com.wangzan101.ultronpro.core.cap.image

import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext

/** Image capabilities: generate, edit, and save to photo albums. If you don't configure the image model, the entire capability won't be installed, and the tools won't be provided to the model. */
const val IMAGE = "image"

internal class ImageCapability(
    val port: ImagePort?,
    val saveEnabled: Boolean,
    private val askBeforeSave: Boolean,
    val maxPerTask: Int,
) : Capability {
    override val id = IMAGE
    override val folds = true

    private var used = 0

    override fun status(): CapabilityStatus =
        if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("no image model")

    override fun tools(): List<AgentTool> = ImageGroup.forTask(saveEnabled, askBeforeSave)

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(IMAGE))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    /** Number of sheets generated or to be generated for this task; If the limit is exceeded, the tool directly refuses to spend the service provider's money. */
    @Synchronized fun reserve(count: Int): Boolean {
        if (count < 1 || used + count > maxPerTask) return false
        used += count
        return true
    }

    @Synchronized fun refund(count: Int) {
        used = (used - count).coerceAtLeast(0)
    }

    @Synchronized fun used(): Int = used

    companion object {
        val KEY = CapabilityKey<ImageCapability>(IMAGE)
    }
}
