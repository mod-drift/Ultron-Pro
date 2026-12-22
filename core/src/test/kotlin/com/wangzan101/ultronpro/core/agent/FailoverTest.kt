package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.net.ProxyFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Switching decision table for Project 3: Which errors should be replaced with the next one, and which ones should not be replaced, pinned on a category-by-category basis. */
class FailoverTest {
    @Test fun quotaSwitchesImmediately() {
        assertEquals(1, Failover.nextIndex(ModelError.QuotaExceeded(), 0, 3))
    }

    @Test fun modelSideFailuresSwitch() {
        assertEquals(1, Failover.nextIndex(ModelError.Auth(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.IllegalHeader("Authorization"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ModelNotFound("x"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ModelNotAvailable("x"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ToolsUnsupported("x"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.SignInExpired(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.AccountPlanNotAllowed("xAI"), 0, 3))
        assertEquals(2, Failover.nextIndex(ModelError.ChatGptLimitReached(), 1, 3))
        assertEquals(1, Failover.nextIndex(ModelError.ChatGptNotEligible(), 0, 3))
    }

    @Test fun transientFailuresSwitchAfterRetryGivesUp() {
        assertEquals(1, Failover.nextIndex(ModelError.RateLimited(null), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Server(503), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Server(400), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Network(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.StreamCut(), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.Proxy(ProxyFailure.Unreachable), 0, 3))
    }

    @Test fun groupUnavailableSwitchesToNextChainLink() {
        // No one in the group can use / anymore: the next one is on the chain with a health model
        assertEquals(1, Failover.nextIndex(ModelError.GroupUnavailable("g"), 0, 3))
        assertEquals(1, Failover.nextIndex(ModelError.GroupExhausted("g"), 0, 3))
        assertNull(Failover.nextIndex(ModelError.GroupUnavailable("g"), 1, 2))
    }

    @Test fun nonModelFailuresDoNotSwitch() {
        assertNull(Failover.nextIndex(ModelError.ContentRefused(), 0, 3))
        assertNull(Failover.nextIndex(ModelError.BadResponse("x"), 0, 3))
        // Bad frame / stream-by-flow: replace the next one after the re-test is exhausted
        assertEquals(1, Failover.nextIndex(ModelError.BadResponse("x", inStream = true), 0, 3))
        assertNull(Failover.nextIndex(ModelError.ContextTooLong(), 0, 3))
        assertNull(Failover.nextIndex(ModelError.ReasoningEffortRejected("x"), 0, 3))
    }

    @Test fun chainEndDoesNotSwitch() {
        assertNull(Failover.nextIndex(ModelError.QuotaExceeded(), 2, 3))
        assertNull(Failover.nextIndex(ModelError.QuotaExceeded(), 0, 1))
    }
}
