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

    /** Scope that outlives the page: the endings that still need to be run after the page is destroyed (such as call transfer and writeback) are placed here. */
    val appScope: CoroutineScope get() = scope

    /** Mobile phone capacity services: built-in assistants, shared shell connections, pairing, "go set" tips. */
    override val phone: PhoneServices by lazy { PhoneServices(this) }

    /** DevTools session entry for web page tags: one copy of the entire process; if the connection fails, the built-in assistant will connect on behalf of you. */
    override val webDevtools: WebDevtools by lazy { WebDevtools(phone.hub::openDevtoolsSocket) }

    /** The upper limit of the total number of tags shared by the tag pool of each task. */
    val resources = ResourceScheduler()
    val detailedTraces by lazy { DetailedTraces(this) }

    /** Running record (`files/runs/`): A copy of the entire process, the running collection and directory size cache are recorded in it. */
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

    /** Web console reads conversations and running tasks; read-only, does not participate in task execution. */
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
     *Remote channel registration form: Go here to find a channel by ID, ask if it can be unlocked, pull up when starting, and stop when closing.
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

    /** Native authorized home screen wake/unlock; computer connection and unattended scheduled tasks share the same deterministic process. */
    val deviceAccess by lazy { com.wangzan101.ultronpro.device.AndroidDeviceAccess(this) { phone.hub.shell.value } }

    /**
     * Computer connection (MCP): Switch, access to tokens (encrypted as Key for service providers), and listening. The local area network is closed by default;
     * USB is opened by the computer via adb, until this time it is shut down (the boot number is the same as what is read in `settings get global boot_count` in the shell).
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
    /** Ask for / autonomy (default autonomy); the "autonomy mode" in mobile phone operations "doing business" has been modified by [approvalControl]. */
    val approvals: com.wangzan101.ultronpro.settings.ApprovalStore by lazy { com.wangzan101.ultronpro.settings.ApprovalStore(java.io.File(filesDir, "approvals.json")) }
    /** Global inquiry / autonomy and each task’s own share. */
    val approvalControl: com.wangzan101.ultronpro.settings.ApprovalControl by lazy { com.wangzan101.ultronpro.settings.ApprovalControl(approvals) }

    /** External MCP server settings (separate from the "K2KT connecting computer" settings). */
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
    /** Installed plug-ins: zip installation, start, stop and read-only skills; give a fixed snapshot of the skill directory when the task starts. */
    val plugins by lazy {
        com.wangzan101.ultronpro.plugin.PluginRegistry(filesDir, scope,
            log = { msg, e -> UltronProLog.w("UltronProPlugin", msg, e) })
    }

    /** Personality: Named custom prompt word layer, exists in the settings directory; not encrypted, does not contain a key. */
    val personas by lazy { com.wangzan101.ultronpro.settings.PersonaStore(java.io.File(filesDir, "settings")) }
    override val tabBudget get() = resources.tabBudget

    /** The page that remains behind the mission and then runs; the reason is recorded at the time of the closure in the round of the source dialogue (the "backstage page is closed" is shown below the dialogue page). */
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

    /** Memory, personal skills, switch and result card prompts. */
    override val memory: MemoryRuntime by lazy { MemoryRuntime(this) }

    /** The local token usage ledger: every call of each model created through model configuration is recorded here. */
    val usage: UsageLedger by lazy { UsageLedger(java.io.File(filesDir, "usage-v1.json")) }

    /** Model configuration and Key; the built models are all measured and recorded in [usage]. */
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

    /** The choice of the voice-to-speech text: the whole process is one, the settings page is changed to the input box and can be seen immediately (two examples do not see each other ' s set). */
    val speech: com.wangzan101.ultronpro.voice.SpeechSettings by lazy { com.wangzan101.ultronpro.voice.SpeechSettings.get(this) }

    /** The entrance to voice input is shared between the input box and the floating capsule. */
    val voice: com.wangzan101.ultronpro.voice.VoiceInput by lazy { com.wangzan101.ultronpro.voice.VoiceInput(this, speech, providers) }

    /** Use ChatGPT to log in: run in the scope of the App, during which the foreground service is enabled to support the process (see [com.wangzan101.ultronpro.settings.ChatGptSignIns]). */
    val chatGptSignIn by lazy {
        com.wangzan101.ultronpro.settings.ChatGptSignIns(scope,
            keepAlive = { com.wangzan101.ultronpro.settings.ChatGptSignInService.start(this) },
            log = { msg, e -> UltronProLog.w("UltronProChatGpt", msg, e) })
    }

    /** Experience route. */
    override val routes: FileRouteStore by lazy { FileRouteStore.create(this) }

    /** Recovery of system changes left after abnormal exit; running tasks are registered here. */
    override val taskRecovery: TaskRecovery by lazy { TaskRecovery(this, phone.sharedShell) }

    /** Running ledger and delivery ledger: one copy for the entire process, shared by task service and recovery at startup (the same file cannot have two instances). */
    val runStore: RunStore by lazy { FileRunStateStore(java.io.File(filesDir, "runs-v3.json")) }
    // Keep the uncompleted back check on the account book cut
    val outbox: Outbox by lazy {
        Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"), kept = { RunRecovery.receiptsToKeep(runStore.all()) }))
    }

    /** The next line of dialogue with the next task is a constant queue: the user is clearly queuing and directing fallback here, the task service is shared with the interface. */
    val followUpQueue: com.wangzan101.ultronpro.task.FollowUpQueue by lazy {
        com.wangzan101.ultronpro.task.FollowUpQueue(
            com.wangzan101.ultronpro.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    /** The aftermath of the unfinished operation (standard interruption, supplementary delivery, notification): only do it once in the process, and it will be called when the App starts and the task service starts. */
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
            // The user 'needs you' notification from the last process: the job is no longer in place, and the job is withdrawn
            clearStaleNotices = { TaskService.clearStaleAttention(app) })
    }

    /** Site registration form (logged-in websites, etc.): Shared by the settings page and tag pool. */
    override val webSites: SiteRegistry by lazy { SiteRegistry(java.io.File(filesDir, "web")) }

    /** The tree lock of `files/sandbox/`: installation, reset, commands, downloads, and attachments are all written in its permissions. */
    override val sandboxTree = SandboxTree()

    /** The model source, evaluation hook, and screen screen switch obtained by the task from the App. */
    override val tasks = TaskEnvironment()

    /** Sandbox status: The installation service is updated, and the settings page is the same as what the Agent sees. */
    override val sandboxState: SandboxState by lazy { SandboxState(this) }

    /** Conversation record: one copy of the entire process, shared buttons for task service, chat interface, and result card. */
    val conversations: ConversationStore by lazy { ConversationStore(this) }

    /**
     * Requests that have not been answered on the phone: The question is written into the corresponding session, and the owner responds in the session or in the notification, whichever comes first counts.
     * The writing session is placed on a separate IO line, and questions and answers are placed sequentially.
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

    /** Sandbox Workspace [wire]-carried environment variable: Project Workspace to project, no dialogue of its own workspace. */
    fun workspaceEnv(wire: String): Map<String, String> =
        (WorkspaceKey.parse(wire) as? WorkspaceKey.Project)?.let { projectEnv.get(it.id) }.orEmpty()

    /** Parser of conversation numbers into workspaces (does not rely on [chat] to avoid lazy loops). */
    val workspaceResolver: WorkspaceResolver by lazy { WorkspaceResolver(conversations, projects) }

    /** The system shares a copy of an unsent draft and its private attachment. */
    val sharedDrafts: SharedDraftStore by lazy { SharedDraftStore(java.io.File(filesDir, "shared-drafts")) }

    /** The terminal opened by the user (according to the workspace): only enters from the interface, does not hand over any tasks, and does not write running records. */
    val terminals: com.wangzan101.ultronpro.terminal.TerminalHub by lazy {
        com.wangzan101.ultronpro.terminal.TerminalHub(this, conversations, projects)
    }

    /** Delete project: Stop the current task of its dialog, delete the dialog and project definition in the project, and clear the shared workspace `p-<id>`. */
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

    /** Each conversation has a permanent front desk: the chat page, voice call and other entrances take the same front desk, its tool executor and background from here. */
    val desks: DeskRegistry by deskRegistry

    /** One round at the front desk (reply queue, original conversation verification, saving this round): the chat page is shared with the external entrance (other AI), and there is only one reply queue for the same conversation. */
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
     * Asking the task service: When running runKey and ending with end, is there a front desk that is following this run and will tell the ending (see [DeskRegistry.reportsEnding]);
     * If it is, the mission will not be "worked." One of the front desks is not built out of time.
     */
    val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> deskRegistry.isInitialized() && desks.reportsEnding(runKey, end) }

    /** Delete conversation (long press on the sidebar): Stop its current task and delete the workspace (the same project conversation retains the shared workspace), and retains the scheduled task. */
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
                // The attachments, screens sent by users, job-writing files in the workspace; the commands in the sandbox are here, and the commands, the import, the replacement are deleted
                SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
            },
            isSharedWorkspace = { id -> workspaceResolver.isShared(id) },
            onDeleted = { id ->
                com.wangzan101.ultronpro.task.DeviceImportStore.get(app).removeConversation(id)
            },
        )
    }

    /** The screen sent by the user (stored in the workspace along with the respective conversation). */
    val userScreens: com.wangzan101.ultronpro.chat.UserScreenFiles by lazy { com.wangzan101.ultronpro.chat.UserScreenFiles(this) }

    /** Application access (which apps are disabled): one copy for the entire process, shared by the settings page and each task. */
    val appAccess: com.wangzan101.ultronpro.settings.AppAccessStore by lazy {
        com.wangzan101.ultronpro.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    // To write in front of [proactive]: commission to take in the order of the declaration when constructed
    private val proactiveLazy = lazy {
        com.wangzan101.ultronpro.proactive.ProactiveRuntime.create(this,
            { com.wangzan101.ultronpro.proactive.AppGate.of(appAccess.current()) },
            appAccess.state.map { com.wangzan101.ultronpro.proactive.AppGate.of(it) }.distinctUntilChanged(),
            com.wangzan101.ultronpro.proactive.TriageHooks(
            target = { providers.proactiveTarget() }, model = { call -> providers.proactiveTargeted(call) },
            tokensToday = { usage.proactiveTokensToday() }, callsToday = { usage.proactiveCallsToday() },
            usageVersion = { usage.version }, busy = taskState.busy,
        ),
            // The wiretapping is always connected when the source of the notification data for small applications is open
            keepBound = { com.wangzan101.ultronpro.miniapp.NoticeFeedListener.keepBound(this) },
        ) { phone.shellManager.commandRunner }
    }

    /** Active capabilities: notification whitelist, listening and local inbox. */
    val proactive by proactiveLazy

    /** [proactive] Has it been built? The notification listener does not build the notification data source when the active capability is turned off and has not yet been built. */
    val proactiveCreated: Boolean get() = proactiveLazy.isInitialized()

    /** Home page recommended tasks. When the file does not exist yet, the interface will initialize it once with the built-in example of the current language. */
    val recommendedTasks: com.wangzan101.ultronpro.settings.RecommendedTaskStore by lazy {
        com.wangzan101.ultronpro.settings.RecommendedTaskStore(java.io.File(filesDir, com.wangzan101.ultronpro.settings.RecommendedTaskStore.FILE))
    }

    /** The queue and display status of each Run follow the App process, and the same copy will continue to be used when the Service is rebuilt. */
    val taskState: TaskCenterState by lazy {
        TaskCenterState(getSystemService(android.app.ActivityManager::class.java).isLowRamDevice)
    }

    /** ULTRON-PRO's own interface is not visible at this moment. */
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

    /** Suspended capsules floating on other apps. */
    val capsule: CapsuleController by lazy { CapsuleController(this, taskState, foreground, resources.takeoverQueue) }

    /** ULTRON-PRO owns a reader: a "read" in a chat and a test of a settings page are shared. */
    val voicePlayer by lazy { com.wangzan101.ultronpro.voice.VoicePlayer(this) }
    override val voiceSettings by lazy {
        com.wangzan101.ultronpro.settings.VoiceSettings(getSharedPreferences(FeatureFlags.PREFS, MODE_PRIVATE))
    }

    /** The audio, video, reading and video covers of the chat page are played locally. */
    val chatMedia by lazy { com.wangzan101.ultronpro.media.ChatMedia(this) }

    /** Manual demonstration. It is built in onCreate; accessibility events before that are not collected. */
    lateinit var teach: TeachRuntime
        private set
    val teachReady: Boolean get() = ::teach.isInitialized

    /** The status of the dialog page follows the process: after the interface is closed and then opened, the steps of the running task are still there. See [chatViewModel] for assembly. */
    val chat: ChatViewModel by lazy { chatViewModel(this) }

    /**
     * Release the local recognition model (several hundred MB) when the system memory is tight, and load it again next time it is used. The interface has just retreated to the background (UI_HIDDEN) which is not stressful:
     * Voice input in the floating capsule is still working.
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
        // Cold startup measure: time-consuming at each step of the main route, and complete the loging of diagnostic information (see StartupTimer)
        val t = com.wangzan101.ultronpro.diag.StartupTimer()
        // First load: later startup error is recorded; previous exit recorded by the attachation system (ANR, native crash, low memory) count if it is a series of collapses
        t.step("log init") { UltronProLog.init(filesDir) }
        t.step("crash guard") { com.wangzan101.ultronpro.diag.CrashGuard.install(this) }
        // All the maps sent to the model are turned around and this one is used for which path is not passed (see ModelImage.installed)
        com.wangzan101.ultronpro.core.screen.vision.ModelImage.installed = com.wangzan101.ultronpro.media.BitmapImageOps
        com.wangzan101.ultronpro.cap.phone.a11y.PhoneOcr.arabicScript = com.wangzan101.ultronpro.cap.phone.a11y.ArabicScriptOcr(this)
        // Ring logs fall regularly (no new writing)
        scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(LOG_FLUSH_MS)
                UltronProLog.flush()
            }
        }
        // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
        t.step("legacy voice migration") { runCatching { migrateLegacyVoice() } }
        // Previously encrypted and stored non-secret data (workflow, memory, personal settings...) are rewritten into clear text at one time and taken away with the system backup when you change your phone; these must be read and written before they are stored.
        t.step("plain data migration") { runCatching { com.wangzan101.ultronpro.backup.PlainData.migrate(this) } }
        // Clears what was left of the last process, sorts it out once: run backstage, one failure without prejudice (see StartupChores for list)
        runStartupChores(scope, startupChores())
        // Text outside interface (notification, service, suspension capsule) in App language
        t.step("app language") { AppLanguage.applyDefaultLocale(this) }
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        // The core job failed, stopped because of the file in the current language by the failure code
        com.wangzan101.ultronpro.core.agent.FailureTexts.localized = { com.wangzan101.ultronpro.task.failureText(it) }
        com.wangzan101.ultronpro.i18n.ClockFormat.uses24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        t.step("teach recover") {
            teach = TeachRuntime(this, taskState)
            teach.recover()
        }
        registerActivityLifecycleCallbacks(foreground)
        val flags = t.step("feature flags") { FeatureFlags.get(this) }
        // Setup Network Agent: ULTRON-PRO has its own connection following it from the first request; account code of SOCKS agent is sent through the process authenticationer
        t.step("net proxy") {
            com.wangzan101.ultronpro.settings.NetProxyStore.get(this)
            com.wangzan101.ultronpro.core.net.NetProxy.shared.installSocksAuth()
        }
        // Internal Browser: Agent created to decode WebView (reading settings to decrypt them backstage; no proxy is loaded for WebView)
        scope.launch(Dispatchers.IO) { runCatching { com.wangzan101.ultronpro.cap.web.WebProxy.apply(this@UltronProApp) } }
        // Device archive starts with getprop reading system properties: read first in the back and do not wait when the main line process such as the microphone (identify compatible path) is used
        scope.launch(Dispatchers.IO) { com.wangzan101.ultronpro.device.DeviceProfiles.current }
        t.step("capsule") { capsule.start() }
        // The real reality of the built-in assistant, and the start of watching the assistant
        t.step("shell manager") { phone.shellManager.start() }
        // Fills several capabilities that are opened by default as soon as connections are available
        t.step("phone recovery") { phone.recovery.start() }
        // Every time the in-house assistant goes in, the cell phone data is filled in
        scope.launch(Dispatchers.IO) {
            com.wangzan101.ultronpro.cap.phonedata.PhoneDataAutoGrant.watch(phone.shellControl.status) { phoneData.grantAll() }
        }
        // Tell the inside assistant: should we pull ULTRON-PRO up after he's been killed?
        t.step("restore wish") {
            com.wangzan101.ultronpro.cap.phone.setup.RestoreWishSync(
                phone.hub, flags.capsuleModeChanges().map { it == com.wangzan101.ultronpro.capsule.CapsuleMode.Always }, taskState.busy, phone.recoverySettings.consent,
                phone.recovery.accessibility,
            ).start()
        }
        //The changes left during the last abnormal exit (the App was muted) are restored here
        scope.launch { taskRecovery.recover() }
        // The operation that was not completed when the last process was killed: mark it as interrupted now and notify it, and wait for the task to be served.
        t.step("run recovery") { runRecovery.recover() }.let { if (it.isNotEmpty()) UltronProLog.w("UltronProTask", "${it.size} runs interrupted by process restart") }
        // User bound and opened channels to re-enact listening
        // In short periods of time, the failure to automatically pull up channels and initiatives (which are often the same loops that are pulled up and then crash); and the user opens ULTRON-PRO with his own hand and then supplements it (see [resumeSkippedAutoStart])
        if (com.wangzan101.ultronpro.diag.CrashGuard.crashLoop) skippedAutoStart = true
        else {
            t.step("channels") { channels.ensureRunning() }
            if (flags.proactive()) t.step("proactive") { proactive.start() }
        }
        // Enable listening and binding of the system when the notification data source for small applications is open (without active ability)
        scope.launch(Dispatchers.IO) { com.wangzan101.ultronpro.miniapp.NoticeFeedListener.sync(this@UltronProApp) }
        // Check the device time zone first, then schedule the alarm clock
        scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@UltronProApp); TriggerRuntime.rearm(this@UltronProApp) } }
        // Script for "USB Connect" running; by-passing the last USB connection message left on the starter
        scope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { UltronProLog.w("UltronProMcp", "cannot write USB script", it) } }
        // Operating environments are not ready (first start, ULTRON-PRO upgrade) are in the backstage, unconnected, invisible to users
        t.step("runtime preparer") { RuntimePreparer.ensure(this) }
        // The imported skill files are synchronized with the packaged scripts into the sandbox
        SkillsSync.imported = { memory.skills().importedFiles() }
        // The sandbox is ready (when activated, or just installed) and the skills catalogue is checked once: the scripts from the App update are ready to be used immediately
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

    /** When the process started this time, it skipped automatic startup due to continuous crashes; the user manually opened ULTRON-PRO and then used [resumeSkippedAutoStart] to make up for it. */
    @Volatile private var skippedAutoStart = false

    /** The user opened ULTRON-PRO himself: the automatic pull-up that was skipped due to a crash during startup is now fixed (the channel and computer connection are filled by the interface itself). */
    fun resumeSkippedAutoStart() {
        if (!skippedAutoStart) return
        skippedAutoStart = false
        val flags = FeatureFlags.get(this)
        if (flags.proactive()) proactive.start()
    }
}

/** How often the ring log is flushed. */
private const val LOG_FLUSH_MS = 5 * 60_000L
