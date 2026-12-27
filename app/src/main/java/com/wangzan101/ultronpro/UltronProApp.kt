package com.wangzan101.ultronpro

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceEngines
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.sandbox.AndroidSandbox
import com.wangzan101.ultronpro.cap.sandbox.RuntimePreparer
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.SandboxOwner
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.cap.sandbox.SkillsSync
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceKey
import com.wangzan101.ultronpro.cap.web.SiteRegistry
import com.wangzan101.ultronpro.cap.web.WebOwner
import com.wangzan101.ultronpro.cap.web.cdp.WebDevtools
import com.wangzan101.ultronpro.capsule.AppForeground
import com.wangzan101.ultronpro.capsule.CapsuleController
import com.wangzan101.ultronpro.chat.ConversationDeleter
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.ProjectDeleter
import com.wangzan101.ultronpro.chat.ProjectEnvStore
import com.wangzan101.ultronpro.chat.ProjectStore
import com.wangzan101.ultronpro.chat.SharedDraftStore
import com.wangzan101.ultronpro.chat.WorkspaceResolver
import com.wangzan101.ultronpro.chat.chatViewModel
import com.wangzan101.ultronpro.frontdesk.DeskRegistry
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.run.Outbox
import com.wangzan101.ultronpro.core.run.RunStore
import com.wangzan101.ultronpro.core.model.usage.UsageLedger
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.ResourceTexts
import com.wangzan101.ultronpro.i18n.UiText
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.record.DetailedTraces
import com.wangzan101.ultronpro.record.RunRecordStore
import com.wangzan101.ultronpro.knowledge.FileRouteStore
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.proactiveTarget
import com.wangzan101.ultronpro.settings.proactiveTargeted
import com.wangzan101.ultronpro.task.FileChildRunStore
import com.wangzan101.ultronpro.task.FileOutboxStore
import com.wangzan101.ultronpro.task.FileRunStateStore
import com.wangzan101.ultronpro.task.LocalChannel
import com.wangzan101.ultronpro.task.RemoteTaskHub
import com.wangzan101.ultronpro.task.ResourceScheduler
import com.wangzan101.ultronpro.task.RunRecovery
import com.wangzan101.ultronpro.task.TaskCenterState
import com.wangzan101.ultronpro.task.TaskEnvironment
import com.wangzan101.ultronpro.task.TaskRecovery
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.task.TriggerOutcomes
import com.wangzan101.ultronpro.task.TriggerRuntime
import com.wangzan101.ultronpro.teach.TeachRuntime
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * App container: All services shared in the process are created here and handed to the Android portal (interface, service, broadcast, provider) through their respective Owner interfaces.
 * The rest of the code is obtained through the construction parameters. The helper process (HelperMain, ShellService) does not have this object and does not use any services here.
 */
