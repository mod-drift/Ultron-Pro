package com.wangzan101.ultronpro.voice

import com.wangzan101.ultronpro.core.model.Pcm16
import com.wangzan101.ultronpro.core.model.ModelError
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Text control frame + streaming recognition of binary PCM audio (self-built Fun-ASR, Bailian real-time recognition).
 * Each company only differs in [LiveAsrProtocol]: what is sent at the beginning, what is sent at the end, and how to read the message from the server; the final results of connection, uploading, etc. are in [StreamingAsrSession].
 */
internal interface LiveAsrProtocol {
    /** The text message is sent first after connecting; after sending, wait for [LiveAsrUpdate.Started] before starting to send audio. */
    fun opening(): List<String>

    /** Text message sent after the recording ends and the last packet of audio is sent; then wait for [LiveAsrUpdate.Ended]. */
    fun closing(): List<String>

    /** The minimum number of milliseconds between two packets of audio; 0 means that you will receive as much as you come (catch up with the audio saved as soon as possible). */
    val packetGapMs: Long get() = 0

    /** Read a server message (binary messages are read in UTF-8 text). [LiveAsrError] is thrown when the server reports an error. */
    fun read(message: String): LiveAsrUpdate
}

internal sealed interface LiveAsrUpdate {
    /** The server is ready to receive audio. */
    data object Started : LiveAsrUpdate

    /** The full text up to this point: [stable] is the sentence that has been decided, [tail] is the sentence that is still changing. Each time it is a complete replacement, not an increment. */
    data class Text(val stable: String, val tail: String) : LiveAsrUpdate

    /** This recognition is over; when [text] is null, the full text of the last [Text] is used. */
    data class Ended(val text: String? = null) : LiveAsrUpdate

    /** Heartbeat, confirmation, etc., do not change the text. */
    data object None : LiveAsrUpdate
}

/** Error reported by the server: only contains the error code, without the original words of the server (may echo the credentials or what was said). [auth] refers to authentication and quota, and the interface refers to settings. */
internal class LiveAsrError(val code: String, val auth: Boolean = false) : IOException("ASR error $code")

internal interface LiveAsrSocket {
    /** Server-side message; close the connection if it is disconnected (with reason when disconnected abnormally). */
    val incoming: ReceiveChannel<String>
    fun sendText(text: String)
    fun sendAudio(pcm: ByteArray)
    fun close()
}

/** Text control frame + identification connection of binary audio; binary messages on the server side are read as UTF-8 text. */
internal class LiveAsrTransport(private val client: OkHttpClient = streamingAsrHttp) {
    suspend fun connect(url: String, headers: Map<String, String> = emptyMap()): LiveAsrSocket {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val socket = openAsrWebSocket(client, request, 64, fromText = { it }, fromBytes = { it.utf8() }, size = String::length)
        return object : LiveAsrSocket {
            override val incoming = socket.incoming
            override fun sendText(text: String) = socket.sendText(text)
            override fun sendAudio(pcm: ByteArray) = socket.sendBinary(pcm)
            override fun close() = socket.close()
        }
    }
}

/**
 * Tell the service which language is spoken when speaking and transferring; [Auto] does not specify, it is determined by the service itself. What is saved is [code] (also the language code used by Bailian `language_hints`),
 * Only add the following. The self-built Fun-ASR service is written in Chinese ( "speak in Chinese") and therefore there is a [funAsrName].
 * Whether the service can recognize a certain language depends on the model it runs (Fun-ASR-Nano is only available in Chinese, English and Japanese, with more multi-lingual versions).
 */
enum class AsrLanguage(val code: String, val funAsrName: String) {
    Auto("", ""),
    Chinese("zh", "Chinese"),
    English("en", "English"),
    Japanese("ja", "Japanese"),
    Cantonese("yue", "Quib"),
    Korean("ko", "Korean"),
    ;

    companion object {
        /** Those that cannot be read or recognized will be treated as [Auto], and the entire selection will not be invalidated. */
        fun of(code: String?): AsrLanguage = entries.firstOrNull { it.code == code } ?: Auto
    }
}

