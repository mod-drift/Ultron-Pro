package com.wangzan101.ultronpro.core.cap.image

import com.wangzan101.ultronpro.core.tool.AgentTool

/** A set of pictures: Spend one time to generate/modify pictures and save the pictures in the workspace into the album. Saved tools are only available with user permission. */
internal object ImageGroup {
    /** All declarations (the switches of this task are not recognized); used for name recognition in knownTools and running records. */
    val tools: List<AgentTool> = listOf(ImageGenerate, ImageEdit, ImageSave(ask = true))

    /** The actual tool given by this task: it does not even send a statement when it is saved and not opened. */
    fun forTask(saveEnabled: Boolean, askBeforeSave: Boolean): List<AgentTool> = buildList {
        add(ImageGenerate)
        add(ImageEdit)
        if (saveEnabled) add(ImageSave(askBeforeSave))
    }
}
