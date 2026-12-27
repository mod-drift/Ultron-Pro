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
 * Remote connection "with Tailscale": subprocess [binary] (libultronts.so created by companions/tailscale) uses the user's own Tailscale account
 * Obtain the public HTTPS address (Funnel), forward each request to the entry that only listens on the local loopback, and the entry is then passed to [handler]—and via a custom gateway
 * Request to go through the same authentication door. If the subprocess does not recognize ULTRON-PRO, it will not accept its requests: each request carries the [secret] provided at startup (always 403).
 *
 * Process events (login, Funnel launch, ready) become [state]; If a process unexpectedly exits, restart after a while, and the login status remains in [stateDir] without losing it.
 * [network] is the current network JSON (network card, default network card, DNS). Android does not allow subprocesses to read it themselves; it is provided by the app and only when switching networks.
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
        /** and other users to log in to Tailscale in their browsers. */
        data class Login(val url: String) : State
        /** Once logged in, wait for the user to open the Funnel ([url] is the page on the Tailscale website; If you can't get it, it's empty). */
        data class Funnel(val url: String, val user: String) : State
        /** [url] is a public network address (<Name><tailnet>https://.. ts.net, without trailing slashes). */
        data class Ready(val url: String, val user: String) : State
        /** Process error or unexpected exit and retrying. */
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

    /** Start the process (if it's running, it won't move). */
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
                    // Cannot get up (program missing or lacking execution permission): Treat it as a failure as usual and try again after a while
                    onError(e); mutable.value = State.Failed(e.message ?: e::class.simpleName.orEmpty()); -1
                }
                if (code == null) return@launch // Normally stopped or logged out
                if (mutable.value !is State.Failed) mutable.value = State.Failed("exit $code")
                if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000)
            }
        }
    }

    /** Run the subprocess once until it exits; Returning null means we caused it to stop. */
    private fun runOnce(port: Int): Int? {
        stateDir.mkdirs()
        val p = synchronized(this) {
            if (job == null) return null
            ProcessBuilder(binary.absolutePath).apply {
                environment().putAll(mapOf("ULTRONPRO_TS_DIR" to stateDir.absolutePath, "ULTRONPRO_TS_UPSTREAM" to "127.0.0.1:$port",
                    "ULTRONPRO_TS_SECRET" to secret, "ULTRONPRO_TS_HOSTNAME" to hostname, "HOME" to stateDir.absolutePath))
                // The child process keeps its own logs (login, funnel, certificates) with the most recent one for troubleshooting; There is no Redirect.DISCARD on Android
                redirectError(ProcessBuilder.Redirect.to(File(stateDir.parentFile, "tailscale.log")))
            }.start().also { proc ->
                process = proc
                stdin = proc.outputStream.bufferedWriter()
                // The subprocess may exit immediately after starting (due to configuration failure or program errors), and the pipeline may already be disconnected:
                // Writing the first line of network information must not cause this round to collapse, otherwise you won't read the actual error output before exiting.
                // The status will change to Broken pipe instead of the message it reports.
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

    /** Switching networks: Hands the new network over to the child process, which reads the network card again and rebinds the connection. */
    @Synchronized fun networkChanged(network: String) {
        this.network = network
        send("{\"net\":$network}")
    }

    /** Stop (login status retained, will continue to use next time). */
    fun stop() {
        val p = synchronized(this) {
            job?.cancel(); job = null
            ingress?.stop(); ingress = null
            process.also { process = null; stdin = null }
        }
        p?.let(::kill)
        mutable.value = State.Off
    }

    /** Exit Tailscale: Have the child process log out of the device from the account (if it can't connect, don't wait too long), then delete the login status on the machine. */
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
        // Turn off stdin and it will exit automatically; If you do not retreat, then forcibly kill again
        runCatching { p.outputStream.close() }
        if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
    }

    /** Local loopback entry: Only accepts requests carrying [secret], and the caller switches to the real public address on the Funnel side. */
    internal fun ingress(req: HttpRequest): HttpResponse {
        val given = req.header(HEADER_SECRET)
        if (given == null || !RemoteAccess.same(given, secret)) return HttpResponse.empty(403)
        val caller = req.header(HEADER_CALLER)?.takeIf { CALLER.matches(it) } ?: "?"
        val headers = req.headers - HEADER_SECRET - HEADER_CALLER
        // Same as coming through the gateway: the other party's address is recorded as 0.0.0.0 (not a loopback, USB token not recognized), and the source is recorded as relay| caller
        // The local loopback connection is opened by Tailscale for the other party: when the other party gives up, it closes and still sees it
        return handler(HttpRequest(req.method, req.path, headers, req.body, ANY, req.query, source = "relay|$caller", watch = req.watch))
    }

    internal fun secretForTest() = secret

    companion object {
        const val BINARY = "libultronts.so"
        private const val HEADER_SECRET = "x-ultronpro-tailscale"
        private const val HEADER_CALLER = "x-ultronpro-caller"
        private val CALLER = Regex("[0-9A-Fa-f.:]{2,45}")
        private val ANY = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
        /** The child process is connected to 127.0.0.1; Android's getLoopbackAddress() gives ::1, so it's written in a dead end. */
        private val LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val json = Json { ignoreUnknownKeys = true }
    }
}
