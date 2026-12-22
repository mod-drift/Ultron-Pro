package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.diag.UltronProLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.about.Diagnostics
import com.wangzan101.ultronpro.about.DiagnosticsCollector
import com.wangzan101.ultronpro.about.UltronProLinks
import com.wangzan101.ultronpro.about.QrImage
import com.wangzan101.ultronpro.about.ReleaseInfo
import com.wangzan101.ultronpro.about.StarPromptPolicy
import com.wangzan101.ultronpro.about.StarPromptState
import com.wangzan101.ultronpro.browser.UserBrowser
import com.wangzan101.ultronpro.calls.CallStandbyRecoveryJob
import com.wangzan101.ultronpro.calls.activeVoiceProfile
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure
import com.wangzan101.ultronpro.cap.phone.setup.DeveloperSettings
import com.wangzan101.ultronpro.cap.phone.setup.PairingNotifier
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.CurrentChat
import com.wangzan101.ultronpro.chat.SharedDraft
import com.wangzan101.ultronpro.chat.SharedDraftImporter
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.learn.replay.restored
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.SystemStatusMonitor
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.ui.components.KeyboardDismissArea
import com.wangzan101.ultronpro.ui.components.SubPage
import com.wangzan101.ultronpro.ui.components.glassSource
import com.wangzan101.ultronpro.ui.components.rememberGlassBackdrop
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.animationsOff
import com.wangzan101.ultronpro.ui.theme.appearanceDark
import com.wangzan101.ultronpro.ui.theme.systemBarsFor
import com.wangzan101.ultronpro.voicecall.ui.VoiceCallDeps
import com.wangzan101.ultronpro.task.screenConversations
import com.wangzan101.ultronpro.voicecall.ui.VoiceCallBar
import com.wangzan101.ultronpro.voicecall.ui.VoiceCallHost
import com.wangzan101.ultronpro.voicecall.ui.VoiceCallScreen
import com.wangzan101.ultronpro.voicecall.ui.liveCall
import com.wangzan101.ultronpro.voicecall.ui.rememberVoiceCallController
import com.wangzan101.ultronpro.voicecall.VoiceCallService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.about.ui.AboutCopy
import com.wangzan101.ultronpro.about.ui.AboutScreen
import com.wangzan101.ultronpro.about.ui.LicensesScreen
import com.wangzan101.ultronpro.about.ui.StarPromptDialog
import com.wangzan101.ultronpro.about.ui.UpdateMirrorsScreen
import com.wangzan101.ultronpro.about.ui.UpdateReadyCapsule
import com.wangzan101.ultronpro.about.ui.UpdateSheet
import com.wangzan101.ultronpro.backup.BackupRestoreGate
import com.wangzan101.ultronpro.backup.ui.BackupRestoredDialog
import com.wangzan101.ultronpro.browser.ui.BrowserScreen
import com.wangzan101.ultronpro.calls.ui.CallModeScreen
import com.wangzan101.ultronpro.calls.ui.CallSettingsScreen
import com.wangzan101.ultronpro.chat.ui.AttachFiles
import com.wangzan101.ultronpro.chat.ui.ChatScreen
import com.wangzan101.ultronpro.chat.ui.ChatWithDrawer
import com.wangzan101.ultronpro.chat.ui.ShareContent
import com.wangzan101.ultronpro.chat.ui.SourceScreen
import com.wangzan101.ultronpro.chat.ui.SourceViewModel
import com.wangzan101.ultronpro.chat.ui.draft
import com.wangzan101.ultronpro.chat.ui.isShareIntent
import com.wangzan101.ultronpro.chat.ui.readShare
import com.wangzan101.ultronpro.chat.ui.shareCanRead
import com.wangzan101.ultronpro.files.ui.FileLibraryScreen
import com.wangzan101.ultronpro.memory.ui.MemoryDataScreen
import com.wangzan101.ultronpro.memory.ui.rememberMemoryViewModel
import com.wangzan101.ultronpro.memory.ui.MemoryPart
import com.wangzan101.ultronpro.settings.ui.Fix
import com.wangzan101.ultronpro.settings.ui.PersonaScreen
import com.wangzan101.ultronpro.settings.ui.PhoneSetupScreen
import com.wangzan101.ultronpro.settings.ui.SettingsPage
import com.wangzan101.ultronpro.settings.ui.SettingsModelRoute
import com.wangzan101.ultronpro.settings.ui.SettingsScreen
import com.wangzan101.ultronpro.settings.ui.UsageScreen
import com.wangzan101.ultronpro.settings.ui.models.ImageModelScreen
import com.wangzan101.ultronpro.settings.ui.models.VideoModelScreen
import com.wangzan101.ultronpro.settings.ui.models.ModelSetupScreen
import com.wangzan101.ultronpro.settings.ui.models.ModelsScreen
import com.wangzan101.ultronpro.settings.ui.models.refresh
import com.wangzan101.ultronpro.setup.ui.Onboarding
import com.wangzan101.ultronpro.setup.ui.OnboardingState
import com.wangzan101.ultronpro.setup.ui.OnboardingStep
import com.wangzan101.ultronpro.setup.ui.WelcomeScreen
import com.wangzan101.ultronpro.task.ui.PlansScreen
import com.wangzan101.ultronpro.task.ui.RunTimelineScreen
import com.wangzan101.ultronpro.task.ui.RunTimelineViewModel
import com.wangzan101.ultronpro.task.ui.TaskPlaybackScreen
import com.wangzan101.ultronpro.task.ui.TaskReportScreen
import com.wangzan101.ultronpro.task.ui.TaskReportViewModel
import com.wangzan101.ultronpro.teach.ui.TeachScreen
import com.wangzan101.ultronpro.voice.ui.RealtimeVoiceScreen
import com.wangzan101.ultronpro.voice.ui.SpeechModelScreen
import com.wangzan101.ultronpro.voice.ui.VoiceCatalogScreen
import com.wangzan101.ultronpro.voice.ui.VoiceModelScreen
import com.wangzan101.ultronpro.voice.ui.VoiceServicesScreen

