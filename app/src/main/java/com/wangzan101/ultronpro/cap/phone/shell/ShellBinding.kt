package com.wangzan101.ultronpro.cap.phone.shell

import kotlinx.coroutines.flow.StateFlow
import com.wangzan101.ultronpro.shell.IUltronProShell

/** A connection to the shell identity service; [SharedShell] Binding/unbinding by reference count, callers only consider these items. */
interface ShellBinding {
    /** During binding, it is the service interface; otherwise, it is null. */
    val shell: StateFlow<IUltronProShell?>

    /** It was connected and still needed, but now it's broken. Reconnect or unbind and then reset. */
    val dropped: StateFlow<Boolean>

    fun bind()

    /** After unbinding, no virtual screen, mute, or clipboard changes remain. */
    fun unbind()

    /** "Reconnect": If you disconnect and cannot reconnect automatically, manually try again. */
    fun reconnect()
}
