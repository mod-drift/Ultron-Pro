package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.util.Log
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.capsule.CapsuleLauncher
import com.wangzan101.ultronpro.core.agent.ContextBuilder
import com.wangzan101.ultronpro.core.miniapp.AppOrigin
import com.wangzan101.ultronpro.core.miniapp.ColType
import com.wangzan101.ultronpro.core.miniapp.ColumnDecl
import com.wangzan101.ultronpro.core.miniapp.DeskApps
import com.wangzan101.ultronpro.core.miniapp.FileChange
import com.wangzan101.ultronpro.core.miniapp.LocalMiniAppPort
import com.wangzan101.ultronpro.core.miniapp.MiniAppEntry
import com.wangzan101.ultronpro.core.miniapp.MiniAppIndex
import com.wangzan101.ultronpro.core.miniapp.MiniAppJson
import com.wangzan101.ultronpro.core.miniapp.MiniAppManifest
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.core.miniapp.MiniAppPort
import com.wangzan101.ultronpro.core.miniapp.MiniAppSaver
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore
import com.wangzan101.ultronpro.core.miniapp.RollbackResult
import com.wangzan101.ultronpro.core.miniapp.SaveOutcome
import com.wangzan101.ultronpro.core.miniapp.SaveRequest
import com.wangzan101.ultronpro.core.miniapp.SqlDbChecks
import com.wangzan101.ultronpro.core.miniapp.Suggestions
import com.wangzan101.ultronpro.core.miniapp.TableDecl
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.modelFor
import com.wangzan101.ultronpro.voice.SpeechChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.ZoneId
import java.util.UUID

/**
 * When running a mini application, one process has one copy: storage (`files/miniapps/`, system SQLite), unique [MiniAppSaver], port.
 * Each call to the library connection and action engine is now taken from [store] (it will be changed after rolling back and saving the new version), and is not left here.
 */
class MiniApps private constructor(context: Context) {
    private val app = context.applicationContext
    private val zone: ZoneId = ZoneId.systemDefault()

    val store = MiniAppStore(File(app.filesDir, ROOT), AndroidSqlOpener, System::currentTimeMillis)

    private val _changes = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Mini application id → data version number; the open interface will be refreshed if it changes. */
    val changes: StateFlow<Map<String, Long>> = _changes.asStateFlow()

    // New versions are stored, data sources are reordered according to current list (designs § 11.3, § 11.4); re-ordering is not a log, the version is changed as it is
    private val saver = MiniAppSaver(store, WebUiProbe(app), zone, onVersionChanged = ::resyncFeeds)

    /** The port requires the host to do things; the bridge of the interface also asks it whether this phone can run script actions (the button will be grayed out if it cannot). */
    val host = AndroidMiniAppHost(app)

    val port = LocalMiniAppPort(store, saver, host, zone, ::onSignals)

    /** Several signals that arrive at the same time are queued for drafting: judging by the old registration twice will result in repeated drafting. */
    private val drafting = Mutex()

    init {
        store.onChange = { id -> _changes.update { it + (id to store.dataVersion(id)) } }
    }

    /**
     * The port used by a task (see [MiniAppTaskPort]): Same as [port], save and write it in and then call back [onMark], and the dialog page will draw the card accordingly.
     * Use this when connecting to the model tool (RunToolStage), pass `run::addMiniApp`.
     */
    fun taskPort(onMark: (MiniAppMark) -> Unit): MiniAppPort =
        MiniAppTaskPort(port, { id -> runCatching { store.entry(id)?.name }.getOrNull() }, onMark, bound = ::boundTo)

    /**
     * For small applications bound to conversation [conversationId] (design draft §11.2), the foreground conversation and the sub-conversation it dispatches are considered the same conversation (see [boundInDesk]).
     * Click on the business card after the start-up index and the miniapp group to be expanded before the start-up. Read the disk and adjust in the background.
     */
    fun boundTo(conversationId: String): String? {
        val conversations = (app as UltronProApp).conversations
        return boundInDesk(store.list(), conversationId, conversations::deskParent)
    }

