package com.wangzan101.ultronpro.about

import android.net.Network
import com.wangzan101.ultronpro.download.DownloadFile
import com.wangzan101.ultronpro.download.VerifiedDownload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import javax.net.SocketFactory

/**
 * In-app update downloads, for automatic Wi-Fi binding downloads and manual downloads using app proxies.
 * It is a thin wrapper with a task key fixed on [VerifiedDownload]: first write to '<Objective>.part', then rename it to the target file once it's complete,
 * So 'target file in place' means to download it. There is only one copy in the process (only one is added at the same time, and `start` will cancel the previous one);
 * If the process is not finished after being killed, it is considered a failure; the user can retry. Voice packs and other downloads use different keys and do not cancel each other.
 */
class ProxiedApkDownload(
    private val http: OkHttpClient,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val downloads = VerifiedDownload(http, scope)
    @Volatile private var target: File? = null

    /**
     * Download in the order [sources]; if the previous fails, switch to the next; After each source, [verify] (size, summary) is passed first,
     * If it doesn't pass, it also fails as a source. If all fails, the process will leave no target files and the status will return to Failed, allowing the user to retry.
     */
    @Synchronized
    fun start(
        sources: List<String>,
        file: File,
        wifi: Network? = null,
        verify: (File) -> Unit = {},
    ) {
        require(sources.isNotEmpty()) { "no download source" }
        cancel()
        target = file
        // Using Wi-Fi's own DNS and socket, the connection fails after disconnection and does not switch to mobile data to continue downloading.
        val client = wifi?.let { network ->
            wifiBoundClient(http, network.socketFactory, object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
            })
        }
        // Update packages are always re-downloaded: the original approach was to overwrite or delete files with the same name, unlike voice packages that skip verified ones.
        file.delete()
        downloads.start(KEY, listOf(DownloadFile(file, sources, verify)), client)
    }

    /** [file] Status of this copy: Downloading, Downloading, or Failed (neither downloaded nor complete file). */
    @Synchronized
    fun state(file: File): ApkDownloadState {
        val progress = downloads.progress(KEY).value
        return when {
            progress.phase == DownloadPhase.Downloading && target == file ->
                ApkDownloadState(DownloadPhase.Downloading, progress.doneBytes, progress.totalBytes)
            file.isFile -> ApkDownloadState(DownloadPhase.Ready, file.length(), file.length())
            else -> ApkDownloadState(DownloadPhase.Failed)
        }
    }

    @Synchronized
    fun cancel() {
        // Cut the connection as a result, and before you can finish reading this part
        downloads.cancel(KEY)
        target?.let { File(it.path + PART).delete() }
    }

    companion object {
        private const val PART = ".part"
        private const val KEY = "app-update"

        /** Each route (including redirects) selects a proxy based on the target, prohibiting bypassing the Wi-Fi socket factory's SOCKS. */
        internal fun wifiBoundClient(http: OkHttpClient, sockets: SocketFactory, dns: Dns): OkHttpClient {
            val delegate = http.proxySelector
            val selector = object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> {
                    val proxies = http.proxy?.let { listOf(it) } ?: delegate.select(uri)
                    if (proxies.any { it.type() == Proxy.Type.SOCKS }) {
                        // IOException is retried by OkHttp during route selection, so fail without retrying.
                        throw IllegalStateException("SOCKS proxy cannot be bound to Wi-Fi")
                    }
                    return proxies
                }

                override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) {
                    delegate.connectFailed(uri, address, error)
                }
            }
            return http.newBuilder().proxy(null).proxySelector(selector).socketFactory(sockets).dns(dns)
                .connectionPool(ConnectionPool()).build()
        }

        /** Move [url] down to [file]: report progress while downloading (already downloaded, total, unknown total -1); If it's not 2xx or incomplete, throw the wrong file, and don't leave the target file. */
        suspend fun fetch(http: OkHttpClient, url: String, file: File, onCall: (Call) -> Unit = {}, progress: (Long, Long) -> Unit) =
            VerifiedDownload.fetch(http, url, file, onCall, progress)
    }
}
