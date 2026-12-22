package com.wangzan101.ultronpro.core.cap.sandbox

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.tool.Entry
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.Concurrency
import com.wangzan101.ultronpro.core.tool.EvidenceLog
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.argStr
import com.wangzan101.ultronpro.core.tool.bool
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.int
import com.wangzan101.ultronpro.core.tool.str
import com.wangzan101.ultronpro.core.tool.strArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal const val SANDBOX = "sandbox"

private const val TIMEOUT = "Time limit in seconds, 1-600 (default 60). The command is stopped when it runs out."

/**
 * Sandboxes.:Provided when equipment is supported(The tools will wait for it when the operating environment is not ready.)。The path is in the sandbox.;
 * Not a screen operation,But lock the gate.,And no screen guards.(The sandbox guards are in the other line.)。Under implementation [com.wangzan101.ultronpro.core.cap.sandbox.SandboxTools] Lee.。
 */
internal interface SandboxTool : AgentTool {
    override val capability: String get() = SANDBOX
    override val offScreen: Boolean get() = true
    override fun available(ctx: ToolContext) = ctx.sandboxRunner != null
    override fun offered(ctx: ToolContext) = ctx.sandboxAvailable()
}

/** The output of commands and scripts(The failure of output is also true.,Remember as much as you can.)、Documents read、Path to write and export,It's all the facts that the model might quote.。 */
private fun res(r: ToolExecution, k: String) = (r.content[k] as? JsonPrimitive)?.contentOrNull
private fun ok(r: ToolExecution) = r.content["ok"] == JsonPrimitive(true)

