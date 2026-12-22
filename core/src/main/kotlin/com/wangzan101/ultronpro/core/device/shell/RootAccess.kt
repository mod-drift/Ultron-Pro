package com.wangzan101.ultronpro.core.device.shell

/**
 * Reply from su on a rooted phone. [Granted]: Agree, and ran the command as the user; [Denied]: Rejected (or su exited without running the command);
 * [NoAnswer]: No reply has been received within the time limit (no one clicked on the authorization pop-up box, or the root manager is stuck); [WrongUid]: Agreed, but the required identity cannot be obtained (this su does not support designated users).
 */
enum class SuAnswer { Granted, Denied, NoAnswer, WrongUid }

/** Find su and read its reply: only judge based on capabilities (whether there is this file, what is the uid that ran out), not which root it is. */
object SuProbe {
    /** Common locations of su: several places in the system PATH, and several places where the root program often places it. Others in PATH will also be found. */
    val DIRS = listOf("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/system/sbin", "/vendor/bin", "/odm/bin", "/debug_ramdisk")

    /** Full path to the first su that exists; not null. [path] is the PATH environment variable, and [exists] checks to see if this file exists (replace it in the test). */
    fun find(path: String?, exists: (String) -> Boolean): String? =
        (path.orEmpty().split(':').map { it.trim().trimEnd('/') }.filter { it.startsWith("/") } + DIRS)
            .distinct().map { "$it/su" }.firstOrNull(exists)

    private val UID = Regex("""uid=(\d+)""")

    /** The uid in the output of `id` or `id -u`; cannot be read as null. There may be a few more lines of prompts in front of su, so look for them line by line. */
    fun uid(output: String): Int? =
        UID.find(output)?.groupValues?.get(1)?.toIntOrNull()
            ?: output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()

    /**
     * Reply after running `su … -c id` a class of commands. [output] is the output given by su (it exits as an empty string without giving any output);
     * [timedOut]: No reply by the time limit; [expectUid]: The requested identity. If the uid read is incorrect, [SuAnswer.WrongUid] will be counted, and if the uid cannot be read, it will be rejected.
     */
    fun answer(output: String, timedOut: Boolean, expectUid: Int): SuAnswer {
        val uid = uid(output)
        return when {
            uid == expectUid -> SuAnswer.Granted
            uid != null -> SuAnswer.WrongUid
            timedOut -> SuAnswer.NoAnswer
            else -> SuAnswer.Denied
        }
    }

    /** Here. root Run an order parameter:`su -c <Command>`(Home. su You know how to write it.,The command is given as a parameter. sh)。 */
    fun rootArgs(su: String, command: String): List<String> = listOf(su, "-c", command)

    /**
     * Here. shell Identity(uid 2000)Run an order parameter:`su 2000 -c <Command>`。su User arguments written in front of options,
     * Some su treat the parameters after -c as commands. The su that cannot be cut can be seen from the uid that runs out (see [answer]).
     */
    fun shellArgs(su: String, command: String): List<String> = listOf(su, HelperHandoff.SHELL_UID.toString(), "-c", command)
}

/**
 * The user has not requested or has not given a clear authorization for the results
 * [Ready]: The user has requested, has su, and su has been confirmed to be able to switch to the shell identity; the rest cannot be used after authorization, each give the user a sentence.
 * [Gone] There is no su on the phone; [Denied] su has been rejected; [NoAnswer] su has not responded; [NoShellUid] su cannot switch to the shell identity.
 * The last three require the user to click Retry before asking su (without repeatedly popping up the authorization box).
 */
enum class RootStart {
    Off, Ready, Gone, Denied, NoAnswer, NoShellUid;

    /** Failure reported in the status when it is opened but cannot be used; [Off] and [Ready] are null. */ val failure: BuiltinShellFailure?
        get() = when (this) {
            Off, Ready -> null
            Gone -> BuiltinShellFailure.RootUnavailable
            Denied -> BuiltinShellFailure.RootDenied
            NoAnswer -> BuiltinShellFailure.RootNoAnswer
            NoShellUid -> BuiltinShellFailure.RootNoShellUid
        }

    companion object {
        /** [enabled]: Whether the user has requested automatic startup; [suPresent]: su can be found; [last]: the reply explicitly given by su. */
        fun of(enabled: Boolean, suPresent: Boolean, last: SuAnswer?): RootStart = when {
            !enabled || last == null -> Off
            !suPresent -> Gone
            last == SuAnswer.Denied -> Denied
            last == SuAnswer.NoAnswer -> NoAnswer
            last == SuAnswer.WrongUid -> NoShellUid
            else -> Ready
        }
    }
}

/**
 * How the root item in the settings looks like at the moment (pure state machine): without su, it will not be displayed at all; when asking su, it is [Pending],
 * After asking, press the answer to become [Granted] / [Denied] / [NoAnswer] / [NoShellUid]; if not asked, it will be [Unknown].
 */
enum class RootGrant {
    Unknown, Pending, Granted, Denied, NoAnswer, NoShellUid;

    companion object {
        fun of(answer: SuAnswer?): RootGrant = when (answer) {
            null -> Unknown
            SuAnswer.Granted -> Granted
            SuAnswer.Denied -> Denied
            SuAnswer.NoAnswer -> NoAnswer
            SuAnswer.WrongUid -> NoShellUid
        }
    }
}