/** Pinzi: When the two paragraphs before and after are Latin letters or numbers, add a space in the middle, and the Chinese characters will be connected directly. */
internal fun joinAsr(parts: List<String>): String = parts.filter(String::isNotEmpty).fold("") { acc, s ->
    if (acc.isNotEmpty() && acc.last().isLetterOrDigit() && acc.last().code < 128 && s.first().isLetterOrDigit() && s.first().code < 128) "$acc $s" else acc + s
}

/** Press and hold once to speak while transferring, run by [StreamingAsrSession]; press and hold for as long as you want (transfer while talking, do not save the entire recording). */
internal class LiveSpeech(
    recorder: StreamingRecorder,
    protocol: LiveAsrProtocol,
    connect: suspend () -> LiveAsrSocket,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    connectTimeoutMs: Long = 10_000,
    finalTimeoutMs: Long = 10_000,
    packetSamples: Int = PACKET_SAMPLES,
) : SpeechSession by StreamingAsrSession(
    recorder, LiveAsrStream(protocol, connect, packetSamples), scope, connectTimeoutMs, finalTimeoutMs, unlimited = true,
) {
    companion object {
        /** 100 ms per packet (16 kHz mono). */
        const val PACKET_SAMPLES = 1600
    }
}

/** [LiveAsrProtocol] Received from the session: text is sent at the beginning and end, audio is sent in binary format, and the result is the entire replaced text. */
private class LiveAsrStream(
    private val protocol: LiveAsrProtocol,
    private val connector: suspend () -> LiveAsrSocket,
    override val packetSamples: Int,
) : AsrStream {
    private var socket: LiveAsrSocket? = null
    private var text = LiveAsrUpdate.Text("", "")
    override val packetGapMs get() = protocol.packetGapMs
    override val invalidResponse = "Invalid ASR response"

    override fun serviceError(e: Exception): ModelError? =
        (e as? LiveAsrError)?.let { if (it.auth) ModelError.Auth() else ModelError.BadResponse("ASR error ${it.code}") }

    override suspend fun connect() { socket = connector() }
    override fun open() { protocol.opening().forEach(socket!!::sendText) }

    override suspend fun awaitStart(partial: (String, String) -> Unit): String? {
        while (true) {
            when (val u = protocol.read(socket!!.incoming.receive())) {
                LiveAsrUpdate.Started -> return null
                is LiveAsrUpdate.Text -> text = u
                is LiveAsrUpdate.Ended -> throw IOException("ASR ended before start")
                LiveAsrUpdate.None -> Unit
            }
        }
    }

    override suspend fun awaitFinal(partial: (String, String) -> Unit): String {
        for (message in socket!!.incoming) {
            when (val u = protocol.read(message)) {
                is LiveAsrUpdate.Text -> if (u != text) {
                    text = u
                    if (u.stable.isNotEmpty() || u.tail.isNotEmpty()) partial(u.stable, u.tail)
                }
                is LiveAsrUpdate.Ended -> return (u.text ?: joinAsr(listOf(text.stable, text.tail))).trim()
                LiveAsrUpdate.Started, LiveAsrUpdate.None -> Unit
            }
        }
        throw IOException("ASR closed before final result")
    }

    override fun sendAudio(pcm: ShortArray, count: Int, last: Boolean) = socket!!.sendAudio(Pcm16.toBytes(pcm, count))
    override fun endAudio() { protocol.closing().forEach(socket!!::sendText) }
    override fun close() { socket?.close() }
}

/**
 * The first step is to get the "start" back to the service, to get the "start" (the address, the rights, the model) and then to send the end of the story and to break it.
 * Sets the end-to-end response of the service-end to the air recognition (how can you close an unsound recognition) before the page is saved, without audio or recognition time.
 * Throw [LiveAsrError], [ModelError] or IOException on failure.
 */
internal suspend fun probeLiveAsr(protocol: LiveAsrProtocol, connect: suspend () -> LiveAsrSocket, timeoutMs: Long = 8_000) {
    withTimeout(timeoutMs) {
        val socket = connect()
        try {
            protocol.opening().forEach(socket::sendText)
            for (message in socket.incoming) {
                when (protocol.read(message)) {
                    LiveAsrUpdate.Started -> {
                        runCatching { protocol.closing().forEach(socket::sendText) }
                        return@withTimeout
                    }
                    is LiveAsrUpdate.Ended -> throw IOException("ASR ended before start")
                    else -> Unit
                }
            }
            throw IOException("ASR closed during probe")
        } finally { socket.close() }
    }
}
