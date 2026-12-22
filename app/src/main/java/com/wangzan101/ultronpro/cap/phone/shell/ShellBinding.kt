package com.wangzan101.ultronpro.cap.phone.shell

import kotlinx.coroutines.flow.StateFlow
import com.wangzan101.ultronpro.shell.IUltronProShell

/** A connection to the shell identity service; [SharedShell] binds/unbinds by reference count, the caller only sees these. */
interface ShellBinding {
    /** It is the service interface when connected during binding, otherwise it is null. */
    val shell: StateFlow<IUltronProShell?>

    /** Connected, still needed, but now disconnected. Reconnect or unbind and reset. */
    val dropped: StateFlow<Boolean>

    fun bind()

    /** No virtual screen, mute and clipboard changes will be left after unbinding. */
    fun unbind()

    /** "Reconnection": Try again manually when it is not automatically reconnected after disconnection. */
    fun reconnect()
}
