package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import android.util.Log
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import com.wangzan101.ultronpro.core.proactive.CatchUp
import com.wangzan101.ultronpro.device.MainScreen
import com.wangzan101.ultronpro.core.proactive.GrantResult
import com.wangzan101.ultronpro.core.proactive.ListenerGrant
import com.wangzan101.ultronpro.core.proactive.LiveUpdates
import com.wangzan101.ultronpro.core.proactive.NoticeDedup
import com.wangzan101.ultronpro.core.proactive.NoticeFilter
import com.wangzan101.ultronpro.core.proactive.NoticeHints
import com.wangzan101.ultronpro.core.proactive.NoticeInbox
import com.wangzan101.ultronpro.core.proactive.NoticeRecord
import com.wangzan101.ultronpro.core.proactive.NoticeShapes
import com.wangzan101.ultronpro.core.proactive.NoticeView
import com.wangzan101.ultronpro.core.proactive.NoticeSource
import com.wangzan101.ultronpro.core.proactive.NoticeTalk
import com.wangzan101.ultronpro.core.proactive.TriageConsent
import com.wangzan101.ultronpro.core.proactive.TriageTarget
import com.wangzan101.ultronpro.core.device.shell.ShellCommandRunner
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.backup.PlainData
import com.wangzan101.ultronpro.settings.KeystoreKeyCipher
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Proactive capability (accessed on the settings homepage, turned off by default): reads notifications from apps selected by the user, filters and removes deduplications, and then stores them in the inbox.
 * After confirming which service provider and model (lightweight, no main model) the notification text was sent to: [TriageRunner] Classified by app as ignored, recorded, or noted
 * It's worth reminding that the result is only in memory; [LearnRunner] Summarize topics, contacts, and messages at various levels, and encrypt them locally. Things that have not been confirmed or actually need to be used
 * If the service provider and model differ from the confirmed ones, nothing will be issued.
 *
 * Do not read when screen is off or locked: If you see the screen locked, record the time and ask the system to unbind and listen; After unlocking, please rebind the system, and when connecting, make sure to reconnect the messages sent after the lock screen and still in the notification bar.
 * If you request rebinding but fail to connect (the system itself did not bind the listener, that request is invalid for it), have the system register again, see [ListenerReconnect].
 * Lock screen status is viewed by [ProactiveLockWatch]: the broadcast only treats it as "needs to be looked again," and the status is read from the system each time; When the screen is off, I do something irregularly to prevent the phone from waking up because of this feature.
 * All processing is done on a single serial coroutine; system callbacks simply toss things aside.
 */
