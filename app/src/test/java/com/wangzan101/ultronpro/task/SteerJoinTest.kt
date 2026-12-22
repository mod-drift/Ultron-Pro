package com.wangzan101.ultronpro.task

import org.junit.Assert.assertEquals
import org.junit.Test

class SteerJoinTest {
    private val notes = listOf(
        SteerNote("m1", "Change to \"D\" day", SteerState.Received),
        SteerNote("m2", "And look at the day after tomorrow", SteerState.Received),
    )

    //A batch of two-sentence interruptions are given to the model together: the interrupted paragraph is only attached to the first sentence, not the second sentence
    @Test fun interruptedReplyGoesToTheFirstSteerOfTheBatch() {
        val join = SteerJoin()
        join.interrupted("It's clear today")
        val after = join.joined(join.joined(notes, "m1"), "m2")
        assertEquals(listOf(SteerState.Joined, SteerState.Joined), after.map { it.state })
        assertEquals(listOf("It's clear today", null), after.map { it.interrupted })
    }

    // I'm not interrupting anything. I'm just changing my course
    @Test fun steerWithoutInterruptionOnlyChangesState() {
        val after = SteerJoin().joined(notes, "m2")
        assertEquals(listOf(SteerState.Received, SteerState.Joined), after.map { it.state })
        assertEquals(listOf(null, null), after.map { it.interrupted })
    }

    // Ex-in-situ: the next series of plugs will not be put on the last one
    @Test fun interruptedReplyIsUsedOnce() {
        val join = SteerJoin()
        join.interrupted("It's clear today")
        val first = join.joined(notes, "m1")
        val second = join.joined(first + SteerNote("m3", "Forget it", SteerState.Received), "m3")
        assertEquals(listOf("It's clear today", null, null), second.map { it.interrupted })
    }

    // The replies that were already completed before the interposition are also on the first sentence of this batch, separately from the interrupted ones
    @Test fun finishedReplyGoesToTheFirstSteerAndIsUsedOnce() {
        val join = SteerJoin()
        join.finished("Photocosynthesis is a process.")
        val after = join.joined(join.joined(notes, "m1"), "m2")
        assertEquals(listOf("Photocosynthesis is a process.", null), after.map { it.finished })
        assertEquals(listOf(null, null), after.map { it.interrupted })
    }

    @Test fun remoteStatusExcludesLocalMessagesAndDistinguishesReceiptConsumptionAndDiscard() {
        val local = SteerNote("local", "phone-only text", SteerState.Joined)
        val remote = SteerNote("remote", "only today", SteerState.Received, remote = true)
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteSteer("remote", "received")), remoteSteers(listOf(local, remote)))
        val joined = SteerJoin().joined(listOf(local, remote), "remote")
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteSteer("remote", "joined")), remoteSteers(joined))
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteSteer("remote", "not_applied")),
            remoteSteers(listOf(remote.copy(state = SteerState.Cancelled))))
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteSteer("remote", "not_applied")),
            remoteSteers(listOf(local, remote), finished = true))
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteSteer("remote", "joined")),
            remoteSteers(joined, finished = true))
    }

    // Remote plug-in was not possible; if it was a withdrawal, it was not useful, and not much external; no computer was reported to the computer if it was withdrawn on the phone
    @Test fun withdrawnMapsToNotAppliedAndLocalWithdrawalsStayHidden() {
        val remote = SteerNote("remote", "only today", SteerState.Withdrawn, remote = true)
        val local = SteerNote("local", "phone-only text", SteerState.Withdrawn)
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteSteer("remote", "not_applied")), remoteSteers(listOf(local, remote)))
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteSteer("remote", "not_applied")),
            remoteSteers(listOf(local, remote), finished = true))
    }
}
