package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage

/**
 * Can a single operation be used as a "do it" for the drafting of personal skills and App knowledge, recording of experience routes and counting of success,
 * If you want to convert trial skills and App knowledge into formal applications, you only need to ask this question.
 *
 * Look at the outcome of the judgment after handing in the answer ([OutcomeJudge]), do not look at the final verification: after handing in the answer ([TaskState.Succeeded]), the outcome is [RunOutcome.Done],
 * There is no return of values that have not matched after one time; if the verification has been run ([TaskState.Succeeded.reviewed]), it must be verified that it has passed - if it has been run but failed, it will still be blocked, if it has not been run, it will not be blocked.
 */
object LearnGate {
    fun done(end: TaskState, outcome: RunOutcome): Boolean =
        end is TaskState.Succeeded && outcome == RunOutcome.Done && end.unconfirmed.isEmpty() && !end.doubtful

    /**
     * Whether this run is recorded as an experience route: the route is open, completed ([done]), and has a run number (the route is taken from the placed event).
     * The target is missing from the user screen: it means on the screen, the next time the word line does not match.
     */
    fun shouldSaveRoute(routesOn: Boolean, end: TaskState, outcome: RunOutcome, runId: String?, goal: String): Boolean =
        routesOn && done(end, outcome) && runId != null && !UserScreenMessage.has(goal)
}
