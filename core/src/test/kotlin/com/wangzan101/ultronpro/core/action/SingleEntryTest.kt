package com.wangzan101.ultronpro.core.action

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Boundary of execution entry: The constructor of [com.wangzan101.ultronpro.core.tool.ActionPass] is internal and cannot be created by the App module;
 * From here, only core.action can create it, and only core.action can adjust the irreversible judgment and agreement check.
 * Package dependencies can only be one-way: core.action and core.guard do not depend on the core.agent that schedules them.
 */
class SingleEntryTest {
    private val action = File("src/main/kotlin/com/wangzan101/ultronpro/core/action").canonicalPath + File.separator
    private val roots = listOf(File("src/main/kotlin"), File("../app/src/main/java"))

    /** Lines of code in the source code (the entire line of comments is not counted; strings and URLs within the line are counted as usual). */
    private fun codeLines(): List<Triple<File, Int, String>> = roots.filter { it.isDirectory }.flatMap { root ->
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) null else Triple(f, i + 1, line)
            }
        }.toList()
    }

    private fun outsideAction(f: File) = !f.canonicalPath.startsWith(action)

    private fun offenders(pattern: Regex) = codeLines()
        .filter { (f, _, line) -> outsideAction(f) && pattern.containsMatchIn(line) }
        .map { (f, n, line) -> "${f.path}:$n: ${line.trim()}" }

    @Test fun sourcesAreFound() {
        assertTrue("Source directory not found (work directory should be core/)", roots.first().isDirectory)
        assertTrue(codeLines().any { (f, _, line) -> !outsideAction(f) && "ActionPass()" in line })
    }

    @Test fun onlyTheExecutorHoldsThePass() {
        val bad = offenders(Regex("""\bActionPass\s*\(""")).filterNot { "class ActionPass" in it }
        assertTrue("These sites built their own implementation vouchers, bypassing the implementation entrance: \n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun onlyTheExecutorDecides() {
        val bad = offenders(Regex(
            """IrreversibleDetector\s*\.\s*(needsCheck|classify|hasLabelAt|unresolved)\b|\.\s*permits\s*\(|\.\s*noteWrite\s*\(|\bIrreversibleDetector\s*[,)]"""
        ))
        assertTrue("These locations bypass the executive entrance to determine directly: \n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun actionAndGuardDoNotDependOnTheLoop() {
        val bad = listOf("action", "safety/guard").flatMap { pkg ->
            File("src/main/kotlin/com/wangzan101/ultronpro/core/$pkg").walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
                f.readLines().filter { it.startsWith("import com.wangzan101.ultronpro.core.agent.") }.map { "${f.path}: $it" }
            }.toList()
        }
        assertTrue("The executive entrance and guard in turn relied on the main loop: \n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
