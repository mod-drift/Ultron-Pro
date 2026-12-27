package com.wangzan101.ultronpro.core.workspace

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * `files/sandbox/` Owner of this tree: Anyone who wants to write into the tree must first get permission here. One in the process, provided by the app, and passed to the place where the constructor is to be written.
 *
 * - [exclusive]: Modify the tree structure or delete entire files (install/unpack/root file system, reset, empty, or delete workspaces; App Background `SandboxDirs.exclusiveWrite`) When I got it, no one else was writing it.
 * - [shared]: Adding items to existing trees (skill synchronization, running commands, web downloads, attachment import). There can be many at once,
 *   But it is mutually exclusive with [exclusive]: when a reset is halfway through a deletion, no one will create a directory inside it (in that case, the final rmdir will ENOTEMPTY).
 *
 * While someone is waiting for [exclusive], the new [shared] is also behind it, so the reset won't starve to death from the constant stream of commands.
 * If you already have (any type) in the same coroutine chain, then take it and release directly; nested calls won't lock themselves in.
 *
 * - [lease]: Shared used by persistent processes (stdio MCP server in the sandbox), which can be used as long as it lives, but can be reclaimed:
 *   [exclusive] Once you reach the entrance, all leases are reclaimed (notify the holder to stop the process, and permission is released on the spot), so you won't be blocked by a long-resident process for dozens of minutes;
 *   Missed leases cannot prevent resets. After switching to a new file system and clearing the workspace, the process itself can't continue running. Stopping it is better to let it run clean on the deleted directory.
 */
class SandboxTree {
    /** You can only start by getting it: [shared] only held briefly, [exclusive] held the whole time, so while the writer is queuing, new readers are also waiting. */
    private val entry = Mutex()
    /** There is [shared] locked during use. */
    private val noShared = Mutex()
    private val count = Mutex()
    private var holders = 0

    /** This coroutine chain currently holds the license for which trees it is. */
    private class Held(val trees: Set<SandboxTree>) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Held>
    }

    private suspend fun heldTrees() = currentCoroutineContext()[Held]?.trees.orEmpty()

    suspend fun <T> exclusive(block: suspend () -> T): T {
        val held = heldTrees()
        if (this in held) return block()
        return entry.withLock {
            revokeLeases()
            noShared.withLock { withContext(Held(held + this)) { block() } }
        }
    }

    /** Registered leases (including those still in the queue); [exclusive] Retrieve each [entry] one by one. */
    private val leases = LinkedHashSet<Lease>()

    /**
     * Long-term shared licenses are released when [Lease.close] is held. [exclusive] When needed, first set [onRevoke] (on IO threads, you can block and wait for the process to exit)
     * then release the permit; Afterwards, the holder closes as usual without errors. If the contract is reclaimed during the queue, you can pick it up again after the [exclusive] queue. The lease contract has never been reclaimed when you receive it.
     * After receiving the lease, the holder must verify the items activated by themselves [Lease.revoked]: Withdrawal may fall exactly between receiving and activating.
     */
    suspend fun lease(onRevoke: () -> Unit): Lease {
        check(this !in heldTrees()) { "lease() must not be called while holding the tree" }
        while (true) {
            val lease = Lease(onRevoke)
            // Register first, then queue: You can also receive the lease at the entrance, so you won't have to get a permit but not register, or block the gap for relocation
            synchronized(leases) { leases += lease }
            val acquired = CompletableDeferred<Boolean>()
            val holder = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                try {
                    shared {
                        acquired.complete(lease.markHeld())
                        lease.released.await()
                    }
                } finally {
                    synchronized(leases) { leases -= lease }
                    acquired.complete(false)
                }
            }
            val ok = try {
                acquired.await()
            } catch (e: Throwable) {
                lease.close()
                holder.cancel()
                throw e
            }
            if (ok) return lease
        }
    }

    private suspend fun revokeLeases() {
        val all = synchronized(leases) { leases.toList() }
        if (all.isEmpty()) return
        withContext(Dispatchers.IO + NonCancellable) { for (l in all) l.revoke() }
    }

    /** See [lease]. */
    class Lease internal constructor(private val onRevoke: () -> Unit) : java.io.Closeable {
        internal val released = CompletableDeferred<Unit>()
        private var held = false

        /** Reclaimed by [exclusive]; After reclaiming the permit, the license has been released, and the holder should not write it into the tree anymore. */
        @Volatile var revoked = false
            private set

        /** Return false when permission is obtained: previously revoked. */
        internal fun markHeld(): Boolean = synchronized(this) { if (revoked) { released.complete(Unit); false } else { held = true; true } }

        internal fun revoke() {
            val wasHeld = synchronized(this) {
                if (revoked || released.isCompleted) return
                revoked = true
                held
            }
            // Those still in line don't need to stop for a while: it will wait until this time to pick it up again
            if (wasHeld) runCatching { onRevoke() }
            released.complete(Unit)
        }

        override fun close() { released.complete(Unit) }
    }

    suspend fun <T> shared(block: suspend () -> T): T {
        val held = heldTrees()
        if (this in held) return block()
        entry.withLock { count.withLock { if (holders++ == 0) noShared.lock() } }
        try {
            return withContext(Held(held + this)) { block() }
        } finally {
            withContext(NonCancellable) { count.withLock { if (--holders == 0) noShared.unlock() } }
        }
    }
}
