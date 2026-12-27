package com.wangzan101.ultronpro.core.general

import com.wangzan101.ultronpro.core.tool.AgentTool

/** General tools (not on any screen): waiting, review, ask the user, confirm, hand over to the user, handle obstacles, complete the achievement not completed, check knowledge and skills, write down skills as requested by the user, remember, check records from previous rounds of this conversation. In the order they are sent to the model. */
internal object GeneralGroup {
    val tools: List<AgentTool> = listOf(
        Wait, ViewPastScreens, ViewUserScreen, AskUser, RequestConfirmation, HandToUser, HandleObstacle, EndNotDone,
        KnowledgeSearch, KnowledgeRead, SkillSearch, SkillRead, SkillSave, SkillImportTool, MemorySearch, MemorySave, MemoryEdit, ProfileEdit, HistoryRead, NoticesRead, WebSearchTool, WebFetchTool, ScheduleTask, SpawnAgent,
        TaskMemorySearch, TaskMemoryTimeline, TaskMemoryStepRead,
        com.wangzan101.ultronpro.core.self.SettingsList, com.wangzan101.ultronpro.core.self.SettingsSet,
    ) + com.wangzan101.ultronpro.core.self.SelfGroup.tools
}