class UltronProApp : Application(), WebOwner, SandboxOwner, TaskEnvironment.Owner, PhoneServices.Owner,
    MemoryRuntime.Owner, ProviderStore.Owner, FileRouteStore.Owner, TaskRecovery.Owner,
    com.wangzan101.ultronpro.settings.VoiceSettings.Owner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Scope that outlives the page: the finishing touches that still need to be run after the page is destroyed (such as call transfer and writeback) are placed here. */
    val appScope: CoroutineScope get() = scope

    /** Phone-capable services: built-in assistant, shared shell connection, pairing, "go to settings" prompt. */
    override val phone: PhoneServices by lazy { PhoneServices(this) }

    /** DevTools session entry for web page tags: one copy of the entire process; if the connection cannot be made, the built-in assistant can be used to connect on behalf of the user. */
    override val webDevtools: WebDevtools by lazy { WebDevtools(phone.hub::openDevtoolsSocket) }

    /** The upper limit of the total number of tags shared by the tag pools of each task. */
    val resources = ResourceScheduler()
    val detailedTraces by lazy { DetailedTraces(this) }

    /** Running record (`files/runs/`): A copy of the entire process. The running collection and directory size cache are recorded in it. */
    val runRecords: RunRecordStore by lazy { RunRecordStore(this) }

    val remoteTasks by lazy { RemoteTaskHub(this) }


    /** Call function: The settings page is responsible for switches and credentials; CallRuntime is the host of local status and real-time voice, and AndroidPhoneCallPort is the tool entrance to the model. */
    private val callRuntime = lazy { com.wangzan101.ultronpro.calls.CallRuntime(this) }
    val calls by callRuntime
    internal val runningCalls get() = if (callRuntime.isInitialized()) calls else null
    val callPort by lazy { com.wangzan101.ultronpro.calls.AndroidPhoneCallPort(calls) }

    /** App-side implementation of mobile phone data tools (text messages, call logs, contacts, calendar, health, settings...). */
    val phoneData by lazy {
        val phone = com.wangzan101.ultronpro.cap.phone.PhoneServices.of(this)
        com.wangzan101.ultronpro.cap.phonedata.AndroidPhoneData(this, { phone.shellManager.commandRunner }, { phone.hub.shell.value })
    }

    /** Web console reads conversations and running tasks; it is read-only and does not participate in task execution. */
    val remoteCompanion by lazy {
        com.wangzan101.ultronpro.chat.RemoteConversationReader(conversations) { taskState.runs.value }
    }

    /** WeChat channel: One copy of the entire process of credentials, monitoring and channel adapter; tasks are still executed by TaskService. */
    val wechat by lazy {
        com.wangzan101.ultronpro.wechat.WechatRuntime(this,
            com.wangzan101.ultronpro.wechat.WechatStore(java.io.File(filesDir, "wechat"),
                com.wangzan101.ultronpro.settings.KeystoreKeyCipher("ultronpro-wechat-account")))
    }

    /** Telegram Bot channel: encrypted token, long-polling monitor, and Channel adapter. */
    val telegram by lazy {
        com.wangzan101.ultronpro.telegram.TelegramRuntime(this,
            com.wangzan101.ultronpro.telegram.TelegramStore(java.io.File(filesDir, "telegram"),
                com.wangzan101.ultronpro.settings.KeystoreKeyCipher("ultronpro-telegram-account")))
    }

    /** Discord channel: Bot Token, Gateway listener and channel adapter; tasks are still performed by TaskService. */
    val discord by lazy { com.wangzan101.ultronpro.discord.DiscordRuntime(this) }

    /** Slack channel: Bot/App Token, Socket Mode listening and channel adapter; tasks are still executed by TaskService. */
    val slack by lazy { com.wangzan101.ultronpro.slack.SlackRuntime(this) }

    /**
     * Remote channel registration form: Go here to find a channel by ID, ask if it can be unlocked, pull up when starting, and stop when closing.
     * Add a line here for the new channel (plus one line each for the settings page entry, the service in the list, and the encrypted file in the backup list).
     */
    val channels by lazy {
        com.wangzan101.ultronpro.channel.RemoteChannels(listOf(
            com.wangzan101.ultronpro.channel.RemoteChannel(com.wangzan101.ultronpro.wechat.WechatChannel.ID) { wechat },
            com.wangzan101.ultronpro.channel.RemoteChannel(com.wangzan101.ultronpro.telegram.TelegramChannel.ID) { telegram },
            com.wangzan101.ultronpro.channel.RemoteChannel(com.wangzan101.ultronpro.discord.DiscordChannel.ID) { discord },
            com.wangzan101.ultronpro.channel.RemoteChannel(com.wangzan101.ultronpro.slack.SlackChannel.ID) { slack },
        ))
    }

    /** Locally authorized home screen wake/unlock; computer connection and unattended scheduled tasks share the same deterministic process. */
    val deviceAccess by lazy { com.wangzan101.ultronpro.device.AndroidDeviceAccess(this) { phone.hub.shell.value } }

    /**
     * Computer connection (MCP): switch, access token (encrypted and stored like the service provider's Key), monitoring. The LAN type is turned off by default;
     * The USB is opened by the computer via adb until it is shut down this time (the boot number is the same as what `settings get global boot_count` reads in the shell).
     */
    val mcp by lazy {
        val settingsDir = java.io.File(filesDir, "settings")
        val settings = com.wangzan101.ultronpro.settings.McpSettings(settingsDir, com.wangzan101.ultronpro.settings.KeystoreKeyCipher("ultronpro-mcp-token"),
            migrateTaskOwner = { remoteTasks.migrateOwner(it, com.wangzan101.ultronpro.core.remote.RemoteOwnership.NETWORK) })
        val history = com.wangzan101.ultronpro.task.PhoneHistory(conversations, runRecords, detailedTraces.store,
            live = { remoteTasks.list(100) })
        com.wangzan101.ultronpro.mcp.McpRuntime(this, settings,
            com.wangzan101.ultronpro.settings.McpUsbSettings(settingsDir,
                bootId = { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.BOOT_COUNT) ?: "null" },
                infoFile = { getExternalFilesDir(null)?.let { java.io.File(it, com.wangzan101.ultronpro.core.mcp.McpUsb.INFO_FILE) } },
                migrateTaskOwner = { remoteTasks.migrateOwner(it, com.wangzan101.ultronpro.core.remote.RemoteOwnership.USB) }),
            remoteTasks, deviceAccess,
            com.wangzan101.ultronpro.settings.RelaySettings(settingsDir, com.wangzan101.ultronpro.settings.KeystoreKeyCipher("ultronpro-remote-relay")),
            history, callPort, remoteCompanion,
            com.wangzan101.ultronpro.settings.RelayOAuthStore(settingsDir, com.wangzan101.ultronpro.settings.KeystoreKeyCipher("ultronpro-remote-oauth")))
    }
    val childRuns by lazy { FileChildRunStore(java.io.File(filesDir, "children-v3.json")) }
    /** Ask / autonomous (default autonomous); the "autonomous mode" in the mobile phone operation "when doing things" has been changed by [approvalControl]. */
    val approvals: com.wangzan101.ultronpro.settings.ApprovalStore by lazy { com.wangzan101.ultronpro.settings.ApprovalStore(java.io.File(filesDir, "approvals.json")) }
    /** Global inquiry/autonomy and each task’s own share. */
    val approvalControl: com.wangzan101.ultronpro.settings.ApprovalControl by lazy { com.wangzan101.ultronpro.settings.ApprovalControl(approvals) }

    /** External MCP server settings (separate from the "Connect to Computer" inbound settings). */
    val mcpServers by lazy {
        com.wangzan101.ultronpro.settings.McpServerStore(
            java.io.File(filesDir, "settings"),
            com.wangzan101.ultronpro.settings.KeystoreKeyCipher("ultronpro-mcp-servers"),
            stdio = com.wangzan101.ultronpro.core.cap.mcp.McpStdioLauncher { workspace, argv, environment ->
                val process = AndroidSandbox(this, SandboxState.get(this)).openProcess(workspace, argv, null, environment)
                object : com.wangzan101.ultronpro.core.cap.mcp.McpStdioProcess {
                    override val stdin get() = process.stdin
                    override val stdout get() = process.stdout
                    override val stderr get() = process.stderr
                    override fun close() = process.close()
                }
            },
            catalog = com.wangzan101.ultronpro.settings.McpCatalogAssets.load(this),
            packageProvisioner = com.wangzan101.ultronpro.mcp.McpPackageManager(AndroidSandbox(this, SandboxState.get(this))),
        )
    }
    /** Installed plug-ins: zip installation, start-stop and read-only skills; a fixed snapshot of the skill directory is given at the beginning of the task. */
    val plugins by lazy {
        com.wangzan101.ultronpro.plugin.PluginRegistry(filesDir, scope,
            log = { msg, e -> UltronProLog.w("UltronProPlugin", msg, e) })
    }

    /** Personality: Named custom prompt word layer, exists in the settings directory; not encrypted, does not contain a key. */
    val personas by lazy { com.wangzan101.ultronpro.settings.PersonaStore(java.io.File(filesDir, "settings")) }
    override val tabBudget get() = resources.tabBudget

    /** The page that stays in the background and continues to run after the task is completed; when it is closed, write down the reason in the round of the source dialogue ("Background web page has been closed" is displayed below the round of the dialogue page). */
    override val pageKeeper: com.wangzan101.ultronpro.cap.web.PageKeeper by lazy {
        com.wangzan101.ultronpro.cap.web.PageKeeper(this, tabBudget).also { k ->
            k.onClosed = { p, reason ->
                p.runId?.let { runId ->
                    scope.launch(Dispatchers.IO) {
                        runCatching { conversations.updateTurn(p.conversationId, runId) { it.copy(keptPageClosed = reason.wire) } }
                            .onFailure { UltronProLog.w("UltronProApp", "could not note the kept page closing", it) }
                    }
                }
            }
        }
    }

    /** Memory, personal skills, switch and outcome card prompts. */
    override val memory: MemoryRuntime by lazy { MemoryRuntime(this) }

    /** Native token usage ledger: Every call of each model created through model configuration is recorded here. */
    val usage: UsageLedger by lazy { UsageLedger(java.io.File(filesDir, "usage-v1.json")) }

    /** Model configuration and Key; the built models are all set with measurement and recorded as [usage]. */
    override val providers: ProviderStore by lazy {
        ProviderStore.create(this, usage, "ULTRON-PRO/${BuildConfig.VERSION_NAME}",
            proactiveUsage = usage::proactiveTokensToday,
            proactiveCalls = usage::proactiveCallsToday,
            externalConfigReferences = {
                conversations.referencedModelConfigIds() +
                    com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.referencedThinkConfigIds(this)
            },
        ).also { store ->
            voiceSettings.reconcileTtsChoice(store)
            scope.launch(Dispatchers.Main.immediate) {
                store.providers.collect { voiceSettings.reconcileTtsChoice(store) }
            }
        }
    }

    /** Speech-to-text selection: There is one copy of the entire process, and the input box can be seen immediately after changing the setting page (the two instances cannot see each other's set). */
    val speech: com.wangzan101.ultronpro.voice.SpeechSettings by lazy { com.wangzan101.ultronpro.voice.SpeechSettings.get(this) }

    /** The voice input entrance, input box and floating capsule are shared. */
    val voice: com.wangzan101.ultronpro.voice.VoiceInput by lazy { com.wangzan101.ultronpro.voice.VoiceInput(this, speech, providers) }

    /** Log in with ChatGPT: run in the scope of the App, and open the foreground service to support the process during this period (see [com.wangzan101.ultronpro.settings.ChatGptSignIns]). */
    val chatGptSignIn by lazy {
        com.wangzan101.ultronpro.settings.ChatGptSignIns(scope,
            keepAlive = { com.wangzan101.ultronpro.settings.ChatGptSignInService.start(this) },
            log = { msg, e -> UltronProLog.w("UltronProChatGpt", msg, e) })
    }

    /** Experience route. */
    override val routes: FileRouteStore by lazy { FileRouteStore.create(this) }

    /** Recovery of system changes left after abnormal exit; running tasks are registered here. */
    override val taskRecovery: TaskRecovery by lazy { TaskRecovery(this, phone.sharedShell) }

    /** Running ledger and delivery ledger: one copy for the entire process, shared by the task service and recovery at startup (the same file cannot have two instances). */
    val runStore: RunStore by lazy { FileRunStateStore(java.io.File(filesDir, "runs-v3.json")) }
    // When delivering ledger trimming, keep receipts for unfinished operations that need to be checked (see RunRecovery.receiptsToKeep)
    val outbox: Outbox by lazy {
        Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"), kept = { RunRecovery.receiptsToKeep(runStore.all()) }))
    }

    /** The persistent queue for the next task in the same conversation: the user's explicitly queued and guided fallbacks are all here, and the task service is shared with the interface. */
    val followUpQueue: com.wangzan101.ultronpro.task.FollowUpQueue by lazy {
        com.wangzan101.ultronpro.task.FollowUpQueue(
            com.wangzan101.ultronpro.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    /** The aftermath of an unfinished operation (standard interruption, supplementary delivery, notification): only do it once in the process, and call it both when the App starts and when the task service starts. */
    val runRecovery: RunRecovery by lazy {
        val app = this
        val local = LocalChannel { _, delivery ->
            TaskService.ensureChannels(app)
            TaskService.notifyDelivery(app, delivery, TaskService.nextResultId())
        }
        val labels = com.wangzan101.ultronpro.ui.ToolLabels()
        RunRecovery(runStore, outbox, { id -> if (id == LocalChannel.ID) local else channels.channelFor(id) }, object : TriggerOutcomes {
            override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
            override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
            override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
        }, conversations, scope, records = runRecords.reader(), label = labels::label,
            appLabel = { com.wangzan101.ultronpro.task.ConfirmationNotifier.appLabel(app, it) },
            languageTag = { com.wangzan101.ultronpro.i18n.AppLanguage.resolved(app).tag },
            // The "Need You" notification sent when a task in the previous process is waiting for the user: the task is no longer available and will be removed altogether.
            clearStaleNotices = { TaskService.clearStaleAttention(app) })
    }

    /** Site registration form (logged-in websites, etc.): shared by the settings page and tag pool. */
    override val webSites: SiteRegistry by lazy { SiteRegistry(java.io.File(filesDir, "web")) }

    /** `files/sandbox/`'s tree lock: installation, reset, commands, downloads, attachments are all written in its permission. */
    override val sandboxTree = SandboxTree()

    /** The task is to get the model source, evaluation hook, and screen screen switch from the App. */
    override val tasks = TaskEnvironment()

    /** Sandbox status: The installation service is updated, and the settings page is the same as what the Agent sees. */
    override val sandboxState: SandboxState by lazy { SandboxState(this) }

    /** Conversation record: one copy of the entire process, shared buttons for task services, chat interface, and result cards. */
    val conversations: ConversationStore by lazy { ConversationStore(this) }

    /**
     * Requests for instructions that have not yet been answered on the phone: The question is written into the corresponding session, and the owner responds in the session or in the notification, whichever comes first counts.
     * The write session is placed on a separate IO line, and questions and answers are placed sequentially.
     */
    val ownerQuestions: com.wangzan101.ultronpro.calls.OwnerQuestions by lazy {
        val io = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
        com.wangzan101.ultronpro.calls.OwnerQuestions(
            write = { id, turn -> scope.launch(io) { runCatching { conversations.append(id, turn) } } },
            askedLine = { question, notified ->
                tr(R.string.calls_owner_ask_line, question) + if (notified) "" else "\n" + tr(R.string.calls_owner_ask_notify_off)
            },
            answeredLine = { tr(R.string.calls_owner_ask_answered) },
            withdrawnLine = { tr(R.string.calls_owner_ask_withdrawn) },
        )
    }

    /** Project definition: one copy of the entire process. */
    val projects: ProjectStore by lazy { ProjectStore(this) }

    /** Project-level environment variables (encrypted): All commands run in the project workspace are included. */
    val projectEnv: ProjectEnvStore by lazy {
        ProjectEnvStore(
            java.io.File(filesDir, ProjectEnvStore.DIRECTORY),
            com.wangzan101.ultronpro.settings.KeystoreKeyCipher(ProjectEnvStore.KEY_ALIAS),
        )
    }

    /** The environment variables that come with the sandbox workspace [wire] are: the project workspace is for the project, but not the dialog's own workspace. */
    fun workspaceEnv(wire: String): Map<String, String> =
        (WorkspaceKey.parse(wire) as? WorkspaceKey.Project)?.let { projectEnv.get(it.id) }.orEmpty()

    /** Parser of conversation numbers into workspaces (does not rely on [chat] to avoid lazy loops). */
    val workspaceResolver: WorkspaceResolver by lazy { WorkspaceResolver(conversations, projects) }

    /** The system shares a copy of an unsent draft and its private attachments. */
    val sharedDrafts: SharedDraftStore by lazy { SharedDraftStore(java.io.File(filesDir, "shared-drafts")) }

    /** The terminal opened by the user (according to the workspace): only enters from the interface, does not hand over any tasks, and does not write running records. */
    val terminals: com.wangzan101.ultronpro.terminal.TerminalHub by lazy {
        com.wangzan101.ultronpro.terminal.TerminalHub(this, conversations, projects)
    }

    /** Delete a project: Stop the current task of its dialog, delete the dialog and project definition in the project, and clear the shared workspace `p-<id>`. */
    val projectDeleter: ProjectDeleter by lazy {
        val app = this
        ProjectDeleter(
            projects, conversations, taskState.activeConversations,
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteProjectWorkspace = { pid -> SandboxDirs(app).deleteWorkspace(WorkspaceKey.Project(pid)) },
            forgetRemoteTasks = { id ->
                if (com.wangzan101.ultronpro.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            onDeleted = { pid, ids ->
                val imports = com.wangzan101.ultronpro.task.DeviceImportStore.get(app)
                imports.removeWorkspace(WorkspaceKey.Project(pid).wire)
                ids.forEach(imports::removeConversation)
                projectEnv.delete(pid)
            },
        )
    }

    private val deskRegistry = lazy { DeskRegistry(this) }

    /** There is a permanent front desk for each conversation: chat pages, voice calls, etc. have the same front desk, its tool executor and background from here. */
    val desks: DeskRegistry by deskRegistry

    /** The front-end round (reply queue, original conversation verification, saving this round): the chat page is shared with the external entrance (other AI), and there is only one reply queue for the same conversation. */
    val deskTurns: com.wangzan101.ultronpro.frontdesk.DeskTurns by lazy {
        val app = this
        com.wangzan101.ultronpro.frontdesk.DeskTurns(
            conversations,
            { id, words -> desks.executor(id, words) },
            { id, first -> com.wangzan101.ultronpro.frontdesk.titleDeskConversation(app, id, first) },
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            kotlinx.coroutines.Dispatchers.IO,
        )
    }

    /**
     * Asking the task service: When running runKey ends with end, is there a front desk that is following this run and will tell the ending (see [DeskRegistry.reportsEnding]);
     * If so, the task will no longer issue "Task Completed" by itself. A front desk has not yet been built, so why not build one for this question?
     */
    val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> deskRegistry.isInitialized() && desks.reportsEnding(runKey, end) }

    /** Delete a conversation (long press on the sidebar): Stop its current task and delete the workspace (the same project conversation retains the shared workspace), and retains the scheduled tasks. */
    val conversationDeleter: ConversationDeleter by lazy {
        val app = this
        ConversationDeleter(
            conversations, taskState.activeConversations,
            forgetRemoteTasks = { id ->
                if (com.wangzan101.ultronpro.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteWorkspace = { id ->
                // There are attachments, screens sent by users, and files written by tasks in the workspace; commands in the sandbox can be accessed here, and are mutually exclusive with commands, imports, and resets.
                SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
            },
            isSharedWorkspace = { id -> workspaceResolver.isShared(id) },
            onDeleted = { id ->
                com.wangzan101.ultronpro.task.DeviceImportStore.get(app).removeConversation(id)
            },
        )
    }

    /** Screens sent by users (stored in the workspace along with their respective conversations). */
    val userScreens: com.wangzan101.ultronpro.chat.UserScreenFiles by lazy { com.wangzan101.ultronpro.chat.UserScreenFiles(this) }

    /** Application access (which apps are disabled): one copy for the entire process, shared by the settings page and each task. */
    val appAccess: com.wangzan101.ultronpro.settings.AppAccessStore by lazy {
        com.wangzan101.ultronpro.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    // To be written in front of [proactive]: the delegate is taken in the order of declaration during construction
    private val proactiveLazy = lazy {
        com.wangzan101.ultronpro.proactive.ProactiveRuntime.create(this,
            { com.wangzan101.ultronpro.proactive.AppGate.of(appAccess.current()) },
            appAccess.state.map { com.wangzan101.ultronpro.proactive.AppGate.of(it) }.distinctUntilChanged(),
            com.wangzan101.ultronpro.proactive.TriageHooks(
            target = { providers.proactiveTarget() }, model = { call -> providers.proactiveTargeted(call) },
            tokensToday = { usage.proactiveTokensToday() }, callsToday = { usage.proactiveCallsToday() },
            usageVersion = { usage.version }, busy = taskState.busy,
        ),
            // When the notification data source of the small application is turned on, the monitoring must always be connected (the active function is turned off, and the screen is locked as well)
            keepBound = { com.wangzan101.ultronpro.miniapp.NoticeFeedListener.keepBound(this) },
        ) { phone.shellManager.commandRunner }
    }

    /** Active capabilities: notification whitelisting, listening and native inbox. */
    val proactive by proactiveLazy

    /** [proactive] Has it been built? The notification listener does not build the notification data source when the active capability is turned off and has not yet been built. */
    val proactiveCreated: Boolean get() = proactiveLazy.isInitialized()

    /** Recommended tasks on the homepage. When the file does not exist yet, the interface will initialize it once with the built-in example of the current language. */
    val recommendedTasks: com.wangzan101.ultronpro.settings.RecommendedTaskStore by lazy {
        com.wangzan101.ultronpro.settings.RecommendedTaskStore(java.io.File(filesDir, com.wangzan101.ultronpro.settings.RecommendedTaskStore.FILE))
    }

    /** The queue and display status of each Run follow the App process, and the same copy will continue to be used when the Service is rebuilt. */
    val taskState: TaskCenterState by lazy {
        TaskCenterState(getSystemService(android.app.ActivityManager::class.java).isLowRamDevice)
    }

    /** ULTRON-PRO's own interface is not visible at the moment. */
    val foreground = AppForeground()

    /** In-process UI request for self-operation (open ULTRON-PRO page/file); task service sends, MainActivity handles. */
    val selfUi = com.wangzan101.ultronpro.self.SelfUi()

    /** Update image: Users can add, delete, and change the order; check for updates and download according to it, and the official GitHub always takes care of it. */
    val updateMirrors: com.wangzan101.ultronpro.about.UpdateMirrorStore by lazy {
        com.wangzan101.ultronpro.about.UpdateMirrorStore(java.io.File(filesDir, com.wangzan101.ultronpro.about.UpdateMirrorStore.FILE))
    }

    /** Check for updates: The new version found follows the process, and the red dots on the sidebar, settings homepage, and about page are the same. */
    val updates: com.wangzan101.ultronpro.about.UpdateChecker by lazy {
        com.wangzan101.ultronpro.about.UpdateChecker(java.io.File(filesDir, "update-v1.json"), BuildConfig.VERSION_NAME,
            mirrorSettings = updateMirrors::snapshot,
            deviceAbis = com.wangzan101.ultronpro.device.DeviceProfiles.identity.abis)
    }

    internal val apkUpdater by lazy {
        com.wangzan101.ultronpro.about.ApkUpdater(this, mirrorSettings = updateMirrors::snapshot)
    }
    internal val automaticUpdates by lazy { com.wangzan101.ultronpro.about.AutomaticUpdates(this, apkUpdater) }

    /** Suspended capsules that float on top of other apps. */
    val capsule: CapsuleController by lazy { CapsuleController(this, taskState, foreground, resources.takeoverQueue) }

    /** ULTRON-PRO's own reading player: one for the whole process, "reading" in chat and testing on the settings page are shared. */
    val voicePlayer by lazy { com.wangzan101.ultronpro.voice.VoicePlayer(this) }
    override val voiceSettings by lazy {
        com.wangzan101.ultronpro.settings.VoiceSettings(getSharedPreferences(FeatureFlags.PREFS, MODE_PRIVATE))
    }

    /** The chat page displays audio, video, reading and video covers locally. */
    val chatMedia by lazy { com.wangzan101.ultronpro.media.ChatMedia(this) }

    /** Manual demonstration. It is built in onCreate; accessibility events before that are not collected. */
    lateinit var teach: TeachRuntime
        private set
    val teachReady: Boolean get() = ::teach.isInitialized

    /** The status of the dialog page depends on the process: when the interface is closed and reopened, the steps of the running task are still there. See [chatViewModel] for assembly. */
    val chat: ChatViewModel by lazy { chatViewModel(this) }

    /**
     * When the system memory is tight, release the local recognition model (several hundred MB) and load it again next time it is used. The interface has just retreated to the background (UI_HIDDEN) which is not stressful:
     * The voice input in the floating capsule is still working.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnDeviceEngines.shared.release()
            com.wangzan101.ultronpro.cap.phone.a11y.PhoneOcr.arabicScript?.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Cold start measurement: the time taken for each step on the main thread, and the diagnostic information will be recorded after each step (see StartupTimer)
        val t = com.wangzan101.ultronpro.diag.StartupTimer()
        // Install it first: subsequent startup errors are also recorded; by the way, make a note of the last exit (ANR, native crash, low memory) recorded by the system, and count whether there are consecutive crashes.
        t.step("log init") { UltronProLog.init(filesDir) }
        t.step("crash guard") { com.wangzan101.ultronpro.diag.CrashGuard.install(this) }
        // All images sent to the model will be converted to JPEG: whichever path does not transmit the encoder will use this one (see ModelImage.installed)
        com.wangzan101.ultronpro.core.screen.vision.ModelImage.installed = com.wangzan101.ultronpro.media.BitmapImageOps
        com.wangzan101.ultronpro.cap.phone.a11y.PhoneOcr.arabicScript = com.wangzan101.ultronpro.cap.phone.a11y.ArabicScriptOcr(this)
        // The ring log is posted regularly (if there is no new one, it will not be written)
        scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(LOG_FLUSH_MS)
                UltronProLog.flush()
            }
        }
        // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
        t.step("legacy voice migration") { runCatching { migrateLegacyVoice() } }
        // The previously encrypted and stored non-secret data (workflow, memory, personal settings...) are rewritten into clear text at one time and taken away with the system backup when you change the phone; these must be read and written before they are stored.
        t.step("plain data migration") { runCatching { com.wangzan101.ultronpro.backup.PlainData.migrate(this) } }
        // Clean up the things left by the last process and organize them all at once: they run in the background separately, and the failure of one does not affect the others (see StartupChores for the list)
        runStartupChores(scope, startupChores())
        // Text outside the interface (notifications, services, floating capsules) is taken according to the App language.
        t.step("app language") { AppLanguage.applyDefaultLocale(this) }
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        // The task failure and stop reasons of core are obtained by the failure code and the copywriting in the current language is obtained.
        com.wangzan101.ultronpro.core.agent.FailureTexts.localized = { com.wangzan101.ultronpro.task.failureText(it) }
        com.wangzan101.ultronpro.i18n.ClockFormat.uses24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        t.step("teach recover") {
            teach = TeachRuntime(this, taskState)
            teach.recover()
        }
        registerActivityLifecycleCallbacks(foreground)
        val flags = t.step("feature flags") { FeatureFlags.get(this) }
        // Settings › Network proxy: ULTRON-PRO own connection is followed from the first request; the account password of the SOCKS proxy is given by the authenticator of the whole process.
        t.step("net proxy") {
            com.wangzan101.ultronpro.settings.NetProxyStore.get(this)
            com.wangzan101.ultronpro.core.net.NetProxy.shared.installSocksAuth()
        }
        // Built-in browser: Set up WebView only after setting up a proxy (read settings need to be decrypted and put in the background; if no proxy is set up, WebView will not be loaded for this)
        scope.launch(Dispatchers.IO) { runCatching { com.wangzan101.ultronpro.cap.web.WebProxy.apply(this@UltronProApp) } }
        // The device file requires getprop to read the system properties: read it in the background first, press the microphone (to identify the compatible path) and wait until the main thread uses it.
        scope.launch(Dispatchers.IO) { com.wangzan101.ultronpro.device.DeviceProfiles.current }
        t.step("capsule") { capsule.start() }
        // The real implementation of the built-in assistant, and start watching the assistant (after the ULTRON-PRO process starts, the assistant that is still alive will hand over the Binder by itself)
        t.step("shell manager") { phone.shellManager.start() }
        // Supplement several capabilities that are turned on by default as soon as the connection is available
        t.step("phone recovery") { phone.recovery.start() }
        // The built-in assistant will complete the permissions of mobile phone data every time it is connected.
        scope.launch(Dispatchers.IO) {
            com.wangzan101.ultronpro.cap.phonedata.PhoneDataAutoGrant.watch(phone.shellControl.status) { phoneData.grantAll() }
        }
        // Tell the built-in assistant: whether you want to pull ULTRON-PRO up after it is killed (this is required only when the capsule is always displayed or there is a task running)
        t.step("restore wish") {
            com.wangzan101.ultronpro.cap.phone.setup.RestoreWishSync(
                phone.hub, flags.capsuleModeChanges().map { it == com.wangzan101.ultronpro.capsule.CapsuleMode.Always }, taskState.busy, phone.recoverySettings.consent,
                phone.recovery.accessibility,
            ).start()
        }
        // Changes left after the last abnormal exit (the App was muted) are restored here.
        scope.launch { taskRecovery.recover() }
        // The operation that was not completed when the last process was killed: mark it as interrupted now and notify it, and wait until the task is served.
        t.step("run recovery") { runRecovery.recover() }.let { if (it.isNotEmpty()) UltronProLog.w("UltronProTask", "${it.size} runs interrupted by process restart") }
        // The channel that the user has bound and opened resumes monitoring.
        // Continuous crashes in a short period of time: Do not automatically pull up channels and active abilities first (they are often the link that crashes after being pulled up); make up for it when the user opens ULTRON-PRO by hand (see [resumeSkippedAutoStart])
        if (com.wangzan101.ultronpro.diag.CrashGuard.crashLoop) skippedAutoStart = true
        else {
            t.step("channels") { channels.ensureRunning() }
            if (flags.proactive()) t.step("proactive") { proactive.start() }
        }
        // Enable monitoring when the notification data source of the small application is turned on, please bind it to the system (regardless of the active capability)
        scope.launch(Dispatchers.IO) { com.wangzan101.ultronpro.miniapp.NoticeFeedListener.sync(this@UltronProApp) }
        // Check the device time zone first, then set the alarm clock
        scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@UltronProApp); TriggerRuntime.rearm(this@UltronProApp) } }
        // A "Connect via USB" script that runs on the computer; by the way, it clears the USB connection information left behind by the last boot.
        scope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { UltronProLog.w("UltronProMcp", "cannot write USB script", it) } }
        // If the operating environment is not ready (first startup, after ULTRON-PRO upgrade), it will be prepared in the background, not connected to the Internet, and invisible to users.
        t.step("runtime preparer") { RuntimePreparer.ensure(this) }
        // The imported skill files are synchronized into the sandbox together with the packaged scripts.
        SkillsSync.imported = { memory.skills().importedFiles() }
        // When the sandbox is ready (ready at startup, or just installed), check the skill directory: the scripts brought by the App update will be available immediately.
        scope.launch {
            SandboxState.get(this@UltronProApp).status.first { it is SandboxStatus.Ready }
            val state = SandboxState.get(this@UltronProApp)
            runCatching { SkillsSync.sync(SandboxDirs(this@UltronProApp)) { state.status.value is SandboxStatus.Ready } }
        }
        val sinceProcessStart = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        com.wangzan101.ultronpro.diag.StartupReport.last = t.finish(sinceProcessStart).also { android.util.Log.i("UltronProStartup", it.summary()) }
    }

    /** One-time legacy voice migration; builds the read-only snapshot without initializing [calls]. */
    private fun migrateLegacyVoice() {
        val environment = com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(this)
        val source = com.wangzan101.ultronpro.voice.model.LegacyVoiceSnapshotSource {
            val profileStore = com.wangzan101.ultronpro.calls.CallVoiceProfileStore.create(this)
            val activeProfileId = com.wangzan101.ultronpro.calls.CallSettings.create(this).state.value.activeVoiceProfileId
            com.wangzan101.ultronpro.voice.model.LegacyVoiceSnapshot(
                speech = speech.legacySnapshot(),
                tts = voiceSettings.legacySnapshot(),
                realtime = profileStore.legacySnapshot(activeProfileId),
            )
        }
        environment.migrateLegacy(source)
    }

    /** This time when the process was started, it was automatically pulled up due to continuous crashes; the user opened ULTRON-PRO by hand and filled it in with [resumeSkippedAutoStart]. */
    @Volatile private var skippedAutoStart = false

    /** The user opened ULTRON-PRO himself: the automatic pull-up that was skipped due to a crash during startup is now fixed (the channel and computer connection are fixed by the interface itself). */
    fun resumeSkippedAutoStart() {
        if (!skippedAutoStart) return
        skippedAutoStart = false
        val flags = FeatureFlags.get(this)
        if (flags.proactive()) proactive.start()
    }
}

/** How often the circular log is dropped. */
private const val LOG_FLUSH_MS = 5 * 60_000L
