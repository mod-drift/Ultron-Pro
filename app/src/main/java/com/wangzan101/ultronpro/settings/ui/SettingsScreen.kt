package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.cap.phone.setup.PhoneSetupCopy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.ui.components.focusHighlightTarget
import com.wangzan101.ultronpro.telegram.ui.TelegramEntryStatus
import com.wangzan101.ultronpro.wechat.ui.WechatEntryStatus
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.testTag
import com.wangzan101.ultronpro.ui.components.ValueTone
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.cap.web.WebProxy
import com.wangzan101.ultronpro.capsule.CapsuleMode
import com.wangzan101.ultronpro.capsule.CapsuleSetup
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.NetProxyStore
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.Problem
import com.wangzan101.ultronpro.settings.ProviderConnection
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.settings.WebSearchConfig
import com.wangzan101.ultronpro.settings.WebSearchSettings
import com.wangzan101.ultronpro.settings.configFor
import com.wangzan101.ultronpro.settings.setVisionGroundingVerified
import com.wangzan101.ultronpro.ui.NavSlide
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.FocusTargetHost
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.LocalFocusTarget
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.PageScrolls
import com.wangzan101.ultronpro.ui.components.PillTone
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.StateCard
import com.wangzan101.ultronpro.ui.components.StatusPill
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.channel.ChannelConnectionState
import com.wangzan101.ultronpro.telegram.ui.TelegramSettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.about.ui.AboutCopy
import com.wangzan101.ultronpro.about.ui.TrailingValue
import com.wangzan101.ultronpro.backup.ui.BackupScreen
import com.wangzan101.ultronpro.calls.ui.CallSettingsScreen
import com.wangzan101.ultronpro.capsule.ui.CapsuleEntriesScreen
import com.wangzan101.ultronpro.capsule.ui.CapsuleScreen
import com.wangzan101.ultronpro.capsule.ui.CapsuleSettingsCopy
import com.wangzan101.ultronpro.files.ui.DeviceDirectoriesScreen
import com.wangzan101.ultronpro.mcp.ui.McpScreen
import com.wangzan101.ultronpro.mcp.ui.McpServersScreen
import com.wangzan101.ultronpro.memory.ui.Link
import com.wangzan101.ultronpro.plugin.ui.PluginsScreen
import com.wangzan101.ultronpro.selfcheck.ui.SelfCheckScreen
import com.wangzan101.ultronpro.settings.ui.models.edit
import com.wangzan101.ultronpro.settings.ui.models.refresh
import com.wangzan101.ultronpro.task.ui.RecommendedTasksScreen
import com.wangzan101.ultronpro.task.ui.RunStatsScreen
import com.wangzan101.ultronpro.ui.openInBrowser
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.memory.ui.MemorySummary
import com.wangzan101.ultronpro.memory.ui.rememberMemorySummary
import com.wangzan101.ultronpro.wechat.ui.WechatSettingsScreen

private const val SHIZUKU_SETUP_GUIDE_URL = "https://shizuku.rikka.app/guide/setup/"

/**
 * Settings page: Total Status Card + Frequently Used / My Data / Others. Advanced and other subpages only add one layer, and each subpage returns to its original page.
 * The model page is handed over to [onOpenModels], the memory page by [[onOpenMemory], the skills page by [onOpenSkills], and the about page by [onOpenAbout].
 * Repair actions are handled by [onFix] to Activity (request permissions, jump to system settings).
 */