class MainActivity : ComponentActivity() {
    private lateinit var monitor: SystemStatusMonitor
        private set
    private var requestedConversation by mutableStateOf<String?>(null)
    private var requestedCalls by mutableStateOf(false)
    private var requestedCallHistoryId by mutableStateOf<String?>(null)
    private var voiceCallSignal by mutableIntStateOf(0)
    private var requestedCallStandby by mutableStateOf(false)
    private var openTeach by mutableStateOf(false)
    private var requestedSharedDraft by mutableStateOf<SharedDraftRequest?>(null)
    private var shareJob: Job? = null
    private var shareSerial = 0L
    private var shareInCurrent = false
    private var shareHandled = false
    private var verifiedShareUris: List<String> = emptyList()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // The system will not be slammed when the user has chosen "no more questions" and will only be opened in settings
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
        monitor.refresh()
    }

    // Anjo 12 and previously used to include the language selected in App; 13 up system self-set
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            (application as UltronProApp).chat.cancelPendingSharedDraft()
        }
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        shareInCurrent = savedInstanceState?.getBoolean(STATE_SHARE_IN_CURRENT, false) ?: false
        shareHandled = savedInstanceState?.getBoolean(STATE_SHARE_HANDLED, false) ?: false
        verifiedShareUris = savedInstanceState?.getStringArrayList(STATE_VERIFIED_SHARE_URIS).orEmpty()
        // The share that has been processed does not trigger the re-engineering of /; the real cold start-up sharing or the unfinished back-office sharing continues to be collected.
        if (!shareHandled && (savedInstanceState == null || isShareIntent(intent))) {
            receiveShare(intent, inCurrentConversation = shareInCurrent)
        }
        if (!shareHandled) takeDraftText(intent)
        monitor = SystemStatusMonitor(this, PhoneServices.of(this).shellControl)
        val store = ProviderStore.get(this)
        setContent {
            // Appearance by setting, change on-site; system bar icons follow the interface in depth
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            UltronProTheme(dark = dark, reduceMotion = animationsOff(this)) {
                // Click or drag outside the input frame to close the keyboard, all Apps
                KeyboardDismissArea(Modifier.fillMaxSize()) {
                    UltronProRoot(
                        store, monitor, ::perform, requestedConversation, { requestedConversation = null },
                        requestedCalls, requestedCallHistoryId, { requestedCalls = false; requestedCallHistoryId = null },
                        voiceCallSignal,
                        requestedSharedDraft,
                        onSharedDraftOpened = { accepted, draft ->
                            requestedSharedDraft = null
                            shareHandled = true
                            // Change intent after processing to avoid subsequent rotation screens again using sharing as a new sharing or repetition failure.
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            if (!accepted) {
                                (application as UltronProApp).sharedDrafts.discard(draft.attachments)
                                Toast.makeText(this@MainActivity, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                        openTeach = openTeach,
                        onTeachOpened = { openTeach = false },
                        requestedCallStandby = requestedCallStandby,
                        onCallStandbyOpened = { requestedCallStandby = false },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Build.VERSION.SDK_INT >= 35) {
            setIntent(intent, runCatching { currentCaller }.getOrNull())
        } else {
            setIntent(intent)
        }
        val app = application as UltronProApp
        shareJob?.cancel()
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        if (requestedConversation != null || intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) {
            app.chat.cancelPendingSharedDraft()
        }
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        requestedSharedDraft?.let { app.sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        // The interface is shared when it is alive in the backstage: insert the currently open session instead of creating a new session.
        shareInCurrent = true
        shareHandled = false
        verifiedShareUris = emptyList()
        receiveShare(intent, inCurrentConversation = true)
        takeDraftText(intent)
    }

    /** Other places (the "Question ULTRON-PRO" for small applications) have to open a new conversation and prefill input boxes: the same path as the text shared, and the same switch from intent after processing. */
    private fun takeDraftText(intent: Intent) {
        val text = intent.getStringExtra(EXTRA_DRAFT_TEXT)?.takeIf { it.isNotBlank() } ?: return
        requestedSharedDraft = SharedDraftRequest(SharedDraft("", text), ++shareSerial, inCurrentConversation = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_IN_CURRENT, shareInCurrent)
        outState.putBoolean(STATE_SHARE_HANDLED, shareHandled)
        if (!shareHandled && verifiedShareUris.isNotEmpty()) {
            outState.putStringArrayList(STATE_VERIFIED_SHARE_URIS, ArrayList(verifiedShareUris))
        }
    }

    private fun rejectShare() {
        shareHandled = true
        setIntent(Intent(this, MainActivity::class.java))
        Toast.makeText(this, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
    }

    private fun receiveShare(intent: Intent, inCurrentConversation: Boolean) {
        val content = readShare(intent) ?: return
        shareJob?.cancel()
        when (content) {
            ShareContent.Rejected -> rejectShare()
            is ShareContent.Text -> requestedSharedDraft = SharedDraftRequest(SharedDraft("", content.text), ++shareSerial, inCurrentConversation)
            is ShareContent.Files -> {
                val uriStrings = content.uris.map { it.toString() }
                if (verifiedShareUris != uriStrings && content.uris.any { !shareCanRead(intent, it, content.clipUris) }) {
                    return rejectShare()
                }
                verifiedShareUris = uriStrings
                shareJob = lifecycleScope.launch {
                    // Shares a skill (SKILL.md, .skill, or zip with SKILL.md): Opens the Import Skills preview directly, without dialogue
                    if (content.uris.size == 1) {
                        val skill = withContext(Dispatchers.IO) {
                            runCatching { com.wangzan101.ultronpro.skills.SkillImportFlow.readUri(this@MainActivity, content.uris[0]) }.getOrNull()
                                ?.takeIf { (name, bytes) -> com.wangzan101.ultronpro.skills.SkillImportFlow.looksLikeSkill(name, bytes) }
                        }
                        if (skill != null) {
                            shareHandled = true
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            com.wangzan101.ultronpro.memory.MemoryRuntime.of(this@MainActivity).requestOpen(com.wangzan101.ultronpro.memory.MemoryOpen(
                                import = com.wangzan101.ultronpro.skills.ui.SkillImportRequest(fileName = skill.first, bytes = skill.second)))
                            return@launch
                        }
                    }
                    val prepared = SharedDraftImporter(this@MainActivity, (application as UltronProApp).sharedDrafts)
                        .attachments(content.text, content.uris, content.type)
                    if (prepared == null) rejectShare()
                    else requestedSharedDraft = SharedDraftRequest(
                        prepared.draft, ++shareSerial, inCurrentConversation,
                        rejected = prepared.failures, overLimit = content.overLimit,
                    )
                }
            }
        }
    }

    private var updateWatch: Job? = null

    override fun onStart() {
        super.onStart()
        // The owner opened the ULTRON-PRO: to clear the records of the system, rescheduled the power for a periodic check, as authorized
        CallStandbyRecoveryJob.onOwnerOpenedApp(application as UltronProApp)
        monitor.start()
        // Every time they open, they search for a new version
        val app = application as UltronProApp
        val check = app.updates.autoCheckInBackground()
        updateWatch = lifecycleScope.launch {
            check.join()
            app.automaticUpdates.watch(app.updates.state)
        }
        // Computer connections are open, services are not available (systems are stopped, no backstage is available): interfaces are filled at the front desk
        (application as UltronProApp).mcp.ensureRunning()
        // The maintenance service of the remote channel is the same: Android 12+ cannot be pulled backstage and added back to the front desk
        (application as UltronProApp).channels.ensureRunning()
        // When you start, the user opens it and replaces it with a jump-up active capacity
        (application as UltronProApp).resumeSkippedAutoStart()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        monitor.refresh()
    }

    override fun onStop() {
        updateWatch?.cancel()
        monitor.stop()
        foreground = false
        super.onStop()
    }

    override fun onDestroy() {
        shareJob?.cancel()
        // Private copies of the dialogue that have not been tied to the dialogue are cleared with this receipt; the accepted draft is restored by CurrentChat and not deleted here.
        requestedSharedDraft?.let { (application as UltronProApp).sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        if (isFinishing) {
            (application as UltronProApp).chat.cancelPendingSharedDraft()
        }
        super.onDestroy()
    }

    private val phone get() = PhoneServices.of(this)

    private fun perform(fix: Fix) {
        when (fix) {
            Fix.OpenAccessibility -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Fix.OpenAppInfo -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            Fix.AllowNotifications -> {
                val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (needsGrant) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings()
            }
            Fix.OpenAttentionChannel -> openChannelSettings(TaskService.CHANNEL_ATTENTION)
            Fix.OpenResultChannel -> openChannelSettings(TaskService.CHANNEL_RESULT)
            Fix.OpenPairingChannel -> openChannelSettings(PairingNotifier.ensureChannel(this).id)
            Fix.AddModel -> Unit // Set Pages to Handle By
            // Page replacement processed by UltronProRoot
            Fix.OpenPhoneSetup, Fix.OpenPhoneHelper, Fix.RepairPhoneHelper -> Unit
            Fix.RetryPhoneHelper -> phone.pairing.scope.launch {
                phone.sharedShell.reconnect()
                phone.shellControl.retry()
            }
            Fix.OpenAboutPhone -> openFirst(DeveloperSettings.aboutPhone())
            Fix.OpenDeveloperOptions -> openFirst(DeveloperSettings.developerOptionsPage())
            Fix.OpenUsbDebugging -> openFirst(DeveloperSettings.usbDebuggingPage())
            Fix.OpenWirelessDebugging -> openFirst(DeveloperSettings.wirelessDebuggingPage())
            Fix.OpenWifi -> openFirst(DeveloperSettings.wifiPage())
        }
    }

    private fun appNotificationSettings() =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

    private fun openNotificationSettings() = open(appNotificationSettings())

    /** Directly open the settings page of a notification channel; if the system does not have this page, return to the application notification general page. */
    private fun openChannelSettings(channelId: String) {
        val channelPage = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        firstThatStarts(listOf(channelPage, appNotificationSettings())) { intent ->
            if (intent.resolveActivity(packageManager) == null) false
            else try { startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
        }
    }

    /** Try in order, and use the first one that can be opened: each settings page does not necessarily agree with the same entrance. */
    private fun openFirst(intents: List<Intent>) {
        val hit = intents.firstOrNull { it.resolveActivity(packageManager) != null } ?: intents.last()
        open(hit)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            UltronProLog.w(TAG, "no activity for ${intent.action}", e)
        }
    }

    private fun takeTeach(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) return
        openTeach = true
        (application as UltronProApp).teach.prefill(intent.getStringExtra(EXTRA_TEACH_GOAL))
        intent.removeExtra(EXTRA_OPEN_TEACH)
    }

    /** The capsule menu "Speak chat" is open: signal +1 is sent to the interface level; once read, removes it and rotates without repeating. */
    private fun takeVoiceCall(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) return
        voiceCallSignal++
        intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
    }

    /** Standby notice to "go" to open the phone page for on-call inspection: one-time request, which is cleared when the page is opened; one reading is removed and the rotation is not triggered. */
    private fun takeCallStandby(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_CALL_STANDBY, false)) return
        requestedCallStandby = true
        intent.removeExtra(EXTRA_OPEN_CALL_STANDBY)
    }

    companion object {
        const val EXTRA_OPEN_CONVERSATION = "open_conversation"
        /** Open a new dialog and prefill this text in the input box (not sent). */
        const val EXTRA_DRAFT_TEXT = "draft_text"
        const val EXTRA_OPEN_CALLS = "open_calls"
        const val EXTRA_CALL_HISTORY_ID = "call_history_id"
        const val EXTRA_OPEN_CALL_STANDBY = "open_call_standby"
        const val EXTRA_OPEN_TEACH = "open_teach"
        const val EXTRA_TEACH_GOAL = "teach_goal"
        const val EXTRA_OPEN_VOICE_CALL = "open_voice_call"
        private const val STATE_SHARE_IN_CURRENT = "share_in_current"
        private const val STATE_SHARE_HANDLED = "share_handled"
        private const val STATE_VERIFIED_SHARE_URIS = "verified_share_uris"
        private const val TAG = "UltronProMain"

        /** Whether the main interface (chat) is visible in the foreground at this moment. When the task is completed, it is decided whether to pop up the completion notification (#731). */
        @Volatile var foreground: Boolean = false
    }
}

/**
 * Open web links (GitHub,
 * Links that are not web pages (or the built-in browser is not ready yet) are handed over to the system.
 */
internal fun openInBrowser(context: Context, url: String) {
    val web = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    if (web && InAppLinks.open?.invoke(url) == true) return
    openInSystemBrowser(context, url)
}

/** The built-in browser opens the entrance to the web page, and is hung up by the main interface when it is displayed. */
internal object InAppLinks {
    @Volatile var open: ((String) -> Boolean)? = null
}

/** Must be opened with the system browser: To jump back to ULTRON-PRO on the login authorization page, you must use the system browser. */
internal fun openInSystemBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, AboutCopy.NO_BROWSER, Toast.LENGTH_SHORT).show()
    }
}