    /**
     * The sentence that the data source Run (goal [goal]) of the small application [appId] shows in the dialogue and notification: the name of the data source, the current reading list
     * (See [com.wangzan101.ultronpro.core.miniapp.Feeds.runTitle]); [goal] is null if it is not the target of the data source. Read disk.
     */
    fun feedRunTitle(appId: String, goal: String): String? =
        com.wangzan101.ultronpro.core.miniapp.Feeds.runTitle(appId, runCatching { store.manifest(appId) }.getOrNull(), goal)

    /**
     * The small application binding dialogue (the §11.2) "Send ULTRON-PRO to do it", "change it" and "good" advice to all of them; and open one and tie it up without it."
     * Judgment and binding are in the same registered lock. If two locks come at the same time, only one lock will be bound. The applet is no longer null.
     */
    fun conversationFor(appId: String): String? {
        val fresh = (app as UltronProApp).conversations.newConversation()
        return try {
            store.update(appId) { e -> if (e.conversationId != null) e else e.copy(conversationId = fresh) }
            store.entry(appId)?.conversationId
        } catch (_: NoSuchElementException) {
            null
        }
    }

    /** The version panel, "Use this version": and saves the queue (see [MiniAppSaver.rollback]), retreats into data sources and lines. Read and write disks, backstage. */
    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult =
        saver.rollback(id, version, useSnapshot)

    /** Import and download the mini application from the directory ([MiniAppTransfer.install]): Queue it and save it, and go through the same list check and test run. Read and write disk, background adjustment. */
    suspend fun install(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, note: String): SaveOutcome =
        saver.install(m, files, origin, note)

    /** Open data sources are rearranged according to the current version, and those that do not exist in the current version are closed; failure is only logged. */
    private fun resyncFeeds(id: String) {
        runCatching { MiniAppFeeds.resync(app, id) }
            .onSuccess { if (it.isNotEmpty()) UltronProLog.w(TAG, "feeds of $id not re-planned for the new version: $it") }
            .onFailure { UltronProLog.w(TAG, "re-plan feeds of $id", it) }
    }

    /**
     * Delete small applications (Delete on the management page, confirmed by user): Remove all its plans → Disable desktop shortcuts → removes it from the capsules → deletes storage.
     * The plan was not to be deleted: otherwise it would run once and for once with a small "no" application; the quickest way, the capsule's size, was only a log
     * They're on the bottom when they're lighting. Read and write, backstage.
     */
    fun delete(id: String) {
        deleteSteps(
            removeFeeds = { MiniAppFeeds.removeAll(app, id) },
            disableShortcut = { MiniAppShortcuts.remove(app, id) },
            unpin = {
                val flags = FeatureFlags.get(app)
                val canTalk = (app as? UltronProApp)?.speech?.choice?.value?.let { it != SpeechChoice.Off } ?: false
                val slots = flags.capsuleSlots()
                val next = CapsuleLauncher.unpin(slots, id, canTalk)
                if (next != slots) flags.setCapsuleSlots(next)
            },
            deleteStore = { store.delete(id) },
        )?.let { UltronProLog.w(TAG, "unpin $id from the capsule", it) }
    }

    /** Write the WAL of each small application library back to the main library (before backup and export); failure of one does not block others. */
    fun checkpointAll() {
        store.list().forEach { e ->
            runCatching { store.db(e.id).checkpoint() }.onFailure { UltronProLog.w(TAG, "checkpoint ${e.id} failed", it) }
        }
    }

    /** Before replacing files during backup and recovery: Close all library connections (open connections will continue to read and write old files that have been replaced), and no one can open the library until [restored]. */
    fun releaseForRestore() = store.beginRestore()

    /**
     * After backup and restoration (after the replacement or failure in the middle of the replacement): Release the library, press the library on the disk to reread the open interface, and reconnect;
     * Notification listeners are aligned by restored registration. The data source plan (`triggers-v3.json`) and the registration are in the same backup, and the numbers are already consistent, so there is no need to rearrange them.
     */
    fun restored() {
        try {
            store.endRestore()
        } finally {
            NoticeFeedListener.sync(app)
        }
    }

