package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.takeWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** The interface is given only one sentence by category and does not show the original output of the command. */
sealed interface GrantResult {
    data object Granted : GrantResult
    /** Neither the assistant nor the paired connection is used (the command does not run at all). */
    data object HelperUnavailable : GrantResult
    /** The command ran, but there is still no usage rights in the system; [output] is the truncated command output, only for log use. */
    data class Refused(val output: String) : GrantResult
    /** The command did not finish running within the limited time. */
    data object TimedOut : GrantResult
}

/**
 * The ULTRON-PRO notification, which is a shell, is wired to "notice right": only once after the user point button has been confirmed, and not automatically run backstage.
 *Pure logic: When running commands and waiting for the system to take effect, parameters are passed in, making it easy to use fake tests.
 */
object ListenerGrant {
    const val EXEC_TIMEOUT_MS = 10_000L
    const val WAIT_MS = 2_000L
    const val POLL_MS = 200L
    const val OUTPUT_LOG_LIMIT = 120

    /**
     * Spell out the authorization command. Package names and class names are first verified according to the strict character set (only ASCII letters, numbers, `_`, `.` are recognized, class names are mostly recognized `$`),
     * If it is unqualified, [IllegalArgumentException] will be thrown, and unverified strings will never be entered into shell commands.
     * Add single quotes to the entire component name: `$` in the class name will not be expanded as a variable by sh (verification has ensured that there are no single quotes in it).
     */
    fun command(packageName: String, className: String): String {
        require(validPackage(packageName)) { "bad package name" }
        require(validClass(className)) { "bad class name" }
        return "cmd notification allow_listener '$packageName/$className'"
    }

    fun validPackage(s: String): Boolean = valid(s, allowDollar = false)
    fun validClass(s: String): Boolean = valid(s, allowDollar = true)

    // Individually,No rules.:No platform-based dialects(Like what? \w Do you think I'm gonna do this? ASCII Letters, letters$ Can you match the end line before the line breaks?)Impact
    private fun valid(s: String, allowDollar: Boolean): Boolean {
        if (s.isEmpty() || s.length > 255) return false
        if (s.first() == '.' || s.last() == '.') return false
        return s.all { c ->
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '.' || (allowDollar && c == '$')
        }
    }

    /**
     * The whole process of authorization: if you already have the right to use it, it will be considered successful; otherwise, make sure that the monitoring component is enabled first (authorization of disabled components will also be revoked by the system),
     * After running the command in [EXEC_TIMEOUT_MS], check the system every [POLL_MS] in [WAIT_MS] to see if it has taken effect; adjust [onGranted] if it has taken effect.
     * [exec] throws an exception (except when the caller itself is canceled) and cannot be used as an assistant.
     */
    suspend fun run(
        command: String,
        exec: suspend (String) -> String,
        authorized: () -> Boolean,
        ensureEnabled: () -> Unit,
        onGranted: () -> Unit,
    ): GrantResult {
        if (authorized()) {
            onGranted()
            return GrantResult.Granted
        }
        ensureEnabled()
        val output = try {
            withTimeoutOrNull(EXEC_TIMEOUT_MS) { exec(command) } ?: return GrantResult.TimedOut
        } catch (e: CancellationException) {
            // Only when the caller is cancelled; overtime within the command channel and so on (also CancellationException) assistant is not available
            currentCoroutineContext().ensureActive()
            return GrantResult.HelperUnavailable
        } catch (e: Exception) {
            return GrantResult.HelperUnavailable
        }
        var waited = 0L
        while (true) {
            if (authorized()) {
                onGranted()
                return GrantResult.Granted
            }
            if (waited >= WAIT_MS) break
            delay(POLL_MS)
            waited += POLL_MS
        }
        return GrantResult.Refused(shorten(output))
    }

    /** Leave only one line in the command output and truncate it for log use. */
    fun shorten(output: String): String {
        val one = output.trim().replace(Regex("\\s+"), " ")
        return if (one.length <= OUTPUT_LOG_LIMIT) one else one.takeWhole(OUTPUT_LOG_LIMIT) + "…"
    }
}
