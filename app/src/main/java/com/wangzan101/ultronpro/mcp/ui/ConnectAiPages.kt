package com.wangzan101.ultronpro.mcp.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.remote.OAuthClientInfo
import com.wangzan101.ultronpro.core.remote.RelayState
import com.wangzan101.ultronpro.core.remote.RemoteTransport
import com.wangzan101.ultronpro.core.remote.TokenClientInfo
import com.wangzan101.ultronpro.core.remote.TokenClients
import com.wangzan101.ultronpro.core.remote.TokenKind
import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.conversationTime
import com.wangzan101.ultronpro.core.remote.TailscaleNode
import com.wangzan101.ultronpro.mcp.McpRuntime
import com.wangzan101.ultronpro.mcp.McpServerState
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import com.wangzan101.ultronpro.ui.components.RowActions
import com.wangzan101.ultronpro.ui.components.ValueTone
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/*
 * "Getting AI with ULTRON-PRO" each page. Other AIs connect to ULTRON-PRO via MCP, with default remote connections (Tailscale), and other channels (USB, Wi-Fi, custom gateways) under "Other Connection Methods."
 * One page per floor: The top line of the homepage is Remote Connection (one line when ready, replaced with a manual card when needed), below is "Connecting a new AI" and "Conversation with ULTRON-PRO",
 * Below, the connected AI is listed one by one (the small tag after the name indicates the connection method), and clicking it takes you to its own page; At the bottom, "Other connection methods."
 * Here, it's just display and user action callbacks; even the law and authorization are in McpRuntime, not on the page.
 */

/** Several pages within a page; Outside the homepage, you can click into it from the homepage, returning layer by layer. */
internal enum class ConnectPage { Home, Remote, Ai, Conversations, Add, Other, Gateway, Cli }