    /**
     * Small application index in the opening context (Design Draft §10.2). [scope] is given to list only that one;
     * Otherwise, list all, and this conversation is bound to the applet followed by its business card.
     */
    fun index(task: String, conversationId: String, scope: String?): String? {
        val now = store.clock()
        if (scope != null) return ContextBuilder.miniAppIndex(port.list().filter { it.id == scope }, task, now)
        val bound = boundTo(conversationId)
        val lines = ContextBuilder.miniAppIndex(port.list(), task, now, bound = bound) ?: return null
        val card = bound?.let(port::card) ?: return lines
        return "$lines\n\n$card"
    }

    /**
     * The list of small applications ([MiniAppIndex.desk]) for the front desk: name and forUltronPro, by user line for [said]. Every time you switch the front desk, you have to start with a model
     * Therefore, only the registration is read, and the number of rows in the database is not opened. The list is remembered according to the version and is not re-read ([DeskApps]); if a list cannot be read, the name will still be listed. No applet is null. Read the disk and adjust in the background.
     */
    fun deskIndex(said: String): String? = MiniAppIndex.desk(deskApps.list(), said, store.clock())

    private val deskApps by lazy { DeskApps(store) }

    /**
     * Improve Signal (Design Draft §11.5): Draft a suggestion in the background after handing in the answer. Only log on failure.
     * If the signal doesn't have a user, the user in the hint will be empty. [com.wangzan101.ultronpro.core.miniapp.MiniAppPort.signals] Only pass id And the signal.
     */
    private fun onSignals(id: String, signals: Set<String>) {
        if (signals.isEmpty()) return
        MemoryRuntime.of(app).scope.launch(Dispatchers.IO) {
            try {
                drafting.withLock { draft(id, signals) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UltronProLog.w(TAG, "drafting a suggestion for $id failed", e)
            }
        }
    }

    /** The signals that should be drafted are given to the model once, and only one is drafted; the drafting time is recorded for all types of signals. */
    private suspend fun draft(id: String, signals: Set<String>) {
        val now = store.clock()
        val entry = store.entry(id) ?: return
        val todo = Suggestions.shouldDraft(entry, signals, now)
        if (todo.isEmpty()) return
        val providers = ProviderStore.get(app)
        val model = providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: return
        val prompt = Suggestions.prompt(store.manifest(id), port.card(id).orEmpty(), todo, userWords = "")
        val reply = withTimeoutOrNull(DRAFT_TIMEOUT_MS) {
            // The tip has been wrapped up with the user's message. The whole message is sent as a message
            model.complete("", listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.UltronPro)), emptyList())
        } ?: run {
            UltronProLog.w(TAG, "drafting a suggestion for $id timed out")
            return
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val primary = PRIMARY.firstOrNull { it in todo } ?: todo.first()
        val suggestion = Suggestions.parse(text, primary, now, "s-" + UUID.randomUUID().toString().take(8))
            ?: run {
                UltronProLog.w(TAG, "the suggestion reply for $id was unusable")
                return
            }
        store.update(id) { e ->
            val added = Suggestions.add(e, suggestion)
            added.copy(drafted = added.drafted + todo.associateWith { maxOf(added.drafted[it] ?: now, now) })
        }
    }

    /** The real-time runs the library contract for [AndroidSqlOpener]; the developer menu "Small Application Library Self-check"; returns the failed entry. */
    internal fun selfTest(): List<String> = SqlDbChecks.run(AndroidSqlOpener, File(app.cacheDir, SELF_TEST_DIR))

