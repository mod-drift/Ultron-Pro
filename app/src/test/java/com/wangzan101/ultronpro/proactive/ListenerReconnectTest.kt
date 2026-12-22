package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.proactive.ListenerReconnect.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class ListenerReconnectTest {
    private fun next(
        watching: Boolean = true, locked: Boolean = false, connected: Boolean = false, authorized: Boolean = true, sdk: Int = 36,
    ) = ListenerReconnect.next(watching, locked, connected, authorized, sdk)

    // Authorized, linked, tied or unconnected: re-registration of the system once
    @Test fun authorizedButStillNotConnectedReregisters() = assertEquals(Step.Reregister, next())

    @Test fun connectedIsLeftAlone() = assertEquals(Step.None, next(connected = true))

    // The screens are locked in the moment: they should never have been attached
    @Test fun lockedIsLeftAlone() = assertEquals(Step.None, next(locked = true))

    // The function is off, or the ULTRON-PRO is off
    @Test fun notWatchingIsLeftAlone() = assertEquals(Step.None, next(watching = false))

    // Notice of access lost: user authorization is not a solution to re-registration
    @Test fun unauthorizedIsLeftAlone() = assertEquals(Step.None, next(authorized = false))

    @Test fun onlyWhereTheSystemCanUnbindByName() {
        assertEquals(Step.None, next(sdk = 33))
        assertEquals(Step.Reregister, next(sdk = 34))
    }

    @Test fun theVersionMatchesThePlatformConstant() =
        assertEquals(android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE, ListenerReconnect.SDK_BY_NAME)
}
