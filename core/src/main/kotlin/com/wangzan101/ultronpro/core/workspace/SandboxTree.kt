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
 * `files/sandbox/` The owner of this tree: Anyone who wants to write in the tree must get permission here first. A copy in the process is given by the App and passed to the place to be written via the construction parameters.
 *
 * - [exclusive]: Change the structure of the tree, or delete the entire piece (install/unpack/change the root file system, reset, clear or delete the workspace; via `SandboxDirs.exclusiveWrite` in the App). No one else was writing when I got it.
 * - [shared]: Adding things to the existing tree (skill synchronization, running commands, web page downloads, attachment import). There can be many at the same time,
 * But mutually exclusive with [exclusive]: when the reset is halfway through, no one will create a directory in it (in this way, the final rmdir will be ENOTEMPTY).
 *
 * When someone is waiting for [exclusive], the new [shared] is also queued behind it, and the reset will not be starved to death by a steady stream of commands.
 * If the same coroutine chain is already holding (any type), it will be released directly. Nested calls will not lock themselves.
 *
 * - [lease]: Shared is used by the resident process (stdio MCP server in the sandbox). It can be taken as long as it lives, but it can be taken back:
 * [exclusive] All leases will be recovered as soon as the entrance is obtained (notify the holder to stop the process, and the license will be released on the spot), and will not be blocked by a resident process for dozens of minutes;
 * A missed lease cannot prevent reset. After changing the root file system and clearing the workspace, the process cannot run anymore. It is better to stop it than to let it continue to run in the deleted directory.
 */
class SandboxTree {
    /** You need to get it to start: [shared] is only held briefly, [exclusive] is held for the whole process, so new readers are waiting when the writer queues up. */
    private val entry = Mutex()
    /** There is [shared] locked when in use. */
    private val noShared = Mutex()
    private val count = Mutex()
    private var holders = 0

    /** Which trees does this coroutine chain hold permissions for at this moment? */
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

    /** Registered leases (including those still in queue); [exclusive] will be withdrawn one by one when holding [entry]. */
    private val leases = LinkedHashSet<Lease>()

    /**
     * Long-term shared permissions are released when [Lease.close] is issued. [exclusive] Call [onRevoke] first when you want to use it (on the IO thread, you can block and wait for the process to exit)
     * Release the permission again; after that, the holder can close as usual without error. If it is withdrawn during the queue, it will be picked up again after the [exclusive] queue. The handed-in lease has not been withdrawn when you get it.
     * Things started by the holder after getting the lease must be verified once [Lease.revoked]: The revocation may fall exactly between getting it and starting it.
     */
    suspend fun lease(onRevoke: () -> Unit): Lease {
        check(this !in heldTrees()) { "lease() must not be called while holding the tree" }
        while (true) {
            val lease = Lease(onRevoke)
            // Registration before queue: the lease lined up at the entrance was received, and there was no gap that would have been cleared but not registered to block the replacement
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

        /** Has been withdrawn by [exclusive]; after the withdrawal, the permission has been released, and the holder should not write to the tree anymore. */
        @Volatile var revoked = false
            private set

        /** When the permission is obtained, return false if it has been withdrawn before. */
        internal fun markHeld(): Boolean = synchronized(this) { if (revoked) { released.complete(Unit); false } else { held = true; true } }

        internal fun revoke() {
            val wasHeld = synchronized(this) {
                if (revoked || released.isCompleted) return
                revoked = true
                held
            }
            // There's nothing to stop in line: it'll be retaken after this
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
