package com.wangzan101.ultronpro.wechat

import android.content.Context
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.channel.ChannelLinkRuntime
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.cap.wechat.WechatAccount
import com.wangzan101.ultronpro.core.cap.wechat.WechatApi
import com.wangzan101.ultronpro.core.cap.wechat.WechatHttpException
import com.wangzan101.ultronpro.core.cap.wechat.WechatQrStart
import com.wangzan101.ultronpro.cap.sandbox.Attachments
import com.wangzan101.ultronpro.task.TaskService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** WeChat runtime for single account, private chat text and pictures. The independent front-end service is responsible for monitoring and survival, and tasks still only enter TaskService. */
class WechatRuntime(
    context: Context,
    val store: WechatStore,
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS))
    private val api = WechatApi(http, BuildConfig.VERSION_NAME)

    override val channel = WechatChannel(store, api,
        activeAsk = ::activeAsk,
        imageFiles = androidWechatImages(context, api) { Attachments.MAX_BYTES },
        imageFailureText = { tr(R.string.wechat_image_receive_failed) },
        reportImageFailure = ::reportNotice)

    override val service = WechatService::class.java
    override val remoteUnlock = true
    override val titleRes = R.string.wechat_title
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override val tag = TAG
    override fun isBound() = store.account() != null
    override fun isEnabled() = store.enabled() && store.account() != null
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.account()?.let { ChannelPeer(WechatChannel.ID, it.ownerId, "") }
    override fun clearBinding() = store.clear()
    /** WeChat must have the context token left by the owner’s most recent message before it can be actively sent. */
    override fun ownerDeliveryPeer() = store.boundOwnerPeer()
    override fun isRevoked(e: Exception) = e is WechatHttpException && (e.httpCode == 401 || e.httpCode == 403)

    override suspend fun runSession(connected: () -> Unit) {
        channel.pollOnce()
        connected()
    }

    override fun setEnabled(enabled: Boolean) {
        if (enabled) check(store.account() != null) { "Bind WeChat before enabling it" }
        super.setEnabled(enabled)
    }

    suspend fun startLogin(): WechatQrStart = withContext(Dispatchers.IO) { api.startLogin() }

    /** When the caller cancels, it will only stop waiting for this scan and will not affect the monitoring of the bound account. */
    suspend fun awaitLogin(qrcode: String): WechatAccount? {
        require(qrcode.isNotBlank()) { "Missing QR code key" }
        while (currentCoroutineContext().isActive) {
            val status = withContext(Dispatchers.IO) { api.pollLogin(qrcode) }
            status.account()?.let { account ->
                store.account()?.let { old -> owners.unbind(ChannelPeer(WechatChannel.ID, old.ownerId, "")) }
                store.saveAccount(account)
                store.setEnabled(true)
                owners.bind(ChannelPeer(WechatChannel.ID, account.ownerId, ""))
                // Long rounds of inquiries from old accounts must be cancelled here; new requests begin with empty account tags.
                restartMonitor()
                ensureRunning()
                return account
            }
            if (status.status == "expired") return null
            if (status.status == "confirmed") throw IllegalStateException("Incomplete confirmed login response")
            if (status.status != "wait") delay(1_000)
        }
        return null
    }

    companion object { private const val TAG = "UltronProWechat" }
}
