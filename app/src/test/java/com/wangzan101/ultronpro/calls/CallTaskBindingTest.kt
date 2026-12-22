package com.wangzan101.ultronpro.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallTaskBindingTest {
    @Test fun `handoff keeps the confirmed call objective until the carrier call ends`() {
        val carrierCall = Any()
        val binding = CallTaskBinding(carrierCall)
        val questions = mutableListOf("Make sure it's closed at what time today")
        val brief = CallTaskBrief("Ask for business hours", questions, "We'll be at the shop tonight", "No reservations")
        binding.bind(brief)

        // The AI session may release its work and the owner may edit the next draft.
        // Neither event ends or changes the already bound carrier call's objective.
        questions[0] = "Next call"
        val afterHandoff = binding.visibleFor(carrierCall, true, true)
        assertEquals("Ask for business hours", afterHandoff?.goal)
        assertEquals(listOf("Make sure it's closed at what time today"), afterHandoff?.questions)
        assertEquals("We'll be at the shop tonight", afterHandoff?.context)
        assertEquals("No reservations", afterHandoff?.constraints)

        binding.end()
        assertNull(binding.visibleFor(carrierCall, true, true))
        // An obsolete outgoing callback after disconnected/removed must not resurrect it.
        binding.bind(brief)
        assertNull(binding.visibleFor(carrierCall, true, true))
    }

    @Test fun `unbound or failed outgoing attempts never appear on another carrier call`() {
        val attemptedCall = Any()
        val unrelatedCall = Any()
        val failedAttempt = CallTaskBinding(attemptedCall)
        assertNull(failedAttempt.visibleFor(attemptedCall, true, true))
        assertNull(failedAttempt.visibleFor(unrelatedCall, true, true))

        failedAttempt.end()
        val next = CallTaskBinding(unrelatedCall)
        assertNull(next.visibleFor(unrelatedCall, true, true))
        next.bind(CallTaskBrief("New Independence Goals"))
        assertEquals("New Independence Goals", next.visibleFor(unrelatedCall, true, true)?.goal)
        assertNull(failedAttempt.visibleFor(unrelatedCall, true, true))
    }

    @Test fun `multiple calls hide context and removing one cannot move its task to the survivor`() {
        val firstCall = Any()
        val secondCall = Any()
        val first = CallTaskBinding(firstCall)
        val second = CallTaskBinding(secondCall)
        first.bind(CallTaskBrief("First target"))
        val calls = mutableListOf(firstCall)
        assertEquals("First target", first.visibleFor(calls.singleOrNull(), true, true)?.goal)

        calls.add(secondCall)
        assertNull(first.visibleFor(calls.singleOrNull(), true, true))
        assertNull(second.visibleFor(calls.singleOrNull(), true, true))
        first.end()
        calls.remove(firstCall)
        assertNull(first.visibleFor(calls.singleOrNull(), true, true))
        assertNull(second.visibleFor(calls.singleOrNull(), true, true))
    }

    @Test fun `service loss and non carrier details hide context and service destruction clears it`() {
        val call = Any()
        val binding = CallTaskBinding(call)
        binding.bind(CallTaskBrief("This is the target"))
        assertNull(binding.visibleFor(call, false, true))
        assertNull(binding.visibleFor(call, true, false))
        assertNull(binding.visibleFor(null, true, true))
        binding.end() // Runtime onCallRemoved, also delivered by service onUnbind/onDestroy.
        assertNull(binding.visibleFor(call, true, true))
    }

    @Test fun `confirmed snapshot is not replaced by a later work or another call identity`() {
        val call = Any()
        val binding = CallTaskBinding(call)
        binding.bind(CallTaskBrief("We have confirmed the target"))
        binding.bind(CallTaskBrief("Targets for later editing"))
        assertEquals("We have confirmed the target", binding.visibleFor(call, true, true)?.goal)
        assertNull(binding.visibleFor(Any(), true, true))
    }
}