/** The package name of the GitHub Android App. */
private const val GITHUB_APP_PACKAGE = "com.github.android"

/** Open the GitHub link: If the GitHub App is installed, jump to the App (click Star to make it easier). If it is not installed or cannot be opened, return to the built-in browser. */
internal fun openGitHub(context: Context, url: String) {
    if (context.packageManager.getLaunchIntentForPackage(GITHUB_APP_PACKAGE) != null) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage(GITHUB_APP_PACKAGE)
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // I've got a link that I can't recognize on this page
        }
    }
    openInBrowser(context, url)
}

/** Try [candidates] in sequence, and stop if the first [start] succeeds; if not, return false. Not all companies have a system settings page, so you can use this to return to the general page. */
internal fun <T> firstThatStarts(candidates: List<T>, start: (T) -> Boolean): Boolean = candidates.any(start)

private data class SharedDraftRequest(
    val draft: SharedDraft,
    val serial: Long,
    val inCurrentConversation: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
)

/**
 * Page switching: The dialog page is the root, the sidebar and settings and other entrances are pushed into [NavStack], and the return key and the return button on the page are all moved to [NavStack.back].
 * Each page only enters and exits through callbacks and does not know each other.
 */
@Composable
private fun UltronProRoot(
    store: ProviderStore,
    monitor: SystemStatusMonitor,
    activityFix: (Fix) -> Unit,
    requestedConversation: String?,
    onConversationOpened: () -> Unit,
    requestedCalls: Boolean,
    requestedCallHistoryId: String?,
    onCallsOpened: () -> Unit,
    voiceCallSignal: Int,
    sharedDraft: SharedDraftRequest?,
    onSharedDraftOpened: (Boolean, SharedDraft) -> Unit,
    openTeach: Boolean,
    onTeachOpened: () -> Unit,
    requestedCallStandby: Boolean = false,
    onCallStandbyOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    var focusedCallHistoryId by remember { mutableStateOf<String?>(null) }
    val nav = rememberNavStack(Route.Chat)
    var filesFromDrawer by rememberSaveable { mutableStateOf(false) }
    var filesConversation by rememberSaveable { mutableStateOf<String?>(null) }
    // Go back to the pairing step when you enter the settings page "Rematching"
    var setupRepair by rememberSaveable { mutableStateOf(false) }
    // When you start working, which step you're taking; you're not in the process. Configure the model pages you go back where you came from
    var onboarding by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }
    // First time since upgrade, open "Supposed Star"; clicked Star or read it and stopped playing
    var starPrompt by remember { mutableStateOf(false) }
    // When you click "GitHub", close the window, and then you play the last time when the user returns to the dialogue page
    var starAwaitingReturn by remember { mutableStateOf(false) }
    // Walking inner browser: return the dialogue page from the browser (navigation back to Chat) and re-play it once
    LaunchedEffect(nav.current) {
        if (starAwaitingReturn && nav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // Jump outside GitHub App: to cut back to ULTRON-PRO and replay it on the dialogue page
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (starAwaitingReturn && nav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // Setup sub-pages (cellular operations, common task for sidebars) to be opened directly elsewhere; set pages to be taken and cleared
    var settingsOpen by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // Line to light when opening (SettingsFocusKey); with settingsOpen to set page
    var settingsFocus by rememberSaveable { mutableStateOf<String?>(null) }
    val onFix: (Fix) -> Unit = { fix ->
        when (fix) {
            Fix.AddModel -> nav.push(Route.Models)
            Fix.OpenPhoneSetup, Fix.RepairPhoneHelper -> {
                setupRepair = fix == Fix.RepairPhoneHelper
                nav.push(Route.PhoneSetup)
            }
            // Shizuku is not installed or authorized: Go to the mobile phone operation page, and the Shizuku line is in the connection method.
            Fix.OpenPhoneHelper -> {
                settingsOpen = SettingsPage.PhoneOps
                nav.push(Route.Settings)
            }
            else -> activityFix(fix)
        }
    }
    var runId by rememberSaveable { mutableStateOf<String?>(null) }
    // Run Process is started from the call page point: it is turned back on return and is opened from elsewhere as null
    var reportRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var playbackScreenshotId by rememberSaveable { mutableStateOf<Int?>(null) }
    var sourceRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceLegacyText by rememberSaveable { mutableStateOf<String?>(null) }
    val status by monitor.status.collectAsState()
    val roles by store.roles.collectAsState()
    val hasMain = roles.hasMain
    val check = Prerequisites.check(status, hasMain)
    val app = context.applicationContext as UltronProApp
    val personasOn = FeatureFlags.get(context).persona()
    // Phone entry: input bar resident listener button; call pages flash as soon as the signal rises (open extra or button directly)
    var localVoiceCall by remember { mutableIntStateOf(0) }
    val voiceCallScope = rememberCoroutineScope()
    val voiceCallResumed = remember { MutableStateFlow(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { voiceCallResumed.value = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voiceCallResumed.value = false }
    val voiceCallDeps = remember(app) {
        VoiceCallDeps(
            context = context,
            scope = voiceCallScope,
            appScope = app.appScope,
            profile = { app.calls.activeVoiceProfile() },
            credentials = { app.calls.voiceProfiles.credentials(it) },
            foregroundResumed = voiceCallResumed,
            desks = app.desks,
            conversationId = { app.chat.ui.value.conversationId },
            newConversation = { app.chat.claimConversation() },
            deskParent = { ConversationStore.shared(context).availableDeskParent(it) },
            turns = { ConversationStore.shared(context).turns(it) },
            // The line is attached. From the application level field: the file is read and written on IO
            appendTurn = { id, turn -> withContext(Dispatchers.IO) { ConversationStore.shared(context).append(id, turn) } },
            recordCall = { id, call -> withContext(Dispatchers.IO) { ConversationStore.shared(context).recordCall(id, call) } },
            attachService = { VoiceCallService.attach(context, it) },
            persona = { com.wangzan101.ultronpro.frontdesk.deskPersona(app) },
            openConversation = { id ->
                app.chat.openConversation(id)
                nav.reset()
            },
            // Run it over the phone page, and then back to the phone page
            openRun = { id ->
                runId = id
                nav.push(Route.Run)
            },
            calls = { ConversationStore.shared(context).observeCalls(it) },
            // One of the calls: go to the beginning of the chat
            openCallRecord = { id, callId ->
                app.chat.openConversationAt(id, com.wangzan101.ultronpro.chat.ui.ChatTarget.Call(callId))
                nav.reset()
            },
            liveRun = { id -> app.taskState.run(id)?.runId?.value },
            screens = app.taskState.screenConversations(app.appScope),
            frames = { id -> app.taskState.run(id)?.frames },
            meter = { ConversationStore.shared(context).meter(it) },
        )
    }
    val voiceCall = rememberVoiceCallController(voiceCallDeps)
    // New version found: sidebar, set the front page, red dots on the page
    val updateState by app.updates.state.collectAsState()
    val autoUpdate by app.automaticUpdates.enabled.collectAsState()
    val readyUpdate by app.automaticUpdates.ready.collectAsState()
    val mirrorEnabled by app.updateMirrors.enabled.collectAsState()
    val mirrors by app.updateMirrors.mirrors.collectAsState()
    LaunchedEffect(requestedConversation) {
        if (requestedConversation != null) {
            app.chat.openConversation(requestedConversation)
            nav.reset()
            onConversationOpened()
        }
    }
    LaunchedEffect(requestedCalls, requestedCallHistoryId) {
        if (requestedCalls) {
            focusedCallHistoryId = requestedCallHistoryId
            nav.push(Route.Calls)
            onCallsOpened()
        }
    }
    // Only to topline the telephone page; request to leave the page until it is actually open (onCallStandbyOpened)
    LaunchedEffect(requestedCallStandby) {
        if (requestedCallStandby) {
            focusedCallHistoryId = null
            nav.bringToTop(Route.Calls)
        }
    }
    // Request Star: upgrade (version sizes to be increased); first installation is unloaded, only current version recorded
    LaunchedEffect(Unit) {
        val state = StarPromptState(context)
        val current = BuildConfig.VERSION_CODE
        val existing = store.roles.value.hasMain
        if (StarPromptPolicy.shouldShow(state.starred(), state.lastVersion(), current, existing)) {
            state.markShown(current)
            starPrompt = true
        } else if (!state.starred() && state.lastVersion() == 0) {
            state.markShown(current)
        }
    }
    LaunchedEffect(sharedDraft) {
        val draft = sharedDraft?.draft
        if (draft != null) {
            val accepted = app.chat.openSharedDraft(
                draft,
                inCurrentConversation = sharedDraft.inCurrentConversation,
                rejected = sharedDraft.rejected,
                overLimit = sharedDraft.overLimit,
            )
            if (accepted) nav.reset()
            onSharedDraftOpened(accepted, draft)
        }
    }
    // Consumer tasks or internal notification entry requests.
    suspend fun openSelfFile(file: com.wangzan101.ultronpro.self.SelfFileRequest) {
        if (!AttachFiles.openSent(context, file.conversationId, file.path)) {
            Toast.makeText(context, R.string.self_file_failed, Toast.LENGTH_SHORT).show()
        }
    }
    fun openSelfUrl(url: String, newTab: Boolean = false, show: Boolean = true) {
        nav.push(Route.Browser)
        val browser = UserBrowser.of(context)
        val error = if (newTab) browser.openInNewTab(url, select = show) else browser.open(url)
        error?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    fun openSelfLogin(host: String) {
        nav.push(Route.Browser)
        UserBrowser.of(context).openFavorite(com.wangzan101.ultronpro.browser.FavoriteSite(host, loggedIn = false))
            ?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    // Sets, links, links to the page in the instructions are entered into the built-in browser; if so, back to the original page
    var browserReturn by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val open: (String) -> Boolean = { url -> browserReturn = true; openSelfUrl(url, newTab = true); true }
        InAppLinks.open = open
        onDispose { if (InAppLinks.open === open) InAppLinks.open = null }
    }
    val selfRequest by app.selfUi.request.collectAsState()
    LaunchedEffect(selfRequest?.id) {
        val r = selfRequest ?: return@LaunchedEffect
        when {
            r.url != null -> openSelfUrl(r.url, r.newTab, r.show)
            r.loginHost != null -> openSelfLogin(r.loginHost)
            r.file != null -> openSelfFile(r.file)
            r.screen != null -> nav.push(r.screen.route())
        }
        app.selfUi.consumed(r.id)
    }
    val release = remember { Build.VERSION.RELEASE }
    // As a result, the card was ordered "see" or system-sharing skills: Open the skills page
    val memoryRuntime = remember { MemoryRuntime.of(context) }
    val phoneSetup = remember { PhoneServices.of(context).setupPrompt }
    val openMemory by memoryRuntime.openRequest.collectAsState()
    LaunchedEffect(openMemory) { if (openMemory != null) nav.push(Route.Skills) }
    LaunchedEffect(openTeach) {
        if (openTeach) {
            nav.push(Route.Teach)
            onTeachOpened()
        }
    }
    // First open: Welcome configuration model, phone operation; jump two steps ahead of model, mobile operation is ready or has seen the last step of the lead
    val onboardingState = remember { OnboardingState(context) }
    fun onboardingInputs() = Onboarding.Inputs(
        hasMainModel = store.roles.value.hasMain,
        modelSetupDone = onboardingState.modelSetupDone(),
        phoneNeeded = status.builtinShell != BuiltinShellStatus.Running && status.sdkInt >= Prerequisites.MIN_SDK,
        phoneGuideSeen = phoneSetup.guideSeen(),
    )
    fun goOnboarding(step: OnboardingStep?) {
        onboarding = step
        when (step) {
            // Every step of getting started is placed directly on the top layer of the dialogue page. After finishing, return to the dialogue page.
            OnboardingStep.Welcome -> nav.show(Route.Welcome)
            OnboardingStep.Model -> nav.show(Route.ModelSetup)
            OnboardingStep.Phone -> { setupRepair = false; nav.show(Route.PhoneSetup) }
            null -> nav.reset()
        }
    }
    LaunchedEffect(Unit) {
        if (onboarding == null && requestedConversation == null) {
            Onboarding.start(onboardingInputs())?.let(::goOnboarding)
        }
    }
    val phoneSetupNeed by phoneSetup.needed.collectAsState()
    // Pages have their own return processing (sets the sub-pages, sidebars) first; here you can just return one page
    BackHandler(enabled = nav.canGoBack) { nav.back() }
    val back: () -> Unit = { nav.back() }
    // (a) Retain list positions and input contents when each page leaves the cluster tree: the page that returns to the inn is restored as it is, the page that exits the inn is thrown out and the next entry starts from the beginning;
    // The dialogue page is a root page, always kept
    val screenStates = rememberPageStates(keep = { it == Route.Chat.name })
    val sidebarPage = nav.current in setOf(Route.Chat, Route.Plans, Route.Browser)
    // When the page is not above, the top one is "Calling back"; the bottom page starts below it
    val liveCall = voiceCall.liveCall()
    val callBar = liveCall != null && nav.current != Route.VoiceCall
    Column(Modifier.fillMaxSize()) {
    if (callBar && liveCall != null) VoiceCallBar(liveCall) { nav.bringToTop(Route.VoiceCall) }
    Box(Modifier.weight(1f).fillMaxWidth().then(if (callBar) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
    AdaptiveWindow(navigation = sidebarPage) {
        // Read only when clicking in the normal container: changing it in combination does not trigger reorganization
        val openDrawerAction = remember { arrayOf<() -> Unit>({}) }
        val movablePage = remember { movableContentOf<@Composable () -> Unit> { body -> body() } }
        val page: @Composable () -> Unit = {
            val openDrawer: () -> Unit = { openDrawerAction[0]() }
    // Global page change sets sliding push transition; all pages use route instead of nav.current: the old page is still rendering during the transition animation, and the face will change instantly when reading the real-time status
    NavSlide(nav.stack, depth = { it.size }, states = screenStates, pageKey = { it.last().name }) { stack ->
    val route = stack.last()
    // Page Styles Unifiedd with Route.style, with branches only drawing the page itself
    RouteStyle(route.style) {
    when (route) {
        Route.PhoneSetup -> PhoneSetupScreen(status, setupRepair, onFix, onboarding = onboarding == OnboardingStep.Phone) {
            phoneSetup.markGuideSeen()
            if (onboarding == OnboardingStep.Phone) goOnboarding(null) else nav.back()
        }
        Route.Welcome -> WelcomeScreen { goOnboarding(OnboardingStep.Model) }
        Route.ModelSetup -> {
            val inOnboarding = onboarding == OnboardingStep.Model
            ModelSetupScreen(
                store, onboarding = inOnboarding,
                onBack = { if (inOnboarding) goOnboarding(OnboardingStep.Welcome) else nav.back() },
                onDone = {
                    if (inOnboarding) {
                        onboardingState.markModelSetupDone()
                        goOnboarding(Onboarding.next(OnboardingStep.Model, onboardingInputs()))
                    } else nav.back()
                },
            )
        }
        Route.Chat -> {
            // Dialogue pages are re-observed (back to the front desk, back from other pages): fill the rounds stored elsewhere and take on tasks that begin elsewhere
            LifecycleStartEffect(Unit) {
                app.chat.refresh()
                onStopOrDispose {}
            }
            // When the chat pages are visible, the desk reports are in the conversation; when you leave or backstage, you turn them back in
            LifecycleStartEffect(route) {
                app.chat.pageShown(route == Route.Chat)
                onStopOrDispose { app.chat.pageShown(false) }
            }
            Box(Modifier.fillMaxSize()) {
                    val readyRelease = readyUpdate?.takeIf { autoUpdate && it.apkUrl == updateState.update?.apkUrl }
                    val updateBackdrop = if (readyRelease != null) rememberGlassBackdrop() else null
                    Box(Modifier.fillMaxSize().glassSource(updateBackdrop)) {
                        ChatScreen(
                            vm = app.chat,
                            check = check,
                            frames = app.taskState.frames,
                            webOpen = app.tasks.webScreenOpen,
                            pipInput = app.taskState.pipInput,
                            screens = remember(app) { app.taskState.screenConversations(app.appScope) },
                            pipSoundOn = app.taskState.pipSoundOn,
                            reduceMotion = UltronProTheme.reduceMotion,
                            onOpenDrawer = openDrawer,
                            openSettings = { nav.push(Route.Settings) },
                            openUsage = { nav.push(Route.Usage) },
                            onOpenBrowser = { nav.push(Route.Browser) },
                            openRun = { runId = it; nav.push(Route.Run) },
                            phoneSetupNeed = (if (status.builtinShell != BuiltinShellStatus.Running) phoneSetupNeed else null),
                            openPhoneSetup = { onFix(Fix.OpenPhoneSetup) },
                            voice = app.voice,
                            openSpeechModel = { nav.push(Route.SpeechModel) },
                            openVoicePacks = { nav.push(Route.VoicePacks) },
                            onOpenTeach = { hint ->
                                app.teach.prefill(hint)
                                nav.push(Route.Teach)
                            },
                            // Permanent entrance: When no credentials are provided/the protocol is incompatible, the access control page will be entered (description + go to configuration), and will not disappear silently.
                            onVoiceCall = { localVoiceCall++ },
                            openDeskRun = { id, phase ->
                                voiceCallScope.launch {
                                    val live = app.taskState.run(id)?.runId?.value
                                    val run = withContext(Dispatchers.IO) {
                                        com.wangzan101.ultronpro.voicecall.VoiceCallTaskLink.runFor(phase, live) { ConversationStore.shared(context).turns(id) }
                                    }
                                    if (run == null) app.chat.openConversation(id) else { runId = run; nav.push(Route.Run) }
                                }
                            },
                            openCallSettings = { nav.push(Route.CallMode) },
                        )
                    }
                    var installUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
                    readyRelease?.let { release ->
                        UpdateReadyCapsule(
                            release,
                            onInstall = {
                                installUpdate = release
                                app.automaticUpdates.dismiss(release)
                            },
                            onTimeout = { app.automaticUpdates.dismiss(release) },
                            onDisable = { app.automaticUpdates.setEnabled(false) },
                            backdrop = updateBackdrop,
                            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 54.dp),
                        )
                    }
                    installUpdate?.let { release ->
                        UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                            onOpenUrl = { openInBrowser(context, it) }, onDismiss = { installUpdate = null })
                    }
                }
        }
        Route.Settings -> {
            // Sets a list of short items: Ashes, Pure White Grouping, Icons without Bottom Blocks
            SettingsScreen(store, status, release, onFix, onBack = back, onOpenMemory = { nav.push(Route.Memory) }, onOpenSkills = { nav.push(Route.Skills) },
                onUseSavedTask = { prompt -> if (app.chat.openSharedDraft(SharedDraft("", prompt), inCurrentConversation = false)) nav.reset() },
                onOpenConversation = { app.chat.openConversation(it); nav.reset() },
                onOpenModels = { nav.push(Route.Models) },
                onOpenFiles = { filesFromDrawer = false; filesConversation = app.chat.ui.value.conversationId; nav.push(Route.Files) },
                onOpenPlans = { nav.push(Route.Plans) },
                onOpenMiniApps = { nav.push(Route.MiniApps) },
                onOpenPersonas = if (personasOn) ({ nav.push(Route.Persona) }) else null,
                updateVersion = updateState.update?.version, onOpenAbout = { nav.push(Route.About) },
                mcpServers = app.mcpServers,
                openPage = settingsOpen, openFocus = settingsFocus, onPageOpened = { settingsOpen = null; settingsFocus = null },
                onOpenModelRoute = { route ->
                    nav.push(when (route) {
                        SettingsModelRoute.Usage -> Route.Usage
                        SettingsModelRoute.Speech -> Route.SpeechModel
                        SettingsModelRoute.Voice -> Route.VoiceModel
                        SettingsModelRoute.CallMode -> Route.CallMode
                        SettingsModelRoute.VoiceServices -> Route.VoiceServices
                        SettingsModelRoute.Image -> Route.ImageModel
                        SettingsModelRoute.Video -> Route.VideoModel
                    })
                })
        }
        // Sets the separate pages that are entered by the point to use the same simple list style
        Route.Models -> ModelsScreen(store, onBack = back, onOpenSpeech = { nav.push(Route.SpeechModel) }, onOpenVoice = { nav.push(Route.VoiceModel) }, onOpenImage = { nav.push(Route.ImageModel) }, onOpenVideo = { nav.push(Route.VideoModel) }, onOpenUsage = { nav.push(Route.Usage) }, onOpenVoiceCatalog = { nav.push(Route.VoiceServices) }, onOpenCallMode = { nav.push(Route.CallMode) },
            // Web search page in settings: Open the page directly and return to the model page
            onOpenWebSearch = { settingsOpen = SettingsPage.WebSearch; nav.push(Route.Settings) })
        Route.VoiceModel -> VoiceModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.ultronpro.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VoiceCall -> VoiceCallScreen(voiceCall, onGone = { nav.leave(Route.VoiceCall) })
        Route.CallMode -> CallModeScreen(onBack = back, onOpenStt = { nav.push(Route.SpeechModel) }, onOpenThink = { nav.push(Route.CallThink) }, onOpenTts = { nav.push(Route.VoiceModel) }, onOpenRealtime = { nav.push(Route.RealtimeVoice) })
        Route.CallThink -> com.wangzan101.ultronpro.calls.ui.CallThinkScreen(store, onBack = back, onOpenModels = { nav.push(Route.Models) })
        Route.RealtimeVoice -> RealtimeVoiceScreen(store, onBack = back, onOpenCalls = { nav.push(Route.Calls) }, onOpenServices = { nav.push(Route.VoiceServices) })
        Route.VoiceServices -> VoiceServicesScreen(store, onBack = back, onOpenCustom = { nav.push(Route.VoiceCatalog) })
        Route.VoiceCatalog -> VoiceCatalogScreen(com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(context), onBack = back)
        Route.ImageModel -> ImageModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.ultronpro.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VideoModel -> VideoModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.ultronpro.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.Persona -> if (personasOn) PersonaScreen(app.personas, onBack = back) else LaunchedEffect(Unit) { nav.back() }
        Route.Usage -> UsageScreen(app.usage, store, onBack = back)
        Route.SpeechModel -> SpeechModelScreen(store, onBack = back, onOpenVoicePacks = { nav.push(Route.VoicePacks) }, onAsk = { ask ->
            com.wangzan101.ultronpro.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VoicePacks -> com.wangzan101.ultronpro.voice.ui.VoicePacksScreen(onBack = back)
        Route.MiniApps -> {
            val draft = androidx.compose.ui.res.stringResource(R.string.miniapp_new_draft)
            // "New": a new conversation, a box prefilling "A little application for me: " , and a path along the same lines as other prefilling text
            // Add "Inport" directory (Task 25) to list page
            com.wangzan101.ultronpro.miniapp.ui.MiniAppsPage(onBack = back, onNew = {
                if (app.chat.openSharedDraft(SharedDraft("", draft), inCurrentConversation = false)) nav.reset()
            })
        }
        Route.About -> AboutScreen(
            versionName = BuildConfig.VERSION_NAME, build = BuildConfig.GIT_HASH, beta = BuildConfig.BETA,
            update = updateState,
            issueUrl = remember {
                val d = com.wangzan101.ultronpro.device.DeviceProfiles.identity
                UltronProLinks.issueUrl(
                    UltronProLinks.Device(d.manufacturer, d.model, d.androidRelease, d.sdk, BuildConfig.VERSION_NAME, BuildConfig.GIT_HASH),
                )
            },
            onCheck = app.updates::checkInBackground,
            autoUpdate = autoUpdate,
            onAutoUpdate = app.automaticUpdates::setEnabled,
            mirrorEnabled = mirrorEnabled,
            mirrorCount = mirrors.size,
            onOpenMirrors = { nav.push(Route.UpdateMirrors) },
            onOpenUrl = { openInBrowser(context, it) },
            onOpenRepo = { openGitHub(context, UltronProLinks.REPO) },
            onSaveQr = { QrImage.saveToPictures(context) },
            onOpenLicense = { nav.push(Route.License) },
            onBack = back,
            diagnostics = {
                Diagnostics.render(DiagnosticsCollector.collect(context, status))
            },
        )
        Route.UpdateMirrors -> UpdateMirrorsScreen(app.updateMirrors, onBack = back)
        Route.License -> LicensesScreen(onBack = back)
        Route.Browser -> BrowserScreen(remember { UserBrowser.of(context) }, onBack = { browserReturn = false; back() }, returnOnClose = browserReturn)
        Route.Files -> FileLibraryScreen(app.chat, filesConversation, filesFromDrawer, onBack = back, onAdded = { id ->
            app.chat.openConversation(id)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        }, onOpenSource = { id, target ->
            app.chat.openConversationAt(id, target)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        })
        Route.Memory, Route.Skills -> {
            val part = if (nav.current == Route.Skills) MemoryPart.Skills else MemoryPart.Memory
            val vm by rememberMemoryViewModel(memoryRuntime)
            val closeMemory: () -> Unit = { memoryRuntime.requestOpen(null); nav.back() }
            vm?.let { m ->
                MemoryDataScreen(
                    m, part = part,
                    onBack = closeMemory,
                    importRequest = openMemory?.import.takeIf { part == MemoryPart.Skills },
                    onTeach = { app.teach.prefill(""); nav.push(Route.Teach) },
                )
            } ?: run {
                // Draw the page skeleton before the data is finished and let it slide with the change of page.
                BackHandler(onBack = closeMemory)
                val title = when {
                    part == MemoryPart.Memory -> R.string.memory_memory
                    openMemory?.import == null -> R.string.memory_skills
                    else -> R.string.skills_import
                }
                SubPage(stringResource(title), closeMemory) {}
            }
       }
        Route.Run -> {
            val id = runId
            val vm = remember(id) { id?.let { RunTimelineViewModel(
                    app.runRecords, it, resolveMemory = app.chat::usedMemoryTexts,
                    alive = { run -> app.taskState.runs.value.any { r -> r.runId.value == run } },
                ) } }
            if (vm != null) RunTimelineScreen(vm, back) else LaunchedEffect(Unit) { nav.back() }
        }
        Route.Report, Route.Playback -> {
            val id = reportRunId
            val vm = remember(id) { id?.let { TaskReportViewModel(app.runRecords, it) } }
            if (vm == null) LaunchedEffect(Unit) { nav.back() }
            else if (route == Route.Report) TaskReportScreen(vm, back,
                onReplay = { playbackScreenshotId = it; nav.push(Route.Playback) },
                onTimeline = { runId = id; nav.push(Route.Run) })
            else TaskPlaybackScreen(vm, playbackScreenshotId, back)
        }
        Route.Source -> {
            val vm = remember(sourceRunId, sourceLegacyText) {
                SourceViewModel(app.runRecords, sourceRunId, sourceLegacyText) { ConfirmationNotifier.appLabel(context, it) }
            }
            SourceScreen(vm, back)
        }
        Route.Plans -> PlansScreen(context, onBack = back, onOpenConversation = {
            app.chat.openConversation(it)
            nav.reset()
        }, onOpenScreenOff = {
            settingsOpen = SettingsPage.PhoneOps
            settingsFocus = com.wangzan101.ultronpro.settings.ui.SettingsFocusKey.LOCK_SCREEN_TASKS
            nav.push(Route.Settings)
        })
        Route.Teach -> TeachScreen(
            app.teach,
            onBack = { nav.back() },
        )
        Route.Calls -> CallSettingsScreen(app.calls, onBack = back, initialHistoryCallId = focusedCallHistoryId,
            openStandbyChecklist = requestedCallStandby, onStandbyChecklistOpened = onCallStandbyOpened,
            onOpenVoiceCatalog = { nav.push(Route.VoiceServices) },
            onOpenPermission = { settingsOpen = SettingsPage.Permissions; settingsFocus = it; nav.push(Route.Settings) })
    }
    }
    }
        }
        val permanent = LocalAdaptiveLayout.current.hasNavigation
        // New version of the sidebar Update button: pops up the sidebar and turns it back on
        var updateSheet by remember { mutableStateOf(false) }
        if (nav.current == Route.Chat || (permanent && sidebarPage)) {
            fun openFromSidebar(route: Route) {
                if (permanent && nav.current != Route.Chat) nav.reset()
                nav.pushFromDrawer(route)
            }
            ChatWithDrawer(
                vm = app.chat,
                check = check,
                reduceMotion = UltronProTheme.reduceMotion,
                conversations = { ConversationStore.shared(context).list(includeArchived = true) },
                conversationChanges = ConversationStore.shared(context).changes,
                conversationTitle = { ConversationStore.shared(context).title(it) },
                search = ConversationStore.shared(context).search,
                onSettings = { openFromSidebar(Route.Settings) },
                onAbout = { openFromSidebar(Route.About) },
                onUpdate = updateState.update?.let { { updateSheet = true } },
                reopen = nav.reopenDrawer,
                onReopened = nav::drawerReopened,
                onRegularChat = nav::reset,
                resetKey = nav.resetSerial,
                // Personal assistant shows the entrance on the sidebar
                onPlans = { openFromSidebar(Route.Plans) },
                onMiniApps = { openFromSidebar(Route.MiniApps) },
                onFiles = { filesFromDrawer = true; filesConversation = app.chat.ui.value.conversationId; openFromSidebar(Route.Files) },
                onSavedTasks = { settingsOpen = SettingsPage.Recommendations; openFromSidebar(Route.Settings) },
                onBrowser = { openFromSidebar(Route.Browser) },
                onTeach = { app.teach.prefill(""); openFromSidebar(Route.Teach) },
                onCalls = { openFromSidebar(Route.Calls) },
                // And the two lines in the setup are on the same page, and on top of it, back to the sidebar
                onConnectAi = { settingsOpen = SettingsPage.ComputerAccess; openFromSidebar(Route.Settings) },
                onChannels = { settingsOpen = SettingsPage.MessagingChannels; openFromSidebar(Route.Settings) },
                frames = if (nav.current == Route.Chat) app.taskState.frames else null,
                operationRun = app.taskState::run,
                chatActive = nav.current == Route.Chat,
                content = { openDrawer ->
                    openDrawerAction[0] = openDrawer
                    movablePage(page)
                },
            )
        } else {
            openDrawerAction[0] = {}
            movablePage(page)
        }
        if (updateSheet) updateState.update?.let { release ->
            UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                onOpenUrl = { openInBrowser(context, it) }, onDismiss = { updateSheet = false })
        }
    }
    }
    }

    // The host of the call is outside the navigation: the page is a page in the booth, leaving it and then going through, and getting back to it
    VoiceCallHost(voiceCall, voiceCallSignal + localVoiceCall, showPage = { nav.bringToTop(Route.VoiceCall) }, hidePage = { nav.leave(Route.VoiceCall) }, onGoConfigure = { gate ->
        // Standard calls are missing models of listening and talking, "telephones"; real-time calls are missing, voice settings on the telephone pages
        nav.push(if (gate == com.wangzan101.ultronpro.voicecall.ui.VoiceCallGateStage.NeedListenSpeak) Route.CallMode else Route.Calls)
    })

    // Backup is back: the process is still the same as the previous server, dialogue and project, and the data are already back.
    // The top of the page, "Close ULTRON-PRO": Without a click, it will not be enough to get any page, and nothing will be written on the newly recovered file.
    val restored by BackupRestoreGate.restored.collectAsState()
    restored?.let { manifest ->
        BackupRestoredDialog(manifest, onCloseApp = { com.wangzan101.ultronpro.UltronProRestart.closeForRestore(context) })
    }
    if (starPrompt) StarPromptDialog(
        onGoGitHub = {
            starPrompt = false
            starAwaitingReturn = true
            openGitHub(context, UltronProLinks.REPO)
        },
        onStarred = { StarPromptState(context).markStarred(); starPrompt = false },
        onDismiss = { starPrompt = false },
    )
}

/** ULTRON-PRO top-level pages that can be opened by its own tools; only these pages are given, and permissions are not given to the /root/developer sub-page. */
private fun com.wangzan101.ultronpro.core.self.SelfScreen.route(): Route = when (this) {
    com.wangzan101.ultronpro.core.self.SelfScreen.Chat -> Route.Chat
    com.wangzan101.ultronpro.core.self.SelfScreen.Settings -> Route.Settings
    com.wangzan101.ultronpro.core.self.SelfScreen.Memory -> Route.Memory
    com.wangzan101.ultronpro.core.self.SelfScreen.Plans -> Route.Plans
    com.wangzan101.ultronpro.core.self.SelfScreen.Browser -> Route.Browser
    com.wangzan101.ultronpro.core.self.SelfScreen.Models -> Route.Models
    com.wangzan101.ultronpro.core.self.SelfScreen.Usage -> Route.Usage
    com.wangzan101.ultronpro.core.self.SelfScreen.About -> Route.About
}
