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
        // When users select "Do Not Ask," the system will no longer pop up and can only be opened in settings
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
        monitor.refresh()
    }

    // For Android 12 and before, the language selected in the App is applied; from Android 13 onwards, the system can apply it by itself.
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
        // Processed shares are not triggered repeatedly during rotation/rebuild; True cold start shares or unfinished background shares continue to be accepted.
        if (!shareHandled && (savedInstanceState == null || isShareIntent(intent))) {
            receiveShare(intent, inCurrentConversation = shareInCurrent)
        }
        if (!shareHandled) takeDraftText(intent)
        monitor = SystemStatusMonitor(this, PhoneServices.of(this).shellControl)
        val store = ProviderStore.get(this)
        setContent {
            // Appearance is set according to settings, and changes are made on the spot; The shade of the system bar icon follows the interface
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            UltronProTheme(dark = dark, reduceMotion = animationsOff(this)) {
                // Tap or drag outside the input box to close the keyboard, unified across all apps
                KeyboardDismissArea(Modifier.fillMaxSize()) {
                    UltronProRoot(
                        store, monitor, ::perform, requestedConversation, { requestedConversation = null },
                        requestedCalls, requestedCallHistoryId, { requestedCalls = false; requestedCallHistoryId = null },
                        voiceCallSignal,
                        requestedSharedDraft,
                        onSharedDraftOpened = { accepted, draft ->
                            requestedSharedDraft = null
                            shareHandled = true
                            // After processing, replace the intent to prevent the screen spinning later and treating this share as a new share or repeatedly showing failure prompts.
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
        // The interface has been shared while alive in the background: place the currently open session instead of creating a new one.
        shareInCurrent = true
        shareHandled = false
        verifiedShareUris = emptyList()
        receiveShare(intent, inCurrentConversation = true)
        takeDraftText(intent)
    }

    /** Elsewhere, (the "Ask ULTRON-PRO" in the mini app) you need to open a new conversation and prefill the input box: follow the same path as the shared text, and after processing, replace the intent again. */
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
                    // What I shared is a skill (SKILL.md, .skill, or a zip with SKILL.md): just open the "Import Skill" preview and don't enter the dialogue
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
        // The owner personally opens ULTRON-PRO: clears the "system has been actively stopped" record and reschedules the call standby cycle according to the authorization
        CallStandbyRecoveryJob.onOwnerOpenedApp(application as UltronProApp)
        monitor.start()
        // Every time I open it, it quietly checks for the new version (only once within two minutes of opening consecutively), and if it fails, it doesn't say a word
        val app = application as UltronProApp
        val check = app.updates.autoCheckInBackground()
        updateWatch = lifecycleScope.launch {
            check.join()
            app.automaticUpdates.watch(app.updates.state)
        }
        // The computer is connected but the service is not available (the system has stopped it, or it couldn't be accessed from the background): the interface is fixed when it is in the front end
        (application as UltronProApp).mcp.ensureRunning()
        // The same applies to remote channel support services: if Android 12+ can't be pulled up in the backend, it will be restored to the frontend to make up for it
        (application as UltronProApp).channels.ensureRunning()
        // During startup, due to the active ability that jumps consecutively, users manually open it and then add it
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
        // Private instances not bound to dialogue will be cleared upon the end of this reception; Accepted drafts are restored by CurrentChat and are not deleted here.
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
            Fix.AddModel -> Unit // The settings page handles it yourself
            // Page breaks are handled by UltronProRoot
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

    /** Directly open the settings page of a notification channel; If the system does not have this page, it returns to the main page of app notifications. */
    private fun openChannelSettings(channelId: String) {
        val channelPage = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        firstThatStarts(listOf(channelPage, appNotificationSettings())) { intent ->
            if (intent.resolveActivity(packageManager) == null) false
            else try { startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
        }
    }

    /** Try them one by one, and the first one that can be opened is used: not all settings pages from different brands agree to the same entry point. */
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

    /** Capsule menu "Voice Chat" direct open: signal +1 handed over to the interface layer; Delete after one read, rotate without repeating triggers. */
    private fun takeVoiceCall(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) return
        voiceCallSignal++
        intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
    }

    /** Standby notification "Go to handle" standby check on the phone page opening directly: one-time request, cleared after opening the check page on the phone page; Delete after one read, rotate without repeating triggers. */
    private fun takeCallStandby(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_CALL_STANDBY, false)) return
        requestedCallStandby = true
        intent.removeExtra(EXTRA_OPEN_CALL_STANDBY)
    }

    companion object {
        const val EXTRA_OPEN_CONVERSATION = "open_conversation"
        /** Open a new conversation and pre-fill this text in the input box (do not send it). */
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

        /** Is the main interface (chat) visible in the front end at this moment? When the task is completed, decide whether to display the completion notification (#731). */
        @Volatile var foreground: Boolean = false
    }
}

/**
 * Open web links (GitHub, X, documentation, etc.): ULTRON-PRO comes with a built-in browser, so all pages open in the new tab of the built-in browser;
 * Only links that are not webpages (or the built-in browser is not yet ready) are handed over to the system.
 */
internal fun openInBrowser(context: Context, url: String) {
    val web = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    if (web && InAppLinks.open?.invoke(url) == true) return
    openInSystemBrowser(context, url)
}

/** The entry point for opening web pages with a built-in browser is displayed by the main interface. */
internal object InAppLinks {
    @Volatile var open: ((String) -> Boolean)? = null
}

/** Always open it with the system browser: the login authorization page will redirect to ULTRON-PRO, so you need to go through the system browser. */
internal fun openInSystemBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, AboutCopy.NO_BROWSER, Toast.LENGTH_SHORT).show()
    }
}

