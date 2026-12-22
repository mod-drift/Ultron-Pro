package com.wangzan101.ultronpro.core.learn.teach

import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill

/**
 * The arrangement is completed and the draft has been saved, but the process was killed before the session could be written to disk:
 * Press `learned_from` during recovery to retrieve the pending draft of the same trajectory without repeated generation.
 */
object TeachPending {
    fun find(drafts: Map<String, PersonalSkill>, traceId: String): Pair<String, PersonalSkill>? {
        val marker = TeachSkill.PREFIX + traceId
        return drafts.entries.firstOrNull { it.value.learnedFrom == marker }?.toPair()
    }
}
