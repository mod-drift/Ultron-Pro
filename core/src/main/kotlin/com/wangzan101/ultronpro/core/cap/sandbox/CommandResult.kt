package com.wangzan101.ultronpro.core.cap.sandbox

/**
 * The result of a sandbox command. [output] is the merged standard output and standard error (up to 1 MB),
 * More discards and counts as [droppedBytes]; [killedBySystem]: Killed by the system (usually due to insufficient memory); [network]: Whether the network is connected at runtime.
 */
data class CommandResult(
    val exitCode: Int, val timedOut: Boolean, val killedBySystem: Boolean, val durationMs: Long,
    val output: String, val droppedBytes: Long, val network: Boolean,
)
