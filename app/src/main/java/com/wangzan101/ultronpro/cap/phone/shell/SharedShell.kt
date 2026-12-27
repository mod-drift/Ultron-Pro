package com.wangzan101.ultronpro.cap.phone.shell

import android.os.Handler
import android.os.Looper

/**
 * A single shell connection is shared within the process, bound/unbound by reference count; Create one from [com.wangzan101.ultronpro.cap.phone.PhoneServices].
 * Unbinding removes changes like the virtual screen on the shell side, so tasks and startup recovery cannot be bound separately and then unbound separately. [create] The first time you need to create a connection.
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

    /** "Reconnect": If bound but without an assistant, the watchdog will immediately start again; If no one is tied up, you do nothing. */
    @Synchronized
    fun reconnect() {
        connection?.takeIf { users > 0 }?.reconnect()
    }

    // Binding/unbinding is unified on the main thread to avoid interleaved with connection callbacks
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
