package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.core.device.shell.HelperLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import com.wangzan101.ultronpro.shell.IUltronProShell

/**
 * Connection to the built-in assistant. The assistant process is resident and does not end with unbinding: have it undo the changes made during unbinding ([IUltronProShell.releaseAll]),
 * The effect is the same as the end of the service; When binding again, use the binder in your hand. If you don't have an assistant, have a watchdog set up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BuiltinShellConnection(hub: HelperHub, need: () -> Unit) : ShellBinding {
    // Single-threaded: Undo and next release are executed in a first-order order; Undo is a synchronous binder call without placing the main thread
    private val link = HelperLink(
        hub.shell,
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
        release = { it.releaseAll() },
        need = need,
    )

    override val shell: StateFlow<IUltronProShell?> get() = link.shell
    override val dropped: StateFlow<Boolean> get() = link.dropped
    override fun bind() = link.bind()
    override fun unbind() = link.unbind()
    override fun reconnect() = link.reconnect()
}
