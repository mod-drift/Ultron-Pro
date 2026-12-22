package com.wangzan101.ultronpro.core.device.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class AdbConnectionException(val reason: Reason, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Reason {
        /** The target is not the owner ' s address: Socket was refused before building it, and the re-testing cannot be done by network failure. */
        NOT_LOCAL,
        CONNECT_FAILED,
        TLS_FAILED,
        /** The device does not recognize this key (not paired, revoked or authorized expired) and needs to be paired again. */
        UNAUTHORIZED,
        PROTOCOL,
    }
}

/**
 * A connection to adbd. Handshake: Send CNXN → device responds to STLS → responds to STLS and uses the paired certificate to do TLS 1.3 →
 * The device is issued on TLS. The multiple-route reuse stream is then used on OPEN, OKAY, WRTE, each package waiting for the other OKAY.
 * Do not declare any feature (no delayed ack), arg1 of OPEN is therefore 0.
 */
class AdbConnection private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: OutputStream,
    /** Device banner, such as `device::ro.product.name=…;features=…`. */
    val banner: String,
    private val peerVersion: Int,
    private val peerMaxData: Int,
    private val timeoutMs: Int,
) : Closeable {
    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val nextId = AtomicInteger(1)
    @Volatile private var closed = false

    private val reader = thread(isDaemon = true, name = "adb-reader") { readLoop() }

    val isClosed: Boolean get() = closed

    /** Run `exec:` service: the raw standard output of the command (without pty), and the written data goes to its standard input. */
    fun exec(command: String): AdbStream = open("exec:$command")

    fun open(destination: String): AdbStream {
        if (closed) throw IOException("adb connection closed")
        val s = AdbStream(nextId.getAndIncrement())
        streams[s.localId] = s
        send(AdbMessage(AdbMessage.OPEN, s.localId, 0, (destination + "\u0000").toByteArray(Charsets.UTF_8)))
        val ok = try {
            s.opened.get(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            streams.remove(s.localId)
            throw IOException("open '$destination' timed out", e)
        }
        if (!ok) {
            streams.remove(s.localId)
            throw IOException("device refused '$destination'")
        }
        return s
    }

    override fun close() {
        closed = true
        runCatching { socket.close() }
        streams.values.forEach { it.remoteClosed() }
        streams.clear()
    }

    private fun send(m: AdbMessage) {
        val bytes = m.encode()
        synchronized(output) {
            output.write(bytes)
            output.flush()
        }
    }

    private fun readLoop() {
        try {
            while (!closed) {
                val m = AdbMessage.read(input, AdbMessage.MAX_PAYLOAD, peerVersion < AdbMessage.VERSION_SKIP_CHECKSUM) ?: break
                val s = streams[m.arg1]
                when (m.command) {
                    AdbMessage.OKAY -> if (s != null) {
                        if (s.remoteId == 0) {
                            s.remoteId = m.arg0
                            s.opened.complete(true)
                        } else {
                            s.acks.release()
                        }
                    }
                    AdbMessage.WRTE -> if (s != null) {
                        s.incoming.put(m.data)
                        send(AdbMessage(AdbMessage.OKAY, s.localId, s.remoteId))
                    }
                    AdbMessage.CLSE -> if (s != null) {
                        streams.remove(s.localId)
                        s.opened.complete(false)
                        s.remoteClosed()
                    }
                    else -> Unit // CNXN/AUTH etc. not processed after the connection is created
                }
            }
        } catch (_: IOException) {
        } finally {
            close()
        }
    }

    /** A stream. [read] blocks until there is data, and returns null when the stream ends. */
    inner class AdbStream internal constructor(val localId: Int) : Closeable {
        @Volatile internal var remoteId = 0
        internal val opened = CompletableFuture<Boolean>()
        internal val acks = Semaphore(0)
        internal val incoming = LinkedBlockingQueue<ByteArray>()
        @Volatile private var remoteGone = false
        @Volatile private var localClosed = false

        fun read(): ByteArray? {
            val b = incoming.take()
            if (b === EOF) {
                incoming.put(EOF)
                return null
            }
            return b
        }

        /** Read until the other party closes. */
        fun readAll(): ByteArray {
            val out = ByteArrayOutputStream()
            while (true) out.write(read() ?: return out.toByteArray())
        }

        fun readText(): String = readAll().toString(Charsets.UTF_8)

        fun write(data: ByteArray) {
            var pos = 0
            while (pos < data.size) {
                if (remoteGone || localClosed) throw IOException("stream closed")
                val n = minOf(peerMaxData, data.size - pos)
                send(AdbMessage(AdbMessage.WRTE, localId, remoteId, data.copyOfRange(pos, pos + n)))
                if (!acks.tryAcquire(timeoutMs.toLong(), TimeUnit.MILLISECONDS)) throw IOException("write not acknowledged")
                if (remoteGone) throw IOException("stream closed")
                pos += n
            }
        }

        val inputStream: InputStream get() = object : InputStream() {
            private var buf = ByteArray(0)
            private var off = 0
            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
            }
            override fun read(b: ByteArray, o: Int, len: Int): Int {
                if (len == 0) return 0
                while (off >= buf.size) {
                    buf = this@AdbStream.read() ?: return -1
                    off = 0
                }
                val n = minOf(len, buf.size - off)
                System.arraycopy(buf, off, b, o, n)
                off += n
                return n
            }
        }

        internal fun remoteClosed() {
            remoteGone = true
            opened.complete(false)
            acks.release()
            incoming.put(EOF)
        }

        override fun close() {
            if (localClosed) return
            localClosed = true
            if (!remoteGone && !closed) runCatching { send(AdbMessage(AdbMessage.CLSE, localId, remoteId)) }
            streams.remove(localId)
            remoteClosed()
        }
    }

    companion object {
        private val EOF = ByteArray(0)
        private val HOST_BANNER = "host::\u0000".toByteArray(Charsets.US_ASCII)

        /**
         * Connect to the adbd of [host]:[port] on this machine. The verification result is also the actual connection address, and the original host is no longer parsed.
         * The wireless debugging port uses TLS; the port opened by `adb tcpip` uses old-fashioned RSA authentication (see [legacyAuth]), and the key is the same as in [tls].
         * When [offerKey] is true, the key is handed over to the device without trust, and the phone is "permissed to debug USB" and waits for [authWaitMs] at most.
         */
        fun open(
            host: String,
            port: Int,
            tls: AdbTls,
            timeoutMs: Int = 10_000,
            offerKey: Boolean = false,
            authWaitMs: Int = 60_000,
        ): AdbConnection {
            val target = AdbHosts.ownSocketAddress(host, port) ?: throw AdbConnectionException(
                AdbConnectionException.Reason.NOT_LOCAL,
                "refusing to connect to $host: adb is only reachable on this device",
            )
            val plain = Socket()
            try {
                plain.tcpNoDelay = true
                plain.connect(target, timeoutMs)
                plain.soTimeout = timeoutMs
            } catch (e: IOException) {
                plain.close()
                throw AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "cannot connect to $host:$port", e)
            }
            try {
                return handshake(plain, target, tls, timeoutMs, offerKey, authWaitMs)
            } catch (e: Throwable) {
                runCatching { plain.close() }
                throw e
            }
        }

        private fun handshake(
            plain: Socket, target: InetSocketAddress, tls: AdbTls, timeoutMs: Int, offerKey: Boolean, authWaitMs: Int,
        ): AdbConnection {
            val out = plain.getOutputStream()
            out.write(AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, HOST_BANNER).encode())
            out.flush()
            val first = AdbMessage.read(DataInputStream(plain.getInputStream()))
                ?: throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "device closed the connection")
            return when (first.command) {
                AdbMessage.CNXN -> finish(plain, DataInputStream(plain.getInputStream()), out, first, timeoutMs)
                AdbMessage.STLS -> {
                    out.write(AdbMessage(AdbMessage.STLS, AdbMessage.STLS_VERSION, 0).encode())
                    out.flush()
                    val ssl = try {
                        tls.wrap(plain, target, client = true)
                    } catch (e: IOException) {
                        throw AdbConnectionException(AdbConnectionException.Reason.TLS_FAILED, "TLS handshake failed", e)
                    }
                    val input = DataInputStream(ssl.inputStream)
                    // In TLS 1.3, the device rejects the client certificate after the handshake, manifesting as an error or disconnection when reading the first packet.
                    // The client is not sure if adbd doesn't recognize this key or another service is holding this handshake and retrying it by the caller (see AdbConnectPort)
                    val cnxn = try {
                        AdbMessage.read(input)
                    } catch (e: SSLException) {
                        throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "TLS rejected our certificate (key not paired, or another service took the handshake)", e)
                    } catch (e: IOException) {
                        if (e is java.net.SocketTimeoutException) throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "no CNXN from device", e)
                        null
                    } ?: throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "device closed the connection after TLS (key not paired?)")
                    if (cnxn.command != AdbMessage.CNXN) throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "expected CNXN, got $cnxn")
                    finish(ssl, input, ssl.outputStream, cnxn, timeoutMs)
                }
                AdbMessage.AUTH -> legacyAuth(plain, out, first, tls.identity, timeoutMs, offerKey, authWaitMs)
                else -> throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "unexpected $first")
            }
        }

        /**
         * Old-fashioned authentication (port of `adb tcpip`): The device sends a TOKEN, and we return a signature; if you don’t recognize it, send the TOKEN again, then [offerKey] will hand over the public key and wait for the user to click permission.
         * The key was entered into the system after the user had requested "Always allowed" and the signature was then passed directly.
         */
        private fun legacyAuth(
            plain: Socket, out: OutputStream, first: AdbMessage, identity: AdbIdentity, timeoutMs: Int, offerKey: Boolean, authWaitMs: Int,
        ): AdbConnection {
            val input = DataInputStream(plain.getInputStream())
            var msg = first
            var signed = false
            while (true) {
                when {
                    msg.command == AdbMessage.CNXN -> return finish(plain, input, out, msg, timeoutMs)
                    msg.command == AdbMessage.AUTH && msg.arg0 == AdbMessage.AUTH_TOKEN && !signed -> {
                        out.write(AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_SIGNATURE, 0, LegacyAuth.sign(identity, msg.data)).encode())
                        out.flush()
                        signed = true
                    }
                    msg.command == AdbMessage.AUTH && msg.arg0 == AdbMessage.AUTH_TOKEN -> {
                        if (!offerKey) throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "key not authorized on the adb tcp port")
                        val key = (identity.adbPublicKey + "\u0000").toByteArray(Charsets.US_ASCII)
                        out.write(AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_RSAPUBLICKEY, 0, key).encode())
                        out.flush()
                        plain.soTimeout = authWaitMs
                    }
                    else -> throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "unexpected $msg during legacy auth")
                }
                msg = try {
                    AdbMessage.read(input)
                } catch (e: java.net.SocketTimeoutException) {
                    throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "nobody allowed the key in time", e)
                } catch (e: IOException) {
                    null
                } ?: throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "device closed the connection during legacy auth")
            }
        }

        private fun finish(socket: Socket, input: DataInputStream, out: OutputStream, cnxn: AdbMessage, timeoutMs: Int): AdbConnection {
            socket.soTimeout = 0
            val banner = cnxn.data.toString(Charsets.UTF_8).trimEnd('\u0000')
            val maxData = if (cnxn.arg1 in 1..AdbMessage.MAX_PAYLOAD) cnxn.arg1 else 4096
            return AdbConnection(socket, input, out, banner, cnxn.arg0, maxData, timeoutMs)
        }
    }
}
