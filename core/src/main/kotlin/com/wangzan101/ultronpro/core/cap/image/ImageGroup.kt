package com.wangzan101.ultronpro.core.cap.image

import com.wangzan101.ultronpro.core.tool.AgentTool

/** One set of images: spend money once to generate/edit images, and save pictures from the workspace to your album. Saved tools are only available when the user permits. */
internal object ImageGroup {
    /** Fully declare (do not recognize the switch for this task); Used for knownTools and runtime record recognition. */
    val tools: List<AgentTool> = listOf(ImageGenerate, ImageEdit, ImageSave(ask = true))

    /** The actual tool provided in this task: When saving is not open, it doesn't even send a statement. */
    fun forTask(saveEnabled: Boolean, askBeforeSave: Boolean): List<AgentTool> = buildList {
        add(ImageGenerate)
        add(ImageEdit)
        if (saveEnabled) add(ImageSave(askBeforeSave))
    }
}
