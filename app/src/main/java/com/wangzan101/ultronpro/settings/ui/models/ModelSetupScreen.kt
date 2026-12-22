package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptAuth
import com.wangzan101.ultronpro.core.model.oauth.OpenRouterAuth
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.voice.SystemSpeech
import com.wangzan101.ultronpro.settings.ChatGptSignIns
import com.wangzan101.ultronpro.i18n.tr
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.settings.ModelContextSettings
import com.wangzan101.ultronpro.settings.DecisionSettings
import com.wangzan101.ultronpro.settings.ModelOption
import com.wangzan101.ultronpro.settings.ModelOptions
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.VoiceChoice
import com.wangzan101.ultronpro.voice.model.VoiceCatalogSnapshot
import com.wangzan101.ultronpro.settings.VoiceSettings
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.PageBackground
import com.wangzan101.ultronpro.ui.components.PageIntro
import com.wangzan101.ultronpro.ui.components.ProgressDots
import com.wangzan101.ultronpro.ui.components.TopBar
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.settings.ui.JevSettingsScreen
import com.wangzan101.ultronpro.settings.ui.UsageCopy
import com.wangzan101.ultronpro.setup.ui.Onboarding
import com.wangzan101.ultronpro.setup.ui.OnboardingStep
import com.wangzan101.ultronpro.ui.NavSlide
import com.wangzan101.ultronpro.ui.rememberPageStates
import com.wangzan101.ultronpro.ui.Route
import com.wangzan101.ultronpro.ui.openInBrowser
import com.wangzan101.ultronpro.voice.ui.VoiceHubSection
import com.wangzan101.ultronpro.voice.ui.voiceState

/**
 * Configuration model: two parts: purpose (main model, graph viewing model, lightweight model) and service provider. [onboarding] is true when first boarding
 * (Service provider ahead.,There's a page break and "Next.");Settings › Model([ModelsScreen])It's the same page.,Title and guide,No bottom button.
 * The selection, service provider details, and the complete service provider model are the subpages in this page
 * "Show it later" always works, same tune, [onDone], and it's not a model to get into App.
 */
