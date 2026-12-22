package com.wangzan101.ultronpro.core.model.chatgpt.check

import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptAuth
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptSession
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptTokens
import com.wangzan101.ultronpro.core.model.chatgpt.SignInException
import com.wangzan101.ultronpro.core.model.chatgpt.SignInFailure
import com.wangzan101.ultronpro.core.model.chatgpt.signInWithChatGpt
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelCatalog
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelListResult
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.ResponsesModel
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The whole road "Down with ChatGPT" is being taken over the desktop: using the same login, column model and Responses code as App, for the real services of OpenAI
 * Fortunately, before using the mobile phone, make sure there is no problem on the server side. See docs/dev/chatgpt-signin-check.md for usage.
 *
 * The local identification and registered client_id exist in ~/.ultronpro-dev/chatgpt-check/ (directory 0700), and will be used for multiple runs, just like the App.
 * Tokens, authorization codes, and ID tokens are never printed; by default they are only in memory, and `--keep` is written to session.json (0600) in the same directory.
 *
 * Parameters:`--timeout=<sec>` How long will it take to get back?(Default 300);`--model=<slug>` Specify Model;`--keep` Saves login.
 */
fun main(args: Array<String>) {
    val opts = args.associate { a -> a.removePrefix("--").let { it.substringBefore('=') to it.substringAfter('=', "") } }
    val timeoutSec = opts["timeout"]?.toLongOrNull()?.takeIf { it > 0 } ?: 300L
    val ok = runBlocking { Check(timeoutSec, opts["model"]?.takeIf { it.isNotBlank() }, "keep" in opts).run() }
    exitProcess(if (ok) 0 else 1)
}

private class Check(private val timeoutSec: Long, private val modelArg: String?, private val keep: Boolean) {
    private val dir = File(System.getProperty("user.home"), ".ultronpro-dev/chatgpt-check")
    private val hostFile = File(dir, "host.json")
    private val sessionFile = File(dir, "session.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder().readTimeout(120, TimeUnit.SECONDS).build()
    private val auth = ChatGptAuth(http)
    private val results = mutableListOf<Pair<String, Boolean>>()

    suspend fun run(): Boolean {
        println("= ULTRON-PRO: login with ChatGPT = desktop check =")
        println("Working Directory:${dir.absolutePath}(Do not print tokens;${if (keep) "--keep:Save login at the end" else "Default not to save tokens"})")
        prepareDir()
        val (hostId, savedClient) = registration()
        println("This is the identification.:${if (savedClient == null) "First Run,New registration client" else "Continue registered client"}")

        var session = signIn(hostId, savedClient) ?: return summary()
        val tokens = ChatGptTokens(auth, { session }, { session = it })

        val model = listModels(session.accessToken)
        if (model != null) {
            val caps = Capabilities(
                toolCalls = true, vision = model.vision ?: false,
                contextTokens = model.contextTokens ?: 128_000, reasoning = model.reasoning ?: false,
            )
            val responses = ResponsesModel(ChatGptAuth.API_BASE, tokens, model.id, caps, http, chatGptPlan = true)
            simpleCall(responses)
            toolRoundTrip(responses)
        }
        refresh(tokens) { session }
        if (keep) save(session)
        return summary()
    }

    // ---------- 1. Local identification ----------

    private fun prepareDir() {
        dir.mkdirs()
        runCatching { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) }
    }

    private fun registration(): Pair<String, String?> {
        val saved = runCatching { json.parseToJsonElement(hostFile.readText()).jsonObject }.getOrNull()
        val host = saved?.get("hostId")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val client = saved?.get("clientId")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        if (host != null) return host to client
        val fresh = ChatGptAuth.newHostId()
        writePrivate(hostFile, buildJsonObject { put("hostId", fresh) }.toString())
        return fresh to null
    }

    private fun rememberClient(hostId: String, clientId: String) {
        writePrivate(hostFile, buildJsonObject { put("hostId", hostId); put("clientId", clientId) }.toString())
        step("Register client (client_id recorded to ${hostFile.name})", true)
    }

    // ---------- 2–3. Login ----------