@Composable
fun SettingsScreen(
    store: ProviderStore,
    status: SystemStatus,
    androidRelease: String,
    onFix: (Fix) -> Unit,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenMemory: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
    onOpenFiles: () -> Unit = {},
    onOpenPlans: () -> Unit = {},
    /** Mini app list page (set the "Abilities" section under "Mini Apps"). */
    onOpenMiniApps: () -> Unit = {},
    /** The new version number found; When it is present, the "About ULTRON-PRO" line is marked with a red dot as "x" can be updated. */
    updateVersion: String? = null,
    onOpenAbout: () -> Unit = {},
    /** On the Frequently Used Tasks page, click one: Open a new conversation and fill it into the input box. */
    onUseSavedTask: (String) -> Unit = {},
    /** Go back to the chat page and open a conversation (click in "Other AI conversations" to use). */
    onOpenConversation: ((String) -> Unit)? = null,
    /** External MCP server settings (outbound); Do not display the entrance when empty. */
    mcpServers: com.wangzan101.ultronpro.settings.McpServerStore? = null,
    /** Personality setting; Do not display the entrance when empty. */
    onOpenPersonas: (() -> Unit)? = null,
    /**
     * Other subpages that should be opened directly (such as "Going to Mobile Operations" in Repairs and "Common Tasks" in the sidebar).
     * This way, when the page opens, it returns to its original location without first reverting to the settings homepage; From the next layer you click on, return layer by layer as usual.
     */
    openPage: SettingsPage? = null,
    /** Together with [openPage]: the line that appears when opened (SettingsFocusKey). */
    openFocus: String? = null,
    onPageOpened: () -> Unit = {},
    /** Subpages under the model (usage, voice input, reading aloud, call methods, voice services, image/video models) are opened by the Activity route. */
    onOpenModelRoute: ((SettingsModelRoute) -> Unit)? = null,
    /** Open the execution dialog for a step in the process (see "View execution dialogue" on the flow page). */
) {
    val configs by store.configs.collectAsState()
    val roles by store.roles.collectAsState()
    val groups by store.groups.collectAsState()
    // In developer options, select "Map positioning verified" and follow the image model (when using the main model for image viewing, use the main model's configuration).
    val visionConfig = remember(configs, roles) { store.configFor(ModelRole.Vision) }
    var page by rememberSaveable { mutableStateOf(openPage ?: SettingsPage.Home) }
    // The page that opens directly: return to it and then exit Settings
    var entry by rememberSaveable { mutableStateOf(openPage) }
    // The page that jumps to and the page that jumps out of the branch in Settings (see SettingsJump); Save into two enumerations, and the screen will remain after the screen pans
    var jumpFrom by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var jumpTo by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    fun setJump(v: SettingsJump?) { jumpFrom = v?.from; jumpTo = v?.to }
    // When entering a subpage, the current page leaves the group, and its own marked scroll position is lost; Record the subpages here for the subpages, then return to the previous position
    val pageScrolls = rememberSaveable(saver = PageScrolls.Saver) { PageScrolls() }
    val focusHost = remember { FocusTargetHost() }
    var explaining by remember { mutableStateOf<Problem?>(null) }

    LaunchedEffect(openPage) {
        if (openPage != null) {
            focusHost.clear()
            openFocus?.let(focusHost::request)
            page = openPage
            entry = openPage
            onPageOpened()
        }
    }

    fun fix(f: Fix) = when (f) {
        Fix.AddModel -> onOpenModels()
        // Shizuku pending authorization, etc.: Go to the mobile control page and display the Shizuku line
        Fix.OpenPhoneHelper -> { focusHost.request(SettingsFocusKey.SHIZUKU); page = SettingsPage.PhoneOps }
        else -> onFix(f)
    }
    val onProblem: (Problem) -> Unit = { p -> StatusCopy.directFix(p)?.let(::fix) ?: run { explaining = p } }
    // Notification when permissions are missing on the feature page: Jump to the line highlighted on the permissions page, then return to the function page
    fun openPermission(from: SettingsPage, key: String) {
        setJump(SettingsJump(from, SettingsPage.Permissions))
        focusHost.request(key)
        page = SettingsPage.Permissions
    }

    val context = LocalContext.current
    val recommendedTasks = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).recommendedTasks }
    val shellManager = remember { com.wangzan101.ultronpro.cap.phone.PhoneServices.of(context).shellManager }
    val root = remember { shellManager.root }
    val rootState by root.state.collectAsState()
    LaunchedEffect(Unit) { root.refresh() }
    val wechat = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).wechat }
    val wechatState by wechat.state.collectAsState()
    val telegram = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).telegram }
    val telegramState by telegram.state.collectAsState()
    val discord = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).discord }
    val slack = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).slack }
    val flags = remember { FeatureFlags.get(context) }
    var splashSkip by remember { mutableStateOf(flags.splashSkip()) }
    var operatingPace by remember { mutableStateOf(flags.operatingPace()) }
    val capsuleMode by remember(flags) { flags.capsuleModeChanges() }.collectAsState(flags.capsuleMode())
    var capsuleIdleOpacity by remember { mutableStateOf(flags.capsuleIdleOpacity()) }
    var capsuleCardScale by remember { mutableStateOf(flags.capsuleCardScale()) }
    // When switching languages, the interface will be rebuilt; here you can read it once each time you enter
    val language = remember { AppLanguage.current(context) }
    var speed by remember { mutableStateOf(flags.speedFlags()) }
    val scope = rememberCoroutineScope()
    val sandboxStatus by remember { SandboxState.get(context) }.status.collectAsState()
    // Network proxy: only modify here; Read settings to decrypt and check if the browser supports loading WebView, all of which are placed in the background
    val proxies = remember { NetProxyStore.get(context) }
    var proxy by remember { mutableStateOf<String?>(null) }
    var browserProxy by remember { mutableStateOf<WebProxy.Mode?>(null) }
    var editingProxy by remember { mutableStateOf(false) }
    LaunchedEffect(proxy) {
        if (proxy == null) proxy = withContext(Dispatchers.IO) { proxies.get() }
        browserProxy = withContext(Dispatchers.IO) { WebProxy.mode() }
    }
    val searchSettings = remember { WebSearchSettings.get(context) }
    var webSearch by remember { mutableStateOf<WebSearchConfig?>(null) }
    LaunchedEffect(Unit) { webSearch = withContext(Dispatchers.IO) { searchSettings.get() } }
    // Save the web search page after modification: write one item at a time in order, so the next one won't be overwritten by the previous one when typing
    val searchWrites = remember { Dispatchers.IO.limitedParallelism(1) }
    val deviceDirectories = remember { com.wangzan101.ultronpro.settings.DeviceDirectoryStore.get(context) }
    val envVars = remember { com.wangzan101.ultronpro.settings.EnvVarStore.get(context) }
    val mcp = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).mcp }
    val mcpServerList = mcpServers?.servers?.collectAsState()?.value
    val mcpNetworkOn by mcp.settings.enabled.collectAsState()
    val mcpUsbOn by mcp.usb.enabled.collectAsState()
    val relayConfig by mcp.relaySettings.config.collectAsState()
    val tailscaleConfig by mcp.tailscaleSettings.config.collectAsState()
    // Remote (Tailscale or gateway) is still on
    val mcpOn = mcpNetworkOn || mcpUsbOn || remember(relayConfig, tailscaleConfig) { mcp.remoteOn }
    val mcpClients by mcp.oauth.clients.collectAsState()
    val mcpTokenClients by mcp.tokenClients.clients.collectAsState()
    val pluginRegistry = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).plugins }
    val pluginRecords by pluginRegistry.plugins.collectAsState()
    // Developer options are only listed in the debug and performance test versions: each switch in the release version is set to default values based on the evaluation results.
    // Active capabilities are not included: the entry is on the settings homepage, available in every version, and is disabled by default
    val showDeveloper = com.wangzan101.ultronpro.record.DetailedTraces.supportedBuild
    // The top bar back button and system back button should both return to the previous level (see parent()); do not write another copy on the subpage; Discard unused location requests when leaving
    val back: () -> Unit = {
        focusHost.clear()
        val from = page
        val jump = jumpFrom?.let { f -> jumpTo?.let { t -> SettingsJump(f, t) } }
        when (val to = page.backTo(entry, jump)) {
            null -> { entry = null; onBack() }
            else -> page = to
        }
        if (jump?.to == from) setJump(null)
    }

    if (page != SettingsPage.Home) BackHandler { back() }

    // Set search: the search box text is recorded here, and after clicking into the subpage from the result, it will still appear; The capability conditions are consistent with the display conditions for the entrances below
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val searchAvailable = buildSet {
        if (status.sdkInt >= Prerequisites.MIN_SDK) add(SettingsRequirement.Recovery)
        if (sandboxStatus !is SandboxStatus.Unsupported) add(SettingsRequirement.Sandbox)
        if (mcpServers != null) add(SettingsRequirement.McpServers)
        if (rootState.suPresent) add(SettingsRequirement.Root)
        if (showDeveloper) add(SettingsRequirement.Developer)
        if (onOpenPersonas != null) add(SettingsRequirement.Personas)
        if (onOpenMemory != null) add(SettingsRequirement.Memory)
        if (onOpenModelRoute != null) add(SettingsRequirement.ModelSubPages)
    }
    val openSearchResult: (SettingsDestination) -> Unit = { d ->
        // Each rebound discards the previous unused positioning request; only the in-page entry is updated with new entries
        focusHost.clear()
        when (d) {
            is SettingsDestination.Page -> {
                d.item?.let(focusHost::request)
                if (d.page == SettingsPage.Home) {
                    searchQuery = ""
                } else {
                    page = d.page
                }
            }
            SettingsDestination.Models -> onOpenModels()
            is SettingsDestination.ModelRoute -> onOpenModelRoute?.invoke(d.route)
            SettingsDestination.Plans -> onOpenPlans()
            SettingsDestination.Files -> onOpenFiles()
            SettingsDestination.MiniApps -> onOpenMiniApps()
            SettingsDestination.Personas -> onOpenPersonas?.invoke()
            SettingsDestination.Memory -> onOpenMemory?.invoke()
            SettingsDestination.Skills -> onOpenSkills?.invoke()
            SettingsDestination.Proxy -> editingProxy = true
            SettingsDestination.About -> onOpenAbout()
        }
    }

    val visiblePage = when {
        !showDeveloper && (page == SettingsPage.Developer || page == SettingsPage.RunStats || page == SettingsPage.ProactiveDiag) -> SettingsPage.Home
        page == SettingsPage.Root && !rootState.suPresent -> SettingsPage.Advanced
        else -> page
    }
    CompositionLocalProvider(LocalFocusTarget provides focusHost) {
    NavSlide(visiblePage, depth = { it.depth() }) { currentPage ->
    when (currentPage) {
        SettingsPage.Home -> SettingsContent(
            status = status, androidRelease = androidRelease,
            mainModel = roles.main?.let { id -> configs.firstOrNull { it.id == id } }?.let(ProviderConnection::displayName)
                ?: roles.mainGroup?.let { id -> groups.firstOrNull { it.id == id }?.name },
            onBack = onBack, onProblem = onProblem, onOpenModels = onOpenModels,
            onOpenPhoneOps = { page = SettingsPage.PhoneOps },
            permissions = permissionsSummary(status), onOpenPermissions = { page = SettingsPage.Permissions },
            onOpenMessagingChannels = { page = SettingsPage.MessagingChannels },
            wechatState = wechatState,
            telegramState = telegramState,
            discord = discord,
            slack = slack,
            onOpenProactive = { page = SettingsPage.Proactive },
            readNotices = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).proactive.enabled }.collectAsState().value,
            computerAccess = mcpOn, connectedAis = mcpClients.size + mcpTokenClients.size, onOpenComputerAccess = { page = SettingsPage.ComputerAccess },
            mcpServersCount = mcpServerList?.size, onOpenMcpServers = { page = SettingsPage.McpServers },
            memorySummary = rememberMemorySummary(remember { MemoryRuntime.of(context) }).value,
            onOpenMemory = onOpenMemory, onOpenSkills = onOpenSkills,
            capsuleMode = capsuleMode, onOpenCapsule = { page = SettingsPage.Capsule },
            language = language, onOpenLanguage = { page = SettingsPage.Language },
            onOpenBackup = { page = SettingsPage.Backup },
            onOpenPersonas = onOpenPersonas,
            onOpenAdvanced = { page = SettingsPage.Advanced },
            versionName = BuildConfig.VERSION_NAME, updateVersion = updateVersion, onOpenAbout = onOpenAbout,
            searchQuery = searchQuery, onSearchQuery = { searchQuery = it },
            searchAvailable = searchAvailable, onOpenSearchResult = openSearchResult,
            scrollState = pageScrolls.of(SettingsPage.Home),
        )
        SettingsPage.Advanced -> AdvancedSettingsContent(
            proxy = proxy, proxyNote = proxy?.let { NetProxyCopy.subtitle(it, browserProxy) }, onOpenProxy = { editingProxy = true },
            sandbox = sandboxStatus, onOpenSandbox = { page = SettingsPage.Sandbox },
            pluginsCount = pluginRecords.size, onOpenPlugins = { page = SettingsPage.Plugins },
            showRoot = rootState.suPresent, rootCommands = rootState.commands, onOpenRoot = { page = SettingsPage.Root },
            showDeveloper = showDeveloper, onOpenDeveloper = { page = SettingsPage.Developer },
            onBack = back,
            scrollState = pageScrolls.of(SettingsPage.Advanced),
        )
        SettingsPage.AppAccess -> AppAccessScreen(onBack = back)
        SettingsPage.MessagingChannels -> MessagingChannelsScreen(
            wechatState = wechatState,
            wechatBound = wechat.store.account() != null,
            onOpenWechat = { page = SettingsPage.Wechat },
            telegramState = telegramState,
            telegramBound = telegram.store.account() != null,
            onOpenTelegram = { page = SettingsPage.Telegram },
            discord = discord,
            onOpenDiscord = { page = SettingsPage.Discord },
            slack = slack,
            onOpenSlack = { page = SettingsPage.Slack },
            onBack = back,
            scrollState = pageScrolls.of(SettingsPage.MessagingChannels),
        )
        SettingsPage.Wechat -> WechatSettingsScreen(wechat, onBack = back)
        SettingsPage.Telegram -> TelegramSettingsScreen(telegram, onBack = back)
        SettingsPage.Discord -> com.wangzan101.ultronpro.discord.ui.DiscordSettingsScreen(discord, onBack = back)
        SettingsPage.Slack -> com.wangzan101.ultronpro.slack.ui.SlackSettingsScreen(slack, onBack = back)
        SettingsPage.PhoneOps -> {
            // When opening this page, prepare the script to "Start on computer" (with a new password when the assistant is not available), just like the setup wizard
            LaunchedEffect(Unit) { shellManager.usbScript.refresh() }
            var folderRoots by remember { mutableStateOf<List<String>>(emptyList()) }
            LaunchedEffect(Unit) {
                folderRoots = withContext(Dispatchers.IO) {
                    val roots = com.wangzan101.ultronpro.cap.sandbox.GrantedFolderFiles(context, deviceDirectories).roots()
                    buildList {
                        addAll(roots.keys)
                        if (deviceDirectories.download().enabled) add(com.wangzan101.ultronpro.core.cap.sandbox.FolderFiles.DOWNLOAD)
                    }
                }
            }
            val usbCommand = remember { shellManager.usbScript.command() }
            PhoneOpsScreen(
                status, androidRelease, onProblem, onBack = back,
                onRefreshShizuku = { shellManager.refreshShizukuAsync() },
                onRepair = { onFix(Fix.RepairPhoneHelper) },
                rootPresent = rootState.suPresent,
                usbCommand = usbCommand,
                onCopyUsbCommand = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText(PhoneSetupCopy.USB_TITLE, usbCommand))
                    android.widget.Toast.makeText(context, PhoneSetupCopy.USB_COPIED, android.widget.Toast.LENGTH_SHORT).show()
                },
                onGrantShizuku = {
                    if (!shellManager.shizuku.openGrantPermissionOrApp(context)) {
                        openInBrowser(context, SHIZUKU_SETUP_GUIDE_URL)
                    }
                },
                onOpenShizukuGuide = { openInBrowser(context, SHIZUKU_SETUP_GUIDE_URL) },
                onOpenRoot = { setJump(SettingsJump(SettingsPage.PhoneOps, SettingsPage.Root)); page = SettingsPage.Root },
                splashSkip = splashSkip,
                onSplashSkip = { flags.setSplashSkip(it); splashSkip = it },
                folders = folderRoots,
                onOpenFolders = { page = SettingsPage.DeviceDirectories },
                onOpenSelfCheck = { page = SettingsPage.SelfCheck },
                blockedApps = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).appAccess.state }.collectAsState().value.blocked.size,
                onOpenAppAccess = { page = SettingsPage.AppAccess },
                autonomous = remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).approvals }.autonomous.collectAsState().value,
                onAutonomous = { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).approvalControl.setAutonomous(it) },
                operatingPace = operatingPace, onOpenPace = { page = SettingsPage.AppPace },
                pocketAvailable = remember { com.wangzan101.ultronpro.pocket.PocketGuardManager.sensorsAvailable(context) },
                screenOff = {
                    com.wangzan101.ultronpro.task.ui.ScreenOffGroup((context.applicationContext as com.wangzan101.ultronpro.UltronProApp).deviceAccess.settings) {
                        openPermission(SettingsPage.PhoneOps, it)
                    }
                },
                scrollState = pageScrolls.of(SettingsPage.PhoneOps),
            )
        }
        SettingsPage.Permissions -> PermissionsScreen(status, onBack = back, scrollState = pageScrolls.of(SettingsPage.Permissions), onFix = ::fix)
        SettingsPage.AppPace -> AppPaceScreen(operatingPace, onGlobal = { flags.setOperatingPace(it); operatingPace = it }, flags, onBack = back)
        SettingsPage.Language -> LanguageScreen(language, onLanguage = { AppLanguage.set(context, it) }, onBack = back)
        SettingsPage.Recommendations -> RecommendedTasksScreen(recommendedTasks, onBack = back, onUse = onUseSavedTask)
        SettingsPage.Capsule -> CapsuleScreen(
            capsuleMode, onMode = {
                flags.setCapsuleMode(it)
                if (CapsuleSetup.needsAccessibility(it, ScreenAccessibility.instance.value != null)) onFix(Fix.OpenAccessibility)
            }, onBack = back,
            idleOpacity = capsuleIdleOpacity,
            onIdleOpacity = { flags.setCapsuleIdleOpacity(it); capsuleIdleOpacity = it },
            cardScale = capsuleCardScale,
            onCardScale = { flags.setCapsuleCardScale(it); capsuleCardScale = it },
            onOpenEntries = { page = SettingsPage.CapsuleEntries },
        )
        SettingsPage.CapsuleEntries -> CapsuleEntriesScreen(onBack = back)
        SettingsPage.Plugins -> PluginsScreen(
            pluginRegistry, onBack = back,
            envVarCount = envVars.changes.collectAsState(envVars.all()).value.size,
            onOpenEnvVars = { page = SettingsPage.EnvVars },
        )
        SettingsPage.EnvVars -> EnvVarSettingsScreen(envVars, onBack = back)
        SettingsPage.WebSearch -> webSearch?.let { initial ->
            WebSearchScreen(
                initial,
                onSave = { config ->
                    webSearch = config
                    scope.launch(searchWrites) { searchSettings.set(config) }
                },
                onBack = back,
            )
        }
        SettingsPage.Sandbox -> SandboxScreen(onBack = back)
        SettingsPage.SelfCheck -> SelfCheckScreen(status, onBack = back)
        SettingsPage.ComputerAccess -> McpScreen(mcp, onBack = back, onOpenConversation = onOpenConversation)
        SettingsPage.McpServers -> mcpServers?.let { McpServersScreen(it, onBack = back) }
        SettingsPage.Root -> RootScreen(helperRow = status.sdkInt >= Prerequisites.MIN_SDK, onBack = back)
        SettingsPage.Developer -> DeveloperOptionsScreen(
            speed, onSpeed = { flags.setSpeed(it); speed = it }, onBack = back,
            grounding = visionConfig?.let { GroundingSetting(it.model, it.capabilities.groundingVerified) },
            onGrounding = { verified -> scope.launch { withContext(Dispatchers.IO) { store.setVisionGroundingVerified(verified) } } },
            onOpenRunStats = { page = SettingsPage.RunStats },
            onOpenProactiveDiag = { page = SettingsPage.ProactiveDiag },
            onMiniAppSelfTest = {
                val miniApps = com.wangzan101.ultronpro.miniapp.MiniApps.get(context)
                val fails = withContext(Dispatchers.IO) { miniApps.selfTest() } + miniApps.probeSelfTest()
                android.util.Log.i("MiniApps", "self-test: ${if (fails.isEmpty()) "passed" else fails.joinToString(" | ")}")
                fails
            },
            scrollState = pageScrolls.of(SettingsPage.Developer),
        )
        SettingsPage.DeviceDirectories -> DeviceDirectoriesScreen(
            deviceDirectories,
            remember { com.wangzan101.ultronpro.cap.phone.PhoneServices.of(context).hub },
            onBack = back,
        )
        SettingsPage.RunStats -> RunStatsScreen(remember { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).runRecords.metrics }, onBack = back)
        SettingsPage.Proactive -> com.wangzan101.ultronpro.proactive.ProactiveScreen(onBack = back,
            onOpenPermission = { openPermission(SettingsPage.Proactive, it) })
        SettingsPage.ProactiveDiag -> com.wangzan101.ultronpro.proactive.ui.ProactiveDiagScreen(onBack = back)
        SettingsPage.Backup -> BackupScreen(onBack = back)
    }
    }
    }

    if (editingProxy) NetProxyDialog(
        initial = proxy.orEmpty(),
        onDismiss = { editingProxy = false },
        onSave = { v ->
            scope.launch {
                withContext(Dispatchers.IO) { proxies.set(v) }
                proxy = v.trim()
                editingProxy = false
            }
        },
    )

    explaining?.let { p ->
        val e = StatusCopy.explain(p, androidRelease)
        UltronProDialog(
            onDismissRequest = { explaining = null },
            title = { Text(e.title) },
            text = {
                Column {
                    Text(e.body)
                    e.secondaryAction?.let { (label, destination) ->
                        TextButton(onClick = {
                            explaining = null
                            fix(destination)
                        }) { Text(label) }
                    }
                }
            },
            confirmButton = {
                if (e.action != null && e.fix != null) {
                    TextButton({ explaining = null; fix(e.fix) }) { Text(e.action) }
                } else {
                    TextButton({ explaining = null }) { Text(stringResource(R.string.ok_got_it)) }
                }
            },
            dismissButton = if (e.fix != null) ({ TextButton({ explaining = null }) { Text(stringResource(R.string.cancel)) } }) else null,
        )
    }

}