/** A snapshot of a read-only page. */
internal data class ConnectAiUi(
    val server: McpServerState,
    val usb: Boolean,
    val wifi: Boolean,
    val port: Int,
    val addresses: List<String> = emptyList(),
    /** The next copy of the token to be sent (only counts when copying connection descriptions, request headers, configurations, and command lines; replace with another one after copying). */
    val token: String? = null,
    /** For remote use, use Tailscale (this phone comes with it, but didn't switch to a custom gateway); Otherwise, the remote is a self-built gateway. */
    val tailscaleMode: Boolean = true,
    /** I clicked "Log in to Tailscale" but still haven't logged out. */
    val tailscaleOn: Boolean = false,
    val tailscale: TailscaleNode.State = TailscaleNode.State.Off,
    val relayPaired: Boolean = false,
    val relayEnabled: Boolean = false,
    val relayState: RelayState = RelayState.Off,
    /** The remote public address (without a trailing slash) is empty when it does not exist. */
    val publicBase: String? = null,
    /** Authorized access to AI (the web version of AI runs through the authorization code route). */
    val clients: List<OAuthClientInfo> = emptyList(),
    /** AI (MCP, command line) connected via token, with the most recent ones used first. */
    val tokenClients: List<TokenClientInfo> = emptyList(),
    val code: String = "",
    /** There are several segments in the "Conversation with ULTRON-PRO." */
    val conversations: Int = 0,
    /** Conversations delivered by the connected AI (new ones first), individual AI pages are selected by name. */
    val conversationList: List<ConversationSummary> = emptyList(),
    /** Which AI is it clicked on ([[ConnectedAi.key]). */
    val selected: String? = null,
    /** The explanatory passage copied from "Sending a Message." */
    val prompt: String = "",
) {
    /** Connected AI: Put the authorization code and token together with the most recently used AI. */
    val ais: List<ConnectedAi> get() = (clients.map {
        ConnectedAi("oauth:${it.id}", it.name, RemoteTransport.Relay, ConnectHow.Code, it.host.takeIf { h -> h.isNotEmpty() }, it.approvedAt, it.lastUsedAt)
    } + tokenClients.map {
        val how = when (it.kind) {
            TokenKind.Usb -> ConnectHow.Usb
            TokenKind.Shared -> ConnectHow.Shared
            TokenKind.Own -> when (it.source) {
                TokenClients.FROM_HEADER -> ConnectHow.Header
                TokenClients.FROM_CONFIG -> ConnectHow.Config
                TokenClients.FROM_CLI -> ConnectHow.Cli
                else -> ConnectHow.Message
            }
        }
        ConnectedAi("token:${it.id}", it.name, it.via, how, null, it.firstAt, it.lastAt)
    }).sortedByDescending { it.lastAt ?: it.firstAt }
    val aiCount: Int get() = clients.size + tokenClients.size
    /** The AI you clicked on; Null when removed. */
    val selectedAi: ConnectedAi? get() = selected?.let { k -> ais.firstOrNull { it.key == k } }
    val remoteOn: Boolean get() = if (tailscaleMode) tailscaleOn else relayPaired && relayEnabled
    val remoteReady: Boolean get() = remoteOn && (if (tailscaleMode) tailscale is TailscaleNode.State.Ready else relayState == RelayState.Online)
    /** Address of another AI connection when remote readiness. */
    val remoteMcp: String? get() = publicBase?.takeIf { remoteReady }?.let { it.trimEnd('/') + "/mcp" }
    val local: Boolean get() = usb || wifi
    private val localFailure: String? get() = (server as? McpServerState.Failed)?.message?.takeIf { local }
    /** Address when only nearby: USB is the local loopback (adb forwards on the computer), Wi-Fi is the first local address. */
    val localMcp: String? get() = when {
        wifi -> addresses.firstOrNull()?.let { McpRuntime.url(it, port) }
        usb -> McpRuntime.url("127.0.0.1", port)
        else -> null
    }
    /** Address for "Fill in the configuration": Use remote when remotely ready; otherwise, use local address when Wi-Fi is enabled; USB ports must be ported on the computer first; do not give it. */
    val configUrl: String? get() = remoteMcp ?: if (wifi) addresses.firstOrNull()?.let { McpRuntime.url(it, port) } else null
    /** Is the address in the instructions copied from "Send a Message": only available when remotely ready; When remote is not enabled, only the token is used (McpScreen spelling uses the same condition). */
    val setupMessageHasAddress: Boolean get() = remoteMcp != null

    /** What does the card at the top of the homepage say? */
    val hero: ConnectHero get() {
        val ts = tailscale
        return when {
            remoteReady -> ConnectHero.Ready(remoteMcp!!, (ts as? TailscaleNode.State.Ready)?.user.takeIf { tailscaleMode })
            remoteOn && tailscaleMode -> when (ts) {
                is TailscaleNode.State.Login -> ConnectHero.Login(ts.url)
                is TailscaleNode.State.Funnel -> ConnectHero.Funnel(ts.user, ts.url)
                is TailscaleNode.State.Failed -> ConnectHero.TailscaleFailed
                else -> ConnectHero.Starting
            }
            remoteOn -> ConnectHero.Gateway(relayState)
            localFailure != null -> ConnectHero.LocalFailed(localFailure!!)
            local -> ConnectHero.Local(localMcp.takeIf { server is McpServerState.Listening })
            else -> ConnectHero.Off
        }
    }
}

/** How to connect: authorization code, copied connection description / request header / configuration / command line token, previously shared token, data cable. */
internal enum class ConnectHow { Code, Message, Header, Config, Cli, Shared, Usb }

/** One of the "Connected AI" sections. [key] is 'oauth:number' or 'token:number'; [name] is the name it reports (if the token is not reported, it is empty). */
internal data class ConnectedAi(
    val key: String, val name: String, val via: RemoteTransport, val how: ConnectHow, val host: String?,
    val firstAt: Long, val lastAt: Long?,
) {
    /** If the data cable is unplugged, it breaks and does not remove it here; Everything else can be removed individually. */
    val removable: Boolean get() = how != ConnectHow.Usb
}

internal sealed interface ConnectHero {
    /** Remote readiness; [user] is a Tailscale account (empty when using custom gateways). */
    data class Ready(val address: String, val user: String?) : ConnectHero
    data object Starting : ConnectHero
    data class Login(val url: String) : ConnectHero
    data class Funnel(val user: String, val url: String) : ConnectHero
    data object TailscaleFailed : ConnectHero
    /** Using a custom gateway, open but not connected yet. */
    data class Gateway(val state: RelayState) : ConnectHero
    /** Remote is not enabled, only USB or Wi-Fi is enabled; Still open when the address is empty. */
    data class Local(val address: String?) : ConnectHero
    data class LocalFailed(val message: String) : ConnectHero
    data object Off : ConnectHero
}

