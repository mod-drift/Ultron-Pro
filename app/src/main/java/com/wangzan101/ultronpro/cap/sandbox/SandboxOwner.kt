package com.wangzan101.ultronpro.cap.sandbox

import android.content.Context
import com.wangzan101.ultronpro.core.workspace.SandboxTree

/** The sandbox's state in the process is the same as the tree lock: provided by the App, and the settings page, installation, and Agent see the same copy. */
interface SandboxOwner {
    val sandboxState: SandboxState
    val sandboxTree: SandboxTree

    companion object {
        fun of(context: Context): SandboxOwner = context.applicationContext as? SandboxOwner
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement SandboxOwner to give the sandbox's shared state")
    }
}
