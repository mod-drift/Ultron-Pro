package com.wangzan101.ultronpro.cap.phone.shell

/**
 * When the system interface cannot find which pages can attach an Intent (some systems load settings separately in the application-side query, so the shell identity cannot be read and is thrown incorrectly),
 * Changed question `cmd package query-activities`: Queries are made in the system service, only recognizing the shell identity. It doesn't rely on Android classes, and unit tests are tuned directly.
 */
internal object ActivityQuery {
    /** Command parameters: [action], optional [[type], [[uri], [category], only this package is checked when restricted to [packageName]; [user] Check which user (default is current user). */
    fun args(action: String, type: String? = null, uri: String? = null, category: String? = null, packageName: String? = null, user: String = "current"): List<String> =
        listOf("cmd", "package", "query-activities", "--brief", "--user", user, "-a", action) +
            listOfNotNull(type?.let { "-t" }, type) + listOfNotNull(uri?.let { "-d" }, uri) +
            listOfNotNull(category?.let { "-c" }, category) + listOfNotNull(packageName?.let { "-p" }, packageName)

    /** Extract each page's (package name, full class name) from the output; Add the package name with a short category name starting with a dot. */
    fun parse(output: String): List<Pair<String, String>> = output.lineSequence().mapNotNull { line ->
        val m = COMPONENT.matchEntire(line.trim()) ?: return@mapNotNull null
        val (pkg, cls) = m.destructured
        pkg to if (cls.startsWith(".")) pkg + cls else cls
    }.distinct().toList()

    private val COMPONENT = Regex("""([A-Za-z][\w.]*)/([\w.$]+)""")
}
