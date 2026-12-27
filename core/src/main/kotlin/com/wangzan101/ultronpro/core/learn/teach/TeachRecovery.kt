package com.wangzan101.ultronpro.core.learn.teach

/**
 * How to continue using the session on the hard drive after a process restarts.
 *
 * Collecting and pausing can no longer be resumed after restarting; the system will be marked as stopped.
 * Sessions that are already summarizing but not yet saved a draft must be returned to the summary for reorganization: only in the summary can draft and failure reasons be included.
 * Stopping at summarizing will keep the demonstration stuck on "not drafted," and even if the draft is completed, it won't show up.
 */
object TeachRecovery {
    fun afterLoad(session: TeachSession): TeachSession = when {
        session.phase == TeachPhase.Recording || session.phase == TeachPhase.Paused ->
            session.copy(phase = TeachPhase.Interrupted)
        session.phase == TeachPhase.Reviewing && session.draftId == null ->
            session.copy(phase = TeachPhase.Drafting)
        else -> session
    }
}
