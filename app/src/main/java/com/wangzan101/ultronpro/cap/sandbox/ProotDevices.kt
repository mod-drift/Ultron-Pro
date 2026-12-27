package com.wangzan101.ultronpro.cap.sandbox

import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import java.io.File

/**
 * /dev visible in PRoot. Do not bind the entire /dev:`/dev/socket/` (for example, dnsproxyd, which allows the system to perform domain name resolution for the sandbox)
 * and binder devices (`/dev/binder`, [`/dev/hwbinder`, `/dev/vndbinder`, which can carry data out via system services)
 * can bypass network disconnections, so only the following character devices are bound; `/dev/fd`, [`/dev/stdin`, etc., are built in the root file system as symbolic links pointing to /proc.
 */
object ProotDevices {
    /** Binding only if the host exists; The same path is bound to the same location in the sandbox. */
    val DEVICE_BINDS = listOf(
        "/dev/null",
        "/dev/zero",
        "/dev/random",
        "/dev/urandom",
        "/dev/tty",
        "/dev/ptmx",
        "/dev/pts",
    )

    /** Symbolic link in the root file system /dev: Name → Target. */
    val DEV_SYMLINKS = linkedMapOf(
        "fd" to "/proc/self/fd",
        "stdin" to "/proc/self/fd/0",
        "stdout" to "/proc/self/fd/1",
        "stderr" to "/proc/self/fd/2",
    )

    /** PRoot's `-b` parameter (only devices present on the host). */
    fun bindArgs(exists: (String) -> Boolean = { File(it).exists() }): List<String> =
        DEVICE_BINDS.filter(exists).flatMap { listOf("-b", it) }

    /** Create the /dev directory and [DEV_SYMLINKS] in the root file system; It is already the right thing to do. Via Gateway: When dev is replaced with a link, it will not be built outside. */
    fun prepareRootfsDev(rootfs: File, gate: WorkspaceFileGate) {
        for ((name, target) in DEV_SYMLINKS) gate.symlink(rootfs, "dev/$name", target)
    }
}