@Composable
fun ModelSetupScreen(
    store: ProviderStore, onboarding: Boolean, onBack: () -> Unit, onDone: () -> Unit,
    /** Sets the "speak text" card to select the page; the handing down does not pass and the card does not appear. */
    onOpenSpeech: (() -> Unit)? = null,
    /** Sets the sound model card in the middle to set the page; the handing down does not pass and the card does not appear. */
    onOpenVoice: (() -> Unit)? = null,
    /** Sets the "photogram model" card to set the page; the handing down does not pass and the card does not appear. */
    onOpenImage: (() -> Unit)? = null,
    /** Sets the "Video Model" card to set the page; the handing-in process does not pass and the card does not appear. */
    onOpenVideo: (() -> Unit)? = null,
    /** Check the Token usage in settings; the getting started process is not uploaded. */
    onOpenUsage: (() -> Unit)? = null,
    /** Open the unified voice model directory in settings; the getting started process is not uploaded. */
    onOpenVoiceCatalog: (() -> Unit)? = null,
    /** Sets to open the VoiceCell selection page; no hand-held flow. */
    onOpenCallMode: (() -> Unit)? = null,
    /** Opens the "Web Search" page; this line is not shown on the model page for null (Purpose Process). */
    onOpenWebSearch: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val vm = remember {
        val signIns = (context.applicationContext as? UltronProApp)?.chatGptSignIn ?: ChatGptSignIns(scope)
        val voiceModels = com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(context.applicationContext)
        val voiceAccounts = voiceModels.credentialStore?.let {
            com.wangzan101.ultronpro.voice.model.VoiceAccountManager(voiceModels.catalog, it)
        }
        ModelSetupViewModel(
            store, scope, browser = AndroidSignInBrowser(context.applicationContext), signIns = signIns,
            speech = (context.applicationContext as? UltronProApp)?.speech,
            systemSpeech = {
                val silent = (context.applicationContext as? UltronProApp)?.speech?.systemSilent?.value ?: false
                SystemSpeech.capability(context.applicationContext, silent)
            },
            voiceAccounts = voiceAccounts,
        )
    }
    val ui by vm.state.collectAsState()
    val voiceSettings = if (onOpenVoice != null) (context.applicationContext as? VoiceSettings.Owner)?.voiceSettings else null
    val voiceState = voiceSettings?.state?.collectAsState()?.value
    val voiceChoice = voiceState?.choice
    // The subpage changed the choice of speaking /, so go straight to the directory, and not to sync next time
    val liveVoiceCatalog = if (onOpenCallMode != null) {
        remember { com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(context) }.catalog.state.collectAsState().value
    } else null
    var picking by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackRole by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var groupsOpen by rememberSaveable { mutableStateOf(false) }
    // "" means create a new one, null means not in the editing group
    var groupEditing by rememberSaveable { mutableStateOf<String?>(null) }
    var openProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var allModels by rememberSaveable { mutableStateOf(false) }
    var openDecision by rememberSaveable { mutableStateOf(false) }
    var fallbacksOpen by rememberSaveable { mutableStateOf(false) }
    var showProviders by rememberSaveable { mutableStateOf(false) }
    // The "Additional Servicer" catalogue on the "Supplor" page is sifted as well; used when entering from another page with a purpose
    var providersFilter by rememberSaveable { mutableStateOf<VendorFilter?>(null) }
    var formOnly by rememberSaveable { mutableStateOf<List<String>?>(null) }
    // Open the fill Key pages and give them only presets (a few addresses for a family; two local models; a custom one), first selecting [preset]
    fun openKeyForm(presets: List<String>, preset: String) {
        formOnly = presets
        vm.selectPreset(preset)
        vm.openForm()
    }
    // "Into account": small panel at bottom of the directory, three rows
    var accountsSheet by rememberSaveable { mutableStateOf(false) }
    // Other pages (photograms, videos) require opening and sifting directories: direct to the server page
    val requested by VendorDirectoryRequest.pending.collectAsState()
    LaunchedEffect(requested) {
        val ask = requested ?: return@LaunchedEffect
        VendorDirectoryRequest.pending.value = null
        if (onOpenImage == null) return@LaunchedEffect
        showProviders = true
        val v = com.wangzan101.ultronpro.settings.Vendors.byId(ask.vendor)
        if (v != null && v.presets.isNotEmpty()) {
            providersFilter = null
            openKeyForm(v.presets, v.presets.first())
        } else {
            providersFilter = VendorFilter.of(ask.ability)
        }
    }
    // Successfully added from the directory on the service provider page (one more service provider is added): Close the service provider page opened in the selection page/getting started process and return to the original page;
    // Enter from the settings and stay on the service provider page to see the newly added one.
    var providerCount by remember { mutableStateOf(ui.providers.size) }
    LaunchedEffect(ui.providers.size, ui.formOpen) {
        // Fill in the Key page and keep the results, and then don't take it
        if (!ui.formOpen) {
            if (ui.providers.size > providerCount && showProviders &&
                (onboarding || picking != null || pickingFallbackSlot != null)
            ) {
                showProviders = false
                providersFilter = null
            }
            providerCount = ui.providers.size
        }
    }
    // Forget "only for this family" when you close the form (retain or return)
    var formWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.formOpen) { if (formWasOpen && !ui.formOpen) formOnly = null; formWasOpen = ui.formOpen }
    val searchSettings = remember { if (onOpenWebSearch != null) com.wangzan101.ultronpro.settings.WebSearchSettings.get(context) else null }
    // When the Advanced Settings are open, return to it from the pages it goes in
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    // Account login panel: open in addition to form and service provider details, and login is closed without interruption
    var signInSheet by rememberSaveable { mutableStateOf<SignInKind?>(null) }

    // Login successfully: close the panel and open the details of the family (see account number and model, main model)
    LaunchedEffect(ui.signedInProvider) {
        val id = ui.signedInProvider ?: return@LaunchedEffect
        signInSheet = null
        if (picking == null && pickingFallbackSlot == null) {
            openProvider = id
            allModels = false
            showProviders = false
            providersFilter = null
        } else if (showProviders) {
            showProviders = false
            providersFilter = null
        }
        vm.signedInShown()
    }
    // After ChatGPT login is successful, you will still stay on this page (the current package amount will be explained for the first time), and the panel will be closed.
    LaunchedEffect(ui.chatGptAccount?.signedIn, ui.chatGptSignIn) {
        if (signInSheet == SignInKind.ChatGpt && ui.chatGptAccount?.signedIn == true && ui.chatGptSignIn == ListState.Idle) signInSheet = null
    }

    val provider = openProvider?.let { id -> ui.providers.firstOrNull { it.id == id } }
    val role = picking
    // Where does the catalog include a number of entries: the opening details already received; the chat pre-set to fill the Key page (the directory is kept, back to the directory);
    // Only voice accounts, only search pages, only video pages
    val directoryActions = VendorDirectoryActions(
        pick = { v ->
            val connected = ui.providers.firstOrNull { com.wangzan101.ultronpro.settings.Vendors.of(it) == v }
            when {
                connected != null -> { openProvider = connected.id; allModels = false }
                v.presets.isNotEmpty() -> openKeyForm(v.presets, v.presets.first())
                v.voice != null -> onOpenVoiceCatalog?.invoke()
                v.search != null -> onOpenWebSearch?.invoke()
                else -> { VideoVendorRequest.pending.value = v.id; onOpenVideo?.invoke() }
            }
        },
        signIn = { accountsSheet = true },
        local = { openKeyForm(LOCAL_PRESETS, LOCAL_PRESETS.first()) },
        custom = { com.wangzan101.ultronpro.settings.ProviderPresets.custom.label.let { openKeyForm(listOf(it), it) } },
    )
    val actions = ModelSetupActions(
        selectPreset = vm::selectPreset, setKind = vm::setKind, setBaseUrl = vm::setBaseUrl, setAccountId = vm::setAccountId, setApiKey = vm::setApiKey,
        setModel = vm::setModel, setManual = vm::setManual, setName = vm::setName, setNickname = vm::setNickname,
        testAndSave = vm::testAndSave,
        saveUntested = vm::saveWithoutTest,
        openForm = vm::openForm, closeForm = vm::closeForm,
        //Retain when entering details from the service provider page showProviders: Return to the service provider page, not the model page
        openProvider = {
            if (ui.formOpen) vm.closeForm()
            openProvider = it
            allModels = false
        }, pickRole = { picking = it },
        openDirectory = { providersFilter = it; showProviders = true },
        directory = directoryActions.takeIf { onboarding },
        pickFallback = { pickingFallbackRole = ModelRole.Main; pickingFallbackSlot = it },
        pickRoleFallback = { r, s -> pickingFallbackRole = r; pickingFallbackSlot = s },
        clearFallback = vm::clearFallback,
        moveFallback = vm::moveFallback,
        openProviders = { providersFilter = null; showProviders = true },
        openGroups = { groupsOpen = true },
        openFallbacks = { fallbacksOpen = true },
        next = onDone, openSpeech = onOpenSpeech,
        openVoice = onOpenVoice, openImage = onOpenImage, openVideo = onOpenVideo, openUsage = onOpenUsage,
        openVoiceCatalog = onOpenVoiceCatalog, openCallMode = onOpenCallMode,
        openDecision = { openDecision = true }, openSignIn = { signInSheet = it },
        openAdvanced = { advancedOpen = true }, openWebSearch = onOpenWebSearch,
        setReasoningEffort = vm::setReasoningEffort, setModelContext = vm::setModelContext,
    )
    // Internal subpage: Mark stability (replace data without animation), with hierarchy (decisions on direction to slide)
    // The server page, the details, is stacked on the page that opened it, and deep down
    val base: ModelSubPage = when {
        pickingFallbackSlot != null -> ModelSubPage.FallbackPick(pickingFallbackRole ?: ModelRole.Main, pickingFallbackSlot!!, fallbacksOpen)
        fallbacksOpen -> ModelSubPage.Fallbacks
        role != null -> ModelSubPage.RolePick(role)
        advancedOpen -> ModelSubPage.Advanced
        else -> ModelSubPage.Main
    }
    val under: ModelSubPage = if (showProviders) ModelSubPage.Providers(base.depth + 1) else base
    val origin: ModelSubPage = when {
        openDecision -> ModelSubPage.Decision
        groupEditing != null -> ModelSubPage.GroupEdit(groupEditing ?: "")
        groupsOpen -> ModelSubPage.Groups
        provider != null && allModels -> ModelSubPage.AllModels(provider.id, under.depth + 2)
        provider != null -> ModelSubPage.Detail(provider.id, under.depth + 1)
        else -> under
    }
    // "Only a few presets" follow the page: the table will be cleared and the slide page will be finished
    val subPage = if (ui.formOpen) ModelSubPage.AddProvider(origin.depth + 1, formOnly) else origin
    // Old pages were replayed during page-relaying animation: the details page could also be removed from the cache when the server had just deleted the data
    var heldProviders by remember { mutableStateOf(ui.providers) }
    if (ui.providers.isNotEmpty()) heldProviders = ui.providers
    // Filling in the Key page: empty the forms immediately upon return, slide the frames to the last of the slides, and do not flash any other forms
    var heldUi by remember { mutableStateOf(ui) }
    if (ui.formOpen) heldUi = ui
    // Scroll position of subpages, etc.: resume as it is when returned to the previous layer and drop the exit subpages (see PageStates for rules)
    val pageStates = rememberPageStates()
    NavSlide(subPage, depth = { it.depth }, states = pageStates) { page ->
    when (page) {
        is ModelSubPage.AddProvider -> {
            val shown = if (ui.formOpen) ui else heldUi
            // Save the good results and turn it off: from the / selection page, the server page was also closed and returned to the original page
            val close = {
                if (ui.saved != null && showProviders && (onboarding || picking != null || pickingFallbackSlot != null)) {
                    showProviders = false
                    providersFilter = null
                }
                vm.closeForm()
            }
            BackHandler(onBack = close)
            // Title this family; local models, the name of the line in the directory for the custom interface
            val presets = page.only ?: listOf(shown.form.preset)
            val vendor = com.wangzan101.ultronpro.settings.Vendors.byPreset(presets.first())
            val title = when {
                vendor != null -> vendor.name
                presets.all { AddForm.presetFor(it).selfHosted } -> stringResource(R.string.vendor_local)
                presets == listOf(com.wangzan101.ultronpro.settings.ProviderPresets.custom.label) -> stringResource(R.string.vendor_custom)
                else -> ModelsCopy.ADD_PROVIDER
            }
            Page(title, onBack = close) {
                VendorKeyForm(shown, actions, presets, vendor, VendorFormActions(
                    useCustomUrl = vm::useCustomUrl, testAndSave = { vm.testAndSave(stay = true) }, done = close,
                ))
            }
        }
        is ModelSubPage.Decision -> JevSettingsScreen(remember { DecisionSettings.get(context) }, onBack = { openDecision = false })
        is ModelSubPage.Detail, is ModelSubPage.AllModels -> {
            val pid = if (page is ModelSubPage.Detail) page.id else (page as ModelSubPage.AllModels).id
            val p = ui.providers.firstOrNull { it.id == pid } ?: heldProviders.firstOrNull { it.id == pid }
            if (p != null) {
                LaunchedEffect(p.id) { vm.ensureListed() }
                val accountKind = when {
                    p.kind == ProviderConfig.Kind.Xai -> SignInKind.Xai
                    p.signIn == ProviderStore.OPENROUTER_SIGN_IN -> SignInKind.OpenRouter
                    else -> null
                }
                val detailActions = ProviderDetailActions(
                    refresh = { vm.refresh(p.id) }, changeKey = { vm.changeKey(p.id, it) },
                    addKey = { vm.addProviderKey(p.id, it) },
                    removeKey = { vm.removeProviderKey(p.id, it) },
                    reactivateKeys = { vm.reactivateProviderKeys(p.id) },
                    remove = { vm.removeProvider(p.id); openProvider = null; allModels = false },
                    use = { r, model, done -> vm.useFromProvider(r, p.id, model, done) },
                    clearPick = vm::clearManualPick,
                    setVision = { model, sees -> vm.setModelVision(p.id, model, sees) },
                    setServiceTier = { model, tier -> vm.setModelServiceTier(p.id, model, tier) },
                    showAll = { allModels = true },
                    retestModel = { model -> vm.retestModel(p.id, model) },
                    voiceUsage = vm::providerVoiceUsage,
                    // ChatGPT still goes directly to the browser to log in; for xAI and OpenRouter, open the description panel first
                    signIn = { if (accountKind != null) signInSheet = accountKind else vm.signInWithChatGpt() },
                    signOut = { if (accountKind != null) vm.signOutAccount(p.id) else vm.signOutChatGpt(p.id) },
                    manageUsage = {
                        openInBrowser(context, when (accountKind) {
                            SignInKind.Xai -> ModelsCopy.ACCOUNT_MANAGE_URL
                            SignInKind.OpenRouter -> OpenRouterAuth.KEYS_PAGE
                            else -> ChatGptAuth.USAGE_URL
                        })
                    },
                    useAsMain = { vm.useAsMain(p.id) },
                    rename = { vm.renameProvider(p.id, it) },
                    updateBaseUrl = { vm.updateBaseUrl(p.id, it) },
                )
                if (page is ModelSubPage.AllModels) {
                    BackHandler { allModels = false }
                    AllModelsContent(ui, p, detailActions, onBack = { allModels = false })
                } else {
                    BackHandler { openProvider = null }
                    ProviderDetailContent(ui, p, detailActions, onBack = { openProvider = null })
                }
            }
        }
        is ModelSubPage.Advanced -> {
            BackHandler { advancedOpen = false }
            Page(stringResource(R.string.models_advanced), onBack = { advancedOpen = false }) {
                AdvancedModelsContent(ui, actions)
            }
        }
        is ModelSubPage.Fallbacks -> {
            BackHandler { fallbacksOpen = false }
            Page(stringResource(R.string.models_fallbacks), onBack = { fallbacksOpen = false }) {
                for (r in ModelRole.entries) FallbackSection(ui, r, actions.pickRoleFallback, actions.clearFallback, actions.moveFallback)
                // The model used for voice input, speaking error, is also here
                (liveVoiceCatalog?.takeIf { it.legacyMigrationComplete } ?: ui.sttCatalog)?.let { voiceCatalog ->
                    val voiceVm = com.wangzan101.ultronpro.voice.ui.rememberVoiceCatalogViewModel(
                        remember { com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(context) },
                    )
                    com.wangzan101.ultronpro.voice.ui.VoiceFallbackSection(
                        com.wangzan101.ultronpro.voice.model.VoiceCapability.STT, voiceCatalog, ui.providers, voiceVm,
                    )
                    com.wangzan101.ultronpro.voice.ui.VoiceFallbackSection(
                        com.wangzan101.ultronpro.voice.model.VoiceCapability.TTS, voiceCatalog, ui.providers, voiceVm,
                    )
                }
            }
        }
        is ModelSubPage.Groups -> {
            BackHandler { groupsOpen = false }
            ModelGroupsScreen(
                ui, onBack = { groupsOpen = false },
                onNew = { groupEditing = "" },
                onEdit = { groupEditing = it },
            )
        }
        is ModelSubPage.GroupEdit -> {
            BackHandler { groupEditing = null }
            ModelGroupEditorScreen(
                ui, page.id.takeIf { it.isNotEmpty() },
                onBack = { groupEditing = null },
                onSave = { vm.saveGroup(it) },
                onDelete = { vm.deleteGroup(it) },
                ensureConfig = { p, m -> vm.ensureConfig(p, m) },
                onSetContext = vm::setModelContext,
            )
        }
        is ModelSubPage.Providers -> {
            val close = { showProviders = false; providersFilter = null }
            BackHandler(onBack = close)
            Page(ModelsCopy.PROVIDERS, onBack = close) {
                val added = AddedVendors(ui.providers, liveVoiceCatalog, remember(ui.providers) { searchSettings?.get() })
                VendorProvidersSection(ui, actions, added, directoryActions, providersFilter ?: VendorFilter.All)
            }
        }
        is ModelSubPage.FallbackPick -> {
            val role = page.role
            val slot = page.slot
            BackHandler { pickingFallbackSlot = null; pickingFallbackRole = null }
            LaunchedEffect(role, slot) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model ->
                        vm.pickFallback(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    pickManual = { pid, model ->
                        vm.pickFallbackManual(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { pickingFallbackSlot = null; pickingFallbackRole = null },
                titleOverride = ModelsCopy.fallbackLabel(role, slot),
                hintOverride = "",
                pickedOverride = { pid, model ->
                    ui.roles.fallbacks(role).getOrNull(slot)?.let { id -> ui.configs.firstOrNull { it.id == id } }
                        ?.let { it.providerId == pid && it.model == model } == true
                },
                exclude = { pid, model ->
                    val primaryCfg = ui.configs.firstOrNull { it.id == ui.roles.resolve(role) }
                    primaryCfg != null && primaryCfg.providerId == pid && primaryCfg.model == model
                },
                clearAction = { vm.clearFallback(role, slot); pickingFallbackSlot = null; pickingFallbackRole = null },
                clearSelected = ui.roles.fallbacks(role).getOrNull(slot) == null,
            )
        }
        is ModelSubPage.RolePick -> {
            val role = page.role
            BackHandler { picking = null }
            LaunchedEffect(role) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model -> vm.pick(role, pid, model) { picking = null } },
                    pickManual = { pid, model -> vm.pickManual(role, pid, model) { picking = null } },
                    choose = { vm.choose(role, it); picking = null },
                    chooseGroup = { vm.chooseGroup(role, it); picking = null },
                    manageGroups = { picking = null; groupsOpen = true },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { picking = null },
            )
        }
        is ModelSubPage.Main -> {
            if (ui.chatGptWelcome) ChatGptWelcome(vm::dismissChatGptWelcome)
            BackHandler(onBack = onBack)
            ModelSetupContent(ui, onboarding, actions, voiceChoice = voiceChoice, readAloudOn = voiceState?.enabled ?: false,
                liveVoiceCatalog = liveVoiceCatalog, onBack = onBack)
        }
    }
    }

    if (accountsSheet) AccountsSheet(
        ui, onOpen = { accountsSheet = false; signInSheet = it },
        openProvider = { accountsSheet = false; openProvider = it; allModels = false },
        dismiss = { accountsSheet = false },
    )
    signInSheet?.let { kind ->
        SignInSheet(
            ui, kind,
            SignInSheetActions(
                start = { k -> k.account?.let(vm::signInWithAccount) ?: vm.signInWithChatGpt() },
                cancel = { k -> if (k.account != null) vm.cancelAccountSignIn() else vm.cancelChatGptSignIn() },
                // Go to the API Key: to fill the Key page of this house
                useApiKey = { k ->
                    signInSheet = null
                    k.keyPreset?.let { preset ->
                        openKeyForm(com.wangzan101.ultronpro.settings.Vendors.byPreset(preset)?.presets ?: listOf(preset), preset)
                    }
                },
                dismiss = {
                    signInSheet = null
                    // The reason for the failure is seen; the login is still open
                    if (!ui.accountSignIn.running) vm.dismissAccountFailure()
                },
            ),
        )
    }
}

