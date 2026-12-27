package com.wangzan101.ultronpro.core.workspace

/** Known errors reported to the tool layer by sandbox implementations; [code] Becomes the error of the tool's result (e.g., sandbox_network_isolation_unavailable). */
class SandboxError(val code: String, message: String, val recoverable: Boolean = false) : Exception(message)
