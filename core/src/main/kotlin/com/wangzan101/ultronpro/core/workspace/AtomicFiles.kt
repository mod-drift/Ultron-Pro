package com.wangzan101.ultronpro.core.workspace

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * For small files, "write temporary files first, then switch to targets," and when you can't read them, "leave the bad files on site."
 *
 * The original order placement strategies of each calling point differ; here, the instructions are consolidated into one place. **The strategy is transmitted from the calling point as is**:
 * - [durable]: fsync before rename (after power outage, no renamed but empty file remains). If not passed, no betting.
 * - [Move]: How to move temporary files to the target. `renameTo` failure returns false, `Files.move` failure throws an exception.
 * - [Fallback]: What to do when you can't replace it (report to the caller / directly overwrite the target / delete the target and rename it again).
 *
 * Do not create the parent directory: If you want to create it, use the call point to create it yourself (if the original directory wasn't created and the parent directory is gone, it will fail as usual).
 */
object AtomicFiles {
    enum class Move {
        /** `File.renameTo`； Failure returns false. */
        Rename,
        /** `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`； Failure throws exception. */
        Atomic,
        /** First `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`, then throw an exception and try `renameTo` again. */
        AtomicThenRename,
    }

    enum class Fallback {
        /** No remediation: returns false, leaving temporary files for the caller to handle. */
        None,
        /** Directly overwrite the write target (revert to non-atomic write), then delete the temporary file. */
        WriteDirect,
        /** Delete the target and rename it again; This time, the result is the return value. */
        DeleteAndRetry,
    }

    /** Default temporary file: '<Name>.tmp' next to the target. */
    fun tempFor(target: File): File = File(target.parentFile, target.name + ".tmp")

    /**
     * Write [bytes] to [temp], then press [move] to switch to [target]; If the replacement cannot be made, use [fallback] to handle it.
     * Returns whether the content is already on [target]. If there is an error writing a temporary file and [Move.Atomic] cannot be replaced, it will be thrown as usual.
     */
    fun write(
        target: File,
        bytes: ByteArray,
        durable: Boolean,
        move: Move = Move.Atomic,
        fallback: Fallback = Fallback.None,
        temp: File = tempFor(target),
    ): Boolean {
        if (durable) FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
        else temp.writeBytes(bytes)
        if (replace(temp, target, move)) return true
        return when (fallback) {
            Fallback.None -> false
            Fallback.WriteDirect -> { target.writeBytes(bytes); temp.delete(); true }
            Fallback.DeleteAndRetry -> { target.delete(); temp.renameTo(target) }
        }
    }

    /** Text is written in UTF-8, with the rest in [write]. */
    fun write(
        target: File,
        text: String,
        durable: Boolean,
        move: Move = Move.Atomic,
        fallback: Fallback = Fallback.None,
        temp: File = tempFor(target),
    ): Boolean = write(target, text.toByteArray(Charsets.UTF_8), durable, move, fallback, temp)

    private fun replace(temp: File, target: File, move: Move): Boolean = when (move) {
        Move.Rename -> temp.renameTo(target)
        Move.Atomic -> {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        }
        Move.AtomicThenRename -> try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            temp.renameTo(target)
        }
    }

    /** How to leave a bad file on site. Names are all '<Original name><Label>. -<Time>'; if the same name already exists [dedupe], add `-1`, [`-2`...... */
    enum class Quarantine(internal val tag: String) {
        /** Copy a copy of '.corrupt-<Milliseconds>', leaving the original file in its original location (then rewritten as usual). Replication failed and thrown an exception. */
        CopyCorrupt("corrupt"),
        /** Renamed '.corrupt-<Milliseconds>'. Rename failed and returned null. */
        RenameCorrupt("corrupt"),
        /** Renamed '.bad-<Milliseconds>'. Rename failed and returned null. */
        RenameBad("bad"),
        /** `Files.move(ATOMIC_MOVE)` is transcribed to `.broken-<yyyyMMddHHmmss>` (local time zone). Unable to move, throwing abnormally. */
        MoveBroken("broken"),
    }

    /**
     * Press [style] to save [file] as the site, then return to the left one; Returns null when renaming fails [Quarantine.RenameCorrupt], [[Quarantine.RenameBad].
     * If [dedupe] is false, duplicate names are not checked (if the same name already exists, `renameTo` handles it according to system behavior), used for calls that were not checked before.
     */
    fun quarantine(file: File, style: Quarantine, now: Long = System.currentTimeMillis(), dedupe: Boolean = true): File? {
        val stamp = if (style == Quarantine.MoveBroken) SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(now) else now.toString()
        val base = "${file.name}.${style.tag}-$stamp"
        var backup = File(file.parentFile, base)
        var n = 1
        if (dedupe) while (backup.exists()) backup = File(file.parentFile, "$base-${n++}")
        return when (style) {
            Quarantine.CopyCorrupt -> { file.copyTo(backup); backup }
            Quarantine.RenameCorrupt, Quarantine.RenameBad -> backup.takeIf { file.renameTo(it) }
            Quarantine.MoveBroken -> { Files.move(file.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE); backup }
        }
    }
}