/** Two presets for local models. */
private val LOCAL_PRESETS = listOf("Ollama", "LM Studio")

/**
 * Subpages inside the model page: Use stable values for identification (service provider id, purpose, slot), and the page change animation will not be repeated if the data changes;
 * [depth] determines the sliding direction - homepage 0, service provider list and each selection page 1, details 1 (directly from the homepage) or 2 (from the service provider list), and all models are one level deeper.
 */
private sealed class ModelSubPage(val depth: Int) {
    data object Main : ModelSubPage(0)
    /** "Advanced setup": lightweight model, thinking strength, context, backup model, model group, entry to decision model. */
    data object Advanced : ModelSubPage(1)
    data object Decision : ModelSubPage(2)
    /** The "servicer" page (which includes the "additional service provider" directory below): one step deeper than the one that opened it. */
    data class Providers(val level: Int) : ModelSubPage(level)
    data object Groups : ModelSubPage(2)
    /** If the id is an empty string, it means creating a new group. */
    data class GroupEdit(val id: String) : ModelSubPage(3)
    data class AddProvider(val level: Int, val only: List<String>? = null) : ModelSubPage(level)
    data class Detail(val id: String, val level: Int) : ModelSubPage(level)
    data class AllModels(val id: String, val level: Int) : ModelSubPage(level)
    /** "Alternative Models": Fault transfer chains for each use. */
    data object Fallbacks : ModelSubPage(2)
    data class FallbackPick(val role: ModelRole, val slot: Int, val fromFallbacks: Boolean = false) : ModelSubPage(if (fromFallbacks) 3 else 1)
    /** The lightweight model is selected from the Advanced Settings, and goes one level deeper than the two applications that go straight from the home page. */
    data class RolePick(val role: ModelRole) : ModelSubPage(if (role == ModelRole.Light) 2 else 1)
}

