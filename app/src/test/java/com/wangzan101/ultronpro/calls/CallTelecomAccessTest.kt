package com.wangzan101.ultronpro.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CallTelecomAccessTest {
    @Test fun recognizesExactShellPermissionDenialWithoutLeakingRawOutput() {
        val privateSuffix = "private-device-data"
        val output = """
            Exception occurred while executing 'set':
            java.lang.SecurityException: uid 2000 does not have android.permission.MANAGE_APP_OPS_MODES. $privateSuffix
        """.trimIndent()
        for (exitCode in listOf(255, 0)) {
            val result = CallTelecomCommandOutcome.classify(exitCode, output)
            assertEquals(CallTelecomCommandOutcome.SHELL_APP_OPS_DENIED, result)
            assertEquals(
                "The system restricts ADB to modify call management permissions (lack of MANAGE_APP_OPS_MODES) and cannot enable Phone Companion",
                result.appOpsFailureMessage?.model,
            )
            assertFalse(result.appOpsFailureMessage!!.model.contains(privateSuffix))
        }
    }

    @Test fun successfulCommandWithDefaultReadbackReportsSystemRejection() {
        val result = CallTelecomCommandOutcome.classify(0, "")
        val readBack = CallPolicy.previousAppOpMode("No operations.\nDefault mode: default")
        assertEquals("The system reads back with default, which cannot enable the telephone partner",
            result.verificationFailure(readBack, false)?.model)
    }

    @Test fun defaultAppOpAcceptsAnEffectivePackageGrant() {
        assertEquals(null, CallTelecomCommandOutcome.OK.verificationFailure("default", true)?.model)
    }

    @Test fun failedReadbackIsNotReportedAsPermissionDenied() {
        assertEquals("The authorization command has been executed but cannot be read back to call management access status. Please try again",
            CallTelecomCommandOutcome.OK.verificationFailure(null, false)?.model)
    }

    @Test fun allowedAppOpStillRequiresTelecomPermission() {
        assertEquals("Phone management privileges read back to allow, but the system call service is still not authorized to enable the telephone partner",
            CallTelecomCommandOutcome.OK.verificationFailure("allow", false)?.model)
        assertEquals(null, CallTelecomCommandOutcome.OK.verificationFailure("allow", true)?.model)
    }

    @Test fun commandFailuresTakePriorityAndUnknownReadbackNeverLeaks() {
        for (outcome in listOf(CallTelecomCommandOutcome.FAILED, CallTelecomCommandOutcome.SHELL_APP_OPS_DENIED)) {
            assertEquals(outcome.appOpsFailureMessage?.model, outcome.verificationFailure("allow", true)?.model)
        }
        assertEquals("The authorization command has been executed but cannot be read back to call management access status. Please try again",
            CallTelecomCommandOutcome.OK.verificationFailure("private-device-data", false)?.model)
        for (mode in listOf("ignore", "deny", "errored", "foreground")) {
            assertEquals("The system reads back with $mode, which cannot enable the telephone partner",
                CallTelecomCommandOutcome.OK.verificationFailure(mode, true)?.model)
        }
    }

    @Test fun unknownFailuresDoNotSuggestShellAppOpsPermissionDenial() {
        listOf(
            "java.lang.SecurityException: uid 2000 does not have android.permission.GRANT_RUNTIME_PERMISSIONS.",
            "java.lang.SecurityException: uid 10123 does not have android.permission.MANAGE_APP_OPS_MODES.",
            "log: read MANAGE_APP_OPS_MODES",
            "Unknown command: set",
        ).forEach {
            val result = CallTelecomCommandOutcome.classify(255, it)
            assertEquals(CallTelecomCommandOutcome.FAILED, result)
            assertEquals("System does not grant access to management", result.appOpsFailureMessage?.model)
        }
        assertEquals(CallTelecomCommandOutcome.OK, CallTelecomCommandOutcome.classify(0, ""))
    }

    @Test fun setupFromAnEarlierBootIsRedoneOnlyOnce() {
        assertEquals(true, preparedOnEarlierBoot("144", "145", preparedThisBoot = false))
        assertFalse(preparedOnEarlierBoot("145", "145", preparedThisBoot = false))
        assertFalse(preparedOnEarlierBoot("144", "145", preparedThisBoot = true))
        // Turned off (record removed) or never set up: nothing to redo.
        assertFalse(preparedOnEarlierBoot(null, "145", preparedThisBoot = false))
    }
}