    private suspend fun signIn(hostId: String, clientId: String?): ChatGptSession? {
        // Only last mailbox will be used as a login alert; no ID token will be available in the authorized address printed
        val previous = if (sessionFile.isFile) ChatGptSession.fromJson(sessionFile.readText())?.signedOut() else null
        return try {
            val s = signInWithChatGpt(
                auth, hostId, clientId, previous,
                openBrowser = { url -> openBrowser(url) },
                onRegistered = { rememberClient(hostId, it) },
                page = ::callbackPage,
                timeoutMs = timeoutSec * 1000,
            )
            step("Reconcile received (state check)", true)
            step("You're gonna trade the authorization code for the token", true)
            step("Check ID tokens (signature, issuer, audience, expiry, nonce)", true)
            step("Granted to ${ChatGptAuth.PLAN_SCOPE}", true)
            println("    Authority granted: ${s.scopes.joinToString()" ")}")
            println("    Account:${s.email.ifEmpty { "(ID There's no mailbox in the token.)" }}")
            println("    Access token validity period:About ${(s.expiresAtMs - System.currentTimeMillis()) / 1000} sec;Refresh your tokens:${if (s.refreshToken.isNotEmpty()) "Yes." else "No, I'm not."}")
            s
        } catch (e: CancellationException) {
            throw e
        } catch (e: SignInException) {
            step(signInStep(e.reason), false, explain(e))
            null
        } catch (e: Exception) {
            step("Login", false, "${e::class.simpleName}: ${e.message}")
            null
        }
    }

    private fun openBrowser(url: String) {
        println("Authorized address (without tokens):")
        println("    $url")
        val opened = runCatching {
            System.getProperty("os.name").lowercase().contains("mac") &&
                ProcessBuilder("open", url).inheritIO().start().waitFor(10, TimeUnit.SECONDS)
        }.getOrDefault(false)
        step(if (opened) "Opened authorized page in default browser" else "Could not open browser automatically. Please copy the address manually", opened, null, record = false)
        println("Waiting for callback... (maximum $timeoutSec seconds; Ctrl+C relinquish)")
    }

    private fun callbackPage(failure: SignInException?): String {
        val text = if (failure != null) "Login failed (${failure.reason}) and returned to the terminal for reasons." else "Login is complete, you can turn off this page and go back to the terminal to see the results."
        return "<!doctype html><html><head><meta charset=\"utf-8\"><title>ULTRON-PRO</title></head>" +
            "<body style=\"font-family:system-ui;margin:3em\"><p>$text</p></body></html>"
    }

    private fun signInStep(r: SignInFailure): String = when (r) {
        SignInFailure.Denied, SignInFailure.StateMismatch, SignInFailure.ClientMismatch, SignInFailure.NoClientId -> "Check the echoes"
        SignInFailure.TimedOut -> "Waiting for a callback"
        SignInFailure.Exchange, SignInFailure.CodeExpired, SignInFailure.Region, SignInFailure.Blocked -> "You're gonna trade the authorization code for the token"
        SignInFailure.IdToken -> "Check ID tokens"
        SignInFailure.NoPlanScope -> "Grant ${ChatGptAuth.PLAN_SCOPE}"
        SignInFailure.Network -> "Connect to OpenAI login service"
    }

    // ---------- 4. Column model ----------

    private suspend fun listModels(accessToken: String): ListedModel? {
        val listed = when (val r = ModelCatalog(http).openAiCompat(ChatGptAuth.API_BASE, accessToken)) {
            is ModelListResult.Ok -> r.models
            is ModelListResult.Failed -> {
                step("Column model (GET /v1/models)", false, r.message)
                return null
            }
        }
        step("Column model (GET /v1/models): ${listed.size}", listed.isNotEmpty(), if (listed.isEmpty()) "List is empty" else null)
        listed.forEach { m ->
            val flags = listOfNotNull(
                m.contextTokens?.let { "Context $it" }, m.vision?.let { if (it) "Look at the map" else "No pictures" },
                m.reasoning?.takeIf { it }?.let { "Inference" }, m.toolCalls?.let { if (it) "Tools" else "No tool" },
            )
            println("    ${m.id}${m.displayName.takeIf { it.isNotEmpty() && it != m.id }?.let { "  「$it」" }.orEmpty()}" +
                if (flags.isEmpty()) "" else "  (${flags.joinToString(",")})")
        }
        val chosen = if (modelArg != null) {
            listed.firstOrNull { it.id == modelArg } ?: ListedModel(modelArg).also { println("    Note: ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------") }
        } else {
            // Prioritize the inference model: the step of calling the tool must also verify the playback of cryptographic thinking
            listed.firstOrNull { it.usable && it.reasoning == true && it.toolCalls != false } ?: listed.firstOrNull { it.usable }
        }
        chosen?.let { println("    Model: ${it.id}") }
        return chosen
    }

    // ---------- 5. A simple call ----------

    private suspend fun simpleCall(model: ResponsesModel) {
        val name = "Responses Call"
        try {
            val reply = model.complete("", listOf(Message(Role.User, listOf(Part.Text("Reply with the single word: pong")), Author.User)), emptyList())
            val text = reply.text()
            step(name, text.isNotBlank(), if (text.isBlank()) "The answer is empty" else null)
            println("    Answer: ${text.trim().take(200)}")
            println("    ${usage(reply.usage)}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            step(name, false, explain(e))
        }
    }

    // ---------- 6. Tool call round trip ----------

    private suspend fun toolRoundTrip(model: ResponsesModel) {
        val tool = ToolSpec(
            "get_time", "Returns the current local time as an ISO-8601 string.",
            """{"type":"object","properties":{},"additionalProperties":false}""",
        )
        val system = "You can call tools. When asked for the time, call get_time, then answer with the time it returned."
        val history = mutableListOf(Message(Role.User, listOf(Part.Text("What time is it now? Use the get_time tool.")), Author.User))
        try {
            val first = model.complete(system, history, listOf(tool))
            val call = first.parts.filterIsInstance<Part.ToolCall>().firstOrNull()
            if (call == null) {
                step("Tool Call: Model Call get_time", false, "Model does not have a call tool. Answer: ${first.text().take(120)}")
                return
            }
            step("Tool Call: Model Call ${call.name} (Apargon ${call.argsJson.take(80)})", call.name == tool.name)
            println("    Encryption Thinking:${if (call.opaque != null) "Yes.,Next round of original playbacks(store:false)" else "No, I'm not.(The model is not given or not the reasoning model.)"}")
            println("    ${usage(first.usage)}")
            val now = OffsetDateTime.now().withNano(0).toString()
            history += Message(Role.Assistant, first.parts, Author.UltronPro)
            history += Message(Role.Tool, listOf(Part.ToolResult(call.id, """{"time":"$now"}""", isError = false)), Author.UltronPro)
            val second = model.complete(system, history, listOf(tool))
            val text = second.text()
            val more = second.parts.any { it is Part.ToolCall }
            step("Tool call: Answering function_call_output after receipt", text.isNotBlank() && !more,
                when { more -> "The model has another tool"; text.isBlank() -> "The answer is empty"; else -> null })
            println("    Answer: ${text.trim().take(300)}")
            println("    ${usage(second.usage)}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            step("Tool call round trip", false, explain(e))
        }
    }

    // ---------- 7. Replace new token ----------

    private suspend fun refresh(tokens: ChatGptTokens, current: () -> ChatGptSession) {
        val before = current()
        try {
            tokens.get(fresh = true)
            val after = current()
            step("Use the refreshing token for the new one", true)
            println("    Access tokens${if (after.accessToken != before.accessToken) "Updated" else "It hasn't changed."};" +
                "Refresh Token${if (after.refreshToken != before.refreshToken) "Already rotated" else "unchanged"};" +
                "The new validity period is approximately ${(after.expiresAtMs - System.currentTimeMillis()) / 1000} seconds")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            step("Use the refreshing token for the new one", false, explain(e))
        }
    }

    private fun save(session: ChatGptSession) {
        writePrivate(sessionFile, session.toJson())
        println("Saved login to ${sessionFile.absolutePath} (0600)")
    }

    // ---------- output ----------

    private fun step(name: String, ok: Boolean, why: String? = null, record: Boolean = true) {
        println("${if (ok) "✓" else "✗"} $name")
        if (!ok && why != null) println("    Reason: $why")
        if (record) results += name to ok
    }

    private fun summary(): Boolean {
        val failed = results.filterNot { it.second }
        println()
        println("♪ Snack: ${results.size - failed.size}/${results.size} Step ♪")
        failed.forEach { println("✗ ${it.first}") }
        return failed.isEmpty() && results.isNotEmpty()
    }

    private fun ModelReply.text() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }

    private fun usage(u: Usage?) = u?.let { "Usage: Enter ${it.inputTokens} (Cache ${it.cachedInputTokens}), output ${it.outputTokens}" } ?: "Usage: not provided by service provider"

    private fun writePrivate(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        if (!tmp.renameTo(f)) {
            f.writeText(text)
            tmp.delete()
        }
    }
}

/** Put known errors into human terms. */
private fun explain(e: Throwable): String = when (e) {
    is SignInException -> when (e.reason) {
        SignInFailure.Denied -> "The authorized page returned an error (${e.message?.substringAfter)": ", "")}):" +
            "access_denied cancelled on the authorized page; if the authorized page says \"the required privileges are not available\", the account number is not Plus or Pro, the package cannot be given to other App"
        SignInFailure.StateMismatch -> "state from the recall is not consistent with the launch"
        SignInFailure.ClientMismatch -> "Revert given to client_id and save inconsistent: delete ~clientId from ~/.ultronpro-dev/chatgpt-check/host.json and start again"
        SignInFailure.NoClientId -> "First time in the register, no client_id was given in the callback"
        SignInFailure.TimedOut -> "When the callback time is over: no login is completed in the browser or the callback does not return to 127.0.0.1"
        SignInFailure.Exchange -> "Exchange of tokens denied (${e.message?.substringAfter)": ", "": redirect_uri or PKCE does not match, or otherwise"
        SignInFailure.CodeExpired -> "Exchange of tokens denied (${e.message?.substringAfter)": ", "": The authorization code is out of date, used or not match this time"
        SignInFailure.Region -> "Exchange of tokens denied (${e.message?.substringAfter)": ", "": The area where the current network is not supported"
        SignInFailure.Blocked -> "Exchange of tokens denied (${e.message?.substringAfter)": ", ""The website is not JSON. The request was blocked"
        SignInFailure.IdToken -> "ID token failed to verify (${e.message?.substringAfter)": ", "")})"
        SignInFailure.NoPlanScope -> "It's not awarded. ${ChatGptAuth.PLAN_SCOPE}:This account is not a set of meals. App Inner usage(Yes. Plus or Pro),Or not checked when authorizing it."
        SignInFailure.Network -> "No connection to OpenAI login service (${e.message?.substringAfter)": ", "")})"
    }
    is ModelError.ChatGptNotEligible -> "subscription_sharing_user_not_eligible:, which account cannot be used in other App lines (set, area or account strategy not allowed)" +
        e.detail.takeIf { it.isNotEmpty() }?.let { ";service says: $it" }.orEmpty()
    is ModelError.ChatGptLimitReached -> "usage_limit_exceeded:ChatGPT sets to the maximum amount of other Apps, and then try it when they recover (see ${ChatGptAuth.USAGE_URL})"
    is ModelError.SignInExpired -> "Refreshing tokens is no longer usable (cancelled, expired or duplicated) and re-entry is required"
    is ModelError.Auth -> "The token was rejected or the client was configured wrongly (401/403, client_id not recognized)"
    is ModelError.ModelNotFound -> "The account number model_not_found: can't use this model"
    is ModelError.ContextTooLong -> "context_length_exceeded"
    is ModelError.Network -> "Network connection failed: ${e.cause?.message.orEmpty()}"
    is ModelError.Server -> "Service error (HTTP ${e.status}), try again later"
    is ModelError.BadResponse -> if (e.message.orEmpty().contains("The service does not support the request")) {
        "unsupported_capability:${e.message?.substringAfter("The service does not support the request ")?.let { "It's in the request. `$it` This one is not supported." }}"
    } else e.message.orEmpty()
    else -> "${e::class.simpleName}: ${e.message}"
}
