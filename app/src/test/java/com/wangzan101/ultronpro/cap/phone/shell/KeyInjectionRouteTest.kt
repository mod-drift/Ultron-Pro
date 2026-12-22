package com.wangzan101.ultronpro.cap.phone.shell

import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Routing for key injection: when parsing to the uid of the task at the top of the virtual screen, use directional injection (directly cast to that window, not affected by the global input focus.
 * Otherwise, the return key will be cast to the main screen focus and cannot be received by the App on the virtual screen); if it cannot be parsed, it will return to non-directional injection.
 *
 * The "back is not effective on virtual screen": injectKey never deciphered the target uid before, and has been injected undirected.
 */
class KeyInjectionRouteTest {
    @Test fun resolvesUidOnAndroid13Plus() {
        assertEquals(10086, ShellService.resolveTargetUid(sdkInt = 33, packageName = "com.foo", userId = 0) { _, _ -> 10086 })
    }

    @Test fun belowAndroid13HasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 32, packageName = "com.foo", userId = 0) { _, _ -> 10086 })
    }

    @Test fun nullPackageHasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 33, packageName = null, userId = 0) { _, _ -> 10086 })
    }

    @Test fun missingPackageHasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 33, packageName = "com.foo", userId = 0) { _, _ -> -1 })
    }

    /** When INJECT_EVENTS is missing, the system throws SecurityException, and the reflection call will be wrapped (#1107); other failures are not considered rejected. */
    @Test fun permissionDenialIsRecognisedThroughReflectionWrapping() {
        val denied = SecurityException("Injecting input events requires the caller to have the INJECT_EVENTS permission.")
        assertTrue(ShellService.deniedByPermission(InvocationTargetException(denied)))
        assertTrue(ShellService.deniedByPermission(denied))
        assertFalse(ShellService.deniedByPermission(InvocationTargetException(IllegalArgumentException())))
        assertFalse(ShellService.deniedByPermission(NoSuchMethodException("injectInputEvent")))
    }
}
