package com.wangzan101.ultronpro.core.capability

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Dependency direction: capability → core; the core does not reference any capabilities, and capabilities do not reference each other; only the assembly layer recognizes several capabilities at the same time.
 * The tool engine (core/tool) does not reference the interface state (core/screen/uistate): the interface state belongs to the interface capability, and the engine only uses it through SurfaceLayer.
 * The capability directories under cap/ in the App also do not reference each other (except for the corresponding capability packages in the core); the capability layer of the App does not reference the interface and other business functions.
 * Computer connection: core/mcp (JSON-RPC adaptation) depends on core/remote (doorway, task service, mobile tool), core/remote does not reference core/mcp.
 * Search by import and complete name in the source code, the entire line of comments does not count.
 */
class PackageDependencyTest {
    private val core = File("src/main/kotlin/com/wangzan101/ultronpro/core")
    private val app = File("../app/src/main/java/com/wangzan101/ultronpro")
    private val ref = Regex("""com\.wangzan101\.ultronpro\.(core\.)?(cap\.([a-z0-9_]+)|assembly|screen\.uistate)\b""")

    private class Use(val file: File, val line: Int, val text: String, val target: String)

    /** [root] Capable packages and assembly layers cited in the lower source code([Use.target] Yes. cap.<Capacity> or core.assembly Category I)。 */
    private fun uses(root: File): List<Use> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
        f.readLines().asSequence().mapIndexedNotNull { i, line ->
            val t = line.trim()
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) null else Triple(i, line, t)
        }.flatMap { (i, line, _) ->
            ref.findAll(line).map { m -> Use(f, i + 1, line.trim(), (m.groupValues[1] + m.groupValues[2]).removeSuffix(".")) }
        }.toList()
    }.toList()

    /** The name of the capability directory where [f] is located; if not under cap/, it is null. */
    private fun capOf(root: File, f: File): String? {
        val rel = f.relativeTo(root).invariantSeparatorsPath
        return if (rel.startsWith("cap/")) rel.removePrefix("cap/").substringBefore('/') else null
    }

    private fun report(bad: List<Use>, root: File) = bad.joinToString("\n") { "${it.file.relativeTo(root)}:${it.line}: ${it.text}" }

    @Test fun sourcesAreFound() {
        assertTrue("Source directory not found (work directory should be core/)", core.isDirectory && File(core, "cap").isDirectory)
    }

    @Test fun coreDoesNotKnowCapabilities() {
        val bad = uses(core).filter { u ->
            val rel = u.file.relativeTo(core).invariantSeparatorsPath
            !rel.startsWith("cap/") && !rel.startsWith("assembly/") && (u.target.startsWith("core.cap.") || u.target == "core.assembly")
        }
        assertTrue("Core references to capability or assembly layer: \n" + report(bad, core), bad.isEmpty())
    }

    @Test fun toolEngineDoesNotKnowInterfaceState() {
        val bad = uses(core).filter { u -> u.file.relativeTo(core).invariantSeparatorsPath.startsWith("tool/") && u.target == "core.screen.uistate" }
        assertTrue("Tool Engine refers to interface status: \n" + report(bad, core), bad.isEmpty())
    }

    @Test fun capabilitiesDoNotKnowEachOther() {
        val bad = uses(core).filter { u ->
            val own = capOf(core, u.file) ?: return@filter false
            u.target == "core.assembly" || (u.target.startsWith("core.cap.") && u.target != "core.cap.$own")
        }
        assertTrue("Inter-capability cross-reference or assembly layer: \n" + report(bad, core), bad.isEmpty())
    }

    @Test fun remoteDoesNotKnowMcp() {
        val mcp = Regex("""com\.wangzan101\.ultronpro\.core\.mcp\b""")
        val bad = File(core, "remote").walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || !mcp.containsMatchIn(line)) null
                else "${f.relativeTo(core)}:${i + 1}: $t"
            }
        }.toList()
        assertTrue("core/remote quotes core/mcp (MCP hung in by ProtocolEndpoint):" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun appCapabilitiesDoNotKnowEachOther() {
        if (!File(app, "cap").isDirectory) return
        val bad = uses(app).filter { u ->
            val own = capOf(app, u.file) ?: return@filter false
            val other = u.target.removePrefix("core.").removePrefix("cap.")
            u.target.contains("cap.") && other != own
        }
        assertTrue("The capability directory in App refers to each other: \n" + report(bad, app), bad.isEmpty())
    }

    /** Packages available for the App capability layer (cap/): core, capability itself, resources and build information, App itself, logs, language, media, settings, devices, and entry packages left for manifest components. */
    private val capAllowed = setOf(
        "cap", "core", "R", "BuildConfig", "UltronProApp", "diag", "i18n", "media", "settings", "device", "shell",
        "a11y", "assist", "sandbox", "setup", "web", "ui.theme",
    )
    private val appRef = Regex("""com\.wangzan101\.ultronpro\.([A-Za-z_][A-Za-z0-9_]*(?:\.[a-z][a-z0-9_]*)*)""")

    /**
     * The capability layer (cap/) of the App does not rely on the interface and other business functions: it does not reference ui/ (except the shared ui.theme) and any functional ui sub-package (such as settings.ui).
     * Nor does it refer to the dialogue, phone calls, tasks, teaching, capsules, and takeover feature packs. Things required by the upper layer are injected by the upper layer (construction parameters, callbacks) or registered with the capability layer.
     * (such as ScreenAccessibility.addEventListener); To open the main interface press the component name (SystemIntents.MAIN_PAGE_CLASS). Component names in strings do not count.
     */
    @Test fun appCapabilitiesDoNotKnowFeatures() {
        val cap = File(app, "cap")
        if (!cap.isDirectory) return
        val bad = cap.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().asSequence().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) return@mapIndexedNotNull null
                val code = t.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//")
                appRef.findAll(code).map { it.groupValues[1] }.firstOrNull { path ->
                    val parts = path.split('.')
                    val allowed = if (parts[0] == "ui") path == "ui.theme" || path.startsWith("ui.theme.") else parts[0] in capAllowed && "ui" !in parts
                    !allowed
                }?.let { "${f.relativeTo(app)}:${i + 1}: $t" }
            }.toList()
        }.toList()
        assertTrue(
            "The capability layer (App) of App refers to interfaces or other business functions. The capability layer is lower, functional: the upper layer is replaced by the upper layer (constructive parameters, back)" +
                "Click here to read the text, write the text, set the number, enter the core; open the interface. CapAllowed.\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }
}
