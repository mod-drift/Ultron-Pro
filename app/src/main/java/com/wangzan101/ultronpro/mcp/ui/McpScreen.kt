package com.wangzan101.ultronpro.mcp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.remote.TailscaleNode
import com.wangzan101.ultronpro.core.remote.TokenClients
import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.mcp.McpRuntime
import com.wangzan101.ultronpro.mcp.McpServerState
import com.wangzan101.ultronpro.settings.McpSettings
import com.wangzan101.ultronpro.settings.TailscaleSettings
import com.wangzan101.ultronpro.settings.ui.GatewayPage
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RadioRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Let AI use ULTRON-PRO": Other AIs using ULTRON-PRO through MCP. The default is remote connection (Tailscale), while USB, Wi-Fi, and custom gateways are categorized under "Other Connection Methods."
 * One page per floor (see ConnectAiPages): The homepage says whether it can be connected and what the address is; Connected AI, new AI, and other connection methods each move forward.
 * Here, the state of McpRuntime is read as a page snapshot, the button is reconnected to McpRuntime, and even the method and authentication are not changed. Refresh is still only on this page, every two seconds.
 */
@Composable
fun McpScreen(runtime: McpRuntime, onBack: () -> Unit, onOpenConversation: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val conversationStore = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).conversations }
    var conversations by remember { mutableStateOf<List<com.wangzan101.ultronpro.chat.ConversationSummary>>(emptyList()) }
    LaunchedEffect(Unit) {
        // Conversations from other AIs: when this page is open, new ones will also come in
        while (true) {
            conversations = withContext(Dispatchers.IO) {
                runCatching { externalConversations(conversationStore.list(includeArchived = true)) }.getOrDefault(conversations)
            }
            delay(2_000)
        }
    }
    val enabled by runtime.settings.enabled.collectAsState()
    val usbOn by runtime.usb.enabled.collectAsState()
    val relayConfig by runtime.relaySettings.config.collectAsState()
    val relayState by runtime.relayState.collectAsState()
    val tailscaleConfig by runtime.tailscaleSettings.config.collectAsState()
    val tailscaleState by (runtime.tailscale?.state ?: MutableStateFlow(TailscaleNode.State.Off)).collectAsState()
    val code by runtime.oauth.code.collectAsState()
    val clients by runtime.oauth.clients.collectAsState()
    val tokenClients by runtime.tokenClients.clients.collectAsState()
    val tailscaleMode = remember(tailscaleConfig, relayConfig) { runtime.remoteMode == TailscaleSettings.TAILSCALE && runtime.tailscale != null }
    val remoteOn = remember(tailscaleConfig, relayConfig) { runtime.remoteOn }
    val state by runtime.state.collectAsState()
    var addresses by remember { mutableStateOf<List<String>>(emptyList()) }
    // Next time copying the token you brought out: copy connection description, request header, configuration, command line token, note it down (one AI token), then replace it with a new one to keep ready
    var token by remember { mutableStateOf(runtime.tokenClients.newToken()) }
    fun issue(source: String) { val t = token; token = runtime.tokenClients.newToken(); scope.launch(Dispatchers.IO) { runtime.issueToken(t, source) } }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editingPort by remember { mutableStateOf(false) }
    // Click "Log in to Tailscale" and still wait for the login URL: once the URL arrives, it opens the browser for the user
    var openLogin by rememberSaveable { mutableStateOf(false) }
    var stack by rememberSaveable { mutableStateOf(listOf(ConnectPage.Home.name)) }
    val page = ConnectPage.valueOf(stack.last())
    fun go(p: ConnectPage) { stack = stack + p.name }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) else onBack() }
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { withContext(Dispatchers.IO) { action() } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { UltronProLog.w("ConnectAi", "change failed", e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(enabled, usbOn, remoteOn, relayConfig.paired) {
        if (!enabled) { addresses = emptyList(); return@LaunchedEffect }
        while (true) {
            addresses = withContext(Dispatchers.IO) { McpRuntime.addresses() }
            delay(2_000)
        }
    }
    LaunchedEffect(openLogin, tailscaleState) {
        val s = tailscaleState
        if (openLogin && s is TailscaleNode.State.Login) { openLogin = false; open(s.url) }
        else if (openLogin && (s is TailscaleNode.State.Funnel || s is TailscaleNode.State.Ready)) openLogin = false
    }
    val publicBase = remember(tailscaleState, relayState, relayConfig, tailscaleConfig) { if (remoteOn) runtime.publicBase() else null }
    val ui0 = ConnectAiUi(state, usbOn, enabled, (state as? McpServerState.Listening)?.port ?: runtime.settings.port, addresses, token,
        tailscaleMode = tailscaleMode, tailscaleOn = tailscaleConfig.on, tailscale = tailscaleState,
        relayPaired = relayConfig.paired, relayEnabled = relayConfig.enabled, relayState = relayState,
        publicBase = publicBase, clients = clients, tokenClients = tokenClients, code = code, conversations = conversations.size,
        conversationList = conversations, selected = selected)
    // The "send it in conversation" section explains giving it all at once: the token must be given anyway, not to be asked halfway through the chain.
    // When remotely ready, specify the public network address of the device (if the computer is plugged into another phone, don't use a data cable); When remote is not enabled, the token is used for Wi-Fi / private VPN
    val t = token
    val hint = when {
        ui0.remoteReady && publicBase != null -> " " + stringResource(R.string.mcp_cli_remote_hint, publicBase, t)
        else -> " " + stringResource(R.string.mcp_cli_token_hint, t)
    }
    val prompt = stringResource(R.string.mcp_cli_install_prompt) + hint
    val ui = ui0.copy(prompt = prompt)
    val actions = ConnectActions(
        go = ::go, home = { stack = listOf(ConnectPage.Home.name) }, copy = { copy(context, it) }, openUrl = { open(it) },
        startTailscale = { openLogin = true; change { runtime.setTailscaleEnabled(true) } },
        cancelTailscale = { openLogin = false; change { runtime.setTailscaleEnabled(false) } },
        logoutTailscale = { change { runtime.logoutTailscale() }; stack = listOf(ConnectPage.Home.name) },
        usb = runtime::setUsbEnabled, wifi = runtime::setEnabled, fixPort = { editingPort = true },
        copyConfig = { ui.configUrl?.let { url -> copy(context, McpRuntime.clientConfig(url, token)); issue(TokenClients.FROM_CONFIG) } },
        issue = ::issue,
        newCode = runtime.oauth::newCode,
        openAi = { key -> selected = key; go(ConnectPage.Ai) },
        removeAi = { key ->
            change {
                if (key.startsWith("oauth:")) runtime.oauth.remove(key.removePrefix("oauth:"))
                else runtime.removeTokenClient(key.removePrefix("token:"))
            }
            back()
        },
        openConversation = onOpenConversation,
        openDocs = {
            val doc = if (java.util.Locale.getDefault().language == "zh") "cli.md" else "cli.en.md"
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DOCS_BASE + doc)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
    )
    BackHandler(enabled = stack.size > 1) { back() }
    if (page == ConnectPage.Conversations) {
        ExternalConversationsScreen(conversations, onOpenConversation, onBack = ::back)
        return
    }
    ConnectAiPage(page, ui, actions, busy, onBack = ::back, gateway = { GatewayPage(runtime) { copy(context, it) } })
    if (editingPort) PortDialog(current = ui.port, onPick = { runtime.setPort(it); editingPort = false }, onDismiss = { editingPort = false })
}

/** Page 1: title, returns, and the content of this page. The custom gateway page requires McpRuntime, provided by [gateway]. */
@Composable
internal fun ConnectAiPage(page: ConnectPage, ui: ConnectAiUi, actions: ConnectActions, busy: Boolean = false,
    onBack: () -> Unit, gateway: @Composable () -> Unit = {}) {
    val title = if (page == ConnectPage.Ai) ui.selectedAi?.let { aiLabel(it) }.orEmpty() else page.title()
    PageScaffold(title, onBack) {
        when (page) {
            ConnectPage.Home -> ConnectHome(ui, actions, busy)
            ConnectPage.Remote -> ConnectRemote(ui, actions, busy)
            ConnectPage.Ai -> ConnectAiDetail(ui, actions)
            ConnectPage.Add -> ConnectAdd(ui, actions)
            ConnectPage.Other -> ConnectOther(ui, actions)
            ConnectPage.Gateway -> gateway()
            ConnectPage.Cli -> ConnectCli(ui, actions)
            ConnectPage.Conversations -> Unit
        }
    }
}

/** Editing the listening port: default is 8765 as one shortcut, other ports are entered in the input box (1024–65535). */
@Composable
private fun PortDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var custom by remember { mutableStateOf(if (current != McpSettings.DEFAULT_PORT) current.toString() else "") }
    val value = custom.toIntOrNull()?.takeIf { it in McpSettings.PORT_RANGE }
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mcp_port_title)) },
        text = {
            Column {
                Text(stringResource(R.string.mcp_port_dialog_sub), Modifier.padding(bottom = 8.dp))
                RadioRow(stringResource(R.string.mcp_port_default, McpSettings.DEFAULT_PORT), selected = current == McpSettings.DEFAULT_PORT,
                    onClick = { onPick(McpSettings.DEFAULT_PORT) }, first = true)
                UltronProTextField(
                    value = custom,
                    onValueChange = { custom = it.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.mcp_port_custom)) },
                    isError = custom.isNotEmpty() && value == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                if (custom.isNotEmpty() && value == null) {
                    Text(stringResource(R.string.mcp_port_invalid), Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = {
            TextButton({ value?.let(onPick) }, enabled = value != null) { Text(stringResource(R.string.mcp_port_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ULTRON-PRO", text))
    Toast.makeText(context, context.getString(R.string.mcp_copied), Toast.LENGTH_SHORT).show()
}

/** The directory where the document is located. */
private const val DOCS_BASE = "https://github.com/mod-drift/Ultron-Pro/blob/main/docs/"
