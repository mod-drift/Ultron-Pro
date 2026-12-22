package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.core.device.shell.HelperLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import com.wangzan101.ultronpro.shell.IUltronProShell

/**
 * Built-in assistant connection. The assistant process is resident and does not end with unbinding: when unbinding, let it undo this change ([IUltronProShell.releaseAll]),
 * The effect is the same as the end of service; directly use the Binder in hand when rebinding. If there is no assistant, ask the watchdog to pick one up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BuiltinShellConnection(hub: HelperHub, need: () -> Unit) : ShellBinding {
    // One-line: Undo and next release sequence; undo sync binder calls without main route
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