/** User actions on the page. */
internal class ConnectActions(
    val go: (ConnectPage) -> Unit = {},
    val home: () -> Unit = {},
    val copy: (String) -> Unit = {},
    val openUrl: (String) -> Unit = {},
    val startTailscale: () -> Unit = {},
    val cancelTailscale: () -> Unit = {},
    val logoutTailscale: () -> Unit = {},
    val usb: (Boolean) -> Unit = {},
    val wifi: (Boolean) -> Unit = {},
    val fixPort: () -> Unit = {},
    val copyConfig: () -> Unit = {},
    /** Just copied something with a token out: write down that token (the source of [[TokenClients]) and keep a new one ready. */
    val issue: (String) -> Unit = {},
    val newCode: () -> Unit = {},
    val openAi: (String) -> Unit = {},
    /** Remove an AI([ConnectedAi.key]). */
    val removeAi: (String) -> Unit = {},
    val openConversation: ((String) -> Unit)? = null,
    val openDocs: () -> Unit = {},
)

/** Page title. */
@Composable
internal fun ConnectPage.title(): String = stringResource(when (this) {
    ConnectPage.Home -> R.string.mcp_title
    ConnectPage.Remote -> R.string.mcp_relay_row
    ConnectPage.Ai -> R.string.connect_ais
    ConnectPage.Conversations -> R.string.mcp_external_title
    ConnectPage.Add -> R.string.connect_add
    ConnectPage.Other -> R.string.connect_other
    ConnectPage.Gateway -> R.string.connect_gateway
    ConnectPage.Cli -> R.string.connect_cli
})

// ---- Home ----

