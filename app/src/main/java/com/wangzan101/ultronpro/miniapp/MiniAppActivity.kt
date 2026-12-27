package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.capsule.CapsuleLauncher
import com.wangzan101.ultronpro.capsule.LaunchEntry
import com.wangzan101.ultronpro.capsule.LaunchSlot
import com.wangzan101.ultronpro.capsule.launchIcon
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.core.miniapp.MiniAppEntry
import com.wangzan101.ultronpro.core.miniapp.MiniAppManifest
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore
import com.wangzan101.ultronpro.core.miniapp.Suggestion
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.miniapp.ui.MiniAppFeedsSheet
import com.wangzan101.ultronpro.miniapp.ui.MiniAppLogSheet
import com.wangzan101.ultronpro.miniapp.ui.MiniAppMenuItem
import com.wangzan101.ultronpro.miniapp.ui.MiniAppScaffold
import com.wangzan101.ultronpro.miniapp.ui.MiniAppVersionsSheet
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.ui.MainActivity
import com.wangzan101.ultronpro.ui.components.ActionSheet
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.SheetAction
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.animationsOff
import com.wangzan101.ultronpro.ui.theme.appearanceDark
import com.wangzan101.ultronpro.ui.theme.systemBarsFor
import com.wangzan101.ultronpro.ui.viewer.FileViewer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The interface of a small application (design draft §8): The outer frame is [MiniAppScaffold], inside a WebView runs the current version of the page, and the page uses data through [MiniAppBridge].
 * Each small application occupies its own space in the recent tasks (intent is distinguished by id); when the small application is no longer available, a prompt will appear to close it.
 * If a new version is saved, the light or dark color or accent color changes, or the rendering process is lost, a new WebView will be replaced; if the data changes, the page will only be notified to be rechecked.
 */
class MiniAppActivity : ComponentActivity() {
    private val mini by lazy { MiniApps.get(this) }
    private lateinit var appId: String

    /** Add one when onResume: Return to the front desk to reread the registration (the suggestion may be drafted in the background). */
    private var resumes by mutableIntStateOf(0)

