package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.core.remote.RelayGateway
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/**
 * When matching fails, only the gateway explicitly rejects the pairing to suggest that the "ididance is invalid or expired" and the rest is universal failure.
 * If the switch or unpairing fails, the gateway will not return 401/403 and it will be said that there is a problem with the pairing code.
 */
class RelayFailureTest {
    private val rejected = RelayGateway.Failure(unauthorized = true)
    private val unreachable = RelayGateway.Failure()
    private val other = IOException("storage unavailable")

    @Test fun rejectedPairingCodeIsItsOwnReason() {
        assertEquals(RelayFailure.PairingRejected, relayFailure(pairing = true, rejected))
    }

    @Test fun gatewayAndNetworkTroubleStayGeneric() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = true, unreachable))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = true, other))
    }

    @Test fun onlyPairingCanBeReportedAsARejectedCode() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, rejected))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, unreachable))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, other))
    }

    /** What you should do when the gateway is throttling is to wait for one minute: it is a single reason and does not fall into the general prompts for people to check the address, network and pairing code. */
    @Test fun rateLimitedPairingIsItsOwnReason() {
        assertEquals(RelayFailure.PairingRateLimited, relayFailure(pairing = true, RelayGateway.Failure(rateLimited = true)))
    }

    @Test fun rateLimitingIsOnlyReportedWhilePairing() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, RelayGateway.Failure(rateLimited = true)))
    }
}
