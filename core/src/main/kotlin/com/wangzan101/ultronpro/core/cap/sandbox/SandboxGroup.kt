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
 * Sandbox set: provided when the device supports it (tool calls will wait when the runtime environment is not ready). Paths are all paths in the sandbox;
 * Not screen controls, but locking the screen level also prevents screen guarding (sandbox guards are handled separately). Executes in [com.wangzan101.ultronpro.core.cap.sandbox.SandboxTools].
 */
internal interface SandboxTool : AgentTool {
    override val capability: String get() = SANDBOX
    override val offScreen: Boolean get() = true
    override fun available(ctx: ToolContext) = ctx.sandboxRunner != null
    override fun offered(ctx: ToolContext) = ctx.sandboxAvailable()
}

/** Commands and script outputs (failed outputs are also facts and still remembered), files read, and paths for writing and exporting are all facts the model may reference. */
private fun res(r: ToolExecution, k: String) = (r.content[k] as? JsonPrimitive)?.contentOrNull
private fun ok(r: ToolExecution) = r.content["ok"] == JsonPrimitive(true)

internal object RunCommand : SandboxTool {
    override val verb = Verb.RunCommand
    override val label = "Process files"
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
        // The order was written by the assistant himself: placed at the source, not as evidence; Lines that are still the words in the command (echo echo) in the output also don't count
        listOfNotNull(res(r, "output")?.let { output("Exit code ${res(r, "exitCode")}:\n$it", Place.command("run_command「${o.argStr("command")?.take(200)}」"), o.argStr("command")) })
}

internal object RunBundledScript : SandboxTool {
    override val verb = Verb.RunBundledScript
    override val label = "Run the built-in script"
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
        listOfNotNull(res(r, "output")?.let { output("Exit code ${res(r, "exitCode")}:\n$it", Place.command("run_bundled_script ${o.argStr("source")}/${o.argStr("script")}"), o["args"]?.toString()) })
}

internal object ReadFile : SandboxTool {
    override val verb = Verb.ReadFile
    override val label = "Read the file"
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
        // When reading back the file the assistant wrote in write_file, the text is written by the assistant itself, not evidence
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
        return listOf(output("write_file Write ${res(r, "path")}(${res(r, "bytesWritten")} bytes, file is now ${res(r, "size")} bytes)"))
    }
}

internal object EditFile : SandboxTool {
    override val verb = Verb.EditFile
    override val label = "Modify the file"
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
        return listOf(output("edit_file Changed ${res(r, "path")}([${res(r, "replacements")} location, file is now ${res(r, "size")} bytes)"))
    }
}

internal object ListFiles : SandboxTool {
    override val verb = Verb.ListFiles
    override val label = "List files"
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
    override val label = "View background commands"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("job_status", Prompts.tool("job_status"), mapOf(
        "jobId" to str("$JOB_ID Omit to list all background commands of this task."),
    ), emptyList())

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { _, _ -> jobStatus(a) }
}

internal object JobOutput : SandboxTool {
    override val verb = Verb.JobOutput
    override val label = "Read background command output"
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
    override val label = "Stop background commands"
    override val risk = Risk.Write
    override val def = ToolDef("job_stop", Prompts.tool("job_stop"), mapOf(
        "jobId" to str(JOB_ID),
    ), listOf("jobId"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { _, _ -> jobStop(a) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("jobId")
}

internal object SearchFiles : SandboxTool {
    override val verb = Verb.SearchFiles
    override val label = "Search files"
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
    override val label = "Submit the documents"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("share_file",
        Prompts.tool("share_file"),
        mapOf(
            "path" to str("Sandbox path of the file under /workspace."),
            "name" to str("Optional file name to save as (default: the file's own name)."),
            "download" to bool("true only when the user asks to save the file to the phone's Download/ULTRON-PRO folder (default false: it goes into this conversation)."),
            "folderPath" to str("Optional destination /folders path for a UTF-8 text file up to 1 MiB, instead of handing the file over."),
            "expectedSha256" to str("Required when folderPath already exists; use sha256 from its latest read_file result."),
        ), listOf("path"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> shareFile(a, ws) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        listOfNotNull(if (ok(r)) output(res(r, "savedAs")?.let { "share_file saved to $it" } ?: "share_file Given to user: ${res(r, "shown")}") else null)
}

/** The sandbox provides an observation: command output, file content, and the paths for writing and exporting. [authored] is a command written by the assistant itself (the output display is not remembered). */
private fun output(text: String, place: Place? = null, authored: String? = null) =
    Observation(ObsKind.Output, text, source = SANDBOX, place = place, authored = authored)

/**
 * Use the image model to read a picture from a workspace. The main model cannot see the image, but when a model-reading model is included in the settings, screenshots and photos in attachments can be recognized and content recognized;
 * When the main model can see the graph itself, use read_file to bring it back directly. No model provided without the picture.
 */
internal object ViewImage : SandboxTool {
    override val verb = Verb.ViewImage
    override val label = "Look at the picture"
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
