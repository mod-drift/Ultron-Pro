package com.wangzan101.ultronpro.core.device.shell

/**
 * Local abstract socket for the WebView debugging interface: one for each running debugging process, named `webview_devtools_remote_<pid>`.
 * When the built-in assistant connects on behalf of the user, it only recognizes names like this, and the pid must belong to the ULTRON-PRO uid.
 */
object DevtoolsSocket {
    private const val PREFIX = "webview_devtools_remote_"
    private val NAME = Regex("""webview_devtools_remote_([1-9][0-9]{0,9})""")

    fun name(pid: Int): String = "$PREFIX$pid"

    /** The 'pid' in the name; It doesn't look like this (with extra prefix, leading 0, out of range) and returns null. */
    fun pidOf(name: String): Int? = NAME.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

    /** `/proc/<pid>/status` The true uid (first column of the UID row); No line returns null. */
    fun procUid(status: String): Int? =
        status.lineSequence().firstOrNull { it.startsWith("Uid:") }
            ?.removePrefix("Uid:")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
}