@Composable
internal fun ColumnScope.ConnectHome(ui: ConnectAiUi, a: ConnectActions, busy: Boolean = false, now: Long = System.currentTimeMillis()) {
    Hero(ui, a, busy)
    val ais = ui.ais
    // If you haven't fully opened it (logging in or opening the public website) and there's no AI, the entire page only shows the guidance card at the top
    val setup = ui.hero.let { it is ConnectHero.Off || it is ConnectHero.Login || it is ConnectHero.Funnel || it is ConnectHero.Starting }
    if (!setup || ais.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        GroupCard {
            ListRow(UltronProIcons.Plus, stringResource(R.string.connect_add), stringResource(R.string.connect_add_sub), first = true,
                onClick = { a.go(ConnectPage.Add) }, modifier = Modifier.testTag("connect-add")) { RowChevron() }
        }
        if (ais.isNotEmpty() || ui.conversations > 0) {
            Spacer(Modifier.height(12.dp))
            GroupCard {
                ListRow(UltronProIcons.ListChecks, stringResource(R.string.mcp_external_title), first = true,
                    onClick = { a.go(ConnectPage.Conversations) }, modifier = Modifier.testTag("external-conversations-open")) {
                    if (ui.conversations > 0) RowValue(stringResource(R.string.mcp_external_count, ui.conversations))
                    RowChevron()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        GroupLabel(stringResource(R.string.connect_ais))
        GroupCard(Modifier.testTag("connect-ais")) {
            if (ais.isEmpty()) ListRow(null, stringResource(R.string.connect_ais_empty), first = true)
            ais.forEachIndexed { i, ai ->
                val time = ai.lastAt?.let { stringResource(R.string.relay_web_used, ago(it, now)) }
                    ?: stringResource(R.string.relay_web_approved, ago(ai.firstAt, now))
                ListRow(null, aiLabel(ai), time, first = i == 0, titleMaxLines = 1, titleTag = viaTag(ai.via),
                    onClick = { a.openAi(ai.key) }, modifier = Modifier.testTag("connect-ai-$i")) { RowChevron() }
            }
        }
        if (ais.isNotEmpty()) FooterNote(stringResource(R.string.connect_ais_foot))
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(UltronProIcons.Link, stringResource(R.string.connect_other), stringResource(R.string.connect_other_sub), first = true,
            onClick = { a.go(ConnectPage.Other) }, modifier = Modifier.testTag("connect-other")) { RowChevron() }
    }
}

/** How long ago: write "just" within one minute, not "0 minutes ago." */
@Composable
private fun ago(t: Long, now: Long): String =
    if (now - t < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.connect_just_now)
    else DateUtils.getRelativeTimeSpanString(t, now, DateUtils.MINUTE_IN_MILLIS).toString()

/** The small tag after the name: which road it came in. */
@Composable
private fun viaTag(via: RemoteTransport): String = when (via) {
    RemoteTransport.Relay -> stringResource(R.string.connect_tag_remote)
    RemoteTransport.Network -> "Wi-Fi"
    RemoteTransport.Usb -> "USB"
}

/** The title of the list and individual AI page is: for authorization codes, use the registered name; for tokens, replace the registered name with a human-recognized form; for those not registered, write "AI without a name." */
@Composable
internal fun aiLabel(ai: ConnectedAi): String = when {
    ai.how == ConnectHow.Code -> ai.name
    ai.name.isEmpty() -> stringResource(R.string.connect_unnamed)
    else -> clientLabel(ai.name)
}

@Composable
private fun Hero(ui: ConnectAiUi, a: ConnectActions, busy: Boolean) {
    val h = ui.hero
    val open = if (ui.tailscaleMode) a.startTailscale else ({ a.go(ConnectPage.Gateway) })
    GroupCard(Modifier.testTag("connect-hero")) {
        when (h) {
            // When ready, just one line: the address is in 'Connecting to a new AI', and the account and logout are on the page you enter
            is ConnectHero.Ready -> ListRow(UltronProIcons.Globe, stringResource(R.string.mcp_relay_row), first = true, tone = TileTone.Ok,
                onClick = { a.go(if (ui.tailscaleMode) ConnectPage.Remote else ConnectPage.Gateway) },
                modifier = Modifier.testTag("connect-remote")) {
                RowValue(stringResource(R.string.connect_ready_value), ValueTone.Ok)
                RowChevron()
            }
            is ConnectHero.Login -> {
                ListRow(UltronProIcons.Globe, stringResource(R.string.ts_login_title), first = true, tone = TileTone.Warn)
                HeroBody(stringResource(R.string.ts_login_sub)) {
                    UltronProButton(stringResource(R.string.ts_login), { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-login"))
                    Cancel(busy, a.cancelTailscale)
                }
            }
            is ConnectHero.Funnel -> {
                ListRow(UltronProIcons.Globe, stringResource(R.string.ts_funnel_pending), first = true, tone = TileTone.Warn)
                HeroBody(stringResource(R.string.ts_funnel_body, h.user)) {
                    if (h.url.isNotEmpty()) UltronProButton(stringResource(R.string.ts_funnel), { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-funnel"))
                }
            }
            ConnectHero.Starting -> {
                ListRow(UltronProIcons.Globe, stringResource(R.string.ts_starting), first = true)
                HeroBody { Cancel(busy, a.cancelTailscale) }
            }
            ConnectHero.TailscaleFailed -> {
                ListRow(UltronProIcons.Globe, stringResource(R.string.ts_failed), stringResource(R.string.connect_down_body), first = true, tone = TileTone.Bad,
                    onClick = { a.go(ConnectPage.Remote) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.Gateway -> {
                ListRow(UltronProIcons.Globe, stringResource(relayStatus(h.state)), first = true,
                    tone = if (h.state == RelayState.Unauthorized || h.state == RelayState.Incompatible) TileTone.Bad else TileTone.Neutral,
                    onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.LocalFailed -> {
                ListRow(UltronProIcons.Exclaim, stringResource(R.string.mcp_failed, h.message), first = true, tone = TileTone.Bad) {
                    Pill(stringResource(R.string.mcp_change_port), a.fixPort, "connect-fix-port")
                }
            }
            is ConnectHero.Local -> ListRow(UltronProIcons.Usb, stringResource(if (h.address == null) R.string.mcp_starting else R.string.connect_local_title),
                stringResource(R.string.connect_local_hint), first = true) {
                Pill(stringResource(R.string.connect_go_open), open, "connect-open-remote", enabled = !busy)
            }
            ConnectHero.Off -> {
                ListRow(UltronProIcons.Globe, stringResource(R.string.connect_intro_title), first = true)
                HeroBody(stringResource(if (ui.tailscaleMode) R.string.connect_intro_body else R.string.connect_intro_body_gateway)) {
                    if (ui.tailscaleMode) UltronProButton(stringResource(R.string.ts_login_title), a.startTailscale,
                        Modifier.fillMaxWidth().testTag("ts-start"), enabled = !busy)
                    else UltronProButton(stringResource(R.string.connect_setup_remote), { a.go(ConnectPage.Gateway) },
                        Modifier.fillMaxWidth().testTag("connect-setup-gateway"))
                }
            }
        }
    }
}

private fun relayStatus(state: RelayState): Int = when (state) {
    RelayState.Online -> R.string.relay_online
    RelayState.Unauthorized -> R.string.relay_unauthorized
    RelayState.Incompatible -> R.string.relay_incompatible
    RelayState.Offline -> R.string.relay_offline
    else -> R.string.relay_connecting
}

@Composable
private fun HeroBody(text: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (text != null) Text(text, style = UltronProType.Body, color = UltronProTheme.colors.ink2)
        content()
    }
}

@Composable
private fun Cancel(busy: Boolean, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        UltronProButton(stringResource(R.string.ts_cancel), onCancel, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = !busy,
            modifier = Modifier.testTag("ts-cancel"))
    }
}

/** Gray capsule on the right of the row: click to do one thing (copy, replace one, open it). The entire "Let AI Use ULTRON-PRO" button looks like this one. */
@Composable
private fun Pill(text: String, onClick: () -> Unit, tag: String? = null, enabled: Boolean = true) {
    UltronProButton(text, onClick, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = enabled,
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
}

/** Actions that disconnect: red text. */
@Composable
private fun Danger(text: String, onClick: () -> Unit, tag: String? = null) {
    Text(text, (if (tag != null) Modifier.testTag(tag) else Modifier).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 6.dp), style = UltronProType.Body, color = UltronProTheme.colors.bad)
}

/** One line: optional title, with a uniform-width value (address, token) below, and "copy" on the right. */
@Composable
private fun ValueRow(title: String?, value: String, copy: (String) -> Unit, shown: String = value, tag: String? = null,
                     copyTag: String? = tag?.let { "$it-action" }, enabled: Boolean = true, more: @Composable () -> Unit = {}) {
    val c = UltronProTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            if (title != null) Text(title, style = UltronProType.Body, color = c.ink)
            Text(shown, if (tag != null) Modifier.testTag(tag) else Modifier, style = UltronProType.Hint, color = c.ink2,
                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(R.string.mcp_copy), { copy(value) }, copyTag, enabled)
            more()
        }
    }
}

/** Numbering step: the number in the circle on the left, what to do, the value to use below, and a capsule on the right. Not the thin line above that starts from the text in the first step. */
@Composable
private fun StepRow(n: String?, title: String, first: Boolean = false, value: (@Composable () -> Unit)? = null, action: @Composable () -> Unit) {
    val c = UltronProTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().padding(start = if (n != null) 48.dp else 16.dp).height(0.5.dp).background(c.hair))
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            // If there is no serial number, no serial number bits are left: the items to be copied in the connection method are not in particular order
            if (n != null) Box(Modifier.padding(end = 12.dp).size(20.dp).border(1.dp, c.ink3.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Text(n, style = UltronProType.Hint.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = c.ink2)
            }
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = UltronProType.Body, color = c.ink)
                value?.invoke()
            }
            action()
        }
    }
}

@Composable
private fun Mono(text: String, tag: String? = null) {
    Text(text, if (tag != null) Modifier.testTag(tag) else Modifier, style = UltronProType.Hint, color = UltronProTheme.colors.ink2,
        fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private fun masked(token: String) = token.take(6) + "…" + token.takeLast(4)

// ---- Remote Connection (Tailscale) ----

@Composable
internal fun ColumnScope.ConnectRemote(ui: ConnectAiUi, a: ConnectActions, busy: Boolean = false) {
    var confirm by remember { mutableStateOf(false) }
    val ts = ui.tailscale
    GroupCard {
        when (ts) {
            is TailscaleNode.State.Ready -> {
                ListRow(UltronProIcons.Globe, stringResource(R.string.ts_ready_title), stringResource(R.string.ts_ready_sub, ts.user), first = true, tone = TileTone.Ok)
                ListRow(null, stringResource(R.string.connect_mcp_address)) { Mono("${ts.url}/mcp", "ts-address") }
            }
            is TailscaleNode.State.Failed -> ListRow(UltronProIcons.Globe, stringResource(R.string.ts_failed), first = true, tone = TileTone.Bad)
            is TailscaleNode.State.Funnel -> ListRow(UltronProIcons.Globe, stringResource(R.string.ts_wait_funnel, ts.user), first = true, tone = TileTone.Warn)
            else -> ListRow(UltronProIcons.Globe, stringResource(R.string.ts_starting), first = true)
        }
    }
    if (ui.tailscaleOn) {
        Spacer(Modifier.height(12.dp))
        GroupCard {
            ListRow(null, stringResource(R.string.ts_logout), first = true, titleColor = UltronProTheme.colors.bad,
                onClick = if (busy) null else ({ confirm = true }), modifier = Modifier.testTag("ts-logout"))
        }
        FooterNote(stringResource(R.string.ts_logout_sub))
    }
    if (confirm) UltronProDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.ts_logout)) }, text = { Text(stringResource(R.string.ts_logout_body)) },
        confirmButton = { TextButton({ confirm = false; a.logoutTailscale() }) { Text(stringResource(R.string.ts_logout)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } })
}

// ---- An AI ----

/** Who it is, how it was received, and the conversation it received—remove it from the bottom. If you used to share a token, removing it will disconnect along with other tokens. Just asking. */
@Composable
internal fun ColumnScope.ConnectAiDetail(ui: ConnectAiUi, a: ConnectActions, now: Long = System.currentTimeMillis()) {
    val context = LocalContext.current
    val ai = ui.selectedAi ?: run { ListRow(null, stringResource(R.string.connect_ai_gone), first = true); return }
    var confirm by remember { mutableStateOf(false) }
    val date = { t: Long -> DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH) }
    GroupCard(Modifier.testTag("connect-ai-info")) {
        ListRow(null, stringResource(R.string.connect_ai_via), first = true) { RowValue(stringResource(when (ai.via) {
            RemoteTransport.Usb -> R.string.connect_via_usb
            RemoteTransport.Network -> R.string.connect_via_wifi
            RemoteTransport.Relay -> R.string.connect_via_remote
        })) }
        ListRow(null, stringResource(R.string.connect_ai_how)) { RowValue(stringResource(when (ai.how) {
            ConnectHow.Code -> R.string.connect_how_code
            ConnectHow.Message -> R.string.connect_how_message
            ConnectHow.Header -> R.string.connect_how_header
            ConnectHow.Config -> R.string.connect_how_config
            ConnectHow.Cli -> R.string.connect_how_cli
            ConnectHow.Shared -> R.string.connect_how_shared
            ConnectHow.Usb -> R.string.connect_how_usb
        })) }
        ai.host?.let { ListRow(null, stringResource(R.string.connect_ai_from)) { RowValue(it) } }
        ListRow(null, stringResource(R.string.connect_ai_first)) { RowValue(date(ai.firstAt)) }
        ai.lastAt?.let { ListRow(null, stringResource(R.string.connect_ai_last)) {
            RowValue(ago(it, now))
        } }
    }
    val mine = ui.conversationList.filter { it.belongsTo(ai) }
    Spacer(Modifier.height(8.dp))
    GroupLabel(stringResource(R.string.connect_ai_convs))
    GroupCard(Modifier.testTag("connect-ai-convs")) {
        if (mine.isEmpty()) ListRow(null, stringResource(R.string.connect_ai_no_convs), first = true)
        mine.forEachIndexed { i, c ->
            ListRow(null, ChatCopy.plainTitle(c.title), c.updatedAt.takeIf { it != 0L }?.let { conversationTime(it, now) },
                first = i == 0, titleMaxLines = 1, onClick = a.openConversation?.let { open -> { open(c.id) } },
                modifier = Modifier.testTag("connect-ai-conv-$i"))
        }
    }
    Spacer(Modifier.height(12.dp))
    if (ai.removable) {
        // If you use more than one token before, first clarify that it will be disconnected together
        val sharing = if (ai.how == ConnectHow.Shared) ui.ais.filter { it.how == ConnectHow.Shared && it.key != ai.key } else emptyList()
        val label = aiLabel(ai)
        GroupCard {
            ListRow(null, stringResource(R.string.connect_ai_remove, label), first = true, titleColor = UltronProTheme.colors.bad,
                onClick = { if (sharing.isEmpty()) a.removeAi(ai.key) else confirm = true }, modifier = Modifier.testTag("connect-ai-remove"))
        }
        FooterNote(stringResource(R.string.connect_remove_foot))
        if (confirm) {
            val others = sharing.map { aiLabel(it) }.joinToString(stringResource(R.string.connect_list_sep))
            UltronProDialog(onDismissRequest = { confirm = false },
                title = { Text(stringResource(R.string.connect_ai_remove, label)) },
                text = { Text(stringResource(R.string.connect_shared_body, others)) },
                confirmButton = { TextButton({ confirm = false; a.removeAi(ai.key) }) { Text(stringResource(R.string.relay_web_remove)) } },
                dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } })
        }
    } else FooterNote(stringResource(R.string.connect_usb_unplug))
}