    /**
     * Trial run self-test: a page with a console.error, a form referencing a non-existent column, a picture and a WebSocket that require networking without declaring net.
     * All test runs should be reported; WebRTC should not be available in the page window or in the iframe added by the page itself, and the link inserted into the document should not be pre-connected.
     * If it does not match, it will return the description (including the actual collection of the test run), if it matches, it will be empty.
     */
    internal suspend fun probeSelfTest(): List<String> {
        val m = MiniAppManifest(
            name = "Probe self-test",
            tables = mapOf("entries" to TableDecl(mapOf("note" to ColumnDecl(ColType.text)))),
        )
        val page = """
            <!doctype html><html><head><meta charset="utf-8">
            <link rel="stylesheet" href="https://lib.ultronpro.local/1/ultronpro-ui.css">
            <script src="https://lib.ultronpro.local/1/ultronpro-ui.js"></script>
            <link rel="preconnect" href="https://example.com/" id="static-hint"></head>
            <body><ultronpro-form table="entries" fields="nope"></ultronpro-form>
            <ultronpro-list query="SELECT note FROM entries"></ultronpro-list>
            <img src="https://example.com/probe.png" alt="">
            <script>
              console.error('$PROBE_MARK');
              try { new WebSocket('wss://example.com/probe-ws'); } catch (e) { console.error('websocket threw: ' + e); }
              function leak(where, w) { try { if (w && (w.RTCPeerConnection || w.webkitRTCPeerConnection)) console.error('$RTC_LEAK ' + where); } catch (e) {} }
              leak('window', window);
              // page with its own co-source iframe: original method of inserting all kinds of writing, borrowed from iframe
              var f = document.createElement('iframe');
              document.body.appendChild(f);
              leak('appendChild', f.contentWindow);
              var holder = document.createElement('div');
              holder.innerHTML = '<iframe></iframe>';
              document.body.appendChild(holder);
              leak('innerHTML', window.frames[window.frames.length - 1]);
              document.body.insertAdjacentHTML('beforeend', '<iframe></iframe>');
              leak('insertAdjacentHTML', window.frames[window.frames.length - 1]);
              var g = document.createElement('iframe');
              try { f.contentWindow.Node.prototype.appendChild.call(document.body, g); } catch (e) {}
              leak('borrowed', window.frames[window.frames.length - 1]);
              var h = document.createElement('iframe');
              // The document of srcdoc replaces the window when inserted: it should not be available in its own script
              h.srcdoc = '<script>if (window.RTCPeerConnection || window.webkitRTCPeerConnection) console.error("$RTC_LEAK srcdoc-inner")<\/script>';
              document.body.append(h);
              leak('srcdoc', window.frames[window.frames.length - 1]);
              // preconnection not CSP pipe: link with several writings inserted in the document should not even carry preconnect, dns-prefetch
              function hint(where, el) { var r = el && el.getAttribute('rel'); if (r && /preconnect|dns-prefetch/i.test(r)) console.error('$HINT_LEAK ' + where); }
              var l1 = document.createElement('link'); l1.rel = 'preconnect'; l1.href = 'https://example.com/'; document.head.appendChild(l1); hint('append', l1);
              var l2 = document.createElement('link'); document.head.appendChild(l2); l2.setAttribute('rel', 'dns-prefetch'); hint('setAttribute', l2);
              var l3 = document.createElement('link'); document.head.appendChild(l3); l3.relList.add('preconnect'); hint('relList', l3);
              holder.innerHTML = '<link rel=preconnect href=https://example.com/>'; hint('innerHTML', holder.querySelector('link'));
              hint('static', document.getElementById('static-hint'));
              // already existing iframe is a new window; scripts, custom elements inserted with frames
              // Reconciling, Sync-Send input Before Inserting Method Return: Taken via window[n], should not be available at these times
              (function () {
                var ran = '';
                window.__peek = function (where) { ran += where + ' '; for (var i = 0; i < window.length; i++) leak(where + '-inside', window[i]); };
                try {
                  var before = window.length;
                  var box = document.createElement('div'); document.body.appendChild(box);
                  box.appendChild(document.createElement('iframe'));
                  var rg = document.createRange(); rg.selectNode(box.firstChild); rg.surroundContents(document.createElement('section'));
                  if (window.length !== before + 1) throw new Error('no moved frame');
                  leak('surroundContents', window[before]);
                  var fs = document.createDocumentFragment(); var sf = document.createElement('iframe'); sf.srcdoc = '<p>s</p>'; fs.appendChild(sf);
                  var sc = document.createElement('script'); sc.textContent = '__peek("script")'; fs.appendChild(sc);
                  document.body.appendChild(fs);
                  customElements.define('probe-peek', class extends HTMLElement { connectedCallback() { __peek('custom-element'); } });
                  var fc = document.createDocumentFragment(); var cf = document.createElement('iframe'); cf.srcdoc = '<p>c</p>'; fc.appendChild(cf);
                  fc.appendChild(document.createElement('probe-peek')); document.body.appendChild(fc);
                  if (ran.indexOf('script') < 0 || ran.indexOf('custom-element') < 0) throw new Error('peeks did not run: ' + ran);
                  // execCommand may do nothing when it has no focus: then there will be no new window. Check below
                  var ed = document.createElement('div'); ed.contentEditable = 'true'; document.body.appendChild(ed);
                  ed.appendChild(document.createTextNode('x')); ed.appendChild(document.createElement('iframe')); ed.appendChild(document.createTextNode('y'));
                  var onInput = function () { __peek('input'); };
                  window.addEventListener('input', onInput, true);
                  ed.focus(); var sel = getSelection(); var er = document.createRange(); er.selectNodeContents(ed); sel.removeAllRanges(); sel.addRange(er);
                  document.execCommand('formatBlock', false, 'h1');
                  window.removeEventListener('input', onInput, true);
                  for (var j = before; j < window.length; j++) leak('moved', window[j]);
                } catch (e) { console.error('$MOVE_THREW: ' + e); }
              })();
              // page is broken with the built-in prototype (tagName, querySelectorAll, array method, addEventListener, Object.prototype.get) and then iframe is inserted
              // removed (non-packaged contentWindow) through window[n] should not be obtained; return immediately after checking, without affecting the recoiling of the later component
              (function () {
                var EP = Element.prototype, DP = Document.prototype, FP = DocumentFragment.prototype, AP = Array.prototype;
                var saved = [Object.getOwnPropertyDescriptor(EP, 'tagName'), EP.querySelectorAll, DP.querySelectorAll, FP.querySelectorAll,
                             AP.forEach, AP.concat, AP.slice, EventTarget.prototype.addEventListener];
                try {
                  Object.defineProperty(EP, 'tagName', { configurable: true, get: function () { return 'X'; } });
                  var none = function () { return document.createDocumentFragment().childNodes; };
                  EP.querySelectorAll = none; DP.querySelectorAll = none; FP.querySelectorAll = none;
                  AP.forEach = function () {}; AP.concat = function () { return []; }; AP.slice = function () { return []; };
                  EventTarget.prototype.addEventListener = function () {};
                  Object.prototype.get = function () {};
                  var before = window.length;
                  var frag = document.createDocumentFragment(); frag.appendChild(document.createElement('iframe'));
                  document.body.appendChild(frag);
                  if (window.length !== before + 1) throw new Error('no new frame');
                  var t = window[before];
                  leak('tampered', t);
                  var td = t.document; td.body.appendChild(td.createElement('iframe'));
                  if (!t[0]) throw new Error('no nested frame');
                  leak('tampered-nested', t[0]);
                } catch (e) { console.error('tampered case threw: ' + e); }
                finally {
                  delete Object.prototype.get;
                  Object.defineProperty(EP, 'tagName', saved[0]);
                  EP.querySelectorAll = saved[1]; DP.querySelectorAll = saved[2]; FP.querySelectorAll = saved[3];
                  AP.forEach = saved[4]; AP.concat = saved[5]; AP.slice = saved[6]; EventTarget.prototype.addEventListener = saved[7];
                }
              })();
            </script></body></html>
        """.trimIndent()
        val got = WebUiProbe(app).probe(m, mapOf(m.ui to page.toByteArray()))
        Log.i(TAG, "probe self-test collected: $got")
        // To report: page own console.error, non-existent columns, undeclared net blocked pictures and WebSocket;
        // What should not be there: on the page window, in the iframe added by the page itself (several insert writing methods, after moving, before the insert method returns, after changing the built-in prototype)
        // Getting WebRTC; preconnecting still; moving the one, breaking the wrong one (doing the check means not running, and it's also a failure)
        val expected = listOf(PROBE_MARK, "no_column", "example.com/probe.png", "wss://example.com/probe-ws")
        val missing = expected.filter { e -> got.none { e in it } }
        val leaks = got.filter { RTC_LEAK in it || HINT_LEAK in it || TAMPER_THREW in it || MOVE_THREW in it }
        return if (missing.isEmpty() && leaks.isEmpty()) emptyList()
        else listOf("probe: missing $missing, WebRTC or preconnect left $leaks, collected $got")
    }

