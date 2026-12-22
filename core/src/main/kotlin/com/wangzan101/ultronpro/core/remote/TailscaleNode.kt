package com.wangzan101.ultronpro.core.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.Writer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * "Use TailscaleOther Organiser:Subprocess [binary](companions/tailscale Compiled libultronts.so)Use user's own Tailscale Account
 * Get the public https address (Funnel), forward each request to the entrance that only listens on the local loopback, and then hand the entrance to [handler] - and the self-built gateway
 * Request to go through the same authentication gate. The child process does not recognize ULTRON-PRO and therefore does not accept its request: each request carries the [secret] given to it when it was started (unalways 403 if not correct).
 *
 * The events of the process (to log in, to open Funnel, and ready) become [state]; if the process exits unexpectedly, it will be restarted after a while, and the login status will remain in [stateDir].
 * [network] is the JSON of the current network (network card, default network card, DNS). Android does not allow the child process to read it by itself. It is given by the App and will be given when changing the network.
 */
class TailscaleNode(
    private val binary: File,
    private val stateDir: File,
    private val scope: CoroutineScope,
    private val handler: (HttpRequest) -> HttpResponse,
    private val onError: (Throwable) -> Unit = {},
    private val hostname: String = "ultronpro",
) {
    sealed interface State {
        data object Off : State
        data object Starting : State
        /** Wait for the user to log in to Tailscale in the browser. */
        data class Login(val url: String) : State
        /** After logging in, wait for the user to open Funnel on the Tailscale web page ([url] is that page; it is empty if it cannot be obtained). */
        data class Funnel(val url: String, val user: String) : State
        /** [url] It's a Web address.(https://<Name>.<tailnet>.ts.net,No end slash)。 */
        data class Ready(val url: String, val user: String) : State
        /** The process reported an error or unexpectedly exited, and is retrying. */
        data class Failed(val message: String) : State
    }

    @Serializable private data class Event(val state: String, val url: String = "", val user: String = "", val message: String = "")

    private val mutable = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = mutable.asStateFlow()

    private val secret = ByteArray(32).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private var ingress: MiniHttpServer? = null
    private var process: Process? = null
    private var stdin: Writer? = null
    private var job: Job? = null
    @Volatile private var network = "{}"

    /** Start the process (it will not move if it is already running). */
    @Synchronized fun start(network: String) {
        this.network = network
        if (job?.isActive == true) return
        val server = ingress ?: MiniHttpServer(InetSocketAddress(LOOPBACK, 0), ::ingress,
            accept = { _, remote -> remote.isLoopbackAddress }, onError = onError).also { it.start(); ingress = it }
        mutable.value = State.Starting
        job = scope.launch {
            var backoff = 2_000L
            while (true) {
                val started = System.currentTimeMillis()
                val code = try { runOnce(server.port) } catch (e: Exception) {
                    // No way to get up (procedures are missing, no enforcement authority): as usual, once failed, try again in a few minutes
                    onError(e); mutable.value = State.Failed(e.message ?: e::class.simpleName.orEmpty()); -1
                }
                if (code == null) return@launch // Stop or log in normally
                if (mutable.value !is State.Failed) mutable.value = State.Failed("exit $code")
                if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000)
            }
        }
    }

    /** Run the child process once until it exits; returning null means we stopped it. */
    private fun runOnce(port: Int): Int? {
        stateDir.mkdirs()
        val p = synchronized(this) {
            if (job == null) return null
            ProcessBuilder(binary.absolutePath).apply {
                environment().putAll(mapOf("ULTRONPRO_TS_DIR" to stateDir.absolutePath, "ULTRONPRO_TS_UPSTREAM" to "127.0.0.1:$port",
                    "ULTRONPRO_TS_SECRET" to secret, "ULTRONPRO_TS_HOSTNAME" to hostname, "HOME" to stateDir.absolutePath))
                // Keep a copy of the last log of the subprocess (entry, Funnel, certificate) and uncheck it; there is no Redirect.DISCARD on the Anjo
                redirectError(ProcessBuilder.Redirect.to(File(stateDir.parentFile, "tailscale.log")))
            }.start().also { proc ->
                process = proc
                stdin = proc.outputStream.bufferedWriter()
                // The subprocess may exit immediately after the start (defunct configuration, faulty program) and the conduit may have broken:
                // Writing the first line of web information cannot destroy this round, otherwise it cannot read the real error before it exits
                // The state will become Broken pipe instead of it reporting message.
                send("{\"net\":$network}")
            }
        }
        var loggedOut = false
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                val e = runCatching { json.decodeFromString<Event>(line) }.getOrNull() ?: return@forEachLine
                mutable.value = when (e.state) {
                    "login" -> State.Login(e.url)
                    "funnel" -> State.Funnel(e.url, e.user)
                    "ready" -> State.Ready(e.url.removeSuffix("/"), e.user)
                    "loggedOut" -> { loggedOut = true; State.Off }
                    else -> State.Failed(e.message)
                }
            }
        } catch (e: Exception) { onError(e) }
        val code = runCatching { p.waitFor() }.getOrDefault(-1)
        synchronized(this) {
            val stopped = job == null || process !== p
            if (process === p) { process = null; stdin = null }
            return if (stopped || loggedOut) null else code
        }
    }

    /** Changed network: Give the new network to the child process, which re-reads the network card and rebinds the connection. */
    @Synchronized fun networkChanged(network: String) {
        this.network = network
        send("{\"net\":$network}")
    }

    /** Stop (the login status is retained and will be used next time). */
    fun stop() {
        val p = synchronized(this) {
            job?.cancel(); job = null
            ingress?.stop(); ingress = null
            process.also { process = null; stdin = null }
        }
        p?.let(::kill)
        mutable.value = State.Off
    }

    /** Exit Tailscale: Let the child process log out of the device from the account (don’t wait too long if it can’t connect), and then delete the login status of the machine. */
    fun logout() {
        val p = synchronized(this) {
            val p = process
            if (p != null) { job?.cancel(); job = null; send("{\"logout\":true}") }
            p
        }
        if (p != null && !p.waitFor(20, TimeUnit.SECONDS)) kill(p)
        stop()
        stateDir.deleteRecursively()
    }

    private fun send(line: String) {
        val out = stdin ?: return
        runCatching { out.write(line); out.write("\n"); out.flush() }
            .onFailure { runCatching { out.close() } }
    }

    private fun kill(p: Process) {
        // Turn off stdin and it will retreat on its own; if it doesn’t retreat, it will be killed by force.
        runCatching { p.outputStream.close() }
        if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
    }

    /** Local loopback entry: Only requests with [secret] are recognized, and the caller is replaced with the real public network address at the end of the Funnel. */
    internal fun ingress(req: HttpRequest): HttpResponse {
        val given = req.header(HEADER_SECRET)
        if (given == null || !RemoteAccess.same(given, secret)) return HttpResponse.empty(403)
        val caller = req.header(HEADER_CALLER)?.takeIf { CALLER.matches(it) } ?: "?"
        val headers = req.headers - HEADER_SECRET - HEADER_CALLER
        // Same as the gateway: the address of the other side is 0.0.0.0 (not a loop, USB token not recognized), source book relay-team caller
        // This connection is a Tailscale that opens for each other: it turns off when the other gives up, as you can see
        return handler(HttpRequest(req.method, req.path, headers, req.body, ANY, req.query, source = "relay|$caller", watch = req.watch))
    }

    internal fun secretForTest() = secret

    companion object {
        const val BINARY = "libultronts.so"
        private const val HEADER_SECRET = "x-ultronpro-tailscale"
        private const val HEADER_CALLER = "x-ultronpro-caller"
        private val CALLER = Regex("[0-9A-Fa-f.:]{2,45}")
        private val ANY = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
        /** The subprocess is connected to 127.0.0.1; Andre's getLoopbackAddress() is given to ::1, so it's written dead. */
        private val LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val json = Json { ignoreUnknownKeys = true }
    }
}