/** All actions on the main page. */
class ModelSetupActions(
    val selectPreset: (String) -> Unit = {},
    val setKind: (ProviderConfig.Kind) -> Unit = {},
    val setBaseUrl: (String) -> Unit = {},
    val setAccountId: (String) -> Unit = {},
    val setApiKey: (String) -> Unit = {},
    val setModel: (String) -> Unit = {},
    /** The first is the opening and receipt of the manual model name. */
    val setManual: (Boolean) -> Unit = {},
    val setName: (String) -> Unit = {},
    /** Account remarks filled in when adding (see [com.wangzan101.ultronpro.settings.Provider.nickname]). */
    val setNickname: (String) -> Unit = {},
    val testAndSave: () -> Unit = {},
    /** Do not test, save directly (see [ModelSetupViewModel.saveWithoutTest]). */
    val saveUntested: () -> Unit = {},
    val openForm: () -> Unit = {},
    val closeForm: () -> Unit = {},
    val openProvider: (String) -> Unit = {},
    val pickRole: (ModelRole) -> Unit = {},
    val pickFallback: (Int) -> Unit = {},
    val pickRoleFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val clearFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val moveFallback: (ModelRole, Int, Int) -> Unit = { _, _, _ -> },
    /** Open the "server" page (connected server + add form). */
    val openProviders: () -> Unit = {},
    /** Open the "Add service provider" directory and sift it as well. */
    val openDirectory: (VendorFilter) -> Unit = {},
    /** There is no service provider when you get started: the catalog is directly displayed on the page, click on the direction of a company. Not used in settings. */
    val directory: VendorDirectoryActions? = null,
    /** Opens the "speak to text" selection page; this card is not shown (hand-on process) for null. */
    val openSpeech: (() -> Unit)? = null,
    /** Opens the Sound Model settings page; this card is not shown for null (handing process). */
    val openVoice: (() -> Unit)? = null,
    /** Opens the Picture Model settings page; this card is not shown (hand-on process) for null. */
    val openImage: (() -> Unit)? = null,
    /** Opens the Video Model settings page; this card is not shown for null (handing process). */
    val openVideo: (() -> Unit)? = null,
    /** Opens the "back model" sub-page (failure transfer chain for each use). */
    val openFallbacks: () -> Unit = {},
    /** Open Token usage; when it is null, the entrance will not be displayed (getting started). */
    val openUsage: (() -> Unit)? = null,
    /** Open the unified speech model directory; if it is null, the entrance will not be displayed (getting started). */
    val openVoiceCatalog: (() -> Unit)? = null,
    /** Opens the VoiceCell selection page; does not show (hand-on) when it is null. */
    val openCallMode: (() -> Unit)? = null,
    /** Independent opt-in decision service; the three model roles remain unchanged. */
    val openDecision: (() -> Unit)? = null,
    val next: () -> Unit = {},
    /** Open the instruction panel for logging in to an account. */
    val openSignIn: (SignInKind) -> Unit = {},
    /** Open the model group management page; the entry will not be displayed in the getting started process. */
    val openGroups: () -> Unit = {},
    /** Opens the "Advanced Settings" sub-page. */
    val openAdvanced: () -> Unit = {},
    /** Opens the "Web Search"; does not show this line when it is a null (handheld). */
    val openWebSearch: (() -> Unit)? = null,
    val setReasoningEffort: (ModelRole, String?) -> Unit = { _, _ -> },
    val setModelContext: (String, ModelContextSettings) -> Boolean = { _, _ -> false },
)

