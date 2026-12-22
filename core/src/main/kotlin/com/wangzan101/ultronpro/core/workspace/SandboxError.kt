package com.wangzan101.ultronpro.core.workspace

/** Known errors reported by the sandbox implementation to the tool layer; [code] errors that become tool results as they are (such as sandbox_network_isolation_unavailable). */
class SandboxError(val code: String, message: String, val recoverable: Boolean = false) : Exception(message)
