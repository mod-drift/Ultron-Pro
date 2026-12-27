package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage

/**
 * Can a single run be considered "accomplished" to learn: drafting personal skills and app knowledge, recording and counting success paths through experience,
 * The trial skills and app knowledge are only asked about this point.
 *
 * Look at the outcome after submitting the answer ([OutcomeJudge]), not the final verification: submitting the answer ([TaskState.Succeeded]), the ending is [[RunOutcome.Done],
 * Values not matched after one return; Checking that those who ran ([TaskState.Succeeded.reviewed]) also had to verify passing—they ran but didn't pass and still blocked; if they didn't run, they wouldn't block.
 */
object LearnGate {
    fun done(end: TaskState, outcome: RunOutcome): Boolean =
        end is TaskState.Succeeded && outcome == RunOutcome.Done && end.unconfirmed.isEmpty() && !end.doubtful

    /**
     * This operation was not a memorable route: the route was open, the route was completed ([done]), and the route number was taken from the event where the operation was taken.
     * Target with the user's screen not remembering: meaning on the screen, following the textual route that won't match next time.
     */
    fun shouldSaveRoute(routesOn: Boolean, end: TaskState, outcome: RunOutcome, runId: String?, goal: String): Boolean =
        routesOn && done(end, outcome) && runId != null && !UserScreenMessage.has(goal)
}