/**
 * Main page without status for easy testing. The changes will take effect on the spot (save the service provider if you pass the test, and use it after selecting the purpose),
 * So the settings only go back; leave "next" at the bottom of the hand, and hide the keyboard when it pops up, and give it to the form.
 */
@Composable
fun ModelSetupContent(
    ui: ModelSetupUi, onboarding: Boolean, actions: ModelSetupActions,
    voiceChoice: VoiceChoice? = null, readAloudOn: Boolean = false,
    liveVoiceCatalog: VoiceCatalogSnapshot? = null, onBack: () -> Unit,
) {
    val c = UltronProTheme.colors
    // No typing areas on the page after form is closed (test is saved or cancelled) and the keyboard is closed
    val focus = LocalFocusManager.current
    LaunchedEffect(ui.showForm) { if (!ui.showForm) focus.clearFocus() }
    val onPick = actions.pickRole
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) {
        androidx.compose.foundation.ScrollState(initial = 0)
    }
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            TopBar(if (onboarding) ModelSetupCopy.TITLE else ModelsCopy.TITLE, UltronProIcons.Back, onBack, stringResource(R.string.back))
            Column(Modifier.weight(1f).verticalScroll(scrollState).padding(horizontal = 16.dp)) {
                if (onboarding) {
                    PageIntro(ModelSetupCopy.LEAD)
                }
                // When getting started, first connect to the service provider and then select the model; first look at the purpose in the settings
                if (onboarding) {
                    ProvidersSection(ui, actions)
                    // The main model is not available until the server: instead of this card, the page is "select one" and the service is followed closely
                    if (ui.providers.isNotEmpty()) {
                        RolesSection(ui, onPick)
                        FooterNote(ModelSetupCopy.ONBOARDING_NOTE)
                    }
                } else {
                    // Subtitle for the server entrance: Write the number of service providers and take the number of Keys when there are more Keys in the pool
                    val providerSubtitle = KeyPoolCopy.providersSubtitle(
                        ui.providers.size,
                        ui.providers.sumOf { p -> ui.providerKeyMap[p.id]?.size ?: 0 },
                    )
                    // Servicer and Token put a card in quantity; service numbers are written on the right
                    GroupCard {
                        ListRow(UltronProIcons.Key, ModelsCopy.PROVIDERS, first = true, onClick = actions.openProviders) {
                            RowValue(providerSubtitle)
                            RowChevron()
                        }
                        actions.openUsage?.let { openUsage ->
                            ListRow(UltronProIcons.Chart, UsageCopy.TITLE, onClick = openUsage) { RowChevron() }
                        }
                    }
                    // Store service providers, descriptions when recommended models are not passed and "select master models" (when first hand, under the service provider group)
                    ProbeNote(ui, actions)
                    // Once migrated to the voice catalogue, three uses and source account numbers yield a group of "speaks"; the old decentralized entry point remains before the migration
                    // Sets the page with vm without a voice controller, and moves directly to the directory itself
                    val voiceCatalog = liveVoiceCatalog?.takeIf { it.legacyMigrationComplete } ?: ui.sttCatalog
                    val hubOpen = voiceCatalog != null && actions.openSpeech != null && actions.openVoice != null &&
                        actions.openCallMode != null && actions.openVoiceCatalog != null
                    if (voiceCatalog != null && hubOpen) {
                        RolesSection(ui, onPick)
                        GenerateSection(actions.openImage, actions.openVideo)
                        VoiceHubSection(
                            voiceCatalog, ui.providers, readAloudOn,
                            onStt = actions.openSpeech!!, onTts = actions.openVoice!!,
                            onCallMode = actions.openCallMode!!,
                        )
                    } else {
                        RolesSection(ui, onPick, actions.openVoice, voiceChoice)
                        SpeechSection(ui, actions.openSpeech)
                        GenerateSection(actions.openImage, actions.openVideo)
                        VoiceCatalogSection(actions.openVoiceCatalog)
                    }
                    WebSearchSection(actions.openWebSearch)
                    // The adjustment methods that can be used normally without setting up (lightweight model, thinking intensity, context, backup model, model group, decision model) are collected in one page
                    GroupCard {
                        ListRow(UltronProIcons.Sliders, stringResource(R.string.models_advanced), stringResource(R.string.models_advanced_sub),
                            first = true, onClick = actions.openAdvanced, modifier = Modifier.testTag("models-advanced")) { RowChevron() }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            // See the height of the keyboard actually occupied; isImeVisible defaulted to true before the first system report, and would have mistook the buttons
            if (onboarding && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                    ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Model), Modifier.padding(bottom = 14.dp))
                    UltronProButton(ModelSetupCopy.NEXT, actions.next, Modifier.fillMaxWidth().testTag("setup-next"), enabled = ui.canNext)
                    // No Key, no login, no go-in, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-back, no go-go
                    UltronProButton(
                        stringResource(R.string.phone_later), actions.next, Modifier.fillMaxWidth().testTag("setup-later"),
                        kind = ButtonKind.Text, size = ButtonSize.Medium,
                    )
                }
            }
        }
    }
}

