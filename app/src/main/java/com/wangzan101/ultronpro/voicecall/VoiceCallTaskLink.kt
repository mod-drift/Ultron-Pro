package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.core.agent.Turn as ChatTurn
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase

/** Opens the run-in " running" when you click a page; returns the session where the task is opened. */
object VoiceCallTaskLink {
    /**
     * [liveRun] is the run that this task is running at the moment, [savedTurns] is the rounds saved in its session.
     * The one in the queue has not started running yet. The last run is stored in the session and will not be used for impersonation. The one in the queue only recognizes the current run;
     * The last run is the one that was last recorded (it has just finished but has not been taken down yet), otherwise it is the last recorded run in the session.
     */
    fun runFor(phase: DeskTaskPhase, liveRun: String?, savedTurns: () -> List<ChatTurn>): String? = when (phase) {
        DeskTaskPhase.Queued -> null
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> liveRun
        DeskTaskPhase.Done, DeskTaskPhase.Failed, DeskTaskPhase.Cancelled ->
            liveRun ?: savedTurns().lastOrNull { it.runId != null }?.runId
    }
}