class ProactiveRuntime(
    context: Context,
    private val flags: FeatureFlags,
    val allowed: NoticeAllowStore,
    /** "App Access" looks like at this moment (see [AppGate]). */
    private val access: () -> AppGate,
    /** If "App Access" changes, send it once (first give the current one when collecting): after disabling it, remove any already collected items. */
    private val accessChanges: Flow<AppGate>,
    /** Shell command channels "authorized by ULTRON-PRO assistant"; It only takes the phone when the user presses a button, and does not touch the phone when the function is off. */
    private val shellRunner: () -> ShellCommandRunner,
    /** Determine which model to use, how much to use, and what "tasks are running"; Judgment is not touched when locked. */
    private val triageHooks: TriageHooks,
    /**
     * Elsewhere, (the notification data source for the mini app) needs to listen and connect: when it's true, the system doesn't need to unbind it here (when the function is off or the screen is locked, it would normally be unbind),
     * Just don't read as usual—don't take it when it's locked, skip it when it's locked, and make up after unlocking. See [com.wangzan101.ultronpro.miniapp.NoticeFeedListener].
     */
    private val keepBound: () -> Boolean = { false },
) {
    private val app = context.applicationContext
    private val prefs = ProactivePrefs(app.getSharedPreferences(ProactivePrefs.FILE, Context.MODE_PRIVATE))
    // Last time, I chose the app 'Don't Read' and the list file wasn't written properly: follow the instructions first, then do something else (there's no step below to read the list before that).
    init { AllowEdits.replay(allowed, prefs) }
    private val mainScreen = MainScreen(app)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val component = ComponentName(app, NoticeListenerService::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val lock = ProactiveLockWatch({ ProactiveLockWatch.Reading(mainScreen.on, keyguard.isKeyguardLocked) }, scope)

    val inbox = NoticeInbox()
    private val dedup: NoticeDedup = NoticeDedup.decode(prefs.dedup)
    /** If the app repeatedly reposts status shows (like navigation or broadcast), it will be recognized and not accepted; Only in memory. */
    private val live = LiveUpdates()
    private val policy = ProactiveLockPolicy(prefs.lastLockedAtMs)

    private val _enabled = MutableStateFlow(false)
    /** Main switch (available and enabled in this version). Judgment and induction are all based solely on it. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Open and send to the model you selected on the model page (use lightweight models if available), without asking questions; Locked up and not posting anything. */
    private fun consentNow(): TriageConsent? = if (_enabled.value) triageHooks.target()?.let(TriageConsent::of) else null
    /** Daily token cap for active capability: set internally by ULTRON-PRO, not adjusted by users. */
    val triageLimit: StateFlow<Long> = MutableStateFlow(ProactiveBudget.DEFAULT_DAILY_LIMIT).asStateFlow()
    /** Judgment and induction are shared: only one backend request for active capabilities is sent at a time. */
    private val requests = RequestSlot()
    private val triage = TriageRunner(
        inbox, triageHooks,
        on = { _enabled.value },
        consent = ::consentNow,
        budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
        language = ::triageLanguage,
        log = { Log.i(TAG, it) },
        slot = requests,
    )
    val triageState = triage.state

    private val _appsAuto = MutableStateFlow(prefs.appsAuto)
    /** "Read these apps" is automatically selected when opened, and users haven't changed it yet. */
    val appsAuto: StateFlow<Boolean> = _appsAuto.asStateFlow()
    private val learn = LearnRunner(
        triageHooks,
        on = { _enabled.value },
        consent = ::consentNow,
        budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
        language = ::triageLanguage,
        eligible = { pkg -> BlockedApps.learnEligible(pkg, allowed.current(), access().blocked) },
        slot = requests,
        // Do not make sensitive inferences: do not include health, finances, religion, politics, sexual orientation, or partnerships
        sensitive = { false },
        store = TopicPoolFile(app.filesDir, PlainData.codec(TopicPoolFile.KEY_ALIAS)),
        // You can always ask for notifications in the task: original text encrypted on the machine, up to two days
        digest = { true },
        journalStore = NoticeJournalFile(app.filesDir, KeystoreKeyCipher(NoticeJournalFile.KEY_ALIAS)),
        digestStore = DigestFile(app.filesDir, PlainData.codec(DigestFile.KEY_ALIAS)),
        appLabel = { com.wangzan101.ultronpro.task.ConfirmationNotifier.appLabel(app, it) },
        contactStore = ContactPoolFile(app.filesDir, PlainData.codec(ContactPoolFile.KEY_ALIAS)),
        purges = prefs,
        log = { Log.i(TAG, it) },
    )
    val learnState = learn.state
    val learnContactsView = learn.contactsView

    @Volatile private var service: NoticeListenerService? = null

    /** Existing notifications in the notification bar (phone_data_read kind=notifications); Null when the listening service is not connected. */
    fun activeNotifications(): Array<StatusBarNotification>? = service?.let { runCatching { it.activeNotifications }.getOrNull() }
    private val connected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = connected.asStateFlow()

    init {
        // When the active capability is off, the notification data source may have already been connected to the listener; the runtime is only created later (when the active capability is enabled):
        // Accept the connected ones faithfully—for the already bound eavesdroppers, do nothing to rebind requests, and there will be no more calls from the company
        NoticeListenerService.current?.let {
            service = it
            connected.value = true
        }
    }

    /** Guarding only when running (with functions enabled): lock screen broadcasting and status collection. */
    private var watching: Job? = null
    private var receiver: BroadcastReceiver? = null
    /** Other display groups have the home screen turned off when awake. SCREEN_OFF: Check the home screen's own status to make up for it. */
    private var unwatchMain: (() -> Unit)? = null
    /** Please re-bind and wait to see the missing connection (see [reconnectLater]). */
    private var reconnecting: Job? = null

    /** Main switch: The entry point is on the settings homepage; each version can be viewed and turned off. */
    private fun wanted(): Boolean = flags.proactive()

    /** Adjust once when the function is enabled and the process starts (UltronProApp only adjusts when the switch is on). */
    fun start() {
        val on = wanted()
        _enabled.value = on
        if (on) enableComponent()
        if (on) scope.launch { begin() }
    }

    /**
     * After importing backups, close ULTRON-PRO time adjustment ([com.wangzan101.ultronpro.UltronProRestart]): Stop guarding and request system unbinding; do not touch the switch or whitelist.
     */
    fun pause() {
        scope.launch {
            end()
            unbind()
        }
    }

    /**
     * Main switch on the settings page: the only entry point for changing the switch. Open it and use the model you selected from the model page (if you don't have a model, just open it and don't send anything).
     * When closing, you don't keep anything you read: delete the original notification text, unfinished items in memory, and the summarized topics, contacts, and summaries at all levels.
     */
    fun setEnabled(on: Boolean) {
        flags.setProactive(on)
        prefs.clearOldConsent()
        if (on) preselectApps()
        _enabled.value = on
        scope.launch {
            if (on) {
                // Not a single item that was already in the notification bar before opening it will be accepted
                prefs.enabledAtMs = System.currentTimeMillis()
                enableComponent()
                begin()
            } else {
                // Disable it only to unbind the system, without disabling the component: On the real device (Android 16), once a component is disabled, the system revokes notification usage rights.
                // Then you have to re-authorize the user. After unbinding, the system will no longer send notifications; When a process restarts and the system rebinds it, it unbinds again in [onConnected].
                end()
                unbind()
                inbox.clear()
                triage.clear()
                learn.clear()
                learn.clearAll()
                dedup.clear()
                live.clear()
                prefs.clearDedup()
            }
        }
    }

    /**
     * Whether ULTRON-PRO is notified of usage rights in the system settings. Ask the notification service itself, do not read the `enabled_notification_listeners` setting item:
     * After the actual device's usage rights were revoked, the settings still retained the old values.
     */
    fun authorized(): Boolean = runCatching {
        app.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
    }.getOrDefault(false)

    private val granting = Mutex()

    /**
     * On the Proactive Capabilities page, click "Authorized by ULTRON-PRO Assistant" and confirm post-adjustment: via the built-in assistant (or a paired connection), the listener is granted notification usage rights as a shell.
     * Triggered only by user operation, not automatically adjusted in the background; The user leaves the page and also completes it (the authorization takes effect and needs to be re-bound). Only one time at the same time (later queues count as success if authorization is granted when it is their turn).
     * After taking effect, please rebind the system as unlocked; do not leave the page. The log only records the result category and truncated command output, with no notification content.
     */
    suspend fun grantViaHelper(): GrantResult = execScope.async { granting.withLock { grantLocked() } }.await()

    private suspend fun grantLocked(): GrantResult {
        val command = ListenerGrant.command(component.packageName, component.className)
        val r = ListenerGrant.run(
            command,
            // Calls in the command channel will get blocked or unresponsive and canceled: if you put them in a separate coroutine, if they time out, you just abandon waiting and don't have to wait for them to return
            exec = { cmd -> execScope.async { shellRunner().exec(cmd) }.await() },
            authorized = ::authorized,
            ensureEnabled = ::enableComponent,
            onGranted = { scope.launch { if (watching != null && !connected.value) run(listOf(ProactiveLockPolicy.Action.Rebind)) } },
        )
        when (r) {
            is GrantResult.Refused -> Log.i(TAG, "helper grant refused: ${r.output}")
            else -> Log.i(TAG, "helper grant: ${r.javaClass.simpleName}")
        }
        return r
    }

    private val execScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---- Judgment ----

    /** Determine the service providers and models actually used; Unmatched model is null. Only retrieved from this page when active abilities are active. */
    fun triageTarget(): TriageTarget? = triageHooks.target()

    /**
     * Users check or uncheck an app on the page: the selected notifications read from it are also summarized from it. Events it has already received at the time of cancellation, original text saved,
     * In all levels of summaries, sentences that were based on it are removed together—the main switch is still done when it is off. After the changes, the list will no longer be automatically selected.
     *
     * Return to the list and save it. If you haven't saved it (like when it's full), don't add items you want to add to the list, and don't touch anything stored there;
     * "Do not read" still works; delete what needs to be deleted (this is what the user requested; if you don't check the file, it might not be completed), and note it down and redo it after restarting. The page prompts you to try again.
     */
    fun setAppReading(packageName: String, read: Boolean): Boolean {
        prefs.appsEdited = true
        prefs.appsAuto = false
        _appsAuto.value = false
        val saved = AllowEdits.set(allowed, prefs, packageName, read)
        if (!saved && read) return false
        scope.launch { if (!read) learn.forgetApps(setOf(packageName)) else learn.poke() }
        return saved
    }

    /** When proactive capabilities are enabled: the user has never changed the list and the list is still empty. When entering auto-selection, first select the default SMS app (see [AppAutoPick]). */
    private fun preselectApps() {
        val sms = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(app) }.getOrNull()
        val picked = AppAutoPick.onEnable(prefs.appsEdited, allowed.current(), sms) ?: return
        prefs.appsAuto = true
        _appsAuto.value = true
        picked.forEach { allowed.setAllowed(it, true) }
    }

    /** When the list is still auto-selected: this notification is a message, so add its app to the list (see [AppAutoPick]). */
    private fun autoPick(sbn: StatusBarNotification, pkg: String) {
        if (!_appsAuto.value || pkg in allowed.current()) return
        if (AppAutoPick.adds(true, pkg, allowed.current(), NoticeMapper.isMessage(sbn))) allowed.setAllowed(pkg, true)
    }

    /**
     * Task read the source used for notifications in the past two days (notices_read tool). If active ability is off: null, the tool will not appear. When reading, press the switch at that moment and filter the selected app once (the user may have changed settings while the task was running).
     */
    fun noticeSource(): NoticeSource? {
        if (!(_enabled.value && FeatureFlags.get(app).proactive())) return null
        return object : NoticeSource {
            override val zone: java.time.ZoneId get() = java.time.ZoneId.systemDefault()
            override fun appLabel(packageName: String) = com.wangzan101.ultronpro.task.ConfirmationNotifier.appLabel(app, packageName)
            // Waiting too long, the saved copy can't be read, the task is closed while running: null, utility report can't read (not "received nothing").
            override suspend fun read(fromMs: Long, toMs: Long): NoticeView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.notices(fromMs, toMs) }.await()
                }
            override suspend fun digests(level: com.wangzan101.ultronpro.core.proactive.DigestLevel): com.wangzan101.ultronpro.core.proactive.DigestsView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.digests(level) }.await()
                }
        }
    }

    fun retryTriage() {
        scope.launch { triage.retryFailed() }
    }

    /** Active capability The number of tokens and requests used today. */
    fun triageUsage(): Pair<Long, Long> = triageHooks.tokensToday() to triageHooks.callsToday()

    fun usageVersion(): StateFlow<Long> = triageHooks.usageVersion()

    /** Reason written in interface language. */
    private fun triageLanguage(): String {
        val tag = runCatching { AppLanguage.current(app).tag }.getOrNull()
        val locale = tag?.let(java.util.Locale::forLanguageTag) ?: app.resources.configuration.locales[0]
        return classifierLanguage(locale)
    }

    // ---- Service Forwarding Callback ----

    internal fun onConnected(s: NoticeListenerService) = scope.launch {
        service = s
        connected.value = true
        if (watching == null) {
            // Function turned off, or not on guard: Do not read, please unbind the system
            unbind()
            return@launch
        }
        run(policy.connected(readLocked(), System.currentTimeMillis()))
    }

    internal fun onDisconnected(s: NoticeListenerService) = scope.launch {
        if (service === s) {
            service = null
            connected.value = false
        }
    }

    internal fun onPosted(sbn: StatusBarNotification) = scope.launch {
        if (watching == null) return@launch
        if (readLocked()) {
            run(policy.ignoredWhileLocked(sbn.postTime, connected.value))
            return@launch
        }
        ingest(sbn)
    }

    internal fun onSeen(key: String, reason: Int) = scope.launch {
        hintBoard.dismissed(key)
        inbox.remove(key)
        learn.removed(key, reason)
        // If the user discards this item: the next entry of the same key is counted as a restart, not counted as "same entry reposting" (see [LiveUpdates.ended]).
        live.ended(key)
    }

    // ---- Internal ----

    private fun begin() {
        if (watching != null) return
        val r = object : BroadcastReceiver() {
            // Broadcast occurs on the main thread: read from the serial coroutine, and polling [readLocked] is not concurrent
            override fun onReceive(context: Context, intent: Intent) {
                scope.launch { lock.refresh() }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(r, filter)
        }
        receiver = r
        unwatchMain = mainScreen.watch { scope.launch { lock.refresh() } }
        lock.start()
        var handled = lock.locked.value
        run(policy.start(handled, connected.value))
        watching = scope.launch {
            // Only handle values different from last time: changes after guarding starts and before collection are not missed
            launch { lock.locked.collect { locked ->
                if (locked == handled) return@collect
                handled = locked
                run(if (locked) policy.locked(System.currentTimeMillis(), connected.value) else policy.unlocked(connected.value))
            } }
            // Uncheck the app and remove all records it has received
            launch {
                allowed.state.collect { set ->
                    inbox.removePackages { it in set }
                    // The unchecked app that is currently being sent will also be unchecked (just like when disabled in "App Access").
                    triage.dropApps { it in set }
                    learn.poke()
                }
            }
            // For apps disabled in "App Access," remove all records it has received, those pending judgment, and those pending summary, and cancel the requested requests
            launch { accessChanges.collect { gate -> BlockedApps.accessChanged(gate, inbox, triage, learn) } }
            // Judged to run only during the custody period; The lock screen status and the guards use the same document
            launch { triage.watch(lock.locked) { readLocked() } }
            launch { learn.watch(lock.locked) { readLocked() } }
        }
    }

    private fun end() {
        reconnecting?.cancel()
        reconnecting = null
        watching?.cancel()
        watching = null
        lock.stop()
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
        unwatchMain?.invoke()
        unwatchMain = null
    }

    private fun readLocked(): Boolean {
        lock.refresh()
        return lock.locked.value
    }

    private fun run(actions: List<ProactiveLockPolicy.Action>) {
        for (a in actions) when (a) {
            is ProactiveLockPolicy.Action.PersistLockedAt -> prefs.lastLockedAtMs = a.atMs
            ProactiveLockPolicy.Action.Unbind -> unbind()
            ProactiveLockPolicy.Action.Rebind -> {
                runCatching { NotificationListenerService.requestRebind(component) }
                    .onFailure { Log.i(TAG, "rebind refused: ${it.javaClass.simpleName}") }
                reconnectLater()
            }
            ProactiveLockPolicy.Action.CatchUp -> catchUp()
        }
    }

    /**
     * Please rebind and then check later: still not connected, most likely the system itself failed to bind it (see [ListenerReconnect]), that request is invalid for it,
     * Instead, first unbind by component name, then rebind. Each time you request a re-binding, only this one is replaced; If that doesn't work, wait until the next time to unlock or open ULTRON-PRO.
     */
    private fun reconnectLater() {
        reconnecting?.cancel()
        reconnecting = scope.launch {
            delay(ListenerReconnect.WAIT_MS)
            val step = ListenerReconnect.next(watching != null, readLocked(), connected.value, authorized(), Build.VERSION.SDK_INT)
            // The second condition is the same as in [ListenerReconnect.next], written again here just to make the compile-time version check visible
            if (step != ListenerReconnect.Step.Reregister || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@launch
            runCatching {
                NotificationListenerService.requestUnbind(component)
                NotificationListenerService.requestRebind(component)
            }.onSuccess { Log.i(TAG, "listener not bound after rebind, asked the system to register it again") }
                .onFailure { Log.i(TAG, "re-register refused: ${it.javaClass.simpleName}") }
        }
    }

    /**
     * After the unbinding request is sent, the system no longer sends callbacks; disconnected callbacks may arrive late: once the request is sent, it is considered disconnected.
     * Otherwise, during this period, unlocking might be treated as 'still connected' and not rebind.
     * If you want to monitor and connect ([keepBound]) elsewhere, do not unbind: still connected, [connected] keep it as is, and press "still connected" to unlock and directly collect it.
     */
    private fun unbind() {
        if (runCatching(keepBound).getOrDefault(false)) return
        val s = service ?: return
        if (s.unbindQuietly()) {
            service = null
            connected.value = false
        }
    }

    private fun catchUp() {
        // Monitoring not connected, notification bar not read: This time no compensation, still owed (try again next time unlocking, connecting, or new notifications)
        val s = service ?: return
        val active = s.activeOrNull() ?: return Unit.also { Log.i(TAG, "catch-up read failed, still owed") }
        // The notification bar read: first check with the inbox—the lock screen monitoring is unbound; notifications that were handled, withdrawn, or timed out have no callbacks.
        // If not, they stay in the inbox and on the reminder number, and when you click it, it turns into a reminder that has long been gone.
        // Use all the keys in the notification bar to answer (not just the apps we read); Items removed this way do not count as "clicking" or "crossing out" by the user, and are not counted as generalization
        try {
            val dropped = inbox.retainKeys(active.mapNotNullTo(HashSet()) { it.key })
            if (dropped > 0) Log.i(TAG, "catch-up dropped $dropped records no longer in the shade")
            val records = active.mapNotNull { sbn -> gatedRecord(sbn) }
            // Lock screen time a few seconds forward: callbacks that were queued before unbinding or dropped by the system can be compensated for, and duplicates are blocked by deduplicate play
            CatchUp.select(records, prefs.enabledAtMs, policy.lockedAtMs - CATCH_UP_SLACK_MS).forEach(::admit)
        } finally {
            // What I owe is "reading the notice board once": once you read it, it's repaid as payment. When collecting a message, if you make a mistake, don't let it keep owing (retry every notification, always stuck on the same one)
            policy.caughtUp()
        }
    }

    /** [sbn] is when the screen is not locked (the caller has already seen the lock screen status). */
    private fun ingest(sbn: StatusBarNotification) {
        try {
            val r = gatedRecord(sbn) ?: return
            // Real-time notifications are also kept at "no receipt before opening" (the system occasionally resends old notifications)
            if (r.postedAtMs > prefs.enabledAtMs) admit(r)
        } finally {
            // Last time the supplementary collection was not pronounced as 'still owed': while there is a notification and monitoring is continuous, try again (first accept the newly received item; Duplicates are blocked by deduplication)
            if (policy.catchUpOwed) run(policy.retry(locked = false, connected = connected.value))
        }
    }

    /** The package name threshold is read before reading the notification content: if not on the whitelist (or by ULTRON-PRO itself or disabled by app access), the content is not read. */
    private fun gatedRecord(sbn: StatusBarNotification): NoticeRecord? {
        val pkg = sbn.packageName ?: return null
        autoPick(sbn, pkg)
        if (!BlockedApps.readable(pkg, allowed.current(), access())) return null
        return NoticeMapper.read(sbn)?.copy(importance = service?.importanceOf(sbn.key))?.toRecord()
    }

    private fun admit(raw: NoticeRecord) {
        inbox.noteReceived()
        // After cleaning, follow the app's instructions to separate the conversation, the speaker, and the sentence (QQ, WeChat; See [NoticeShapes]), and the rest are all pre-assembled
        val r = NoticeShapes.apply(NoticeFilter.sanitize(raw))
        if (!BlockedApps.admits(r, allowed.current(), access())) return
        // Status displays repeatedly reposted by the app (such as navigation reports) are not accepted; When it first recognizes, the first few stripes it collected are also removed (see [LiveUpdates])
        when (live.observe(r)) {
            LiveUpdates.Verdict.Normal -> {}
            LiveUpdates.Verdict.Live -> return
            LiveUpdates.Verdict.BecameLive -> {
                // Only remember which app it is, whether it makes a sound, and not the content
                Log.i(TAG, "status display, not taken: ${r.packageName} silent=${r.silent}")
                hintBoard.withdraw(r.key)
                inbox.remove(r.key)
                learn.dropLive(r.key, r.packageName, r.postedAtMs - LiveUpdates.WINDOW_MS)
                return
            }
        }
        val admitted = dedup.admit(r) ?: return
        prefs.dedup = dedup.encode()
        inbox.add(r)
        // Summarizing the few messages I just saw this time (conversation-style notifications), not just the body of the notice
        learn.capture(r, admitted.newMessages)
    }

    /**
     * The monitoring component in the list is disabled by default (for those who haven't used this feature, ULTRON-PRO is not listed in the system's "Notification Usage Rights"); Enable the feature the first time it is enabled,
     * Afterwards, it is not disabled (deactivation revokes the system's usage rights, see [setEnabled]). Shared with the notification data source of the mini-app [ListenerComponent].
     */
    private fun enableComponent() = ListenerComponent.enable(app)

    // ---- Reminder (see [NoticeHints]): Only in memory, only the number of capsules is given; When clicked, it is written as a message from ULTRON-PRO in the conversation (see [NoticeTalks]) ----

    private val hintBoard = NoticeHints()
    /** A few messages worth reminding you of are still in your inbox, and a few haven't been seen yet. */
    val hints: StateFlow<NoticeHints.State> = hintBoard.state

    private val talks = NoticeTalks(com.wangzan101.ultronpro.chat.ConversationStore.shared(app), prefs)

    /**
     * The user clicks on the reminder (the number in the floating window, or the line on the proactive ability page): writes a few messages they haven't seen yet as a ULTRON-PRO message and puts them into today's reminder conversation,
     * Set to the current conversation, and mark these as viewed (see [NoticeTalks.open]). Returns the ID of that conversation; No openable or unwritten, null. Untuned model.
     */
    suspend fun openHintTalk(): String? {
        val now = System.currentTimeMillis()
        return try {
            talks.open(hintBoard, now) { fresh ->
                NoticeTalk.compose(fresh.map { talkItem(it, now) }, talkCopy())?.let {
                    NoticeTalks.Draft(
                        it.text, tr(R.string.notice_talk_title, DateUtils.formatDateTime(app, now, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR)),
                        shown = it.shown,
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            UltronProLog.w(TAG, "could not open the notice talk: ${e.javaClass.simpleName}")
            null
        }
    }

    /** App names are read by the system based on the package name (no need for the words in notifications); The time is only recorded as the exact time of the day. */
    private fun talkItem(h: com.wangzan101.ultronpro.core.proactive.NoticeHint, now: Long) = NoticeTalk.Item(
        app = com.wangzan101.ultronpro.task.ConfirmationNotifier.appLabel(app, h.packageName),
        time = DateUtils.formatSameDayTime(h.postedAtMs, now, java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).toString(),
        title = h.title, text = h.text, reason = h.reason,
    )

    private fun talkCopy() = NoticeTalk.Copy(
        intro = { tr(R.string.notice_talk_intro, it) },
        reason = { tr(R.string.notice_hint_reason, it) },
        more = { tr(R.string.notice_talk_more, it) },
        outro = tr(R.string.notice_talk_outro),
    )

    init {
        // Inbox, Judgment Result, and Main Switch only check once when they change; No time is counted
        scope.launch {
            combine(inbox.state, triage.state, _enabled) { box, t, on -> Triple(box.records, t.marks, on) }
                .collect { (records, marks, on) -> hintBoard.sync(records, marks, on) }
        }
    }

    companion object {
        /** How long can you wait for a task to read a notification (reading files and decrypting are on the active ability coroutine)? */
        private const val NOTICES_WAIT_MS = 5_000L

        private const val TAG = "UltronProProactive"
        private const val CATCH_UP_SLACK_MS = 5_000L

        fun create(
            context: Context, access: () -> AppGate, accessChanges: Flow<AppGate>, triage: TriageHooks,
            keepBound: () -> Boolean,
            shellRunner: () -> ShellCommandRunner,
        ) = ProactiveRuntime(
            context, FeatureFlags.get(context),
            NoticeAllowStore(File(context.applicationContext.filesDir, "proactive-allow.json")), access, accessChanges, shellRunner, triage,
            keepBound,
        )
    }
}

/**
 * Let the model write the reasoning in the interface language: Chinese is divided by text system, consistent with the resource directory (values-zh / values-b+zh+Hant);
 * When no written script system was written, Taiwan, Hong Kong, and Macau followed traditional characters. Other languages do not depend on region (e.g., en-HK is still English).
 */
internal fun classifierLanguage(locale: java.util.Locale): String = when {
    locale.language == "zh" && (locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))) ->
        "Traditional Chinese"
    locale.language == "zh" -> "Simplified Chinese"
    else -> locale.getDisplayLanguage(java.util.Locale.ENGLISH)
}
