package com.wangzan101.ultronpro.core

import com.wangzan101.ultronpro.core.assembly.knownToolNames
import com.wangzan101.ultronpro.core.frontdesk.DeskToolSet
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Documents and code are not disconnected: the file path, Kotlin class name, and tool name enclosed in backticks in the document must actually exist in the warehouse.
 * Scope: README.md, all .md under docs/ (including README in each language in docs/readme/), eval/README.md, tools/sandbox/README.md.
 * In addition, for the number of variables in these same documents that are not hard-coded (how many built-in knowledge, tools, service providers, and evaluation questions are there), see [docsDoNotHardCodeCounts].
 *
 * Check only the writing of the "whole inverted sign is an identifier"; none of the following (rules, not white lists):
 * - The fenced code block (```) is not read as a whole; the blanks in the backticks in the line are commands or code fragments;
 * - Contains < > * … { } ( ) = : " ' $ , ; | # are placeholders, wildcards, calls, key values, and sample values;
 * - What starts with / ~ is the device or system path, and what contains :// is the URL;
 * - Path: with /, only the first segment is a directory or file that actually exists under the root of the warehouse (`files/sandbox/rootfs`, `read/system`, these are runtime products or category names);
 * Without /, only code class extensions (kt, py, xml, etc.) are checked, json, md, txt and the like are often runtime products;
 *    (a) Checking: directly present under the root directory, or a " module / package path / file " (`app/task/X.kt`), or in the middle, omitted (`core/.../X.kt`), or short file names at any location in the warehouse;
 * - Class name: big camel case and at least two capital letters (words like `ULTRON-PRO` are not appropriate class names); there is class/object/interface/typealias in the source code of core and app (including tests)
 * Or fun/val statement, or file with the same name; source code imported from packages outside this repository (Android, JDK, library classes) are not managed by this repository;
 *  - Toolname:"The first part is the first part of the current tool name." snake_case(`max_seconds` No parameter names are checked.),Contrast [knownToolNames],
 * That is the tool registry list, not the golden sample snapshot.
 */
class DocsConsistencyTest {
    private val root = File("..").canonicalFile
    private val skipDirs = setOf("build", ".gradle", ".git", ".kotlin", ".idea", "reference", "dist", ".claude", ".omc", "node_modules")

    private val repoFiles: List<String> by lazy {
        root.walkTopDown().onEnter { it.name !in skipDirs }.filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
    }
    private val repoFileNames: Set<String> by lazy { repoFiles.map { it.substringAfterLast('/') }.toSet() }
    private val repoDirs: List<String> by lazy {
        root.walkTopDown().onEnter { it.name !in skipDirs }.filter { it.isDirectory && it != root }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
    }

    private val sourceFiles: List<File> by lazy {
        listOf("core/src", "app/src").map { File(root, it) }.filter { it.isDirectory }
            .flatMap { d -> d.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList() }
    }
    private val sourceText: String by lazy { sourceFiles.joinToString("\n") { it.readText() } }
    private val sourceNames: Set<String> by lazy { sourceFiles.map { it.nameWithoutExtension }.toSet() }

    /** The name declared by class/object/interface/typealias or fun/val in the source code. Scan once to form a collection first, instead of re-scanning the entire source code for each class name. */
    private val declaredNames: Set<String> by lazy {
        Regex("""\b(?:class|object|interface|typealias|fun|val)\s+(\w+)\b""").findAll(sourceText).map { it.groupValues[1] }.toSet()
    }

    /** Names imported from packages outside this repository: each paragraph (C, D) after the first paragraph in `import a.b.C.D`. */
    private val outsideImportNames: Set<String> by lazy {
        Regex("""(?m)^import\s+(?!com\.wangzan101\.ultronpro\.)([\w.]+)""").findAll(sourceText)
            .flatMap { it.groupValues[1].split('.').drop(1) }.filter { it.isNotEmpty() }.toSet()
    }

    private fun docs(): List<File> {
        val list = mutableListOf(File(root, "README.md"), File(root, "eval/README.md"), File(root, "tools/sandbox/README.md"))
        File(root, "docs").takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile && it.extension == "md" }?.let { list += it }
        return list.filter { it.isFile }
    }

    /** After removing the fence code block, get the content in the backticks of all lines. */
    private fun spans(text: String): List<String> {
        var fenced = false
        val prose = text.lines().filter { line ->
            if (line.trimStart().startsWith("```")) { fenced = !fenced; false } else !fenced
        }.joinToString("\n")
        return Regex("`([^`\n]+)`").findAll(prose).map { it.groupValues[1].trim() }.toList()
    }

    private val notIdentifier = Regex("""[\s<>*…{}()=:"'$,;|#]""")
    private val pathExtensions = setOf("kt", "kts", "java", "md", "json", "xml", "txt", "yml", "yaml", "gradle", "toml", "properties", "py", "sh", "js", "html", "pro", "aidl", "cpp", "h")
    private val tool = Regex("""[a-z][a-z0-9]*(_[a-z0-9]+)+""")
    // Status code is not a model tool name, even if it has the same prefix as the tool; the same is true of the field name in the micro-mail message, the type of cross-check item (eval/README.md) for evaluation of questions (not a tool for distribution to models).
    private val nonToolNames = setOf("copy_not_found", "copy_not_opened", "task_progress", "image_item", "miniapp_has")

    /**
     * The tool to register the model at the front desk (chats, calls): Defined in [DeskTools], not on the Agent toolsheet, and when the document refers to them, press " really exists " .
     * In addition, `ultronpro_request` in the earlier call design draft: has been replaced by these tools after the front desk went online. The design draft recorded the plan at that time and will not be changed.
     */
    private val sessionToolNames: Set<String> =
        DeskToolSet.entries.flatMap(DeskTools::specs).map { it["name"]!!.jsonPrimitive.content }.toSet() + "ultronpro_request"
    private val classLike = Regex("""[A-Z][A-Za-z0-9]*""")

    private val toolNames: Set<String> by lazy { knownToolNames() }
    private val toolPrefixes: Set<String> by lazy { toolNames.map { it.substringBefore('_') }.toSet() }

    /**
     * The name of the computer/remote API, not the tool name sent to the model. `ultronpro_` is now the prefix of its own tool, as shown in the documentation
     * The remote calls can no longer be automatically handled by prefixes, listed individually.
     */
    /** Computers are transferred by MCP / HTTP to a tool name: from `"ultronpro_…"` fonts in core/mcp, core/remote source code, the new tool will not be required to return for registration. */
    private val mcpToolNames: Set<String> by lazy {
        listOf("mcp", "remote").asSequence().flatMap { File(root, "core/src/main/kotlin/com/wangzan101/ultronpro/core/$it").walkTopDown() }
            .filter { it.extension == "kt" }
            .flatMap { Regex("\"(ultronpro_[a-z_]+)\"").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
    }

    private val remoteApiNames: Set<String> by lazy {
        mcpToolNames + setOf(
            // Computer side control of API 's name (not a tool for sending models); `task_` is listed individually when task_memory_* has become a tool prefix.
            "task_steer", "task_id", "task_recovery", "task_files", "task_interrupted", "task_result_v2",
            "miniapp_import", "run_export_chunks",
        )
    }

    private fun isPath(s: String): Boolean =
        !s.startsWith("/") && !s.startsWith("~") && "://" !in s &&
            ('/' in s || s.substringAfterLast('.', "").let { it in pathExtensions && s.length > it.length + 1 })

    /** What is written in the document are things that exist only when the App is running (directories and files on the device), which are not in the warehouse; state the reasons one by one. */
    private val runtimeOnly = mapOf(
        "eval/logged-in.txt" to "The manual login mark for evaluation is placed in the external file directory of the App on the device and does not enter the warehouse",
        "usb-start.sh" to "Cellular Assistant Start Script by App to the external file directory of the device, not to go into the repository",
        "connect-computer.sh" to "The computer connection script is written by the App to the external file directory of the device and does not enter the warehouse",
    )

    /** Only the first-level directory or the path at the beginning of the file that exists under the warehouse root, as well as the short file name of the code class, refer to the things in the warehouse; the rest are runtime products or relative notations. */
    private val topLevel: Set<String> by lazy { File(root, ".").list().orEmpty().filter { it !in skipDirs }.toSet() }
    private val codeExtensions = setOf("kt", "kts", "java", "py", "sh", "gradle", "xml", "aidl", "cpp", "h")

    private fun pathExists(rel: String): Boolean {
        val clean = rel.removePrefix("./").trimEnd('/')
        if (clean.isEmpty() || clean in runtimeOnly) return true
        // (a) The catalogues that pass through build/, dist/ are construction products, are not in the warehouse and are not checked;
        // You cannot judge whether it is on the disk, otherwise the local compilation will pass, and the clean checkout of CI will fail.
        if (clean.split('/').any { it in skipDirs }) return true
        val dir = rel.endsWith("/")
        // Use ... in the middle to omit the writing: the beginning is the real directory prefix, and the end is the end of a certain file path (can be without extension)
        if ("..." in clean) {
            val head = clean.substringBefore("...").trimEnd('/')
            val tail = clean.substringAfterLast("...").trimStart('/')
            return repoFiles.any { f -> f.startsWith(head) && (f.endsWith("/$tail") || f.substringBeforeLast('.').endsWith("/$tail")) }
        }
        if ('/' !in clean) {
            return if (clean.substringAfterLast('.', "") in codeExtensions) clean in repoFileNames else true
        }
        val first = clean.substringBefore('/')
        if (first !in topLevel) return true
        if (File(root, clean).exists()) return true
        // Brief description of "module / package path / file" (e. g. app/task/X.kt means app/src/main/java/.../task/X.kt): Any path below the module ends at the end of the back
        val rest = clean.substringAfter('/')
        return if (dir) repoDirs.any { it.startsWith("$first/") && (it.endsWith("/$rest")) }
        else repoFiles.any { it.startsWith("$first/") && it.endsWith("/$rest") }
    }

    private fun classExists(name: String): Boolean =
        name in sourceNames || name in declaredNames

    private fun importedFromOutside(name: String): Boolean = name in outsideImportNames

    private fun problems(doc: File): List<String> {
        val rel = doc.relativeTo(root).invariantSeparatorsPath
        return spans(doc.readText()).distinct().mapNotNull { s ->
            if (notIdentifier.containsMatchIn(s)) return@mapNotNull null
            when {
                isPath(s) -> if (pathExists(s)) null else "$rel: path. `$s` was not found in the warehouse"
                tool.matches(s) -> if (s in remoteApiNames || s in nonToolNames || s in sessionToolNames || s.substringBefore('_') !in toolPrefixes || s in toolNames) null else "$rel: Toolname `$s` is not in the existing tool"
                classLike.matches(s) && s.count { it.isUpperCase() } >= 2 && s.any { it.isLowerCase() } ->
                    if (classExists(s) || importedFromOutside(s)) null else "$rel: class name `$s` not found in the source code for core/app"
                else -> null
            }
        }
    }

    /**
     * The number of changes that will not be written is: "18 copies of App" "60 tools" "128 Dial Question" (18 apps" in English) and "60+ tools" is expired with the addition of the text.
     * To make a list, use the paragraph generated in README (`./gradlew updateReadme`); add [countOk] at the end of the line where you really want to write the number and explain why.
     */
    private val hardCount = Regex(
        """\d+\s*Many?\s*(Part|Person|Dao|Home)\s*(Built-in)?\s*(App|app|Website|Site|Skill|Tool|Service Provider|Default|(Real Machine)? Evaluation Question)""" +
            """|\b\d+\+?\s+(built-in\s+)?(apps?|websites?|sites?|skills?|tools?|providers?|presets?|(on-device\s+)?eval\s+tasks?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val countOk = "<!-- count-ok -->"

    @Test fun docsDoNotHardCodeCounts() {
        val bad = docs().flatMap { doc ->
            val rel = doc.relativeTo(root).invariantSeparatorsPath
            doc.readLines().withIndex().filter { (_, line) -> countOk !in line && hardCount.containsMatchIn(line) }
                .map { (i, line) -> "$rel:${i + 1}: 「${hardCount.find(line)!!.value}」" }
        }
        assertTrue("Number of variable numbers written in the document, changed to the non-numbered version (list with README generation paragraph): \n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun countPatternCatchesTypicalWording() {
        listOf("18", "12 site", "4 skills", "60 Multiple Tools", "128 machine evaluation question", "7 Home Servicer",
            "18 apps", "12 websites", "4 skills", "60 tools", "60+ tools", "7 providers", "18 built-in apps", "128 eval tasks").forEach {
            assertTrue(it, hardCount.containsMatchIn(it))
        }
        listOf("Maximum 3 knowledge", "9 at once", "Most 3 per assignment, associated skills",
            "Android 13 and later", "python3 tools/x.py", "up to 3 notes", "arm64 devices").forEach {
            assertTrue(it, !hardCount.containsMatchIn(it))
        }
    }

    @Test fun inputsAreFound() {
        assertTrue("Cannot find repository root directory (work directory should be core/)", File(root, "settings.gradle.kts").isFile)
        assertTrue("No document found", docs().size >= 5)
        assertTrue(toolNames.contains("knowledge_read"))
        assertTrue(classExists("ToolDef"))
        // The tool in front desk (all conversations, calls registered) does exist when mentioned in the document
        assertTrue(sessionToolNames.containsAll(listOf("dispatch_task", "add_to_task", "answer_task", "cancel_task", "ask_owner")))
        assertTrue(spans(docs().joinToString("\n") { it.readText() }).size > 50)
    }

    @Test fun buildOutputsAreNotCheckedAgainstTheDisk() {
        // This machine compiled the same results as CI: no path of construction is checked, no source path checked
        listOf("app/build/outputs/apk/release/", "core/build/reports/tests/repoTest/index.html", "app/build/nope.apk").forEach {
            assertTrue(it, pathExists(it))
        }
        assertTrue(pathExists("app/build.gradle.kts"))
        assertTrue(!pathExists("app/src/main/java/NoSuchFile.kt"))
    }

    @Test fun docsMentionOnlyThingsThatExist() {
        // Implementation plans intentionally name files and classes that later tasks will create.
        val bad = docs().filterNot {
            it.relativeTo(root).invariantSeparatorsPath.startsWith("docs/design/plans/")
        }.flatMap(::problems)
        assertTrue("The file mentions something that wasn't in the warehouse: \n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