/** The package name of the GitHub Android App. */
private const val GITHUB_APP_PACKAGE = "com.github.android"

/** Open the GitHub link: Once you install the GitHub app, it will open (clicking Star makes it easier). If it's not installed or won't open, it will return to the built-in browser. */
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
            // I installed it, but this version doesn't recognize the link, so it reverts to the built-in browser
        }
    }
    openInBrowser(context, url)
}

/** Try [candidates] one by one, stop if the first [start] succeeds; None of these works return false. Not every brand has a system settings page; use this to return to the general page. */
internal fun <T> firstThatStarts(candidates: List<T>, start: (T) -> Boolean): Boolean = candidates.any(start)

private data class SharedDraftRequest(
    val draft: SharedDraft,
    val serial: Long,
    val inCurrentConversation: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
)

/**
 * Page switching: The dialog page is the root page, sidebar, and settings entry points to press the page into [NavStack], while both the back key and the back button on the page are moved to [[NavStack.back].
 * Each page only comes and goes through callbacks, not knowing each other.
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
    // When entering from the settings page "Repairing," first go back to the pairing step
    var setupRepair by rememberSaveable { mutableStateOf(false) }
    // What step are you taking when you're new to the game? When empty, it is not part of the onboarding process. Configure the model page to return to where it came from
    var onboarding by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }
    // After upgrading, open the 'Request Star' button for the first time; After clicking Star or watching it, it stops playing
    var starPrompt by remember { mutableStateOf(false) }
    // After clicking "Go to GitHub," the popup is closed first, and the user returns to the chat page to pop it one last time
    var starAwaitingReturn by remember { mutableStateOf(false) }
    // Use built-in browser: When you return to the chat page from the browser (navigation switches back to Chat), it will reload
    LaunchedEffect(nav.current) {
        if (starAwaitingReturn && nav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // Jump to external GitHub app: switch back to ULTRON-PRO and replay once on the talk page
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (starAwaitingReturn && nav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // Setting subpages that need to be opened elsewhere (such as mobile operations and common sidebar tasks); Clear the settings page after taking over
    var settingsOpen by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // The row to highlight when opened (SettingsFocusKey); Passed to the settings page together with settingsOpen
    var settingsFocus by rememberSaveable { mutableStateOf<String?>(null) }
    val onFix: (Fix) -> Unit = { fix ->
        when (fix) {
            Fix.AddModel -> nav.push(Route.Models)
            Fix.OpenPhoneSetup, Fix.RepairPhoneHelper -> {
                setupRepair = fix == Fix.RepairPhoneHelper
                nav.push(Route.PhoneSetup)
            }
            // Shizuku is not installed or authorized: go to the phone's operation page, and the line for Shizuku is under the connection method
            Fix.OpenPhoneHelper -> {
                settingsOpen = SettingsPage.PhoneOps
                nav.push(Route.Settings)
            }
            else -> activityFix(fix)
        }
    }
    var runId by rememberSaveable { mutableStateOf<String?>(null) }
    // "Run" opens from the call page: when returning, set it to light up the call page again; Null when opened from elsewhere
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
    // Call entry: Input bar permanent handset button; When the signal rises, the call page will appear (either open extra or the button directly).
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
            // During the call, you talk while saving, and bring it over from the application-level scope: file read/write is placed on IO
            appendTurn = { id, turn -> withContext(Dispatchers.IO) { ConversationStore.shared(context).append(id, turn) } },
            recordCall = { id, call -> withContext(Dispatchers.IO) { ConversationStore.shared(context).recordCall(id, call) } },
            attachService = { VoiceCallService.attach(context, it) },
            persona = { com.wangzan101.ultronpro.frontdesk.deskPersona(app) },
            openConversation = { id ->
                app.chat.openConversation(id)
                nav.reset()
            },
            // The operation process is pressed on the call page; returning returns to the call page
            openRun = { id ->
                runId = id
                nav.push(Route.Run)
            },
            calls = { ConversationStore.shared(context).observeCalls(it) },
            // Click one in the call log: go to the start of the chat (call after call, with the 'On Call' line at the top)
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
    // New versions found: Sidebar, Home Settings, About Page Red Dot—all check it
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
    // Only responsible for placing the phone page at the top; Request is left until the phone page is cleared when the check page is actually opened (onCallStandby Opened)
    LaunchedEffect(requestedCallStandby) {
        if (requestedCallStandby) {
            focusedCallHistoryId = null
            nav.bringToTop(Route.Calls)
        }
    }
    // Request Star: Upgrade (version number increases) before it will appear; The first fresh installation did not reject the current version, only the current version was recorded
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
    // Own operation requests submitted by consumption tasks or internal notification portals.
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
    // Web links in Settings, About, and Description are all stored in the built-in browser; If you open it this way, you can return to the original page after backing out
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
    // But if you click "Look" on the card or the system shares it to the skill file, open the skill page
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
    // First opening: Welcome → Configure Model → Mobile Operation; If you have already equipped the model, skip the first two steps; if your phone is ready or have watched the guide, skip the last step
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
            // Every step you get started is placed one layer above the chat page, and after finishing, you return to the chat page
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
    // When a page has its own return handling (subpages or sidebars within the settings page), they take over first; Here, just go back to the previous page
    BackHandler(enabled = nav.canGoBack) { nav.back() }
    val back: () -> Unit = { nav.back() }
    // When each page leaves the composite tree, it retains the list position and input: pages still on the return stack are restored as they were restored, pages that leave the stack are discarded, and the next time you come in, you can start over;
    // The talk page is the root page and has always been retained
    val screenStates = rememberPageStates(keep = { it == Route.Chat.name })
    val sidebarPage = nav.current in setOf(Route.Chat, Route.Plans, Route.Browser)
    // When the call page is not at the top, a message titled "On a call · "Back to the call"; The following page starts below it
    val liveCall = voiceCall.liveCall()
    val callBar = liveCall != null && nav.current != Route.VoiceCall
    Column(Modifier.fillMaxSize()) {
    if (callBar && liveCall != null) VoiceCallBar(liveCall) { nav.bringToTop(Route.VoiceCall) }
    Box(Modifier.weight(1f).fillMaxWidth().then(if (callBar) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
    AdaptiveWindow(navigation = sidebarPage) {
        // Read only when clicked, stored in a regular container: changing it in the group does not trigger reassembly
        val openDrawerAction = remember { arrayOf<() -> Unit>({}) }
        val movablePage = remember { movableContentOf<@Composable () -> Unit> { body -> body() } }
        val page: @Composable () -> Unit = {
            val openDrawer: () -> Unit = { openDrawerAction[0]() }
    // Global page sleeve slide push transition; Always use route within pages, not nav.current: during the transition animation, the old page is still rendering, and reading the real-time state will instantly change the face
    NavSlide(nav.stack, depth = { it.size }, states = screenStates, pageKey = { it.last().name }) { stack ->
    val route = stack.last()
    // Page styles are unified according to Route.style, and each branch only draws the page itself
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
            // The dialog page is visible again (back to the front desk, returning from another page): Fill in the rounds saved elsewhere, and resume tasks started elsewhere
            LifecycleStartEffect(Unit) {
                app.chat.refresh()
                onStopOrDispose {}
            }
            // When the chat page is visible, the front desk report is said to be in the conversation; Leave or retreat to the backend and return the safety net (notification)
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
                            // Permanent entry: If credentials are not provided or protocol is incompatible, you enter the access control page (explanation + unconfigured), and disappears silently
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
                            onAutoRead = { app.voiceSettings.setAutoRead(it) },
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
            // Setup uses a minimalist list: light gray pages, pure white grouping, icons without a base block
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
        // The standalone pages you click into in settings also use a minimalist list style
        Route.Models -> ModelsScreen(store, onBack = back, onOpenSpeech = { nav.push(Route.SpeechModel) }, onOpenVoice = { nav.push(Route.VoiceModel) }, onOpenImage = { nav.push(Route.ImageModel) }, onOpenVideo = { nav.push(Route.VideoModel) }, onOpenUsage = { nav.push(Route.Usage) }, onOpenVoiceCatalog = { nav.push(Route.VoiceServices) }, onOpenCallMode = { nav.push(Route.CallMode) },
            // The web search page is in Settings: Open that page directly and return to the model page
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
            // "New": Open a new conversation, pre-fill "Help me make a small app:" in the input box, following the same path as pre-filled text elsewhere
            // Add "Import" to "Table of Contents" (Task 25) to the list page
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
                // Before the data is fully loaded, first draw the page framework so it slides in with the page change animation.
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
        // The new version of the sidebar "Update" button opens the explanation: it pops up above the sidebar; turning it off returns to the sidebar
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
                // The personal assistant only shows the entrance in the sidebar when enabled (toggle on and off in "Preferences").
                onPlans = { openFromSidebar(Route.Plans) },
                onMiniApps = { openFromSidebar(Route.MiniApps) },
                onFiles = { filesFromDrawer = true; filesConversation = app.chat.ui.value.conversationId; openFromSidebar(Route.Files) },
                onSavedTasks = { settingsOpen = SettingsPage.Recommendations; openFromSidebar(Route.Settings) },
                onBrowser = { openFromSidebar(Route.Browser) },
                onTeach = { app.teach.prefill(""); openFromSidebar(Route.Teach) },
                onCalls = { openFromSidebar(Route.Calls) },
                // The two rows in the settings are on the same page; returning to them returns to the sidebar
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

    // The call host is outside the navigation: the call page is a page in the page stack. Leave it and continue calls (service maintenance), and you can return at any time
    VoiceCallHost(voiceCall, voiceCallSignal + localVoiceCall, showPage = { nav.bringToTop(Route.VoiceCall) }, hidePage = { nav.leave(Route.VoiceCall) }, onGoConfigure = { gate ->
        // What standard calls lack is the listening and speaking model, the "call mode"; Live calls lack credentials; go to the voice settings on the phone page
        nav.push(if (gate == com.wangzan101.ultronpro.voicecall.ui.VoiceCallGateStage.NeedListenSpeak) Route.CallMode else Route.Calls)
    })

    // Backup and restoration complete: The process still contains the same service provider, conversations, and projects as before import, while the data on the disk has already been restored.
    // Cover it at the top, leaving only "Close ULTRON-PRO": without clicking it, you won't reach any pages, and whatever you write won't fall on the newly restored files.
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

/** ULTRON-PRO top-level pages that can be opened by its own tools; Only give these pages, no permissions to the /root/developer subpage. */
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