/** Setting the homepage without status for easy testing. The homepage only lists commonly used entries; advanced abilities are accessed from [onOpenAdvanced]. */
@Composable
internal fun SettingsContent(
    status: SystemStatus,
    androidRelease: String,
    /** Name of the current master model; Empty when no master model is available. */
    mainModel: String?,
    onBack: () -> Unit,
    onProblem: (Problem) -> Unit,
    onOpenModels: () -> Unit,
    onOpenPhoneOps: () -> Unit = {},
    /** Write to the right of the "Permissions" line (all enabled / some items to handle); This line is not displayed when empty. */
    permissions: Pair<String, ValueTone>? = null,
    onOpenPermissions: () -> Unit = {},
    onOpenMessagingChannels: () -> Unit = {},
    wechatState: ChannelConnectionState = ChannelConnectionState.NeedsBinding,
    telegramState: ChannelConnectionState = ChannelConnectionState.NeedsBinding,
    discord: com.wangzan101.ultronpro.discord.DiscordRuntime? = null,
    slack: com.wangzan101.ultronpro.slack.SlackRuntime? = null,
    /** The entry to "Read Notifications" is under "Abilities"; [readNotices] is not written on the right side of that line. */
    onOpenProactive: () -> Unit = {},
    readNotices: Boolean = false,
    /** Several apps are disabled in app access; Youcai wrote on the right side of that line. */
    /** "Connect to Computer" is enabled; write it on the right side of that line; This line is not displayed when empty. In the "Remote" section. */
    computerAccess: Boolean? = null,
    /** There are several AI AIs that have been authorized to access: they are on, sometimes written at the end of the line, otherwise written on or not. */
    connectedAis: Int = 0,
    onOpenComputerAccess: () -> Unit = {},
    /** Added several MCP servers; This line is not displayed when empty. In 'Ability'. */
    mcpServersCount: Int? = null,
    onOpenMcpServers: () -> Unit = {},
    /** How many memories and skills are waiting for you to confirm; When empty (not yet read), do not write the line tail for now. */
    memorySummary: MemorySummary? = null,
    /** Entry to the Memory page (first line of "Data and Privacy") and the Skills page (last line of "Abilities"); When empty, that row is not displayed. */
    onOpenMemory: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
    /** The choice of the Suspension Capsule at this moment is written on the right side of the line for "Suspension Capsule." */
    capsuleMode: CapsuleMode = CapsuleMode.DEFAULT,
    onOpenCapsule: () -> Unit = {},
    /** The interface language you choose now is written to the right of the "Language and Appearance" line. */
    language: AppLanguage = AppLanguage.System,
    onOpenLanguage: () -> Unit = {},
    onOpenBackup: (() -> Unit)? = null,
    onOpenPersonas: (() -> Unit)? = null,
    onOpenAdvanced: () -> Unit = {},
    /** The current web search settings are written on the right side of the "Model" group; If empty (not yet read), this line will not be displayed. */
    versionName: String = "",
    updateVersion: String? = null,
    onOpenAbout: () -> Unit = {},
    /** Automatic archiving: conversations that haven't been updated for a long time are automatically archived; 0 indicates off. */
    /** Words in the search box at the top; If not empty, this page will be replaced with search results, and the back button will clear it first. The state is held by the side cutting the page; clicking into the subpage from the result and returning it still remains. */
    searchQuery: String = "",
    onSearchQuery: (String) -> Unit = {},
    /** Current ability: Requires the entry point of a certain ability (see [SettingsSearchIndex]) If it does not appear in settings, it will not appear in the search either. */
    searchAvailable: Set<SettingsRequirement> = emptySet(),
    onOpenSearchResult: (SettingsDestination) -> Unit = {},
    /** The scrolling state of this page; The side cutting the page lets in, and only when returning from the subpage can it stop. */
    scrollState: ScrollState = rememberScrollState(),
) {
    val check = Prerequisites.check(status, hasMainModel = mainModel != null)
    if (searchQuery.isNotEmpty()) BackHandler { onSearchQuery("") }
    PageScaffold(stringResource(R.string.settings_title), onBack, scrollState = scrollState, viewportModifier = Modifier.imePadding()) {
        SettingsSearchBar(searchQuery, onSearchQuery)
        Spacer(Modifier.height(12.dp))
        if (searchQuery.isNotBlank()) {
            SettingsSearchResults(searchQuery, remember(searchAvailable) { SettingsSearchIndex.available(searchAvailable) }, onOpenSearchResult)
            return@PageScaffold
        }

        StatusSummary(check, onProblem)

        // No group names on the homepage: Each line's name is clearly stated, a card of the same type is placed inside, leaving blanks between cards (see docs/dev/ui.md "Other Pages")
        GroupCard {
            ListRow(UltronProIcons.Spark, stringResource(R.string.settings_model), first = true, onClick = onOpenModels) {
                RowValue(mainModel ?: stringResource(R.string.settings_not_set))
                RowChevron()
            }
            // The entry point for web search is on the "Models" page (setting search will still allow direct search)
        }

        // The sidebar provides the entry points you open to do things (scheduled tasks, mini apps, file ......); ULTRON-PRO is set up behind the scenes, with occasional reviews and corrections (memory, skills, personality), see docs/dev/ui.md "Where to put things"
        // What ULTRON-PRO can do—operating the phone (which apps can be accessed on the phone's operation page), reading notifications, using MCP server tools, and learning skills
        CardGap()
        GroupCard {
            ListRow(UltronProIcons.Phone, stringResource(R.string.settings_phone_ops), first = true, onClick = onOpenPhoneOps) {
                PhoneOpsPill(status)
                RowChevron()
            }
            // System permissions that have always been on are assigned to this page; The function page is missing but only shows a prompt, so click to skip over
            permissions?.let { (value, tone) ->
                ListRow(UltronProIcons.Shield, stringResource(R.string.settings_permissions), onClick = onOpenPermissions, modifier = Modifier.testTag("settings-permissions")) {
                    RowValue(value, tone); RowChevron()
                }
            }
            ListRow(UltronProIcons.Ripple, stringResource(R.string.proactive_title), onClick = onOpenProactive) {
                RowValue(stringResource(if (readNotices) R.string.state_on else R.string.state_off)); RowChevron()
            }
            mcpServersCount?.let { count ->
                ListRow(UltronProIcons.Link, stringResource(R.string.mcp_servers_title), onClick = onOpenMcpServers) {
                    RowValue(stringResource(R.string.mcp_servers_count, count)); RowChevron()
                }
            }
            // Skills are what ULTRON-PRO does: write several
            onOpenSkills?.let { open ->
                ListRow(UltronProIcons.Wrench, stringResource(R.string.memory_skills), onClick = open, modifier = Modifier.testTag("settings-skills")) {
                    memorySummary?.let { s -> RowValue(pluralStringResource(R.plurals.settings_skills_count, s.skills, s.skills)) }
                    RowChevron()
                }
            }
        }

        // Find ULTRON-PRO outside your phone—send tasks in chat apps, and AI on your computer hand things over to your phone
        CardGap()
        GroupCard {
            ListRow(UltronProIcons.Chats, stringResource(R.string.messaging_channels_title), first = true, onClick = onOpenMessagingChannels) {
                MessagingChannelsSummary(wechatState, telegramState, discord, slack)
                RowChevron()
            }
            computerAccess?.let { on ->
                ListRow(UltronProIcons.Link, stringResource(R.string.mcp_title), onClick = onOpenComputerAccess) {
                    RowValue(if (on && connectedAis > 0) stringResource(R.string.connect_ais_in_use, connectedAis)
                        else stringResource(if (on) R.string.state_on else R.string.state_off))
                    RowChevron()
                }
            }
        }

        // Who is ULTRON-PRO and what it remembers: personality (the end of the line is currently in use, with no other display on the main interface), memory
        if (onOpenPersonas != null || onOpenMemory != null) {
        CardGap()
        GroupCard {
            onOpenPersonas?.let { open ->
                val personas = (LocalContext.current.applicationContext as? com.wangzan101.ultronpro.UltronProApp)?.personas
                ListRow(UltronProIcons.Person, stringResource(R.string.persona_title), first = true, onClick = open) {
                    if (personas != null) RowValue(personaSummaryValue(personas))
                    RowChevron()
                }
            }
            onOpenMemory?.let { open ->
                ListRow(
                    UltronProIcons.Book, stringResource(R.string.memory_memory), first = onOpenPersonas == null, onClick = open,
                    modifier = Modifier.testTag("settings-memory"),
                ) {
                    memorySummary?.let { RowValue(pluralStringResource(R.plurals.settings_memory_count, it.memories, it.memories)) }
                    RowChevron()
                }
            }
        }
        }

        // Interface: Floating capsule, language, and appearance (notifications are enabled or popped up in the "Notifications" row on the permission page)
        CardGap()
        GroupCard {
            ListRow(UltronProIcons.Ring, CapsuleSettingsCopy.TITLE, first = true, onClick = onOpenCapsule) {
                RowValue(if (capsuleMode == CapsuleMode.Off) stringResource(R.string.state_turned_off) else CapsuleSettingsCopy.label(capsuleMode))
                RowChevron()
            }
            ListRow(UltronProIcons.Globe, stringResource(R.string.settings_language_appearance), onClick = onOpenLanguage) {
                RowValue(languageLabel(language))
                RowChevron()
            }
        }

        CardGap()
        GroupCard {
            onOpenBackup?.let {
                ListRow(UltronProIcons.Data, stringResource(R.string.backup_title), first = true, onClick = it) { RowChevron() }
            }
            ListRow(UltronProIcons.Sliders, stringResource(R.string.settings_advanced), first = onOpenBackup == null, onClick = onOpenAdvanced) { RowChevron() }
        }

        // For non-settings (check version, check for updates), a separate card is placed at the end
        CardGap()
        GroupCard {
            ListRow(UltronProIcons.Info, stringResource(R.string.settings_about), first = true, onClick = onOpenAbout) {
                TrailingValue(AboutCopy.settingsValue(updateVersion, versionName))
                RowChevron()
            }
        }
    }
}

