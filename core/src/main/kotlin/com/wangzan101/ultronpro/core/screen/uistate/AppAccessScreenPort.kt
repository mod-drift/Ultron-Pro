package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.device.access.AppAccessDenied
import com.wangzan101.ultronpro.core.device.access.AppAccessPolicy
import com.wangzan101.ultronpro.core.device.access.AppAccessState
import kotlinx.coroutines.delay

/**
 * Application access boundary for mobile ports: Each [ScreenPort] member is explicitly written here (without `by` delegation), so members added later on the port will not be missed without verification;
 * Each member checks this point in the test.
 *
 * Verify the ownership of the front-end window before and after screen reading and actions; Open by target (App, share, link to specified app) and only look at the target.
 * Window probe [packages] read-only affiliation, does not capture content, and does not create screens for inspection. When the ban list is empty, do nothing.
 *
 * Fewer Window Questions: [snapshot], [peek] Directly verify the window ownership on the screen you read, no additional questions asked; When given [windowToken] (the count that changes whenever the window changes),
 * The verified result is used immediately if the window does not change, the list does not change, and does not exceed [CHECK_TTL_MS] (the screenshot immediately following the same screen read, or the frame of the preview frame).
 */
class AppAccessScreenPort(
    private val inner: ScreenPort,
    override val appAccess: AppAccessPolicy,
    private val packages: suspend () -> List<String?>,
    private val protectedUi: () -> Boolean = { false },
    private val ownPackage: String? = null,
    private val windowToken: (() -> Long)? = null,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : ScreenPort {
    /** The window count at the last check, list versions, whether ULTRON-PRO is protecting its own interface, and the moment. */
    private class Verified(val token: Long, val revision: Long, val guarded: Boolean, val at: Long)

    @Volatile private var verified: Verified? = null

    override suspend fun checkAppAccess() {
        val state = appAccess.current()
        val guarded = protectedUi()
        if (state.blocked.isEmpty() && !guarded) return
        if (stillVerified(state, guarded)) return
        val token = windowToken?.invoke()
        verify(state, packages(), guarded, token)
    }

    private fun stillVerified(state: AppAccessState, guarded: Boolean): Boolean {
        val v = verified ?: return false
        val token = windowToken?.invoke() ?: return false
        return v.token == token && v.revision == state.revision && v.guarded == guarded && clock() - v.at <= CHECK_TTL_MS
    }

    /** Check the attribution of these windows [found]; If you can't identify the owner, ask the window again after a while. Passed and recorded, for continued use by [stillVerified]. */
    private suspend fun verify(state: AppAccessState, found: List<String?>, guarded: Boolean, token: Long?) {
        verified = null
        var s = state
        var targets = found
        var t = token
        if (s.blocked.isNotEmpty() && targets.any { it.isNullOrBlank() }) {
            delay(RETRY_MS)
            t = windowToken?.invoke()
            targets = packages()
            s = appAccess.current()
        }
        for (pkg in targets) {
            if (guarded && ownPackage != null && pkg == ownPackage) throw AppAccessDenied("app_access_protected", pkg)
            s.denial(pkg)?.let { throw it }
        }
        verified = t?.let { Verified(it, s.revision, guarded, clock()) }
    }

    /** Read a screen: Whatever you read, you take the window ownership and verify it after reading; Return the window when the port does not provide a window. */
    private suspend fun observed(read: suspend () -> ScreenSnapshot): ScreenSnapshot {
        val state = appAccess.current()
        val guarded = protectedUi()
        if (state.blocked.isEmpty() && !guarded) return read()
        // Count first: If the window changes during reading, it will not be used next time
        val token = windowToken?.invoke()
        val snap = read()
        verify(appAccess.current(), snap.accessPackages() ?: packages(), guarded, token)
        return snap
    }

    private suspend fun <T> checked(body: suspend () -> T): T {
        checkAppAccess()
        val value = body()
        checkAppAccess()
        return value
    }

    private fun target(packageName: String) {
        appAccess.current().denial(packageName)?.let { throw it }
    }

    // ---------- Screen Reading ----------
    override suspend fun snapshot() = observed { inner.snapshot() }
    override suspend fun peek() = observed { inner.peek() }
    override suspend fun screenshotPng() = checked { inner.screenshotPng() }
    override suspend fun readVisibleText() = checked { inner.readVisibleText() }
    override suspend fun frameGrid() = checked { inner.frameGrid() }
    override suspend fun skipScan(thorough: Boolean, ids: List<String>) = checked { inner.skipScan(thorough, ids) }
    override val splashMemory get() = inner.splashMemory
    override suspend fun pageContent(cap: Int) = checked { inner.pageContent(cap) }
    override suspend fun clickSkip(key: Int) = checked { inner.clickSkip(key) }
    override fun uiChanges() = inner.uiChanges()
    override suspend fun tapSkip(x: Int, y: Int) = checked { inner.tapSkip(x, y) }
    override suspend fun isProtected() = checked { inner.isProtected() }
    override suspend fun checkScreen() = checked { inner.checkScreen() }

    // ---------- Actions on the current screen ----------
    override suspend fun tapRef(ref: String, snapshotId: String) = checked { inner.tapRef(ref, snapshotId) }
    override suspend fun tapXY(x: Int, y: Int) = checked { inner.tapXY(x, y) }
    override suspend fun doubleTapRef(ref: String, snapshotId: String) = checked { inner.doubleTapRef(ref, snapshotId) }
    override suspend fun doubleTapXY(x: Int, y: Int) = checked { inner.doubleTapXY(x, y) }
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) = checked { inner.longPressRef(ref, snapshotId, holdMs) }
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = checked { inner.longPressXY(x, y, holdMs) }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = checked { inner.typeText(ref, snapshotId, text) }
    override suspend fun clearText(ref: String?, snapshotId: String?) = checked { inner.clearText(ref, snapshotId) }
    override suspend fun typeAt(x: Int, y: Int, text: String) = checked { inner.typeAt(x, y, text) }
    override suspend fun clearAt(x: Int, y: Int) = checked { inner.clearAt(x, y) }
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = checked { inner.scroll(ref, snapshotId, down) }
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = checked { inner.swipe(x1, y1, x2, y2, durationMs) }
    override suspend fun idleScroll(fraction: Double) = checked { inner.idleScroll(fraction) }
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long) = checked { inner.gesture(paths, durationMs) }
    override suspend fun back() = checked { inner.back() }
    override suspend fun pressKey(keyCode: Int) = checked { inner.pressKey(keyCode) }
    override suspend fun setWheel(ref: String, snapshotId: String, value: String) = checked { inner.setWheel(ref, snapshotId, value) }

    // ---------- Waiting and Events ----------
    override suspend fun uiRevision(): Long? = checked { inner.uiRevision() }
    override suspend fun waitStable(timeoutMs: Long) = checked { inner.waitStable(timeoutMs) }
    override suspend fun awaitChange(timeoutMs: Long) = checked { inner.awaitChange(timeoutMs) }
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long) = checked { inner.waitFor(condition, value, timeoutMs) }
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long) = checked { inner.nextEvent(kind, packageName, timeoutMs) }
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int) =
        checked { inner.watchEvents(kind, packageName, durationMs, maxEvents) }

    // ---------- Open by target: Leave restricted apps and only see the target ----------
    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult {
        target(packageName)
        return inner.openApp(packageName, cold)
    }

    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean): ActionResult {
        target(packageName)
        return inner.openAppCopy(packageName, userId, cold)
    }

    override suspend fun shareText(packageName: String, text: String): ActionResult {
        target(packageName)
        return inner.shareText(packageName, text)
    }

    /** Whether audio can be shared depends on whether the port inside is implemented, without touching the interface; Real sharing is done by target app and listed. */
    override val canShareAudio: Boolean get() = inner.canShareAudio

    override suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult {
        target(packageName)
        return inner.shareAudio(packageName, path, text)
    }

    /** Whether you can share images depends only on whether the port inside is implemented, without touching the interface; Real sharing is done by target app and listed. */
    override val canShareImage: Boolean get() = inner.canShareImage

    override suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult {
        target(packageName)
        return inner.shareImage(packageName, path, text)
    }

    /** Video sharing is just like images: only look at implementation, don't touch the interface. */
    override val canShareVideo: Boolean get() = inner.canShareVideo

    override suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult {
        target(packageName)
        return inner.shareVideo(packageName, path, text)
    }

    /** If you specify the app, check here; Unspecified apps are selected and taken over by port (only the port knows who opened it). */
    override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult {
        packageName?.let(::target)
        return inner.openLink(action, uri, packageName)
    }

    /** Waiting for occupancy registration, no screen reading; Just like when opening the target photo, you can check first; if it's a restricted app, don't wait and reject it on the spot. */
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait {
        target(packageName)
        return inner.awaitAppFree(packageName, userId, timeoutMs)
    }

    /** Apps that take over are selected by port (only the port knows who connected it); After completion, the front desk will verify the results as usual through the execution entrance. */
    override suspend fun systemAction(action: SystemAction) = inner.systemAction(action)

    // ---------- Transfers as-is without touching any app interfaces----------
    override suspend fun systemCommand(command: String) = inner.systemCommand(command)
    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>) = inner.bulkCalendarInsert(events)
    override suspend fun listApps() = inner.listApps()
    override suspend fun otherProfiles() = inner.otherProfiles()
    override suspend fun appCopies() = inner.appCopies()
    override val afterTask: AfterTaskMarks? get() = inner.afterTask
    /** Before and after taking over, check the list: if the app is restricted, it will still be rejected, but the model can be restored to presentToUser. */
    override suspend fun takeUserApp() = checked { inner.takeUserApp() }
    override suspend fun presentToUser() = inner.presentToUser()

    companion object {
        /** If you can't identify a window, ask again every time (it takes a while for a newly opened window to be read). */
        const val RETRY_MS = 100L

        /** How long can the verification result be used at most if the window remains unchanged? Caught the window incident for that short delay. */
        const val CHECK_TTL_MS = 1_000L
    }
}

/**
 * The ownership of each App window on this screen follows the same port as the probe: if there is an App window, that is their package name (if the root node cannot be read, it is null);
 * When there is no app window, the frontend app is recognizable; if not, it means the screen is empty (empty list). If the port is not specified as a window level (web page, test port), it is null; the caller should ask separately.
 */
internal fun ScreenSnapshot.accessPackages(): List<String?>? {
    val apps = windows.filter { it.type == "application" }
    if (apps.isNotEmpty()) return apps.map { it.packageName }
    if (hasWindow) return null
    return listOfNotNull(unreadableApp)
}
