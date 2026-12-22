package com.wangzan101.ultronpro.core.learn.teach

/**
 * How to continue using the session on the hard disk after the process is restarted.
 *
 * Collection and pause cannot be continued after restarting, and are changed to stopped.
 * Conversations that are already being summarized but the draft has not been saved must be returned to the summary and sorted again: only the summary is allowed to write the draft and the reason for the failure.
 * The stopover would have kept the demonstration "failed to write a draft" and it would not have been shown if it had been written.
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