/** Spaces between cards on the homepage: No group name, separated only by this space (the card itself already has 8dp underneath). */
@Composable
private fun CardGap() = Spacer(Modifier.height(12.dp))

/**
 * Premium: Only keep the truly high-end. Extensions (plugins, files and computing environments, root) and others (network proxies, developer options).
 * Whatever users usually search for, it returns to the page it belongs to: web search is in the home model group, toggles and folders stay online in mobile operations, and environment variables are in plugins.
 */
@Composable
fun AdvancedSettingsContent(
    onBack: () -> Unit,
    proxy: String? = null,
    proxyNote: String? = null,
    onOpenProxy: () -> Unit = {},
    sandbox: SandboxStatus? = null,
    onOpenSandbox: () -> Unit = {},
    pluginsCount: Int? = null,
    onOpenPlugins: () -> Unit = {},
    showRoot: Boolean = false,
    rootCommands: Boolean = false,
    onOpenRoot: () -> Unit = {},
    showDeveloper: Boolean = false,
    onOpenDeveloper: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    PageScaffold(stringResource(R.string.settings_advanced), onBack, scrollState = scrollState) {
        val sandboxRow = sandbox?.takeIf { it !is SandboxStatus.Unsupported }
        if (pluginsCount != null || sandboxRow != null || showRoot) {
            GroupLabel(stringResource(R.string.settings_extensions))
            GroupCard {
                var first = true
                fun take(): Boolean = first.also { first = false }
                pluginsCount?.let {
                    ListRow(UltronProIcons.Cube, stringResource(R.string.plugins_title), first = take(), onClick = onOpenPlugins) {
                        RowValue(trPlural(R.plurals.plugins_count, it)); RowChevron()
                    }
                }
                if (sandboxRow != null) {
                    ListRow(UltronProIcons.Terminal, stringResource(R.string.settings_sandbox), stringResource(R.string.settings_sandbox_sub), first = take(), onClick = onOpenSandbox) {
                        RowValue(sandboxValue(sandboxRow)); RowChevron()
                    }
                }
                if (showRoot) {
                    ListRow(UltronProIcons.Key, PhoneSetupCopy.ROOT_GROUP, PhoneSetupCopy.rootEntryLine(rootCommands), first = take(), onClick = onOpenRoot) {
                        RowChevron()
                    }
                }
            }
        }
        GroupLabel(stringResource(R.string.settings_advanced_other))
        GroupCard {
            var first = true
            fun take(): Boolean = first.also { first = false }
            proxy?.let {
                ListRow(UltronProIcons.Cloud, NetProxyCopy.TITLE, proxyNote, first = take(), onClick = onOpenProxy) {
                    RowValue(NetProxyCopy.value(it)); RowChevron()
                }
            }
            if (showDeveloper) {
                ListRow(UltronProIcons.Code, stringResource(R.string.settings_developer), first = take(), onClick = onOpenDeveloper) { RowChevron() }
            }
        }
    }
}

