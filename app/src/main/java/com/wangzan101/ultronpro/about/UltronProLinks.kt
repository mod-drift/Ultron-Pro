package com.wangzan101.ultronpro.about

import java.net.URLEncoder

/** Modified for ULTRON-PRO; the source class name stays stable for existing call sites. */
object UltronProLinks {
    const val REPO = "https://github.com/mod-drift/Ultron-Pro"
    const val REPO_LABEL = "github.com/mod-drift/Ultron-Pro"
    const val README = "$REPO#readme"
    const val RELEASES = "$REPO/releases"
    const val NEW_ISSUE = "$REPO/issues/new"
    const val X = "https://x.com/wangzan101"
    const val X_HANDLE = "@wangzan101"
    /** Check for updates only on GitHub publishing pages (no login, hourly limit allowed). */
    const val LATEST_RELEASE_API = "https://api.github.com/repos/mod-drift/Ultron-Pro/releases/latest"

    /** Pre-fill the device and version information of the issue template when giving feedback. */
    data class Device(
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val sdk: Int,
        val versionName: String,
        val build: String,
    )

    /** Issue template .github/ISSUE_TEMPLATE/bug_report.yml; If the repository has closed the blank issue, feedback must point to the template. */
    const val BUG_TEMPLATE = "bug_report.yml"

    /** Pre-fill fields for the question template (the key is the field ID in the template): ULTRON-PRO version, model, Android version. */
    fun issueFields(d: Device): Map<String, String> {
        return linkedMapOf(
            "ultron-version" to "${d.versionName} (${d.build})",
            "model" to com.wangzan101.ultronpro.core.device.DeviceIdentity.modelName(d.manufacturer, d.model),
            "system" to "${d.androidRelease} (SDK ${d.sdk})",
        )
    }

    /** Create the address of the new question: open the question template and pre-fill the fields; Parameters are encoded by URL (write %20 in spaces). */
    fun issueUrl(d: Device): String =
        "$NEW_ISSUE?template=$BUG_TEMPLATE&" + issueFields(d).entries.joinToString("&") { (k, v) -> "$k=${encode(v)}" }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
