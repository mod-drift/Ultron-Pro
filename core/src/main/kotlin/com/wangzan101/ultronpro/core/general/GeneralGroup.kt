package com.wangzan101.ultronpro.core.general

import com.wangzan101.ultronpro.core.tool.AgentTool

/** General Tools(Which screen does not belong to?):Wait、Look back.、Ask User、Confirm.、Hand over to user、Addressing obstacles、It's over.、Learning knowledge and skills、Write skills as required by users、Memory、Check the records of the rounds before this conversation.。By the order in which the model is sent。 */
internal object GeneralGroup {
    val tools: List<AgentTool> = listOf(
        Wait, ViewPastScreens, ViewUserScreen, AskUser, RequestConfirmation, HandToUser, HandleObstacle, EndNotDone,
        KnowledgeSearch, KnowledgeRead, SkillSearch, SkillRead, SkillSave, SkillImportTool, MemorySearch, MemorySave, MemoryEdit, ProfileEdit, HistoryRead, NoticesRead, WebSearchTool, WebFetchTool, ScheduleTask, SpawnAgent,
        TaskMemorySearch, TaskMemoryTimeline, TaskMemoryStepRead,
        com.wangzan101.ultronpro.core.self.SettingsList, com.wangzan101.ultronpro.core.self.SettingsSet,
    ) + com.wangzan101.ultronpro.core.self.SelfGroup.tools
}