/** Was this conversation provided by this AI? According to the name it reported (for authorization codes, use the registered name); Command-line conversations (starting with [[[0]]) belong to the "command line." */
private fun ConversationSummary.belongsTo(ai: ConnectedAi): Boolean {
    val v = via?.takeIf { it.isNotBlank() }
    if (v == null) return ai.name == "ultronpro-cli" && origin == ConversationSummary.Origin.Computer
    return if (ai.how == ConnectHow.Code) v == ai.name else ai.name.isNotEmpty() && TokenClients.normalize(v) == ai.name
}

// ---- Taking a new AI ----

/** The client names are changed to a way that recognizes people; Display unrecognized items as is. */
@Composable
private fun clientLabel(raw: String): String = when (raw.lowercase()) {
    "ultronpro-cli" -> stringResource(R.string.connect_client_cli)
    "claude-code" -> "Claude Code"
    "codex", "codex-mcp-client" -> "Codex"
    "cursor", "cursor-vscode" -> "Cursor"
    else -> raw
}

/**
 * Connect a new AI: The previous paragraph mentioned which AIs can be connected. Choose one of the following three ways (not by product: the same AI can usually be used in multiple ways), arranged according to how many are used:
 * Fill in the address and token, only the website address and authorization code, and send a link description. Write "or" between blocks, with an icon before the title instead of a serial number, so it doesn't read like three steps.
 */
