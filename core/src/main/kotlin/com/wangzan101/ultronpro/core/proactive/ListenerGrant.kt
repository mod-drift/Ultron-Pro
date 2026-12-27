package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.takeWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Result of "Authorized by ULTRON-PRO Assistant." The interface only gives one sentence by category and does not display the original output of the command. */
sealed interface GrantResult {
    data object Granted : GrantResult
    /** Assistants and paired connections are unavailable (commands don't even run). */
    data object HelperUnavailable : GrantResult
    /** The command ran, but the system still had no access to it; [output] is a truncated command output, used only for logs. */
    data class Refused(val output: String) : GrantResult
    /** The order was not completed within the time limit. */
    data object TimedOut : GrantResult
}

/**
 * Monitor notifications for ULTRON-PRO as a shell and enable "Notification Usage Rights": only once the user clicks and confirms, and runs automatically without running in the background.
 * Pure logic: Running commands and other system effects are all passed through parameters, making it easier to test with fake ones.
 */
object ListenerGrant {
    const val EXEC_TIMEOUT_MS = 10_000L
    const val WAIT_MS = 2_000L
    const val POLL_MS = 200L
    const val OUTPUT_LOG_LIMIT = 120

    /**
     * Spell out the authorization command. Package and class names are first checked strictly according to the entire string of character sets (only ASCII letters, numbers, `_`, `.`, and class names mostly [`$`),
     * If it fails, throw [IllegalArgumentException]; never insert unverified strings into shell commands.
     * Add single quotes to the component name as a whole: `$` in the class name will not be expanded as a variable by sh (verification has confirmed there are no single quotes inside).
     */
    fun command(packageName: String, className: String): String {
        require(validPackage(packageName)) { "bad package name" }
        require(validClass(className)) { "bad class name" }
        return "cmd notification allow_listener '$packageName/$className'"
    }

    fun validPackage(s: String): Boolean = valid(s, allowDollar = false)
    fun validClass(s: String): Boolean = valid(s, allowDollar = true)

    // Character by character, no regex: not affected by platform regular dialects (for example, whether \w recognizes non-ASCII letters, whether $ matches the last line break).
    private fun valid(s: String, allowDollar: Boolean): Boolean {
        if (s.isEmpty() || s.length > 255) return false
        if (s.first() == '.' || s.last() == '.') return false
        return s.all { c ->
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '.' || (allowDollar && c == '$')
        }
    }

    /**
     * The entire authorization process: once you have the right to use, it is considered a success; Otherwise, first ensure the listening component is enabled (any disabled component will be revoked by the system if authorized),
     * Run the command within [EXEC_TIMEOUT_MS], then check every [[POLL_MS] within [[WAIT_MS] to see if the system takes effect; Adjustment [onGranted] has taken effect.
     * [exec] Throwing exceptions (except when the caller cancels the caller) is not useful as an assistant.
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
            // Only when the caller cancels it does it throw it out; Internal timeouts (also CancellationExceptions) inside the command channel are unsuitable for the assistant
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

    /** Command output is left on a single line and truncated for logging. */
    fun shorten(output: String): String {
        val one = output.trim().replace(Regex("\\s+"), " ")
        return if (one.length <= OUTPUT_LOG_LIMIT) one else one.takeWhole(OUTPUT_LOG_LIMIT) + "\u2026"
    }
}
