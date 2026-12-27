package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.device.access.AppAccessState
import com.wangzan101.ultronpro.core.proactive.NoticeDecision
import com.wangzan101.ultronpro.core.proactive.NoticeFilter
import com.wangzan101.ultronpro.core.proactive.NoticeInbox
import com.wangzan101.ultronpro.core.proactive.NoticeRecord

/**
 * The "App Access" setting looks like this now: [blocked] is the disabled package name.
 * If "Application Access" cannot be read, the list is counted as empty and released as usual (consistent with the task).
 */
data class AppGate(val blocked: Set<String>) {
    companion object {
        /** Come from the portion stored in 'App Access.' */
        fun of(state: AppAccessState) = AppGate(state.blocked)
    }
}

/** What apps disabled in "App Access" look like in proactive capabilities: non-generalizing; After banning, remove all items you have already accepted. All the ProactiveRuntime serial coroutines are upgraded. */
internal object BlockedApps {
    /** Can the app's notifications now be read (package name before reading content?). */
    fun readable(pkg: String, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decidePackage(pkg, allowed, gate.blocked) == NoticeDecision.Keep

    /** Is this notice accepted now (after cleaning and dismantling, go through it again?). */
    fun admits(r: NoticeRecord, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decide(r, allowed, gate.blocked) == NoticeDecision.Keep

    /** Can this app now be summarized: checked, not disabled in "App Access", not ULTRON-PRO itself? */
    fun learnEligible(pkg: String, allowed: Set<String>, blocked: Set<String>): Boolean =
        pkg in allowed && pkg !in blocked && !NoticeFilter.isSelf(pkg)

    /**
     * Disabled apps have changed ([blocked] is now the whole version): their records have been removed from the inbox (decisions and reminders follow the inbox),
     * If the current decision request is theirs, cancel it; remove the events pending induction; cancel the induction request currently being sent (click [learnEligible] on the induction side).
     * The original notices and summarizing sentences they preserved were also removed.
     */
    fun purge(blocked: Set<String>, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        inbox.removePackages { it !in blocked }
        triage.dropApps { it !in blocked }
        learn.forgetApps(blocked)
    }

    /** "Application Access" has changed ([gate] is the current version): clear the disabled version once ([purge]), then have the judgment re-checked—clear first, then review; the disabled one won't be sent again. */
    fun accessChanged(gate: AppGate, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        purge(gate.blocked, inbox, triage, learn)
        triage.poke()
    }
}
