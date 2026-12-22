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
 * Active ability (entrance is on the settings homepage, turned off by default): Read notifications from apps selected by the user, filter them, remove duplicates, and put them into the inbox in the memory.
 * After the user confirms which service provider and which model the notification text is sent to (lightweight, no main model is used): [TriageRunner] press App to select Ignore, Note or
 * It is worth reminding that the results are only in memory; [LearnRunner] summarizes topics, contacts and messages at all levels, and encrypts them locally. Not confirmed or actually used
 * If the service provider and model are different from those confirmed, nothing will be sent.
 *
 * Do not read when the screen is turned off or locked: when you see it is locked, write down the time and ask the system to unbind the monitor; after unlocking, please rebind the system, and when connected, add the message sent after the screen is locked and still in the notification bar.
 * When rebinding is requested but not connected (the system itself is not bound to the listener, the request is invalid for it), let the system register again, see [ListenerReconnect].
 * The lock screen state is seen by [ProactiveLockWatch]: Radio only "should look again" and every time it is read from the system; do anything when it's off, so that the cell phone does not wake up for this function.
 * All processing is done on a serial coroutine, and the system callback just throws things over.
 */
class ProactiveRuntime(
    context: Context,
    private val flags: FeatureFlags,
    val allowed: NoticeAllowStore,
    /** The way the app access is happening at this time (see [AppGate]). */
    private val access: () -> AppGate,
    /** The application access is sent once (collected first to now): after disablement, the collection is removed. */
    private val accessChanges: Flow<AppGate>,
    /** The shell command channel "authorized by an assistant to ULTRON-PRO" is only available when the user has pressed the button and the function is closed without touching the mobile phone capability. */
    private val shellRunner: () -> ShellCommandRunner,
    /** The model, the amount of use and the "job is running" that you are going to use, and the lock is closed without touching. */
    private val triageHooks: TriageHooks,
    /**
     * Elsewhere (the notification data source of the mini application) should be monitored and connected at this moment: when true, the system is not required to unbind (the function is turned off and the screen is locked),
     * Just do not read as usual - do not collect when closed, skip when locked, and collect after unlocking. See [com.wangzan101.ultronpro.miniapp.NoticeFeedListener].
     */
    private val keepBound: () -> Boolean = { false },
) {
    private val app = context.applicationContext
    private val prefs = ProactivePrefs(app.getSharedPreferences(ProactivePrefs.FILE, Context.MODE_PRIVATE))
    // The last App: that chose not to read, but did not write a list, did it first, then did something else
    init { AllowEdits.replay(allowed, prefs) }
    private val mainScreen = MainScreen(app)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val component = ComponentName(app, NoticeListenerService::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val lock = ProactiveLockWatch({ ProactiveLockWatch.Reading(mainScreen.on, keyguard.isKeyguardLocked) }, scope)

    val inbox = NoticeInbox()
    private val dedup: NoticeDedup = NoticeDedup.decode(prefs.dedup)
    /** The status display (navigation broadcast, etc.) that is repeatedly sent by the App will not be accepted after recognition; it is only stored in the memory. */
    private val live = LiveUpdates()
    private val policy = ProactiveLockPolicy(prefs.lastLockedAtMs)

    private val _enabled = MutableStateFlow(false)
    /** Master switch (available and on in this version). Judgment and induction only look at it. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** If it is turned on, the model will be sent to the company selected on the model page (if there is a lightweight model, use the lightweight model) without asking any questions; if it is turned off, nothing will be sent. */
    private fun consentNow(): TriageConsent? = if (_enabled.value) triageHooks.target()?.let(TriageConsent::of) else null
    /** The upper limit of daily tokens for active ability: ULTRON-PRO is determined internally and is not adjusted by the user. */
    val triageLimit: StateFlow<Long> = MutableStateFlow(ProactiveBudget.DEFAULT_DAILY_LIMIT).asStateFlow()
    /** Common to judgment and induction: only one background request for active capabilities is sent at a time. */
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
    /** The "reading of App" is an automatic choice when it is opened, and the user has not changed. */
    val appsAuto: StateFlow<Boolean> = _appsAuto.asStateFlow()
    private val learn = LearnRunner(
        triageHooks,
        on = { _enabled.value },
        consent = ::consentNow,
        budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
        language = ::triageLanguage,
        eligible = { pkg -> BlockedApps.learnEligible(pkg, allowed.current(), access().blocked) },
        slot = requests,
        // Infer sensitive category: health, finance, religion, politics, sexual orientation, partnership
        sensitive = { false },
        store = TopicPoolFile(app.filesDir, PlainData.codec(TopicPoolFile.KEY_ALIAS)),
        // You can always ask for notification in the task: the original text is encrypted and stored on this machine, up to two days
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

    /** Existing notifications in the notification bar (used by phone_data_read kind=notifications); null when the listening service is not connected. */
    fun activeNotifications(): Array<StatusBarNotification>? = service?.let { runCatching { it.activeNotifications }.getOrNull() }
    private val connected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = connected.asStateFlow()

    init {
        // When the active capability is turned off, the notification data source may already have the listener connected, and the runtime was built later (when the active capability is turned on):
        // The wires are connected -- there's no retraces to the wiretaps, the requests for re-absorbeds are done
        NoticeListenerService.current?.let {
            service = it
            connected.value = true
        }
    }

    /** Guards only available when running (function is on): lock screen broadcast and status collection. */
    private var watching: Job? = null
    private var receiver: BroadcastReceiver? = null
    /** The other display group was awake and the main screen was destroyed without SCREEN_OFF: watching the main screen itself as a state change. */
    private var unwatchMain: (() -> Unit)? = null
    /** Please wait for the unconnected one after rebinding (see [reconnectLater]). */
    private var reconnecting: Job? = null

    /** Master switch: The entrance is on the settings homepage, and each version can be seen and turned off. */
    private fun wanted(): Boolean = flags.proactive()

    /** When the function is on, it is called once when the process starts up (UltronProApp is only called when the switch is on). */
    fun start() {
        val on = wanted()
        _enabled.value = on
        if (on) enableComponent()
        if (on) scope.launch { begin() }
    }

    /**
     * After importing the backup, close the ULTRON-PRO time adjustment ([com.wangzan101.ultronpro.UltronProRestart]): stop guarding and ask the system to unbind, the switch and whitelist will not move.
     */
    fun pause() {
        scope.launch {
            end()
            unbind()
        }
    }

    /**
     * The main switch of the settings page: the only entrance to change the switch. When opened, the model selected in the model page will be used (if there is no model configured, it will be opened and collected first, and nothing will be sent).
     * Nothing that has been read will be retained when it is turned off: the original text of the notification and the unfinished processing in the memory will be deleted together with the summarized topics, contacts, and summarization at all levels.
     */
    fun setEnabled(on: Boolean) {
        flags.setProactive(on)
        prefs.clearOldConsent()
        if (on) preselectApps()
        _enabled.value = on
        scope.launch {
            if (on) {
                // I'm not taking any of the backlogs that were in the notice bar before it was opened
                prefs.enabledAtMs = System.currentTimeMillis()
                enableComponent()
                begin()
            } else {
                // Turn off and only ask the system to unbind, not deactivate the component: as soon as the component is deactivated on the real machine (Android 16), the system will take back the right to use notifications.
                // Opens again to re-authorize the user. The untie system does not send a notification; when the process is re-belted, the [onConnected] is untied.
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
     * Have you given ULTRON-PRO notification rights in the system settings? Ask the notification service itself, do not read the `enabled_notification_listeners` setting item:
     * After the usage rights are revoked on the real machine, the old value will still remain in the setting item.
     */
    fun authorized(): Boolean = runCatching {
        app.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
    }.getOrDefault(false)

    private val granting = Mutex()

    /**
     * Users are given back-to-back on the Active Capacity Page Point "Authored by ULTRON-PRO assistants" and confirm: the right to access the message as KK1KT is monitored by an embedded assistant (or a pair of connected connections).
     * It is only triggered by user operations and is not automatically adjusted in the background; the run ends even when the user leaves the page (re-binding is required when the authorization takes effect). It only runs once at the same time (for subsequent queues, if it is authorized when it is your turn, it will be directly counted as a success).
     * After taking effect, follow the unlocking method and please rebind the system without leaving the page. Only the result category and truncated command output are recorded in the log, without notification content.
     */
    suspend fun grantViaHelper(): GrantResult = execScope.async { granting.withLock { grantLocked() } }.await()

    private suspend fun grantLocked(): GrantResult {
        val command = ListenerGrant.command(component.packageName, component.className)
        val r = ListenerGrant.run(
            command,
            // Commanding calls in the channel will block and not respond to cancellation: run in a separate co-ordinate, and wait for time to pass, and not wait for it to return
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

    // ---- Determination ----

    /** Determine the service provider and model that will actually be used; if the model is not configured, it is null. Can only be retrieved from this page when the active ability is on. */
    fun triageTarget(): TriageTarget? = triageHooks.target()

    /**
     * The user checks or unchecks an App on the page: the selected one reads its notifications and also summarizes them. The events it has received when canceling, the original text saved,
     * Delete all sentences based on it in all levels of summarization - do the same when the main switch is off. After the change, the list will no longer be automatically selected.
     *
     * Return to whether the list has been saved. When it is not saved (the storage is full, etc.): the items to be added to the list will not be added, and the saved items will not be moved;
     * The "no read" is valid as well, the deletion is deleted (this is what the user wants, not the document is written), and is reset and completed.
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

    /** When turning on the active ability: the user has never changed the list, and the list is still empty. When entering automatic selection, first select the default SMS App (see [AppAutoPick]). */
    private fun preselectApps() {
        val sms = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(app) }.getOrNull()
        val picked = AppAutoPick.onEnable(prefs.appsEdited, allowed.current(), sms) ?: return
        prefs.appsAuto = true
        _appsAuto.value = true
        picked.forEach { allowed.setAllowed(it, true) }
    }

    /** When the list is still automatically selected: this notification is a message, and its App is added to the list (see [AppAutoPick]). */
    private fun autoPick(sbn: StatusBarNotification, pkg: String) {
        if (!_appsAuto.value || pkg in allowed.current()) return
        if (AppAutoPick.adds(true, pkg, allowed.current(), NoticeMapper.isMessage(sbn))) allowed.setAllowed(pkg, true)
    }

    /**
     * The source used by tasks to read notifications in the past two days (notices_read tool). Active ability is not turned on: null, the tool will not appear. While reading, press the switch at that moment and the selected App to filter again (the user may have changed the settings while the task is running).
     */
    fun noticeSource(): NoticeSource? {
        if (!(_enabled.value && FeatureFlags.get(app).proactive())) return null
        return object : NoticeSource {
            override val zone: java.time.ZoneId get() = java.time.ZoneId.systemDefault()
            override fun appLabel(packageName: String) = com.wangzan101.ultronpro.task.ConfirmationNotifier.appLabel(app, packageName)
            // The one that was too long, the one that was left behind, the mission was turned off when it ran: null, the tool paper couldn't read it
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

    /** The number of tokens and requests used by active capabilities today. */
    fun triageUsage(): Pair<Long, Long> = triageHooks.tokensToday() to triageHooks.callsToday()

    fun usageVersion(): StateFlow<Long> = triageHooks.usageVersion()

    /** The reason is written in the language of the interface. */
    private fun triageLanguage(): String {
        val tag = runCatching { AppLanguage.current(app).tag }.getOrNull()
        val locale = tag?.let(java.util.Locale::forLanguageTag) ?: app.resources.configuration.locales[0]
        return classifierLanguage(locale)
    }

    // ---- Callback transferred from the service ----

    internal fun onConnected(s: NoticeListenerService) = scope.launch {
        service = s
        connected.value = true
        if (watching == null) {
            // The function is closed or not guarded: no reading, please untie the system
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
        // The user processed the article: the next number of the same key is from the top instead of counting as "the same one is re-emerging" (see [LiveUpdates.ended])
        live.ended(key)
    }

    // ---- Internal ----

    private fun begin() {
        if (watching != null) return
        val r = object : BroadcastReceiver() {
            // The radio is on the main line: it's on the serials, and it's not on the same page as the question, the [readLocked]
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
            // Only the values that were different from the ones that were used last time: changes that occurred before the guards started to guard, and before they were collected, would not be missed
            launch { lock.locked.collect { locked ->
                if (locked == handled) return@collect
                handled = locked
                run(if (locked) policy.locked(System.currentTimeMillis(), connected.value) else policy.unlocked(connected.value))
            } }
            // Canceled the ticking App. It's taken away all the records
            launch {
                allowed.state.collect { set ->
                    inbox.removePackages { it in set }
                    // Cancel the ticked Apps that are issuing and cancel the award (as in "Application Access" disabled)
                    triage.dropApps { it in set }
                    learn.poke()
                }
            }
            // App, which was banned in the Application Access, has been collected, pending determination, removed from the list, and the request in the process is cancelled
            launch { accessChanges.collect { gate -> BlockedApps.accessChanged(gate, inbox, triage, learn) } }
            // Finds that he only runs while in custody; the lock screen status and guard are the same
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
     * Please re-bind and check again later: it is still not connected. It is probably because the system itself has not connected (see [ListenerReconnect]), and the request is invalid for it.
     * Instead, first unbind by component name and then rebind. Please rebind it only once each time; if not, wait until the next time you unlock or open ULTRON-PRO.
     */
    private fun reconnectLater() {
        reconnecting?.cancel()
        reconnecting = scope.launch {
            delay(ListenerReconnect.WAIT_MS)
            val step = ListenerReconnect.next(watching != null, readLocked(), connected.value, authorized(), Build.VERSION.SDK_INT)
            // The second condition is the same as the [ListenerReconnect.next]. Write it again just so that the version of the translation period can be seen
            if (step != ListenerReconnect.Step.Reregister || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@launch
            runCatching {
                NotificationListenerService.requestUnbind(component)
                NotificationListenerService.requestRebind(component)
            }.onSuccess { Log.i(TAG, "listener not bound after rebind, asked the system to register it again") }
                .onFailure { Log.i(TAG, "re-register refused: ${it.javaClass.simpleName}") }
        }
    }

    /**
     * After the unbinding request is sent, the system will no longer send callbacks. The disconnected callback may arrive late: the request is considered disconnected when it is sent.
     * The government has been able to do this without the lock being untied for "still connected" in the meantime.
     * The other place is wired without being untied: the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, and the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, and the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, and the next, the next, the next, the next, the next, the next, the next, the next, and the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the next, the..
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
        // The wiretapping was not connected, the notice bar was not read: it was not completed, and it was still due
        val s = service ?: return
        val active = s.activeOrNull() ?: return Unit.also { Log.i(TAG, "catch-up read failed, still owed") }
        // The notice board reads: First, we cross-reference the box -- the wires were untied, disposed of, withdrawn, the timeout notice was not reciprocated,
        // If they are not correct, they will remain in the inbox and on the reminder number. If you click on it, it will be written as a reminder that has long since disappeared.
        // Use all the keys in the notice bar (not just those Apps we read); not "do" or "write off" to remove them, without taking them all together
        try {
            val dropped = inbox.retainKeys(active.mapNotNullTo(HashSet()) { it.key })
            if (dropped > 0) Log.i(TAG, "catch-up dropped $dropped records no longer in the shade")
            val records = active.mapNotNull { sbn -> gatedRecord(sbn) }
            // The locking time is a few seconds ahead: the queuing before the untie, the backs of the system are filled with the repetitions
            CatchUp.select(records, prefs.enabledAtMs, policy.lockedAtMs - CATCH_UP_SLACK_MS).forEach(::admit)
        } finally {
            // The debt is "read the notice bar": read it out and go back. Any mistakes at the time of receipt do not keep it owing. (Every notice is retried and each time it is stuck on the same note)
            policy.caughtUp()
        }
    }

    /** [sbn] arrives when the screen is not locked (the caller has already seen the lock screen status). */
    private fun ingest(sbn: StatusBarNotification) {
        try {
            val r = gatedRecord(sbn) ?: return
            // Real time notice also keeps "not before open" (system occasionally re-transmits old notice)
            if (r.postedAtMs > prefs.enabledAtMs) admit(r)
        } finally {
            // The last supplementary collection was not read as it is still owed: take advantage of the notification coming now and the monitoring is connected, try again (receive the one just received first; delete the duplicates and block them again)
            if (policy.catchUpOwed) run(policy.retry(locked = false, connected = connected.value))
        }
    }

    /** The package name level is before reading the notification content: if it is not in the whitelist (or it is ULTRON-PRO itself, or it is disabled by application access), even the content will not be read. */
    private fun gatedRecord(sbn: StatusBarNotification): NoticeRecord? {
        val pkg = sbn.packageName ?: return null
        autoPick(sbn, pkg)
        if (!BlockedApps.readable(pkg, allowed.current(), access())) return null
        return NoticeMapper.read(sbn)?.copy(importance = service?.importanceOf(sbn.key))?.toRecord()
    }

    private fun admit(raw: NoticeRecord) {
        inbox.noteReceived()
        // After cleaning, you use App to untangle the conversation, the person who speaks, the sentence
        val r = NoticeShapes.apply(NoticeFilter.sanitize(raw))
        if (!BlockedApps.admits(r, allowed.current(), access())) return
        // The status displays that were reissued over and over by App (navigation broadcast, etc.) were not collected; the ones it had just collected were removed from the front when it was recognized (see [LiveUpdates])
        when (live.observe(r)) {
            LiveUpdates.Verdict.Normal -> {}
            LiveUpdates.Verdict.Live -> return
            LiveUpdates.Verdict.BecameLive -> {
                // Just remember which App, don't say anything, don't remember what it was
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
        // Summarize the messages that you saw just this time (notification of session styles) and not just the text of the notice
        learn.capture(r, admitted.newMessages)
    }

    /**
     * The listening component of the list is defaulted (persons who have not used this feature, ULTRON-PRO is not in the system 'notification right' list); it is activated when the first access is made, and the system is not used
     * No longer deactivate later (deactivation will allow the system to take back usage rights, see [setEnabled]). Shared [ListenerComponent] with the notification data source of the applet.
     */
    private fun enableComponent() = ListenerComponent.enable(app)

    // ---- Worth reminding (see [NoticeHints]): only in memory, only the number is given on the capsule; when clicked, it is written as a message of ULTRON-PRO in the conversation (see [NoticeTalks]) ----

    private val hintBoard = NoticeHints()
    /** The number of items deemed worthy of reminder, still in the inbox, and the number of items that have not been read yet. */
    val hints: StateFlow<NoticeHints.State> = hintBoard.state

    private val talks = NoticeTalks(com.wangzan101.ultronpro.chat.ConversationStore.shared(app), prefs)

    /**
     * Users have pointed out the alarm (numbers on floating windows, or line on the Active Power page): Write in a message from ULTRON-PRO that has not yet been read, and put it in today's reminder dialogue
     * Set as the current conversation, these items are marked as seen (see [NoticeTalks.open]). Returns the id of that conversation; if there is no one that can be opened, it will be null if it cannot be written. Do not tune the model.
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

    /** App is read from the system by package name (no words in the notice); time is only a few points written on the day. */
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
        // Inboxes, findings, total switches changed once; time is running out
        scope.launch {
            combine(inbox.state, triage.state, _enabled) { box, t, on -> Triple(box.records, t.marks, on) }
                .collect { (records, marks, on) -> hintBoard.sync(records, marks, on) }
        }
    }

    companion object {
        /** The maximum length of time the task should wait when reading notifications (reading files and decrypting are in the coroutine of the active capability). */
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
 * Let the model write reasons in the language of the interface: Chinese is divided into writing systems, consistent with the resource directory (values-zh / values-b+zh+Hant);
 * When the writing system is not specified, Taiwan, Hong Kong, and Macau will use Traditional Chinese. Other languages ​​do not look at the region (for example, en-HK is still English).
 */
internal fun classifierLanguage(locale: java.util.Locale): String = when {
    locale.language == "zh" && (locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))) ->
        "Traditional Chinese"
    locale.language == "zh" -> "Simplified Chinese"
    else -> locale.getDisplayLanguage(java.util.Locale.ENGLISH)
}