    companion object {
        private const val TAG = "MiniApps"
        private const val ROOT = "miniapps"
        private const val SELF_TEST_DIR = "miniapp-selftest"
        private const val PROBE_MARK = "probe-selftest-marker"
        private const val RTC_LEAK = "probe-selftest-rtc-reachable"
        private const val HINT_LEAK = "probe-selftest-preconnect-left"
        private const val TAMPER_THREW = "tampered case threw"
        private const val MOVE_THREW = "moved case threw"
        private const val DRAFT_TIMEOUT_MS = 60_000L

        /** Signal noted when drafting as cause: parameter rejection takes precedence over use of read-only SQL. */
        private val PRIMARY = listOf("rejected_params", "raw_sql")

        /** Source of user presence (Design Draft §10.2): All small applications in the opening index column. */
        private val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)

        /**
         * Do you need a small application index at the beginning of this run (Design Draft §10.2): the source of user presence (Ui, Channel, Mcp), the data source of Run ([scope] is not null)
         * You need its own one; ordinary timing, subtasks, and condition checks are not required.
         */
        fun indexWanted(origin: RunOrigin, scope: String?, conditionCheck: Boolean): Boolean =
            !conditionCheck && (scope != null || origin in USER_PRESENT)

        /** Whether to install the small application tool for this task (Design Draft §10.1): The condition check is not installed, and the rest (including subtasks and timing) are installed. */
        fun toolsWanted(conditionCheck: Boolean): Boolean = !conditionCheck

