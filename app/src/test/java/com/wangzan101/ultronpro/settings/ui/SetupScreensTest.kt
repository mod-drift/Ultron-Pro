package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFailure
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.PhoneSetupFlow
import com.wangzan101.ultronpro.core.device.shell.SetupInputs
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which screen to draw on the boot page: the user only opens accessibility, and the rest are automatic; the result is one of three options: success, manual switching, or computer switching. */
class SetupScreensTest {
    private val a11yOff = SetupInputs(false, false, BuiltinShellStatus.NotPaired, accessibility = false, accessibilityFirst = true, accessibilityConfirmationPending = true)
    private val a11yOn = a11yOff.copy(accessibility = true)
    private fun pick(i: SetupInputs, auto: Boolean = true, assisting: Boolean = false) =
        SetupScreens.pick(PhoneSetupFlow.view(i), i.wirelessMissing, auto, assisting)

    @Test fun startsWithTurningOnAccessibility() = assertEquals(SetupScreen.Start, pick(a11yOff))

    @Test fun waitsForTheUserToStartAfterAccessibilityIsOn() {
        assertEquals(SetupScreen.Ready, pick(a11yOn))
        // Automatically set the halfway back to the ULTRON-PRO: same screen and then to the next point
        assertEquals(SetupScreen.Ready, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true)))
    }

    @Test fun showsProgressWhileUltronProTapsOrConnects() {
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false), assisting = true))
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Connecting)))
    }

    @Test fun failuresAndManualChoiceUseTheChecklist() {
        assertEquals(SetupScreen.Checklist, pick(a11yOn, auto = false))
        val failed = a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
        assertEquals(SetupScreen.Checklist, pick(failed))
    }

    @Test fun phonesWithoutWirelessDebuggingGoToTheComputerOnceUsbDebuggingIsOn() {
        val missing = a11yOn.copy(accessibilityConfirmationPending = false, wirelessMissing = true, wirelessDebugging = null)
        // The first two steps are not ready: Auto-engineer options and USB debugging first
        assertEquals(SetupScreen.Ready, pick(missing))
        assertEquals(SetupScreen.Running, pick(missing, assisting = true))
        // Okay. Auto and manual, it's a computer command
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true)))
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true), auto = false))
    }

    @Test fun huaweiWithTheHiddenWirelessSwitchAlsoGoesToTheComputer() {
        val hidden = a11yOn.copy(
            accessibilityConfirmationPending = false, developerOptions = true, usbDebugging = true,
            wirelessDebugging = false, wirelessMissing = true,
        )
        assertEquals(SetupScreen.Computer, pick(hidden))
    }
}
