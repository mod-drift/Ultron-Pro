package com.wangzan101.ultronpro.core.device.shell

/**
 * Response from su on the rooted phone. [Granted]: Agreed, and ran the order in the capacity of the request; [Denied]: Rejected (or su exited without running the command);
 * [NoAnswer]: No response by the time limit (no one clicked the authorization pop-up, or the root manager is stuck); [WrongUid]: Agreed, but couldn't switch to the desired identity (this su does not support specifying users).
 */
enum class SuAnswer { Granted, Denied, NoAnswer, WrongUid }

/** Find su and read its response: only judge by capability (whether this file exists, what the generated uid is), not recognizing which company's root it is. */
object SuProbe {
    /** Common locations for su: several locations in the system PATH and a few places commonly used in root schemes. PATH also looks for other items. */
    val DIRS = listOf("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/system/sbin", "/vendor/bin", "/odm/bin", "/debug_ramdisk")

    /** The complete path of the first existing su; Not null. [path] is the PATH environment variable. [exists] Check if this file exists (replace it in testing). */
    fun find(path: String?, exists: (String) -> Boolean): String? =
        (path.orEmpty().split(':').map { it.trim().trimEnd('/') }.filter { it.startsWith("/") } + DIRS)
            .distinct().map { "$it/su" }.firstOrNull(exists)

    private val UID = Regex("""uid=(\d+)""")

    /** The uid in the output of `id` or `id -u`; Cannot read as null. Su may have several extra lines of prompts in front, so search line by line. */
    fun uid(output: String): Int? =
        UID.find(output)?.groupValues?.get(1)?.toIntOrNull()
            ?: output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()

    /**
     * Reply after running a command of the `su … -c id` type. [[output] is the output provided by su (if no output is given, it is exited and is considered empty);
     * [timedOut]: No reply by the time limit; [expectUid]: The identity of the desired person. If the UID is not read, it is counted as [[SuAnswer.WrongUid]; if the UID is not read, it is considered a rejection.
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

    /** Run a command parameter as root: 'su -c <Order>' (all su systems use this syntax; the command is handed over as a parameter to sh). */
    fun rootArgs(su: String, command: String): List<String> = listOf(su, "-c", command)

    /**
     * Run a command parameter as shell (uid 2000): 'su 2000 -c <Order>'. User parameters for su are written before the options,
     * Some su treats all parameters after -c as commands. The unreachable su can be seen from the running uid (see [answer]).
     */
    fun shellArgs(su: String, command: String): List<String> = listOf(su, HelperHandoff.SHELL_UID.toString(), "-c", command)
}

/**
 * Can 'Auto start Mobile Assistant with root' work at this moment? [Off]: The user has not requested or has not yet received a clear authorization result;
 * [Ready]: The user has requested, su exists, and su has been confirmed to switch to shell identity; The rest are unusable after authorization, each giving users a message.
 * [Gone] Su is no longer on the phone; [Denied] su refused; [NoAnswer] su did not reply; [NoShellUid] su cannot switch to shell identity.
 * For the last three, users need to click retry before asking su (without repeatedly popping up the authorization box).
 */
enum class RootStart {
    Off, Ready, Gone, Denied, NoAnswer, NoShellUid;

    /** Failure reported in the state when enabled but unusable; [Off], [[Ready] are null. */    val failure: BuiltinShellFailure?
        get() = when (this) {
            Off, Ready -> null
            Gone -> BuiltinShellFailure.RootUnavailable
            Denied -> BuiltinShellFailure.RootDenied
            NoAnswer -> BuiltinShellFailure.RootNoAnswer
            NoShellUid -> BuiltinShellFailure.RootNoShellUid
        }

    companion object {
        /** [enabled]: Whether the user has requested automatic startup; [suPresent]: Found su; [last]: su A response clearly given. */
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
 * The root option in the settings looks like this (pure state machine): without su, it won't display at all; When asking su, it is [Pending],
 * After asking, press reply to change to [Granted] / [Denied] / [NoAnswer] / [NoShellUid]]; Never asked, it was [Unknown].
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