        /**
         * The steps and sequence of [delete]: cancel the plan → disable the shortcut → remove from the capsule → delete the storage. The withdrawal plan ends here (throw it out and delete nothing);
         * You can't get the capsules off the grid, you can't get rid of them, you can't get them off the grid, you can't get them off the log.
         */
        internal fun deleteSteps(removeFeeds: () -> Unit, disableShortcut: () -> Unit, unpin: () -> Unit,
            deleteStore: () -> Unit): Throwable? {
            removeFeeds()
            disableShortcut()
            val unpinError = runCatching(unpin).exceptionOrNull()
            deleteStore()
            return unpinError
        }

        /**
         * The small application bound to [conversationId]: first identify the one bound to itself; if not, then identify the one bound to the same foreground conversation (the foreground dialogue itself, it dispatches active sub-conversations,
         * [parentOf] gives the foreground dialog to which the child dialog belongs), and takes the last one in the registration (the most recently created or bound one).
         * The small application built in the front desk conversation is tied to the sub-conversation that built it; the "change" opens up the conversation that it belongs to, and the user's comments there are being followed by a new sub-conversation
         * That new sub-conversation is also an iterative conversation of this small application. The registration remains unchanged, and the binding is still recorded in the original conversation (the Run of the data source is still written there).
         */
        internal fun boundInDesk(entries: List<MiniAppEntry>, conversationId: String, parentOf: (String) -> String?): String? {
            entries.lastOrNull { it.conversationId == conversationId }?.let { return it.id }
            val desk = parentOf(conversationId) ?: conversationId
            return entries.lastOrNull { e -> e.conversationId?.let { (parentOf(it) ?: it) == desk } == true }?.id
        }

        @Volatile private var instance: MiniApps? = null

        fun get(context: Context): MiniApps = instance ?: synchronized(this) {
            instance ?: MiniApps(context).also { instance = it }
        }
    }
}
