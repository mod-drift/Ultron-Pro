package com.wangzan101.ultronpro.cap.phone.shell

import android.os.Handler
import android.os.Looper

/**
 * A shell connection is shared within the process and is bound/unbound based on reference counting; a copy is created by [com.wangzan101.ultronpro.cap.phone.PhoneServices].
 * Unbinding will remove changes such as the virtual screen on the shell side, so tasks and startup recovery cannot be bound to one and then unbundled. [create] Create a connection when using it for the first time.
 */
class SharedShell(private val create: () -> ShellBinding) {
    private var connection: ShellBinding? = null
    private var users = 0
    private val main = Handler(Looper.getMainLooper())

    @Synchronized
    fun acquire(): ShellBinding {
        val c = connection ?: create().also { connection = it }
        if (users++ == 0) onMain { c.bind() }
        return c
    }

    @Synchronized
    fun release() {
        check(users > 0) { "release without acquire" }
        if (--users == 0) {
            val c = connection
            onMain { synchronized(this) { if (users == 0) c?.unbind() } }
        }
    }

    /** "Reconnection": Ask the doordog to rise again when tied without an assistant; do nothing without a tie. */
    @Synchronized
    fun reconnect() {
        connection?.takeIf { users > 0 }?.reconnect()
    }

    // Tie / untie it to the main thread to avoid a back-to-back to connect
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
