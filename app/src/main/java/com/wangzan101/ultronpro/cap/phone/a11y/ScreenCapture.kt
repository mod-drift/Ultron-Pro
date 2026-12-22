package com.wangzan101.ultronpro.cap.phone.a11y

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.ultronpro.core.screen.uistate.OpenedElsewhere
import com.wangzan101.ultronpro.core.screen.uistate.ScreenCheck
import com.wangzan101.ultronpro.core.screen.uistate.ScreenDiagnosis
import com.wangzan101.ultronpro.core.screen.uistate.ScreenEvent
import com.wangzan101.ultronpro.core.screen.uistate.ScreenFacts
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import com.wangzan101.ultronpro.core.screen.visual.FrameGrid
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Screen reading / screenshot / interface event: read the Agent virtual screen into snapshots and text, capture frames, and monitor interface events.
 * Fields and methods of shared [AndroidScreen] are accessed via [screen] backreferences.
 */
internal class ScreenCapture(private val screen: AndroidScreen) {

    internal fun windows() = screen.a11y.windowsOn(screen.displayId)
    /**
     * Window probe for application access: the ownership of each App window on the screen, only the package name of the root node can be read, and the content cannot be read. The item whose root node cannot be read is null (its ownership is unknown);
     * When there is no App window, it is the App with the top task, and if there is no App window, the screen is empty (empty list). The rules are consistent with the window ownership in the screen reading results.
     */
    suspend fun accessPackages(): List<String?> = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext emptyList()
        val packages = windows().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .map { it.root?.packageName?.toString() }
        packages.ifEmpty { listOfNotNull(foregroundTaskPackage()) }
    }

    internal fun read() = ScreenReader.read(windows(), screen.screenWidth, screen.screenHeight)
    internal fun treeHash() = ScreenReader.hash(windows())

    /** Create the screen on demand when explicitly using system commands or event tools; common tasks are not created until the first time the app is opened. */
    suspend fun ensureDisplay() { screen.display.get() }

    // ---------- Read screen ----------

    suspend fun snapshot(): ScreenSnapshot = capture(register = true)

    //Do not enter the number registration table: the latest ref in the model is still valid
    suspend fun peek(): ScreenSnapshot = capture(register = false)

    internal suspend fun capture(register: Boolean): ScreenSnapshot = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext ScreenSnapshot(snapshotId(), null, emptyList(), screen.screenWidth, screen.screenHeight, hasWindow = false)
        // The last action was taken a little while ago on the user screen: to move back and read it (only on this screen, not in the eye of the impact)
        val late = if (register) screen.spill.lateSpill() else null
        val r = read()
        val after = treeHash()
        val foreground = if (r.topPackage == null) foregroundTaskPackage() else null
        val snap = NodeSnapshot(snapshotId(), r.entries)
        if (register) screen.ids.put(snap)
        ScreenSnapshot(
            snapshotId = snap.id,
            packageName = r.topPackage,
            elements = r.entries.map { entry ->
                entry.element
            },
            width = screen.screenWidth,
            height = screen.screenHeight,
            changedDuringRead = after != r.hash,
            hasWindow = r.anyAppWindow,
            unreadableApp = foreground,
            windows = r.windows,
            // And waiting for the user to pick on the main screen: let's just say it
            opened = late?.opened ?: screen.spill._userPick.value?.let { OpenedElsewhere(it.packageName, it.app, pulledBack = false, picker = true) },
            // The black frame only indicates that the image is not available and that the screen screen cannot be claimed as such; the reading screen elements can still be used as a path to downgrade.
            captureError = if ((r.anyAppWindow || foreground != null) && frameServable() && screen.frameBlack() == true)
                ScreenDiagnosis.DISPLAY_CAPTURE_UNAVAILABLE else null,
        )
    }

    /**
     * When the window content cannot be read (security window, startup screen, displayed elsewhere), press the top task on the Agent screen to identify which App is in the foreground;
     * If the screen has not been built yet, there is no task, or it cannot be asked, it will be null.
     */
    internal fun foregroundTaskPackage(): String? {
        if (!screen.hasDisplay) return null
        val task = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        if (task < 0) return null
        return runCatching { screen.shell.packageOfTask(task) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * The App at the top of the ULTRON-PRO screen (package name, task, and user) will be given once for every change: first when subscribing, and then when the window changes (a new page is opened,
     * Click another App and another top) from another App. The screen is not built and is not given when there is no task. Ask for a helper on the line of the caller.
     */
    fun foregroundApps(): Flow<AndroidScreen.TargetApp> = flow {
        emit(Unit)
        emitAll(screen.a11y.windowChanges())
    }.conflate().mapNotNull {
        if (!screen.hasDisplay) return@mapNotNull null
        val task = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        if (task < 0) return@mapNotNull null
        val pkg = runCatching { screen.shell.packageOfTask(task) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        AndroidScreen.TargetApp(pkg, task, screen.userOf(task))
    }.distinctUntilChanged { a, b -> a.packageName == b.packageName && a.userId == b.userId }

    suspend fun screenshotPng(): ByteArray? = withContext(Dispatchers.IO) {
        // The black map does not have any visual information available, nor can it distinguish between a secure window and a synthesis failure; it is not given to a model or OCR.
        if (!frameServable() || screen.frameBlack() == true) return@withContext null
        screen.display.current?.latestFramePng()
    }
    /** Can the latest frame of the Agent screen be given to the model at this moment: it will not be given if the new frame has not been received after startup, and will not be released until the new frame arrives. */
    internal fun frameServable(): Boolean = when (FrameFreshness.serve({ screen.display.current?.lastFrameAt() }, screen.frameGuardSince)) {
        FrameFreshness.Serve.Guarded -> false
        FrameFreshness.Serve.Fresh -> {
            screen.frameGuardSince = null
            true
        }
    }

    /** Wait for the first frame after this screen change; continue to maintain protection until it waits, and old frames cannot be released. */
    internal suspend fun awaitFrameAfter(startedAt: Long) {
        screen.frameGuardSince = startedAt
        if (FrameFreshness.awaitNewFrame(
                { SystemClock.uptimeMillis() },
                ::delay,
                { screen.display.current?.lastFrameAt() },
                startedAt,
            )
        ) screen.frameGuardSince = null
    }

    /**
     * Recognize text on the screen. There are almost no accessibility issues in the self-drawing interface. When the incident is quiet, the screen may still be transitioning: wait for the screen to stop before recognizing it; if the whole page is changed during the recognition process, press the new page and then recognize it again.
     * (See [StillFrameRead] for rules). Partially moving parts (animated avatars, cursors) will not affect the position of the words, so you can use them as they are and no longer throw them away entirely.
     */
    suspend fun readVisibleText(): List<VisibleTextLine>? = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay || !frameServable() || screen.frameBlack() == true) return@withContext null
        StillFrameRead.read(SystemClock::uptimeMillis, { delay(it) }, screen::frameSignature) {
            screen.display.current?.latestFrameBitmap()?.let { PhoneOcr.read(it) }
        }
    }

    suspend fun frameGrid(): FrameGrid? = withContext(Dispatchers.IO) {
        if (!frameServable()) return@withContext null
        val bmp = screen.display.current?.frames?.value ?: return@withContext null
        runCatching { FrameGrid.sample(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    suspend fun checkScreen(): ScreenCheck = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext ScreenDiagnosis.classify(
            ScreenFacts(currentApp = null, hasWindow = false, readableElements = 0, changing = false, blackFrames = emptyList(), texts = emptyList(), passwordField = false),
        )
        // See if the interface is quiet: the change is still loading
        val quiet = screen.withEventClock { clock -> clock.awaitQuiet(AndroidScreen.QUIET_MS, AndroidScreen.CHECK_CAP_MS) }
        // Watch it twice when it's quiet; the whole picture is not available, and black pixels are not used as evidence of a screen
        val black = mutableListOf<Boolean>()
        screen.frameBlack()?.let(black::add)
        if (quiet) {
            screen.withEventClock { clock -> clock.awaitQuiet(AndroidScreen.SECOND_LOOK_QUIET_MS, AndroidScreen.SECOND_LOOK_CAP_MS) }
            screen.frameBlack()?.let(black::add)
        }
        val r = read()
        ScreenDiagnosis.classify(
            ScreenFacts(
                currentApp = r.topPackage,
                hasWindow = r.hasAppWindow,
                anyWindow = r.anyAppWindow,
                readableElements = r.entries.count { it.element.meaningful },
                changing = !quiet,
                blackFrames = black,
                texts = r.texts,
                passwordField = r.passwordField,
                foregroundApp = if (r.topPackage == null) foregroundTaskPackage() else null,
            ),
        )
    }

    suspend fun waitStable(timeoutMs: Long): Boolean = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext true
        screen.withEventClock { clock -> clock.awaitQuiet(AndroidScreen.QUIET_MS, timeoutMs) }
    }

    /** The next interface event of this virtual screen (hovering is not included); wait for the time limit to expire before the screen is opened. */
    suspend fun awaitChange(timeoutMs: Long): Boolean = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) { delay(timeoutMs.coerceAtLeast(0)); return@withContext false }
        withTimeoutOrNull(timeoutMs.coerceAtLeast(0)) { screen.a11y.eventsFor(screen.displayId).first { it.eventType and AndroidScreen.IGNORED_EVENTS == 0 } } != null
    }

    suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext false
        if (condition == "stable") return@withContext waitStable(timeoutMs)
        if (condition !in setOf("appear", "disappear", "activity") || value.isNullOrBlank()) return@withContext false
        coroutineScope {
            val changed = Channel<Boolean>(Channel.CONFLATED)
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                screen.a11y.eventsFor(screen.displayId).collect { event ->
                    if (condition == "activity" && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                        event.className?.toString()?.contains(value, true) == true) changed.trySend(true)
                    else if (condition != "activity") changed.trySend(false)
                }
            }
            try {
                fun matched(): Boolean = when (condition) {
                    "activity" -> runCatching { screen.shell.topActivity(screen.displayId)?.contains(value, true) == true }.getOrDefault(false)
                    else -> {
                        val r = read()
                        val exists = r.windows.any { w ->
                            w.title?.contains(value, true) == true || w.nodes.any { n -> containsText(n, value) }
                        } || r.texts.any { it.contains(value, true) }
                        exists == (condition == "appear")
                    }
                }
                if (matched()) return@coroutineScope true
                withTimeoutOrNull(timeoutMs.coerceAtLeast(0)) {
                    while (true) {
                        val activityEvent = changed.receive()
                        if (condition == "activity") {
                            if (activityEvent) return@withTimeoutOrNull true
                        } else if (matched()) return@withTimeoutOrNull true
                    }
                    @Suppress("UNREACHABLE_CODE") false
                } ?: false
            } finally { job.cancel(); changed.close() }
        }
    }

    internal fun containsText(node: com.wangzan101.ultronpro.core.screen.uistate.UiTreeNode, text: String): Boolean =
        (!node.secret && (node.text?.contains(text, true) == true || node.description?.contains(text, true) == true)) ||
            node.children.any { containsText(it, text) }

    suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = withContext(Dispatchers.IO) {
        if (kind == "notification") return@withContext withTimeoutOrNull(timeoutMs) {
            screen.a11y.notificationEvents().first { packageName == null || it.packageName == packageName }
        }
        if (!screen.hasDisplay) return@withContext null
        withTimeoutOrNull(timeoutMs) {
            val event = screen.a11y.eventsFor(screen.displayId).first { e ->
                (packageName == null || e.packageName?.toString() == packageName) && when (kind) {
                    "window" -> e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                    "content" -> e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || e.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                    else -> true
                }
            }
            ScreenEvent(AccessibilityEvent.eventTypeToString(event.eventType), event.packageName?.toString(), event.text.joinToString(" ").take(2_000))
        }
    }

    suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> = withContext(Dispatchers.IO) {
        if (kind != "notification" && !screen.hasDisplay) return@withContext emptyList()
        val collected = mutableListOf<ScreenEvent>()
        val stream = if (kind == "notification") screen.a11y.notificationEvents().filter { packageName == null || it.packageName == packageName }
        else screen.a11y.eventsFor(screen.displayId)
            .filter { event ->
                (packageName == null || event.packageName?.toString() == packageName) && when (kind) {
                    "window" -> event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                    "content" -> event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                    else -> true
                }
            }
            .map { event -> ScreenEvent(AccessibilityEvent.eventTypeToString(event.eventType), event.packageName?.toString(),
                event.text.joinToString(" ").ifBlank { event.className?.toString().orEmpty() }.take(2_000)) }
        withTimeoutOrNull(durationMs) { stream.take(maxEvents).collect { collected += it } }
        collected
    }
}
