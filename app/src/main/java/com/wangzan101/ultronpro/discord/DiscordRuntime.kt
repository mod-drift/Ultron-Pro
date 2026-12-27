package com.wangzan101.ultronpro.discord

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.channel.ChannelLinkRuntime
import com.wangzan101.ultronpro.core.cap.discord.DiscordApi
import com.wangzan101.ultronpro.core.cap.discord.DiscordAuthException
import com.wangzan101.ultronpro.core.cap.discord.DiscordBotIdentity
import com.wangzan101.ultronpro.core.cap.discord.DiscordGateway
import com.wangzan101.ultronpro.core.cap.discord.DiscordMessage
import com.wangzan101.ultronpro.core.run.ChannelPairing
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.cap.sandbox.Attachments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class DiscordPairingSession(
    val code: String,
    val inviteUrl: String,
    val dmUrl: String,
)

/**
 * A single account running Discord bot that only accepts private messages from the owner. The gateway long connection is kept alive by [DiscordService],
 * Tasks enter TaskService; Routing, incoming rules, keep-alive services, and network switching all use the set shared by WeChat and Telegram in `channel/`.
 */
class DiscordRuntime(
    context: Context,
    val store: DiscordStore = DiscordStore(context),
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS),
    )
    /** The same proxy settings and connection pool; long connections have no read timeout and rely on ping to keep them alive. */
    private val socketHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    private val api = DiscordApi(http)
    private val gateway = DiscordGateway(socketHttp)

    override val channel = DiscordChannel(
        api = api,
        store = store,
        images = androidDiscordImages(context, api) { Attachments.MAX_BYTES },
        imageDownloadLimit = { Attachments.MAX_BYTES },
        imageFailureText = { tr(R.string.discord_image_download_failed) },
        activeAsk = ::activeAsk,
        reportImageFailure = ::reportNotice,
    )

    val account: StateFlow<DiscordAccount?> = store.account

    override val service = DiscordService::class.java
    override val remoteUnlock = true
    override val titleRes = R.string.discord_title
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    override val groups get() = store.groups

    override val tag = TAG
    override val sessionRestartMs = SESSION_RESTART_MS
    override fun isBound() = store.current() != null
    override fun isEnabled() = store.current()?.enabled == true
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.current()?.let { ChannelPeer(DiscordChannel.ID, it.ownerUserId, it.dmChannelId) }
    override fun clearBinding() = store.clear()
    override fun isRevoked(e: Exception) = e is DiscordAuthException

    /** Gateway continues information and clears it each time listening resumes. */
    @Volatile private var resume = DiscordGateway.ResumeState()
    override fun onMonitorStart() { resume = DiscordGateway.ResumeState() }

    override suspend fun runSession(connected: () -> Unit) {
        val account = store.current()?.takeIf { it.enabled } ?: return
        // Subscribe to server messages only when the group chat switch is on; When the switch changes, reconnect (setGroupPolicy), the resume status is cleared, and you log in again with the new intent
        resume = gateway.runSession(api.getGatewayUrl(account.botToken), account.botToken, resume,
            includeGuilds = groupPolicy.value.allowGroupMentions) { event ->
            when (event) {
                is DiscordGateway.Event.Connected -> {
                    connected()
                    channel.replayPending()
                    // Catch-up messages from offline periods; If you can't make up for it, don't block real-time receipt
                    try { channel.catchUp() } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { UltronProLog.w(tag, "Discord catch-up failed", e) }
                }
                is DiscordGateway.Event.Message -> channel.handleIncoming(event.message)
            }
        }
    }

    suspend fun verifyBotToken(rawToken: String): DiscordBotIdentity = withContext(Dispatchers.IO) {
        api.verifyBot(rawToken)
    }

    fun generatePairingSession(identity: DiscordBotIdentity): DiscordPairingSession {
        val code = ChannelPairing.generate()
        return DiscordPairingSession(
            code = code,
            inviteUrl = DiscordApi.botInviteUrl(identity.application.id),
            dmUrl = DiscordApi.dmProfileUrl(identity.user.id),
        )
    }

    /**
     * Waiting for users to send matching codes via private messages. The gateway can allow the session to end normally at any time (requiring reconnection or session invalidation), so it will continue to connect.
     * Until you receive the matching code; Connection errors (such as token rejection) are thrown directly to the caller, so you won't be stuck waiting forever.
     */
    suspend fun awaitPairing(
        rawToken: String,
        identity: DiscordBotIdentity,
        code: String,
        confirmationText: String,
    ): DiscordAccount = withContext(Dispatchers.IO) {
        val token = DiscordApi.sanitizeToken(rawToken)
        val paired = CompletableDeferred<DiscordMessage>()
        val listener = launch {
            pairingSessions(token) { message ->
                if (ChannelPairing.matches(message.content, code)) paired.complete(message)
            }
        }
        val message = paired.await()
        listener.cancel()
        val account = DiscordAccount(
            botToken = token,
            botUserId = identity.user.id,
            botUsername = identity.user.username,
            botDisplayName = identity.user.displayLabel(),
            applicationId = identity.application.id,
            ownerUserId = message.author.id,
            ownerUsername = message.author.displayLabel(),
            dmChannelId = message.channelId,
            enabled = true,
        )
        stop()
        store.saveAccount(account)
        store.acknowledge(message.id, privateMessage = true)
        runCatching { api.sendMessage(token, message.channelId, confirmationText, message.id) }
        ensureRunning()
        account
    }

    private suspend fun pairingSessions(token: String, onMessage: (DiscordMessage) -> Unit) {
        var resume = DiscordGateway.ResumeState()
        while (currentCoroutineContext().isActive) {
            resume = gateway.runSession(api.getGatewayUrl(token), token, resume) { event ->
                if (event is DiscordGateway.Event.Message) onMessage(event.message)
            }
            delay(SESSION_RESTART_MS)
        }
    }

    suspend fun sendTestMessage(text: String) = withContext(Dispatchers.IO) {
        val account = checkNotNull(store.current()) { "Discord account not bound" }
        api.sendMessage(account.botToken, account.dmChannelId, text)
    }

    companion object {
        private const val TAG = "UltronProDiscord"
        private const val SESSION_RESTART_MS = 1_000L
    }
}
