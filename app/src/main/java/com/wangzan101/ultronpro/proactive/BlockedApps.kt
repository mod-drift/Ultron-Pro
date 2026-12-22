package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.device.access.AppAccessState
import com.wangzan101.ultronpro.core.proactive.NoticeDecision
import com.wangzan101.ultronpro.core.proactive.NoticeFilter
import com.wangzan101.ultronpro.core.proactive.NoticeInbox
import com.wangzan101.ultronpro.core.proactive.NoticeRecord

/**
 * The application access setup looks like it's a disabled package name.
 * The list is empty and is always available when the "Applicable Access" cannot be read (in line with the mission).
 */
data class AppGate(val blocked: Set<String>) {
    companion object {
        /** The same thing that happened in the blog, which was written in the blog, was written in the blog. */
        fun of(state: AppAccessState) = AppGate(state.blocked)
    }
}

/** The image of App in the active capacity that is disabled in the Applied Access: do not summarize; after disablement, it is taken off together. Both are on the ProactiveRuntime string. */
internal object BlockedApps {
    /** Whether the notification of this App can be read now (the package name level, before reading the content). */
    fun readable(pkg: String, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decidePackage(pkg, allowed, gate.blocked) == NoticeDecision.Keep

    /** Whether to accept this notification now (read it again after cleaning and disassembling it). */
    fun admits(r: NoticeRecord, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decide(r, allowed, gate.blocked) == NoticeDecision.Keep

    /** This App can now be summed up: checked, not disabled in the "Application Access" and not ULTRON-PRO itself. */
    fun learnEligible(pkg: String, allowed: Set<String>, blocked: Set<String>): Boolean =
        pkg in allowed && pkg !in blocked && !NoticeFilter.isSelf(pkg)

    /**
     * The banned apps have changed ([blocked] is now the entire list): their records are removed from the inbox (judgment results and reminders follow the inbox),
     * The judgment request being sent is canceled if it belongs to them, the events to be summarized are removed, and the summary request being sent is canceled (press [learnEligible] on the summary side to confirm),
     * The original text of the notice and the summarized sentences they contain are also removed.
     */
    fun purge(blocked: Set<String>, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        inbox.removePackages { it !in blocked }
        triage.dropApps { it !in blocked }
        learn.forgetApps(blocked)
    }

    /** The app access changed ([gate] is now): clean up the disabled one and let the decision re-read it -- first clear it, then the disabled one will not be sent again. */
    fun accessChanged(gate: AppGate, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        purge(gate.blocked, inbox, triage, learn)
        triage.poke()
    }
}