@Composable
internal fun ColumnScope.ConnectAdd(ui: ConnectAiUi, a: ConnectActions) {
    val c = UltronProTheme.colors
    Text(stringResource(R.string.connect_add_intro), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
        style = UltronProType.Hint, color = c.ink2)
    val mcp = ui.remoteMcp
    Way(UltronProIcons.Key, stringResource(R.string.connect_way_header), "connect-way-config") {
        val url = ui.configUrl
        val token = ui.token
        if (url != null && token != null) {
            StepRow(null, stringResource(R.string.connect_step_server_url), first = true, value = { Mono(url) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(url) }, "connect-server-url-action")
            }
            StepRow(null, stringResource(R.string.connect_step_header_name), value = { Mono(HEADER) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(HEADER) }, "connect-header-name-action")
            }
            StepRow(null, stringResource(R.string.connect_step_header_value), value = { Mono("Bearer " + masked(token)) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy("Bearer $token"); a.issue(TokenClients.FROM_HEADER) }, "connect-header-value-action")
            }
            OrSeparator(stringResource(R.string.connect_or_config))
            ListRow(null, stringResource(R.string.connect_way_config_field), stringResource(R.string.connect_config_has_all), first = true) {
                Pill(stringResource(R.string.mcp_copy), a.copyConfig, "connect-copy-config-action")
            }
        } else NeedRemote(a)
    }
    WayOr()
    Way(UltronProIcons.Link, stringResource(R.string.connect_way_url), "connect-way-url") {
        if (mcp != null) {
            StepRow(null, stringResource(R.string.connect_step_url), first = true, value = { Mono(mcp, "connect-web-address") }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(mcp) }, "connect-web-address-action")
            }
            StepRow(null, stringResource(R.string.connect_step_code), value = {
                Text(ui.code.chunked(3).joinToString(" "), Modifier.testTag("relay-web-code"),
                    style = UltronProType.Title.copy(fontSize = 20.sp, letterSpacing = 3.sp), color = c.ink)
            }) { Pill(stringResource(R.string.relay_web_new_code), a.newCode, "relay-web-code-action") }
        } else NeedRemote(a)
    }
    WayOr()
    Way(UltronProIcons.Message, stringResource(R.string.connect_way_text), "connect-way-text") {
        StepRow(null, stringResource(R.string.connect_step_message), first = true, value = {
            Text(stringResource(if (ui.setupMessageHasAddress) R.string.connect_text_has_token else R.string.connect_text_token_only),
                style = UltronProType.Hint, color = c.ink3)
        }) { Pill(stringResource(R.string.mcp_copy), { a.copy(ui.prompt); a.issue(TokenClients.FROM_MESSAGE) }, "computer-copy-ai-action") }
    }
}

