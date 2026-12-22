package com.wangzan101.ultronpro.diag

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The warnings and errors of the main app are all entered into the diagnostic package after going through UltronProLog. */
class LogRuleTest {
    private val main = File("src/main/java/com/wangzan101/ultronpro")
    private val bare = Regex("""(^|[^A-Za-z_.])Log\.(w|e)\(|android\.util\.Log\.(w|e)\(""")

    @Test fun warningsAndErrorsGoThroughUltronProLog() {
        assertTrue("Source directory not found (work directory should be app/)", main.isDirectory)
        val bad = main.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") && it.name != "UltronProLog.kt" }
            .flatMap { f ->
                f.readLines().withIndex().filter { (_, line) ->
                    val t = line.trim()
                    !t.startsWith("//") && !t.startsWith("*") && bare.containsMatchIn(t)
                }.map { (i, line) -> "${f.relativeTo(main)}:${i + 1}: ${line.trim()}" }
            }.toList()
        assertTrue(
            "Directly adjusted Log.w / Log.e, these warnings cannot be entered into the diagnostic package. Changed to UltronProLog.w / UltronProLog.e (same parameters, still entered into logcat):\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }
}
