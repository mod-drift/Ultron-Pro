package com.wangzan101.ultronpro.core.learn.teach

import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill

/**
 * Organization complete, draft saved, but session execution killed before disk write:
 * During recovery, press `learned_from` to retrieve the pending draft of the same trajectory without generating duplicates.
 */
object TeachPending {
    fun find(drafts: Map<String, PersonalSkill>, traceId: String): Pair<String, PersonalSkill>? {
        val marker = TeachSkill.PREFIX + traceId
        return drafts.entries.firstOrNull { it.value.learnedFrom == marker }?.toPair()
    }
}