internal object RunCommand : SandboxTool {
    override val verb = Verb.RunCommand
    override val label = "Processing of documents"
    override val risk = Risk.Write
    override val entry = Entry.Opens
    override val composite = true
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("run_command",
        Prompts.tool("run_command"),
        mapOf(
            "command" to buildJsonObject { put("type", "string"); put("description", "The shell command, 1-20000 characters."); put("minLength", 1); put("maxLength", 20000) },
            "timeoutSec" to int(TIMEOUT, 1, 600),
            "cwd" to str("Optional working directory, a relative path under /workspace."),
            "background" to bool("Start it in the background and return a jobId at once (default false); timeoutSec does not apply. Use for servers and long builds."),
        ), listOf("command"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> runCommand(a, ws, ctx.callId, ctx.sub, ctx.tools) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("command")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        // The assistant wrote the order himself.:Put it in the back.,Improper evidence;The line in which the text is in the output is the line of the command.(echo Revert)Not really.
        listOfNotNull(res(r, "output")?.let { output("Exit Code ${res(r, "exitCode")}:\n$it", Place.command("run_command「${o.argStr("command")?.take(200)}」"), o.argStr("command")) })
}

internal object RunBundledScript : SandboxTool {
    override val verb = Verb.RunBundledScript
    override val label = "Run a self-loaded script"
    override val risk = Risk.Write
    override val composite = true
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("run_bundled_script",
        Prompts.tool("run_bundled_script"),
        mapOf(
            "source" to str("Directory the script ships in, under /opt/ultronpro/skills: the scriptSource from knowledge_read or skill_read, e.g. skills/documents."),
            "script" to str("Path of the script inside that directory, e.g. scripts/extract_pdf.py."),
            "args" to strArray("Arguments, at most 50, each passed unchanged.", 50),
            "timeoutSec" to int(TIMEOUT, 1, 600),
        ), listOf("source", "script"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, ready -> runScript(a, ws, ready.network, ctx.callId, ctx.sub, ctx.tools) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = listOfNotNull(o.argStr("source"), o.argStr("script")).joinToString("/")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        listOfNotNull(res(r, "output")?.let { output("Exit Code ${res(r, "exitCode")}:\n$it", Place.command("run_bundled_script ${o.argStr("source")}/${o.argStr("script")}"), o["args"]?.toString()) })
}

internal object ReadFile : SandboxTool {
    override val verb = Verb.ReadFile
    override val label = "Read Files"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("read_file",
        Prompts.tool("read_file"),
        mapOf(
            "path" to str("Workspace/skill path, or a /folders file returned by list_device_files."),
            "offset" to int("Byte offset to start at (default 0).", 0),
            "limit" to int("Bytes to read, 1-262144 (default 65536).", 1, MAX_READ_BYTES),
            "startLine" to int("Read by lines instead of bytes: first line to return, 1-based. Not for /folders paths.", 1),
            "lineCount" to int("With startLine: lines to return, 1-$MAX_LINES (default 200).", 1, MAX_LINES),
        ), listOf("path"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> withContext(Dispatchers.IO) { readFile(a, ws) } }
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        // Read back the assistant for himself. write_file Documents written,It read it itself.,Not evidence.
        listOfNotNull(if (ok(r) && res(r, "path") !in log.writtenPaths) res(r, "content")?.let { output(it, Place.file("read_file ${res(r, "path")}")) } else null)
}

internal object WriteFile : SandboxTool {
    override val verb = Verb.WriteFile
    override val label = "Write files"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("write_file",
        Prompts.tool("write_file"),
        mapOf(
            "path" to str("Workspace path, or a file in a granted /folders directory returned by list_device_files."),
            "content" to str("The text to write, at most 1 MB."),
            "append" to bool("Append instead of replacing (default false)."),
            "expectedSha256" to str("sha256 from the file's latest read_file result; the write is refused if the file changed since. Required for an existing /folders file; omit only to create a new file there."),
        ), listOf("path", "content"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> tree.shared { withContext(Dispatchers.IO) { writeFile(a, ws) } } }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!ok(r)) return emptyList()
        res(r, "path")?.let { log.writtenPaths += it }
        return listOf(output("write_file Writing ${res(r, "path")}(${res(r, "bytesWritten")} Bytes,File now as ${res(r, "size")} Bytes)"))
    }
}

internal object EditFile : SandboxTool {
    override val verb = Verb.EditFile
    override val label = "Change files"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("edit_file",
        Prompts.tool("edit_file"),
        mapOf(
            "path" to str("Workspace path, or a file in a granted /folders directory returned by list_device_files."),
            "old" to str("The exact text to replace, including whitespace and line breaks."),
            "new" to str("The replacement text (may be empty to delete)."),
            "count" to int("How many times old must occur; all of them are replaced (default 1).", 1, 10_000),
            "expectedSha256" to str("Optional sha256 from the latest read_file; the edit is refused if the file changed since."),
        ), listOf("path", "old", "new"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> tree.shared { withContext(Dispatchers.IO) { editFile(a, ws) } } }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!ok(r)) return emptyList()
        res(r, "path")?.let { log.writtenPaths += it }
        return listOf(output("edit_file Changed. ${res(r, "path")}(${res(r, "replacements")} Location,File now as ${res(r, "size")} Bytes)"))
    }
}

internal object ListFiles : SandboxTool {
    override val verb = Verb.ListFiles
    override val label = "List Files"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("list_files",
        Prompts.tool("list_files"),
        mapOf(
            "path" to str("Directory to list (default /workspace), under /workspace or /opt/ultronpro/skills."),
            "glob" to str("Optional name filter, e.g. *.csv; with a slash it matches the path relative to path, e.g. **/*.py."),
            "recursive" to bool("Include subdirectories (default false)."),
            "maxEntries" to int("At most this many entries, 1-$MAX_LIST (default 200).", 1, MAX_LIST),
        ), emptyList())

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> withContext(Dispatchers.IO) { listFiles(a, ws) } }
}

private const val JOB_ID = "jobId returned by run_command with background true."

internal object JobStatus : SandboxTool {
    override val verb = Verb.JobStatus
    override val label = "View Backstage Commands"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("job_status", Prompts.tool("job_status"), mapOf(
        "jobId" to str("$JOB_ID Omit to list all background commands of this task."),
    ), emptyList())

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { _, _ -> jobStatus(a) }
}

internal object JobOutput : SandboxTool {
    override val verb = Verb.JobOutput
    override val label = "Read backstage command output"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("job_output", Prompts.tool("job_output"), mapOf(
        "jobId" to str(JOB_ID),
        "offset" to int("Byte offset to read from: 0, or nextOffset from the previous job_output (default 0).", 0),
        "limit" to int("Bytes to return, 1-$MAX_JOB_READ (default 16384).", 1, MAX_JOB_READ),
        "waitSec" to int("Wait up to this many seconds, 0-30, for new output or for the command to end (default 0).", 0, 30),
    ), listOf("jobId"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { _, _ -> withContext(Dispatchers.IO) { jobOutput(a) } }
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        listOfNotNull(res(r, "output")?.takeIf { ok(r) && it.isNotEmpty() }?.let { output(it, Place.command("job_output ${o.argStr("jobId")}")) })
}

internal object JobStop : SandboxTool {
    override val verb = Verb.JobStop
    override val label = "Stop backstage command"
    override val risk = Risk.Write
    override val def = ToolDef("job_stop", Prompts.tool("job_stop"), mapOf(
        "jobId" to str(JOB_ID),
    ), listOf("jobId"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { _, _ -> jobStop(a) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("jobId")
}

internal object SearchFiles : SandboxTool {
    override val verb = Verb.SearchFiles
    override val label = "Search for Files"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("search_files",
        Prompts.tool("search_files"),
        mapOf(
            "pattern" to str("Regular expression to search for."),
            "path" to str("Directory or file to search (default /workspace)."),
            "glob" to str("Optional file name filter, e.g. *.csv or **/*.py."),
        ), listOf("pattern"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> withContext(Dispatchers.IO) { searchFiles(a, ws) } }
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!ok(r)) return emptyList()
        return listOfNotNull((r.content["matches"] as? JsonArray)?.joinToString("\n") { m ->
            val mo = m as? JsonObject
            "${(mo?.get("file") as? JsonPrimitive)?.contentOrNull}:${(mo?.get("line") as? JsonPrimitive)?.contentOrNull}: ${(mo?.get("text") as? JsonPrimitive)?.contentOrNull}"
        }?.let { output(it, Place.command("search_files「${o.argStr("pattern")?.take(100)}」")) })
    }
}

internal object ShareFile : SandboxTool {
    override val verb = Verb.ShareFile
    override val label = "Submission of documents"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("share_file",
        Prompts.tool("share_file"),
        mapOf(
            "path" to str("Sandbox path of the file under /workspace."),
            "name" to str("Optional file name to save as (default: the file's own name)."),
            "download" to bool("true only when the user asks to save the file to the phone's Download/UltronPro folder (default false: it goes into this conversation)."),
            "folderPath" to str("Optional destination /folders path for a UTF-8 text file up to 1 MiB, instead of handing the file over."),
            "expectedSha256" to str("Required when folderPath already exists; use sha256 from its latest read_file result."),
        ), listOf("path"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> shareFile(a, ws) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        listOfNotNull(if (ok(r)) output(res(r, "savedAs")?.let { "share_file Saved $it" } ?: "share_file Handed to user:${res(r, "shown")}") else null)
}

/** A observation from the sandbox.:Command Output、Contents of the document、Path to write and export。[authored] It's an order written by the assistant himself.(Repetition in output)。 */
private fun output(text: String, place: Place? = null, authored: String? = null) =
    Observation(ObsKind.Output, text, source = SANDBOX, place = place, authored = authored)

/**
 * Read a map of the workspace with a visual model.。The main model can't see the map.、But when the settings were accompanied by a model,,Checklist in attachment、It's the one that makes the pictures.、Tell me what it is.;
 * The main model is used when it sees the map itself. read_file Just bring the map back.。No map model is not available.。
 */
internal object ViewImage : SandboxTool {
    override val verb = Verb.ViewImage
    override val label = "Look at the pictures."
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("view_image",
        Prompts.tool("view_image"),
        mapOf(
            "path" to str("Sandbox path of the image, absolute or relative to /workspace."),
            "question" to str("What to look for in the image, 1-300 characters."),
        ), listOf("path"))

    override fun offered(ctx: ToolContext) = ctx.sandboxAvailable() && ctx.config.vision != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val read = ctx.sandboxRunner!!.run { ws, _ -> withContext(Dispatchers.IO) { readImage(a, ws) } }
        val bytes = read.image ?: return read
        val vision = ctx.config.vision ?: return fail("vision_unavailable", "No vision model is configured; read the image another way.")
        val question = a.str("question", max = 300)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Describe this image and transcribe any text in it."
        val seen = try {
            vision.ask(ROLE, question, listOf(bytes))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelError) {
            return fail("vision_failed", "The vision model could not read the image: ${e.message}")
        }
        return ToolExecution(JsonObject(read.content + ("seen" to JsonPrimitive(seen))))
    }

    private val ROLE: String by lazy { Prompts.role("view_image") }
}

internal object SandboxGroup {
    val tools: List<AgentTool> = listOf(RunCommand, RunBundledScript, ReadFile, WriteFile, EditFile, ListFiles, SearchFiles, ShareFile, ViewImage,
        JobStatus, JobOutput, JobStop)
}