/** The 'or' between two connections: switching to another connection, not the next step. */
@Composable
private fun WayOr() {
    Text(stringResource(R.string.connect_or), Modifier.fillMaxWidth().padding(bottom = 8.dp), style = UltronProType.Hint,
        color = UltronProTheme.colors.ink3, textAlign = TextAlign.Center)
}

/** Other AI's request headers: same as in the MCP configuration. */
private const val HEADER = "Authorization"

/** "Or": a blank section, a thin line of writing in the middle, followed by another usage, unlike the next step. */
@Composable
private fun OrSeparator(text: String) {
    val c = UltronProTheme.colors
    Box(Modifier.fillMaxWidth().height(6.dp).background(c.fill))
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
        Text(text, Modifier.padding(horizontal = 10.dp), style = UltronProType.Hint, color = c.ink3)
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
    }
}

@Composable
private fun NeedRemote(a: ConnectActions) {
    StepRow("!", stringResource(R.string.connect_need_remote), first = true) { Pill(stringResource(R.string.connect_go_open), a.home) }
}

/** One connection: icon and connection name (what you want to do), and a line to copy each below. */
@Composable
private fun Way(icon: ImageVector, title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val c = UltronProTheme.colors
    GroupCard(Modifier.testTag(tag)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 15.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = c.ink2)
            Text(title, Modifier.padding(start = 10.dp), style = UltronProType.BodyStrong, color = c.ink)
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        content()
    }
}

