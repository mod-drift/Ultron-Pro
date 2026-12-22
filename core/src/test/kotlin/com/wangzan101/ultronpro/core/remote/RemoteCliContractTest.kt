package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.mcp.McpEndpoint
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.mcp.FakeRemoteTasks
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Run the real Python CLI, connected to the real Kotlin HTTP service. Run by :core:cliTest separately from pure JVM tests. */
class RemoteCliContractTest {
    @Test fun realCliCompletesLifecycleOverThePlainApiOnly() {
        val tasks = FakeRemoteTasks()
        val host = RemoteHost(tasks, { "contract-test-token" }, 0, false, "test", protocol = McpEndpoint)
        // Listen to this, write down the path that CLI requested, check it and not take MCP at any time.
        val paths = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = MiniHttpServer(RemoteHost.bindAddress(false, 0), { req -> paths += req.path; host.handle(req) })
        val directory = Files.createTempDirectory("ultronpro-cli-contract").toFile()
        val token = File(directory, "token").apply { writeText("contract-test-token") }
        val errors = File(directory, "stderr")
        val script = File("../companions/ultronpro/scripts/ultronpro_cli.py").canonicalPath
        server.start()
        try {
            fun cli(vararg args: String, exit: Int = 0): JsonObject {
                val process = ProcessBuilder(listOf(System.getProperty("ultronpro.python", "python3"), script,
                    "--url", "http://127.0.0.1:${server.port}", "--token-file", token.absolutePath, "--json") + args)
                    // stderr is the progress that people can see, stdout is only JSON: read separately, and neither side of the password is allowed to appear.
                    .directory(directory).redirectError(errors).start()
                if (!process.waitFor(10, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    fail("CLI did not finish within its test budget")
                }
                val output = process.inputStream.bufferedReader().readText()
                val progress = errors.readText()
                assertFalse(output.contains("contract-test-token") || progress.contains("contract-test-token"))
                assertEquals(output + progress, exit, process.exitValue())
                return Json.parseToJsonElement(output).jsonObject
            }
            assertTrue(cli("connect")["connected"]!!.jsonPrimitive.boolean)
            assertEquals("unverified", cli("doctor")["model_configuration"]!!.jsonPrimitive.content)
            val goal = "Query \n version retain quotes for \" and \" emoji👋"
            val requestId = java.util.UUID.randomUUID().toString()
            val run = cli("task", "run", "--goal", goal, "--request-id", requestId)
            val id = run["task_id"]!!.jsonPrimitive.content
            assertEquals(requestId, id)
            assertEquals(goal, tasks.get(id)!!.goal)
            assertEquals(1, cli("task", "list")["tasks"]!!.jsonArray.size)
            // Turning over: First page with next_before, use it to take the next page, two pages combined, all tasks, no repetitions
            val other = cli("task", "run", "--goal", "Second assignment")["task_id"]!!.jsonPrimitive.content
            val first = cli("task", "list", "--limit", "1")
            val cursor = first["next_before"]!!.jsonPrimitive.content
            val second = cli("task", "list", "--limit", "1", "--before", cursor)
            assertNull(second["next_before"])
            assertEquals(setOf(id, other), (first["tasks"]!!.jsonArray + second["tasks"]!!.jsonArray)
                .map { it.jsonObject["task_id"]!!.jsonPrimitive.content }.toSet())
            tasks.tasks.remove(other)
            tasks.set(id, TaskState.Running(1, "working"))
            val steer = cli("task", "steer", id, "--text", "Read only today \n do not send")
            assertTrue(steer["accepted"]!!.jsonPrimitive.boolean)
            assertEquals(id, steer["task_id"]!!.jsonPrimitive.content)
            val messageId = steer["message_id"]!!.jsonPrimitive.content
            assertEquals(listOf(id to "Read only today \n do not send"), tasks.steered)
            assertEquals(messageId, cli("task", "status", id)["steers"]!!.jsonArray.single().jsonObject["message_id"]!!.jsonPrimitive.content)
            assertEquals(1, tasks.tasks.size)
            assertEquals("running", cli("task", "wait", id, "--timeout", "1")["status"]!!.jsonPrimitive.content)
            assertTrue(tasks.cancelled.isEmpty())
            tasks.set(id, TaskState.WaitingInput("Which account?", listOf("personal", "work")))
            assertEquals("conflict", cli("task", "steer", id, "--text", "work", exit = 1)["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
            assertEquals("Which account?", cli("task", "wait", id)["question"]!!.jsonPrimitive.content)
            assertTrue(cli("task", "answer", id, "--text", "personal")["accepted"]!!.jsonPrimitive.boolean)
            assertEquals(listOf(id to "personal"), tasks.answers)
            tasks.set(id, TaskState.WaitingTakeover("payment", "Use the phone"))
            assertEquals("conflict", cli("task", "answer", id, "--text", "yes", exit = 1)["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
            assertEquals(1, tasks.answers.size)
            val accepted = cli("task", "cancel", id)
            assertTrue(accepted["accepted"]!!.jsonPrimitive.boolean)
            assertNull(accepted["status"])
            tasks.set(id, TaskState.Cancelled)
            assertEquals("cancelled", cli("task", "status", id, exit = 1)["status"]!!.jsonPrimitive.content)
            val next = cli("task", "run", "--goal", "next", "--conversation", run["conversation"]!!.jsonPrimitive.content)
            val nextId = next["task_id"]!!.jsonPrimitive.content
            tasks.set(nextId, TaskState.Succeeded("Android", reviewed = false))
            val result = cli("task", "wait", nextId)
            assertEquals("done", result["status"]!!.jsonPrimitive.content)
            assertNull(result["verified"])
            assertEquals(2, tasks.tasks.size)
            assertTrue(paths.isNotEmpty())
            assertTrue(paths.toString(), paths.all { it == RemoteTaskApi.ROOT || it.startsWith("${RemoteTaskApi.ROOT}/") })
        } finally {
            server.stop()
            directory.deleteRecursively()
        }
    }

    /**
     * The client only recognizes two categories: final state and VIP processing, and all other states (including those added in the future) are considered in progress. Pin the full set of mobile phone reports here:
     * When adding a new state, this item will be red. It reminds you to think clearly whether it is a final state or needs to be handled by someone. If so, synchronize the two sets of each client.
     */
    @Test fun clientsHardcodeOnlyTerminalAndHandoffStatuses() {
        val all = RemoteStatus::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java && it.name != "ON_PHONE_NOTE" }
            .map { it.get(null) as String }.toSet()
        val terminal = setOf(RemoteStatus.DONE, RemoteStatus.FAILED, RemoteStatus.CANCELLED)
        val handoff = setOf(RemoteStatus.WAITING_FOR_ANSWER, RemoteStatus.WAITING_ON_PHONE)
        assertEquals(terminal + handoff + setOf(RemoteStatus.STARTING, RemoteStatus.RUNNING, RemoteStatus.QUEUED, RemoteStatus.PAUSED), all)
        val read = "import json, ultronpro_cli; from ultronpro_feishu import bridge; print(json.dumps([sorted(ultronpro_cli.TERMINAL), " +
            "sorted(ultronpro_cli.HANDOFF), sorted(bridge.TERMINAL), sorted(bridge.HANDOFF)]))"
        val roots = listOf("../companions/ultronpro/scripts", "../companions/ultronpro-feishu/src").map { File(it).canonicalPath }
        val process = ProcessBuilder(System.getProperty("ultronpro.python", "python3"), "-c", read)
            .apply { environment()["PYTHONPATH"] = roots.joinToString(File.pathSeparator) }
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(output, 0, process.waitFor())
        val sets = Json.parseToJsonElement(output).jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.content }.toSet() }
        assertEquals(listOf(terminal, handoff, terminal, handoff), sets)
    }
}