    private var picking: CompletableDeferred<Uri?>? = null
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        picking?.complete(uri)
        picking = null
    }

    // For Android 12 and before, the language selected in the App is applied; from Android 13 onwards, the system can apply it by itself.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val entry = intent.getStringExtra(EXTRA_APP)?.let(mini.store::entry)
        if (entry == null) {
            gone()
            return
        }
        appId = entry.id
        setTaskDescription(ActivityManager.TaskDescription(entry.name))
        // "Recently Used": Even if it is opened, it will be used (each time the number is retrieved on the page, it will be refreshed by the port in a throttling manner by minutes)
        lifecycleScope.launch(Dispatchers.IO) { runCatching { mini.store.update(appId) { it.copy(usedMs = mini.store.clock()) } } }
        setContent {
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            UltronProTheme(dark = dark, reduceMotion = animationsOff(this)) {
                Screen(entry, dark)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumes++
    }

    override fun onDestroy() {
        picking?.complete(null)
        super.onDestroy()
    }

    /** Can't open (desktop shortcuts and capsule boxes are still there, but the small application has been deleted): It says that this small application is no longer there. */
    private fun gone() {
        Toast.makeText(this, R.string.miniapp_unavailable, Toast.LENGTH_SHORT).show()
        finishAndRemoveTask()
    }

    @Composable
    private fun Screen(first: MiniAppEntry, dark: Boolean) {
        var entry by remember { mutableStateOf(first) }
        val version = mini.changes.collectAsState().value[appId]
        LaunchedEffect(version, resumes) {
            val now = withContext(Dispatchers.IO) { mini.store.entry(appId) }
            if (now == null) gone() else entry = now
        }
        LaunchedEffect(entry.name) { setTaskDescription(ActivityManager.TaskDescription(entry.name)) }
        val look = look()
        MiniAppScaffold(
            title = entry.name,
            suggestion = entry.suggestions.firstOrNull(),
            menu = menuItems(entry),
            onBack = ::finish,
            onAsk = { askUltronPro(entry.name) },
            onEdit = ::openIteration,
            onAccept = ::acceptSuggestion,
            onDismiss = { s -> dropSuggestion(s) { entry = it } },
        ) {
            Page(entry.version, dark, look)
        }
        capsulePick?.let { pick ->
            ActionSheet(getString(R.string.miniapp_capsule_pick), pick.actions, onDismiss = { capsulePick = null })
        }
        when (manage) {
            Manage.Feeds -> MiniAppFeedsSheet(appId) { manage = null }
            Manage.Versions -> MiniAppVersionsSheet(appId) { manage = null }
            Manage.Log -> MiniAppLogSheet(appId) { manage = null }
            Manage.Delete -> DeleteDialog(entry.name)
            Manage.Export -> ActionSheet(
                getString(R.string.miniapp_menu_export),
                listOf(
                    // Without data first, it is the default
                    SheetAction(getString(R.string.miniapp_export_plain), UltronProIcons.Share) { export(withData = false) },
                    SheetAction(getString(R.string.miniapp_export_with_data), UltronProIcons.Archive) { askExportData() },
                ),
                onDismiss = { if (manage == Manage.Export) manage = null },
            )
            null -> Unit
        }
        exportRows?.let { ExportDataDialog(it) }
    }

    /** The management page (Task 23) opened in the menu; one at the same time. */
    private enum class Manage { Feeds, Versions, Log, Delete, Export }

    private var manage by mutableStateOf<Manage?>(null)

    /**
     * Top bar menu: data source, version, change record (Task 23), export (Task 25), put on desktop, pin to capsule (Task 21), delete (Task 23) at the end.
     */
    private fun menuItems(entry: MiniAppEntry): List<MiniAppMenuItem> = listOf(
        MiniAppMenuItem(getString(R.string.miniapp_menu_feeds), UltronProIcons.Refresh, "miniapp-menu-feeds") { manage = Manage.Feeds },
        MiniAppMenuItem(getString(R.string.miniapp_menu_versions), UltronProIcons.Archive, "miniapp-menu-versions") { manage = Manage.Versions },
        MiniAppMenuItem(getString(R.string.miniapp_menu_log), UltronProIcons.Lines, "miniapp-menu-log") { manage = Manage.Log },
        MiniAppMenuItem(getString(R.string.miniapp_menu_export), UltronProIcons.Share, "miniapp-menu-export") { manage = Manage.Export },
        MiniAppMenuItem(getString(R.string.miniapp_add_to_home), UltronProIcons.Desktop, "miniapp-menu-home") { addToHome(entry) },
        MiniAppMenuItem(getString(R.string.miniapp_pin_capsule), UltronProIcons.Pin, "miniapp-menu-capsule") { pinToCapsule(entry) },
        MiniAppMenuItem(getString(R.string.miniapp_menu_delete), UltronProIcons.Trash, "miniapp-menu-delete", destructive = true) { manage = Manage.Delete },
    )

    // ---- Delete ----

    /** Ask a question before deleting (it cannot be restored); the button cannot be clicked when deleting. */
    @Composable
    private fun DeleteDialog(name: String) {
        var deleting by remember { mutableStateOf(false) }
        UltronProDialog(
            onDismissRequest = { if (!deleting) manage = null },
            modifier = Modifier.testTag("miniapp-delete"),
            title = { Text(getString(R.string.miniapp_delete_title, name)) },
            text = { Text(getString(R.string.miniapp_delete_body)) },
            confirmButton = {
                TextButton(
                    { if (!deleting) { deleting = true; delete(name) } },
                    Modifier.testTag("miniapp-delete-yes"), enabled = !deleting,
                ) { Text(getString(R.string.miniapp_menu_delete), color = UltronProTheme.colors.bad) }
            },
            dismissButton = { TextButton({ manage = null }, enabled = !deleting) { Text(getString(R.string.cancel)) } },
        )
    }

    /** After the user confirms, delete it in the background ([MiniApps.delete]: plan, desktop shortcut, capsule grid, storage), and close this page and its recent task grid after deletion. */
    private fun delete(name: String) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { mini.delete(appId) }.onFailure { UltronProLog.w(TAG, "delete $appId", it) }.isSuccess
            }
            manage = null
            if (!ok) {
                Toast.makeText(this@MiniAppActivity, R.string.miniapp_delete_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            Toast.makeText(this@MiniAppActivity, getString(R.string.miniapp_deleted, name), Toast.LENGTH_SHORT).show()
            finishAndRemoveTask()
        }
    }

    // ---- Export ----

    /** The total number of rows stated in the confirmation box with data export; not displayed when null. */
    private var exportRows by mutableStateOf<Int?>(null)

    private var exporting = false

    /** Before exporting the data, count how many items there are in the background, and then ask (the data and links inside will be given). */
    private fun askExportData() {
        manage = null
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                runCatching { MiniAppTransfer.dataRows(this@MiniAppActivity, appId) }.onFailure { UltronProLog.w(TAG, "count rows of $appId", it) }.getOrNull()
            }
            if (rows == null) Toast.makeText(this@MiniAppActivity, R.string.miniapp_export_failed, Toast.LENGTH_SHORT).show()
            else exportRows = rows
        }
    }

    @Composable
    private fun ExportDataDialog(rows: Int) {
        UltronProDialog(
            onDismissRequest = { exportRows = null },
            modifier = Modifier.testTag("miniapp-export-data"),
            title = { Text(getString(R.string.miniapp_export_data_title)) },
            text = { Text(getString(R.string.miniapp_export_data_body, rows)) },
            confirmButton = {
                TextButton({ exportRows = null; export(withData = true) }, Modifier.testTag("miniapp-export-data-yes")) {
                    Text(getString(R.string.miniapp_export_data_confirm))
                }
            },
            dismissButton = { TextButton({ exportRows = null }) { Text(getString(R.string.cancel)) } },
        )
    }

    /** Packaged in the background ([MiniAppTransfer.export]), it becomes a sharing panel handed over to the system; if it exceeds the upper limit, please make it clear. */
    private fun export(withData: Boolean) {
        manage = null
        if (exporting) return
        exporting = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { MiniAppTransfer.export(this@MiniAppActivity, appId, withData) } }
            exporting = false
            result.onSuccess { uri ->
                // ULTRON-PRO's own "Add mini-application" is not listed in the sharing panel: the exported files are in ULTRON-PRO's own content provider and will not be accepted there according to the design (to prevent borrowing)
                val self = listOf(ComponentName(this@MiniAppActivity, MiniAppImportActivity::class.java))
                FileViewer.share(this@MiniAppActivity, uri, uri.lastPathSegment.orEmpty(), exclude = self)
            }.onFailure { e ->
                UltronProLog.w(TAG, "export $appId", e)
                val text = if (e is MiniAppTransfer.TooLarge) R.string.miniapp_export_too_large else R.string.miniapp_export_failed
                Toast.makeText(this@MiniAppActivity, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ----Put it on the desktop and pin it to the capsule ----

    /** "Put it on the desktop": Read the icon in the background, and ask the desktop to add a shortcut; if the desktop receives the request, remember it and let it go (click it to deactivate when deleting the app). A prompt will appear when the desktop does not support it. */
    private fun addToHome(entry: MiniAppEntry) {
        lifecycleScope.launch {
            val icon = withContext(Dispatchers.IO) { MiniAppShortcuts.icon(mini.store, entry.id) }
            if (!MiniAppShortcuts.pin(this@MiniAppActivity, entry, icon)) {
                Toast.makeText(this@MiniAppActivity, R.string.miniapp_shortcut_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            withContext(Dispatchers.IO) { runCatching { mini.store.update(entry.id) { it.copy(shortcut = true) } } }
        }
    }

    /** "Pin to Capsule" choose which grid to replace: one item for each of the four grids (the name, icon and settings are the same as the entrance after clicking on the capsule). */
    private class CapsulePick(val actions: List<SheetAction>)

    private var capsulePick by mutableStateOf<CapsulePick?>(null)

    /**
     * "Pin to the capsule": Just say something if it is already in the four cells; otherwise, the four cells are listed and the user can choose one cell to change to this small application, which is the same as changing one cell in the settings.
     * ([CapsuleLauncher.replace] is then stored in [FeatureFlags.setCapsuleSlots]), and the capsule changes accordingly. Grid's name is read in the background.
     */
    private fun pinToCapsule(entry: MiniAppEntry) {
        val flags = FeatureFlags.get(this)
        val mine = LaunchSlot(LaunchEntry.MiniApp, entry.id)
        val slots = flags.capsuleSlots()
        if (mine in slots) {
            Toast.makeText(this, R.string.miniapp_capsule_already, Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val labels = withContext(Dispatchers.IO) { slotLabels(slots) }
            capsulePick = CapsulePick(slots.mapIndexed { index, slot ->
                SheetAction(labels[index], launchIcon(slot.entry)) {
                    val now = flags.capsuleSlots()
                    // The four grids may have been changed in the settings when selecting: change according to the current four grids; it will not be repeated if it has already been pinned.
                    if (mine !in now) flags.setCapsuleSlots(CapsuleLauncher.replace(now, index, mine))
                    Toast.makeText(this@MiniAppActivity, R.string.miniapp_capsule_pinned, Toast.LENGTH_SHORT).show()
                }
            })
        }
    }

    /** The names of each of the four boxes: the title for common tasks, the name for small applications (all read disk, background adjustment); use the common name of the entrance when it cannot be found. */
    private fun slotLabels(slots: List<LaunchSlot>): List<String> {
        val app = applicationContext as? UltronProApp
        val saved = if (slots.none { it.entry == LaunchEntry.Saved }) emptyList()
        else app?.recommendedTasks?.run {
            ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(applicationContext) })
            tasks.value
        }.orEmpty()
        val names = if (slots.none { it.entry == LaunchEntry.MiniApp }) emptyMap()
        else runCatching { mini.store.list().associate { it.id to it.name } }.getOrDefault(emptyMap())
        return slots.map { slot ->
            when (slot.entry) {
                LaunchEntry.Saved -> saved.firstOrNull { it.id == slot.taskId }?.title
                LaunchEntry.MiniApp -> names[slot.taskId]
                else -> null
            } ?: CapsuleLauncher.label(slot.entry)
        }
    }

    /** The current theme gives the page color, rounded corners, font (`--ultronpro-*`) and fixed text in the component (`window.ultronproStrings`). */
    @Composable
    private fun look(): MiniAppWebSetup.Look {
        val c = UltronProTheme.colors
        return remember(c.bg, c.ink, c.accent) {
            MiniAppWebSetup.Look(
                vars = mapOf(
                    "--ultronpro-bg" to css(c.bg),
                    "--ultronpro-fg" to css(c.ink),
                    "--ultronpro-accent" to css(c.accent),
                    "--ultronpro-radius" to "${UltronProRadius.Chip.value.toInt()}px",
                    "--ultronpro-font" to "system-ui, sans-serif",
                ),
                strings = STRINGS.mapValues { getString(it.value) },
            )
        }
    }

    @Composable
    private fun Page(version: Int, dark: Boolean, look: MiniAppWebSetup.Look) {
        var generation by remember { mutableIntStateOf(0) }
        val manifest = remember(version) { runCatching { mini.store.manifest(appId) }.onFailure { UltronProLog.w(TAG, "manifest of $appId", it) }.getOrNull() }
        if (manifest == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(getString(R.string.miniapp_ui_load_failed), style = UltronProType.Body, color = UltronProTheme.colors.ink2)
            }
            return
        }
        val bg = UltronProTheme.colors.bg
        key(version, look, generation) {
            AndroidView(
                factory = { newPage(manifest, dark, look, bg) { generation++ } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.release() },
            )
        }
    }

    /**
     * Create a new WebView for the page. Use a dark or light theme context to create: prefers-color-scheme in the page follows the appearance settings of the App.
     * Rather than being systematic (the colors of lines and diagrams in the component library are divided into shades according to it).
     */
    private fun newPage(manifest: MiniAppManifest, dark: Boolean, look: MiniAppWebSetup.Look, bg: Color, onGone: () -> Unit): PageView {
        val theme = if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar
        val web = PageView(ContextThemeWrapper(this, theme))
        web.setBackgroundColor(bg.toArgb())
        val bridge = MiniAppBridge(
            appId, mini.port, web.scope, post = web::post, ui = screen,
            scriptsAvailable = mini.host::scriptsAvailable, page = web.touch,
        )
        bridge.watch(mini.changes)
        MiniAppWebSetup.install(web, appId, mini.store.uiDir(appId), manifest, bridge, probeMode = false, look = look, onRenderGone = onGone)
        if (BuildConfig.DEBUG) web.webChromeClient = ConsoleToLog(appId)
        web.loadUrl(MiniAppWebSetup.entryUrl(manifest))
        return web
    }

    /**
     * WebView of the small application page: The bridge's coroutine follows it and is canceled together when it is removed.
     * When the user actually clicks on this page, it is recorded as [touch] (the page initiates ask_ultronpro to ask for it, see [PageTouch]): press and lift the finger,
     * Confirm key (external keyboard, arrow keys), accessibility service (TalkBack double-click) and click elements on the page. Page scripts cannot create this.
     */
    private class PageView(context: Context) : WebView(context) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val touch = PageTouch()
        private var released = false
        private var a11y: ClickNoting? = null

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // Both pressing and lifting count: the click processing of the page is run after lifting, and some pages adjust the bridge in touchstart and pointerdown.
            if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) touch.touched()
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode in CONFIRM_KEYS) touch.touched()
            return super.dispatchKeyEvent(event)
        }

        /** The elements on the page are virtual nodes of WebView. Accessible clicks without touch events use the performAction of this provider. */
        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
            val inner = super.getAccessibilityNodeProvider() ?: return null
            a11y?.takeIf { it.inner === inner }?.let { return it }
            return ClickNoting(inner, touch).also { a11y = it }
        }

        /** Return the script to the main thread for execution; it will not be executed if it is removed. */
        fun post(script: String) {
            post { if (!released) evaluateJavascript(script, null) }
        }

        fun release() {
            if (released) return
            released = true
            scope.cancel()
            stopLoading()
            destroy()
        }
    }

    /** Transfer it to WebView's own provider as is, and only remember the click when there is no barrier to click. */
    private class ClickNoting(val inner: AccessibilityNodeProvider, private val touch: PageTouch) : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? = inner.createAccessibilityNodeInfo(virtualViewId)

        override fun addExtraDataToAccessibilityNodeInfo(virtualViewId: Int, info: AccessibilityNodeInfo, extraDataKey: String, arguments: Bundle?) =
            inner.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)

        override fun findAccessibilityNodeInfosByText(text: String, virtualViewId: Int): MutableList<AccessibilityNodeInfo>? =
            inner.findAccessibilityNodeInfosByText(text, virtualViewId)

        override fun findFocus(focus: Int): AccessibilityNodeInfo? = inner.findFocus(focus)

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (action == AccessibilityNodeInfo.ACTION_CLICK) touch.touched()
            return inner.performAction(virtualViewId, action, arguments)
        }
    }

    /** In the debugging package, the console output of the page is recorded in the log (for real machine verification); in the official package, it is not recorded, and there may be user data in the page. */
    private class ConsoleToLog(private val appId: String) : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            Log.i(TAG, "$appId console ${m.messageLevel()}: ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
            return true
        }
    }

    // ---- Top bar and suggestion bar ----

    /** "Ask ULTRON-PRO": Open a new dialogue on the main interface, and the input box is prefilled with "About <name>:". */
    private fun askUltronPro(name: String) {
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_DRAFT_TEXT, getString(R.string.miniapp_ask_about, name)),
        )
    }

    /** "Change": Open the bound dialogue (if not, open a new one and bind it, §11.2). */
    private fun openIteration() {
        lifecycleScope.launch {
            val conversation = withContext(Dispatchers.IO) { mini.conversationFor(appId) } ?: return@launch gone()
            openConversation(conversation)
        }
    }

    /** Suggestion "OK": Send the suggested target as the user's words in the bound conversation, and then open that conversation; this suggestion has been dealt with. */
    private fun acceptSuggestion(s: Suggestion) {
        lifecycleScope.launch {
            val conversation = withContext(Dispatchers.IO) {
                mini.conversationFor(appId)?.also { removeSuggestion(s) }
            } ?: return@launch gone()
            TaskService.start(this@MiniAppActivity, s.goal, conversation)
            openConversation(conversation)
        }
    }

    /** Suggested "no": delete this article; the drafting time (drafted) does not change, and the same signal will not be drafted within 7 days. */
    private fun dropSuggestion(s: Suggestion, shown: (MiniAppEntry) -> Unit) {
        lifecycleScope.launch {
            val now = withContext(Dispatchers.IO) {
                removeSuggestion(s)
                mini.store.entry(appId)
            } ?: return@launch gone()
            shown(now)
        }
    }

    private fun removeSuggestion(s: Suggestion) {
        runCatching { mini.store.update(appId) { e -> e.copy(suggestions = e.suggestions.filterNot { it.id == s.id }) } }
    }

    private fun openConversation(id: String) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, id))
    }

    // ---- What the page needs to do with the interface ----

    private val screen = object : MiniAppBridge.Ui {
        override suspend fun toast(text: String) = withContext(Dispatchers.Main) {
            Toast.makeText(this@MiniAppActivity, text.take(MAX_TOAST), Toast.LENGTH_SHORT).show()
        }

        override suspend fun shareText(text: String) = withContext(Dispatchers.Main) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            try {
                startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this@MiniAppActivity, R.string.viewer_no_share_app, Toast.LENGTH_SHORT).show()
            }
        }

        override suspend fun shareFile(path: String) {
            val file = dataFile(path)
            val uri = withContext(Dispatchers.IO) { MiniAppFilesProvider.copy(this@MiniAppActivity, file) }
            withContext(Dispatchers.Main) { FileViewer.share(this@MiniAppActivity, uri, file.name) }
        }

        override suspend fun openFile(path: String, asText: Boolean) {
            val file = dataFile(path)
            // Web pages, SVG and other content that can run things are renamed .txt. The viewer only displays text as text and does not hand it over to web views or other apps.
            val name = if (asText) "${file.name}.txt" else file.name
            val uri = withContext(Dispatchers.IO) { MiniAppFilesProvider.copy(this@MiniAppActivity, file, name) }
            withContext(Dispatchers.Main) { FileViewer.open(this@MiniAppActivity, uri, name) }
        }

        override suspend fun head(path: String): ByteArray = withContext(Dispatchers.IO) {
            val file = dataFile(path)
            if (!file.isFile) return@withContext ByteArray(0)
            file.inputStream().use { input ->
                val buf = ByteArray(MiniAppBridge.ACTIVE_SNIFF)
                var n = 0
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                buf.copyOf(n)
            }
        }

        override suspend fun pickFile(accept: String?): String? {
            val wait = withContext(Dispatchers.Main) {
                picking?.complete(null)
                CompletableDeferred<Uri?>().also {
                    picking = it
                    picker.launch(accept?.takeIf { a -> '/' in a } ?: "*/*")
                }
            }
            val uri = wait.await() ?: return null
            return withContext(Dispatchers.IO) { keepPicked(uri) }
        }
    }

    private fun dataFile(path: String): File = mini.store.filesDir(appId).resolve(path)

    /** The file selected by the user is copied into data/files/, and the name is the time plus the original name (only safe characters are left); the relative path is returned. If it is too big, we will not accept it. */
    private fun keepPicked(uri: Uri): String {
        val display = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }.orEmpty()
        val safe = display.replace(UNSAFE, "_").trim('.', '_').takeLast(MAX_NAME).ifEmpty { "file" }
        val rel = "${System.currentTimeMillis()}-$safe"
        MiniAppStore.pathIssue(rel)?.let { error("bad file name: $it") }
        val out = mini.store.filesDir(appId).apply { mkdirs() }.resolve(rel)
        val input = contentResolver.openInputStream(uri) ?: error("cannot read the chosen file")
        try {
            input.use { src ->
                out.outputStream().use { dst ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_PICK_BYTES) error("the file is larger than ${MAX_PICK_BYTES / (1024 * 1024)} MB")
                        dst.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            out.delete()
            throw e
        }
        return rel
    }

    companion object {
        private const val TAG = "MiniAppActivity"
        const val EXTRA_APP = "app"
        private const val MAX_TOAST = 200
        private const val MAX_NAME = 80
        private const val MAX_PICK_BYTES = 50L * 1024 * 1024
        private val UNSAFE = Regex("[^A-Za-z0-9_.-]")

        /** The keys that count as "clicks" on the page: Enter, Space, and the middle key of the arrow key. */
        private val CONFIRM_KEYS = setOf(
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_CENTER,
        )

        /** Key of component library FALLBACK → String resource; in the page it is `window.ultronproStrings`. */
        internal val STRINGS = mapOf(
            "submit" to R.string.miniapp_ui_submit,
            "saved" to R.string.miniapp_ui_saved,
            "delete" to R.string.miniapp_ui_delete,
            "confirmDelete" to R.string.miniapp_ui_confirm_delete,
            "deleted" to R.string.miniapp_ui_deleted,
            "undo" to R.string.miniapp_ui_undo,
            "undone" to R.string.miniapp_ui_undone,
            "empty" to R.string.miniapp_ui_empty,
            "byULTRON-PRO" to R.string.miniapp_ui_by_ultronpro,
            "auto" to R.string.miniapp_ui_auto,
            "imported" to R.string.miniapp_ui_imported,
            "asked" to R.string.miniapp_ui_asked,
            "loadFailed" to R.string.miniapp_ui_load_failed,
            "failed" to R.string.miniapp_ui_failed,
            "chooseFile" to R.string.miniapp_ui_choose_file,
            "other" to R.string.miniapp_ui_other,
            "prevMonth" to R.string.miniapp_ui_prev_month,
            "nextMonth" to R.string.miniapp_ui_next_month,
            "done" to R.string.miniapp_ui_done,
            "cannotRun" to R.string.miniapp_ui_cannot_run,
            "needsTap" to R.string.miniapp_ui_needs_tap,
            "busy" to R.string.miniapp_ui_busy,
            "aiTimeout" to R.string.miniapp_ui_ai_timeout,
        )

        /**
         * Open the [appId] small application; each small application has a recent task grid. The system searches for existing document tasks (intoExisting) compared to data.
         * The identifier is not looked at, so the data is differentiated by small applications, see [documentData].
         */
        fun intent(context: Context, appId: String): Intent =
            Intent(context, MiniAppActivity::class.java).setData(Uri.parse(documentData(appId)))
                .putExtra(EXTRA_APP, appId).setIdentifier("miniapp:$appId")

        /** The data of the intent of the mini application interface: one for each mini application, the same every time, and the system puts it back into its recent task grid accordingly. */
        internal fun documentData(appId: String): String = "ultronpro-miniapp://app/$appId"

        /**
         * Open [appId] from the entrance (list page, dialogue card, capsule): start a new task when not opening from the interface (the capsule is in the service).
         * If the small application is no longer available, the interface will prompt and close it.
         */
        fun open(context: Context, appId: String) {
            val intent = intent(context, appId)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure { UltronProLog.w(TAG, "open $appId", it) }
        }

        /** The color is written as `#rrggbb` or `rgba(…)` recognized by CSS. */
        internal fun css(c: Color): String {
            val argb = c.toArgb()
            val r = (argb shr 16) and 0xff
            val g = (argb shr 8) and 0xff
            val b = argb and 0xff
            val a = (argb ushr 24) and 0xff
            return if (a == 0xff) "#%02x%02x%02x".format(r, g, b) else "rgba($r, $g, $b, ${"%.3f".format(java.util.Locale.ROOT, a / 255f)})"
        }
    }
}