// ---- Other connection methods----

@Composable
internal fun ColumnScope.ConnectOther(ui: ConnectAiUi, a: ConnectActions) {
    GroupLabel(stringResource(R.string.connect_near_group))
    GroupCard(note = if (ui.wifi) stringResource(R.string.mcp_wifi_foot) else null) {
        ListRow(UltronProIcons.Usb, stringResource(R.string.mcp_usb_title), stringResource(R.string.mcp_usb_sub), first = true,
            onClick = { a.usb(!ui.usb) }) { UltronProSwitch(ui.usb, a.usb, Modifier.testTag("mcp-usb")) }
        ListRow(UltronProIcons.Wifi, stringResource(R.string.mcp_network_title), stringResource(R.string.mcp_wifi_sub),
            onClick = { a.wifi(!ui.wifi) }) { UltronProSwitch(ui.wifi, a.wifi, Modifier.testTag("mcp-enabled")) }
        (ui.server as? McpServerState.Failed)?.takeIf { ui.local }?.let { f ->
            ListRow(UltronProIcons.Exclaim, stringResource(R.string.mcp_failed, f.message), tone = TileTone.Bad) {
                Pill(stringResource(R.string.mcp_change_port), a.fixPort)
            }
        }
        // Wi-Fi is turned on: the local address is listed under the switch, click Copy
        if (ui.wifi) {
            if (ui.addresses.isEmpty()) ListRow(UltronProIcons.Link, stringResource(R.string.mcp_no_address))
            ui.addresses.forEach { address ->
                ValueRow(stringResource(R.string.connect_local_address), "http://$address:${ui.port}", a.copy, tag = "computer-address")
            }
        }
    }
    GroupLabel(stringResource(R.string.connect_far_group))
    GroupCard {
        ListRow(UltronProIcons.Cloud, stringResource(R.string.connect_gateway), stringResource(R.string.connect_gateway_sub), first = true,
            onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-gateway")) {
            if (!ui.tailscaleMode && ui.relayPaired) RowValue(stringResource(R.string.connect_in_use))
            RowChevron()
        }
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(UltronProIcons.Terminal, stringResource(R.string.connect_cli), stringResource(R.string.connect_cli_sub), first = true,
            onClick = { a.go(ConnectPage.Cli) }, modifier = Modifier.testTag("connect-cli")) { RowChevron() }
    }
}

// ---- Command Line and Skill ----

@Composable
internal fun ColumnScope.ConnectCli(ui: ConnectAiUi, a: ConnectActions) {
    GroupCard {
        ValueRow(stringResource(R.string.mcp_token), ui.token.orEmpty(), { a.copy(it); a.issue(TokenClients.FROM_CLI) },
            shown = ui.token?.let(::masked) ?: "…", copyTag = "connect-cli-token", enabled = ui.token != null)
        ListRow(null, stringResource(R.string.connect_cli_docs), onClick = a.openDocs,
            modifier = Modifier.testTag("computer-manual")) { RowChevron() }
    }
    FooterNote(stringResource(R.string.connect_cli_body))
}
