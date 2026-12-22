package com.wangzan101.ultronpro.core.workspace

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * The small document "preliminary, then target" and the "bad document stays on site" when it cannot be read.
 *
 * The original placement strategies of each call point are different. Here we only summarize the writing methods in one place. **The strategy is passed parameters from the call point as they are**:
 * - [durable]: Before the name was changed, fsync (without leaving a file that was changed after the power was cut).
 * - [Move]: How to move temporary files to the target. `renameTo` will only return false if it fails, and `Files.move` will throw an exception if it fails.
 * - [Fallback]: What to do if the past tense cannot be changed (report to the caller/directly overwrite the target/delete the target and rename it again).
 *
 * Do not create the parent directory: Create the call point to be created by yourself (if it was not built originally, it will still fail if the parent directory is not there).
 */
object AtomicFiles {
    enum class Move {
        /** `File.renameTo`; returns false on failure. */
        Rename,
        /** `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`; throws exception on failure. */
        Atomic,
        /** First `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`, if an exception is thrown, try again `renameTo`. */
        AtomicThenRename,
    }

    enum class Fallback {
        /** No remediation: Return false, the temporary file is left to be processed by the caller. */
        None,
        /** Directly overwrite the write target (return to non-atomic write), and then delete the temporary file. */
        WriteDirect,
        /** Delete the target and rename it again; this time the result is the return value. */
        DeleteAndRetry,
    }

    /** Default temporary file: next to target `<Name>.tmp`。 */
    fun tempFor(target: File): File = File(target.parentFile, target.name + ".tmp")

    /**
     * Write [bytes] to [temp], and then press [move] to change to [target]; if it cannot be changed, press [fallback] to handle it.
     * Returns whether the content is already on [target]. An error occurs when writing a temporary file, and [Move.Atomic] is thrown as usual when it cannot be replaced.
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

    /** The text is written in UTF-8, and the rest is the same as [write]. */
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

    /** How do you keep the bad papers? They're all names. `<Original name>.<Tab>-<Time>`，[dedupe] And then the same name already exists. `-1`、`-2`…… */
    enum class Quarantine(internal val tag: String) {
        /** Copy `.corrupt-<milliseconds>`, the original file remains (and is then rewrited as usual). Copy failure is abnormal. */
        CopyCorrupt("corrupt"),
        /** Change to `.corrupt-<milliseconds>`. The name change failed to return null。 */
        RenameCorrupt("corrupt"),
        /** Change to `.bad-<milliseconds>`. The name change failed to return null。 */
        RenameBad("bad"),
        /** `Files.move(ATOMIC_MOVE)` is moved to `.broken-<yyyyMMddHHmmss>` (local time zone). No moving abnormality. */
        MoveBroken("broken"),
    }

    /**
     * Press [style] to leave [file] as the scene and return the left copy; [Quarantine.RenameCorrupt] and [Quarantine.RenameBad] return null when the name change fails.
     * When [dedupe] is false, duplicate names will not be checked (if the same name already exists, `renameTo` will handle it according to system behavior), which is used for call points that are not checked originally.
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
