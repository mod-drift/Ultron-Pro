package com.wangzan101.ultronpro.core.selfcheck

import com.wangzan101.ultronpro.core.model.takeWhole
import java.net.URLEncoder
import java.util.Locale

/**
 * Write a self-check report in plain text: the header shows version and device facts, and below each item is a line "Number Name: Conclusion — Facts," with English keys that anyone can understand.
 * Only write [[DeviceFacts] and the [CheckResult.detail] of each item, without the account, app list, user content, or serial number;
 * Finally, the entire paragraph is handed over to [sanitize] (in the app, it's the 'copy diagnostic information' set of desensitization). Each fact, first pressed into a single line and truncated.
 */
object SelfCheckReport {
    const val HEADER = "ULTRON-PRO self-check"
    private const val MAX_DETAIL = 200

    fun render(state: SelfCheckState, sanitize: (String) -> String = { it }): String = sanitize(buildString {
        val f = state.facts
        appendLine("$HEADER ${f?.appVersion ?: "?"} (build ${f?.appBuild ?: "?"})")
        if (f != null) {
            appendLine("Device: ${f.modelName}, Android ${f.androidRelease} (SDK ${f.sdk}), ${f.abis.firstOrNull() ?: "unknown ABI"}, RAM ${gb(f.ramBytes)}, ${f.screenWidth}x${f.screenHeight}")
            f.rom?.let { appendLine("ROM: $it") }
            appendLine("Wireless debugging: ${when (f.wirelessDebugging) { true -> "present"; false -> "missing"; null -> "unknown" }}")
            f.developerOptionsPage?.let { appendLine("Developer options page: ${if (it) "present" else "missing"}") }
            if (f.phoneControlUnavailable) appendLine("Phone control: unavailable in this environment")
        } else {
            appendLine("Device: unknown")
        }
        appendLine(summary(state))
        appendLine()
        for (r in state.results) appendLine(line(r))
    }.trimEnd() + "\n")

    /** One item, one line: `8 stays alive: FAIL — frames stopped after 6 s`. */
    fun line(r: CheckResult): String {
        val detail = oneLine(r.detail)
        return "${r.check.number} ${r.check.key}: ${label(r.status)}" + if (detail.isEmpty()) "" else " — $detail"
    }

    fun label(s: CheckStatus): String = when (s) {
        CheckStatus.Pending -> "PENDING"
        CheckStatus.Running -> "RUNNING"
        CheckStatus.Pass -> "PASS"
        CheckStatus.Partial -> "PARTIAL"
        CheckStatus.Fail -> "FAIL"
        CheckStatus.Skipped -> "SKIPPED"
    }

    private fun summary(s: SelfCheckState): String {
        val n = s.results.groupingBy { it.status }.eachCount()
        fun c(st: CheckStatus) = n[st] ?: 0
        val counts = "${c(CheckStatus.Pass)} pass, ${c(CheckStatus.Partial)} partial, ${c(CheckStatus.Fail)} fail, ${c(CheckStatus.Skipped)} skipped"
        val secs = (s.elapsedMs + 500) / 1000
        return if (s.phase == SelfCheckState.Phase.Cancelled) "Result: cancelled after $secs s; $counts" else "Result: $counts in $secs s"
    }

    private fun oneLine(s: String): String {
        val flat = s.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= MAX_DETAIL) flat else flat.takeWhole(MAX_DETAIL - 1) + "\u2026"
    }

    private fun gb(bytes: Long): String =
        if (bytes <= 0) "unknown" else String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024))

    /** Title of the feedback issue: '[Compatibility] Android <Version> <Model>', the model number is the one provided by the system (no additional manufacturer name). */
    fun issueTitle(f: DeviceFacts?): String =
        if (f == null) "[Compatibility]" else "[Compatibility] Android ${f.androidRelease} ${f.model.trim()}".trim()

    /**
     * New issue address: Select the device feedback template and pre-fill only the title. If the report is too long, it will not be placed in the address (addresses have a length limit); users can paste them.
     * [newIssue] is the address of the new issue in the repository.
     */
    fun issueUrl(newIssue: String, f: DeviceFacts?): String =
        "$newIssue?template=$ISSUE_TEMPLATE&title=${encode(issueTitle(f))}"

    const val ISSUE_TEMPLATE = "device-report.yml"

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