/** Configure the model page (when getting started) and add the text of the service provider form (pure function, easy for testing). The usage statement is in [ModelsCopy]. */
object ModelSetupCopy {
    val TITLE: String get() = tr(R.string.model_setup_title)
    val LEAD: String get() = tr(R.string.model_setup_lead)
    val ONBOARDING_NOTE: String get() = tr(R.string.model_setup_onboarding_note)
    val CANCEL: String get() = tr(R.string.cancel)
    val KIND: String get() = tr(R.string.model_kind)
    val BASE_URL: String get() = tr(R.string.model_base_url)
    val NAME: String get() = tr(R.string.model_provider_name)
    val NAME_HINT: String get() = tr(R.string.model_provider_name_hint)
    const val API_KEY = "API Key"
    val KEY_OPTIONAL: String get() = tr(R.string.model_key_optional)
    /** Large input box for filling in Key: multiple keys can be posted at one time, separated by commas or newlines, and automatically rotated. */
    val KEY_POOL_HINT: String get() = tr(R.string.model_key_pool_hint)
    val KEY_INVISIBLE_REMOVED: String get() = tr(R.string.model_key_invisible_removed)
    val KEY_ILLEGAL: String get() = tr(R.string.model_key_illegal_chars)
    val KEY_WEBSITE: String get() = tr(R.string.model_key_website)
    val TEST_AND_SAVE: String get() = tr(R.string.model_test_save)
    val TESTING: String get() = tr(R.string.model_testing)
    val PICK_MAIN: String get() = tr(R.string.model_pick_main)
    val SELF_HOSTED_NOTE: String get() = tr(R.string.model_self_hosted_note)
    val MODEL_NAME: String get() = tr(R.string.model_manual_name)
    val MANUAL_ON: String get() = tr(R.string.model_manual_on)
    val MANUAL_OFF: String get() = tr(R.string.model_manual_off)
    val SAVE_UNTESTED: String get() = tr(R.string.model_save_untested)
    val SAVE_UNTESTED_TITLE: String get() = tr(R.string.model_save_untested_title)
    val SAVE_UNTESTED_BODY: String get() = tr(R.string.model_save_untested_body)
    val SAVE_UNTESTED_CONFIRM: String get() = tr(R.string.model_save_untested_confirm)

