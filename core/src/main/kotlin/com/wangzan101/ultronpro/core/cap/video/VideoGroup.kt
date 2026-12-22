package com.wangzan101.ultronpro.core.cap.video

import com.wangzan101.ultronpro.core.tool.AgentTool

internal object VideoGroup {
    val tools: List<AgentTool> = listOf(VideoFrames, VideoInfoTool, VideoSave, VideoGenerate)
}
