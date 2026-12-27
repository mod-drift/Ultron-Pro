package com.wangzan101.ultronpro.cap.phonedata

import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Every time the built-in assistant connects (becomes running), it completes the phone's data permissions at once. The settings page says "can read directly" is the real thing.
 * When using a certain type of data, it still supplements and reads it first ([ShellBroker.ensure]), but here it is done ahead of schedule; Ignoring what can't be fixed, the original path through the interface continues.
 */
internal object PhoneDataAutoGrant {
    suspend fun watch(status: Flow<BuiltinShellStatus>, grant: suspend () -> Unit) {
        status.distinctUntilChanged().collect { s ->
            if (s == BuiltinShellStatus.Running) runCatching { grant() }
        }
    }
}