/** At the end of the "Mobile Operation" line, the status capsule: "accessibility" and built-in assistants ready are considered "usable." */
@Composable
private fun PhoneOpsPill(status: SystemStatus) {
    when {
        status.sdkInt < Prerequisites.MIN_SDK -> StatusPill(stringResource(R.string.pill_unsupported), PillTone.Neutral)
        status.builtinShell == BuiltinShellStatus.Running && status.accessibility == AccessibilityState.On -> StatusPill(stringResource(R.string.pill_available), PillTone.Ok)
        else -> StatusPill(stringResource(R.string.pill_needs_attention), PillTone.Warn)
    }
}

private fun sandboxValue(s: SandboxStatus): String = when (s) {
    is SandboxStatus.Ready -> tr(R.string.sandbox_ready)
    is SandboxStatus.Installing -> tr(R.string.sandbox_preparing)
    is SandboxStatus.Broken -> tr(R.string.pill_needs_attention)
    else -> tr(R.string.sandbox_not_prepared)
}

/**
 * General status at the top of the page: When there is an issue to be addressed first, the first ([Prerequisites.Check.headline]) is displayed, with a repair button; Otherwise, it will not be displayed.
 * Notifications and focus reminders that don't block tasks are not included here: notifications are in the "Notifications" row and notification page in preferences, while the focus is on the "System Version" line on the phone's operation page.
 */
@Composable
private fun StatusSummary(check: Prerequisites.Check, onProblem: (Problem) -> Unit) {
    val problem = check.headline
    // When everything is normal, it doesn't take up space: that card can't be clicked, just adds an extra line; It only appears when there is something to handle.
    if (problem != null) {
        val copy = StatusCopy.banner(problem)
        StateCard(
            UltronProIcons.Exclaim, copy.title, copy.detail,
            if (problem in check.blockers) TileTone.Bad else TileTone.Warn,
            Modifier.testTag("settings-status"),
        ) {
            UltronProButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
        }
    }
}

/**
 * Set the homepage "Notifications" line to click where to go (notifications don't have their own page, all are left to the system): Authorize when closed; "Needs you to handle" or "Task result"
 * System settings that do not directly open notifications when popping up; For the rest, open the ULTRON-PRO notification settings in the system, and several notifications are there.
 */
internal fun notificationsFix(status: SystemStatus): Fix = when {
    !status.notificationsAllowed -> Fix.AllowNotifications
    status.attentionLowered -> Fix.OpenAttentionChannel
    status.resultLowered -> Fix.OpenResultChannel
    else -> Fix.AllowNotifications
}
