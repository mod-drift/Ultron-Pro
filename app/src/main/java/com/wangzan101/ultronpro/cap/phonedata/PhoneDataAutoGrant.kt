package com.wangzan101.ultronpro.cap.phonedata

import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The "readable" text is true when the embedded assistant is connected (and is in the process of running) and it completes the data on the cell phone once and for all.
 * When a certain type of data is usually used, it is still necessary to first fill it in and then read it ([ShellBroker.ensure]). Here it is just done in advance; if it cannot be filled in, it is ignored and the original route through the interface is still used.
 */
internal object PhoneDataAutoGrant {
    suspend fun watch(status: Flow<BuiltinShellStatus>, grant: suspend () -> Unit) {
        status.distinctUntilChanged().collect { s ->
            if (s == BuiltinShellStatus.Running) runCatching { grant() }
        }
    }
}