    /** Examples of hand-filled model names, based on interface type (model names look different from manufacturer to manufacturer). */
    fun modelExample(kind: ProviderConfig.Kind): String = tr(
        when (kind) {
            ProviderConfig.Kind.Gemini -> R.string.model_example_gemini
            ProviderConfig.Kind.Anthropic -> R.string.model_example_anthropic
            ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt -> R.string.model_example_openai
            ProviderConfig.Kind.Xai -> R.string.model_example_grok
            ProviderConfig.Kind.OpenAiCompat -> R.string.model_example_compat
        },
    )

    /** Recommendation when the custom address is the official address of a certain company; add a supplement if the interface type does not match that company. */
    fun presetSuggestion(f: AddForm): String {
        val preset = f.suggestedPreset ?: return ""
        val match = tr(R.string.model_preset_match, preset.label)
        return if (!f.presetKindMismatch) match
        else match + tr(R.string.sentence_sep) + tr(R.string.model_preset_kind_mismatch, preset.label, ModelsCopy.kindLabel(preset.kind), ModelsCopy.kindLabel(f.kind))
    }

    fun usePreset(label: String) = tr(R.string.model_use_preset, label)
    val NEXT: String get() = tr(R.string.next)

    fun failed(reason: String) = tr(R.string.model_failed, reason)

    /** Model capabilities label: (text, emphasis on colour). The interface is not given, nor does the user say, pre-set, " not confirmed " . Only references are used, and no selection is stopped. */
    fun tags(o: ModelOption, forVision: Boolean = false): List<Pair<String, Boolean>> = buildList {
        val caps = o.capabilities
        val visionKnown = o.visionKnown || o.visionByUser != null
        if (o.typed) add(tr(R.string.cap_typed) to false)
        if (forVision) {
            add((if (visionKnown) tr(R.string.cap_vision) else tr(R.string.cap_vision_unconfirmed)) to false)
        } else {
            when {
                !caps.toolCalls -> add(tr(R.string.cap_no_tools) to false)
                o.toolCallsKnown -> add(tr(R.string.cap_tools) to true)
                else -> add(tr(R.string.cap_tools_unconfirmed) to false)
            }
            if (caps.vision && visionKnown) add(tr(R.string.cap_vision) to false)
        }
        if (caps.reasoning) add(tr(R.string.cap_reasoning) to false)
        if (o.contextKnown) add(ModelOptions.contextLabel(caps.contextTokens) to false)
    }
}
