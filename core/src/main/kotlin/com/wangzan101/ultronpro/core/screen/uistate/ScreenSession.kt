package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.tool.StepTimer
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.screen.visual.FrameDiff
import com.wangzan101.ultronpro.core.screen.visual.FrameGrid
import com.wangzan101.ultronpro.core.screen.visual.Recall
import com.wangzan101.ultronpro.core.screen.visual.Shots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import com.wangzan101.ultronpro.core.screen.vision.LocateRegistry
import com.wangzan101.ultronpro.core.screen.vision.Locator
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.core.screen.observation.InputHints
import com.wangzan101.ultronpro.core.screen.observation.Look
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.Trust
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.HINT_PROTECTED
import com.wangzan101.ultronpro.core.tool.HINT_DISPLAY_CAPTURE
import com.wangzan101.ultronpro.core.tool.MAX_READ_CHARS
import com.wangzan101.ultronpro.core.tool.NOTE_CHANGED_DURING_READ
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.okObj
import com.wangzan101.ultronpro.core.net.UrlHost

internal const val MAX_ELEMENTS = 200
/** The maximum number of differences can be received after a full screen. */
private const val MAX_CHAIN_DIFFS = 5
/** The upper limit for stable interface after writing operation and before reading screen. */
private const val INLINE_SETTLE_MS = 1500L
/** OCR is a screen reading supplement and cannot block the next model call indefinitely. */
private const val OCR_WAIT_MS = 2000L
/** When the tree is not enough, the text on the screen is the main material: wait a while (the port needs to wait until the screen stops before recognizing it). */
private const val OCR_WAIT_POOR_MS = 5000L
/** For irreversible determination, the element must be found according to the screen reading to which ref belongs, leaving the most recent ones. */
private const val RECENT_SNAPSHOTS = 8
/** Remember how many snapshotIds have been issued. */
private const val ISSUED_MEMORY = 256
/** The phrase "to the limit" was left at most for this long. */
private const val LIMIT_TEXT_MAX = 120
/** When reading an empty tree at one time, waiting for so long and then rereading it again: the window has just been cut away, is being redrawn, and has not yet spit out the node, all will make the screen temporarily empty. */
private const val BLANK_RETRY_MS = 300L

/** find_visually finds a point: what you are looking for, the original text given, the words seen by the visual model; irreversible determination must be looked at. [unverified]: Just looking at pictures, without supporting evidence. */
internal class Located(val target: String, val text: String?, val seen: String?, val unverified: Boolean = false)

/**
 * The screen reading status of a screen: stable number, the screen and difference chain recently obtained by the model, the last few screen readings, and the points found by looking at the picture. One copy per screen,
 * Only use your own set of screen tools; the screen number is shared with the review screens ([shots]).
 */
internal class ScreenSession(
    val surface: Surface,
    stableRefs: Boolean,
    private val visionEnabled: Boolean,
    private val recordFrames: Boolean,
    /** The last interface text read (shared by several screens); if it is the same as it is read after the action, it will not be remembered again. */
    private val lastRead: () -> String?,
    val shots: Shots,
    vision: VisionService? = null,
    private val adaptiveVision: Boolean = false,
) {
    /** Mobile model results are not truncated by the number of elements; the web page still uses its own output budget. */
    private val modelElementsLimit get() = if (surface.id == "phone") Int.MAX_VALUE else MAX_ELEMENTS
    val screen: ScreenPort get() = surface.screen
    private var textOnlyDepth = 0

    /** Only the text and status are left inside the composite phone command, and the model will request the picture when needed. */
    suspend fun <T> textOnly(block: suspend () -> T): T {
        textOnlyDepth++
        try { return block() } finally { textOnlyDepth-- }
    }

    val stabilizer = if (stableRefs) RefStabilizer(surface.family.snapshotPrefix) else null
    /** The last screen obtained by the model (observe or screen in the write operation result), the base of the difference. */
    private var shown: ModelSnapshot? = null
    /** The snapshotId of the latest full screen and subsequent differences: the difference requires the entire chain to be understood. If one is missing, the full screen will be sent. */
    private val chain = mutableListOf<String>()
    /** The screen reading snapshotId that can still be seen by the model at this moment; null means that the loop has not been told yet (all can be seen). */
    var visible: Set<String>? = null
    var lastSnapshot: ScreenSnapshot? = null
    val recentSnapshots = ArrayDeque<ScreenSnapshot>()
    val readAt = mutableMapOf<String, Long>()
    /** The snapshotId sent by this screen (longer than [RECENT_SNAPSHOTS]: the model may use a very early number). */
    private val issued = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > ISSUED_MEMORY
    }

    /** find_visually found point (@vN) on this screen; cleared after any writing operation on this screen. */
    val located = LocateRegistry()
    val locatedInfo = mutableMapOf<String, Located>()
    /** Viewed after the last write operation describe: The coordinate clicks during this period are treated as points obtained from the picture. */
    var described = false
    val locator = vision?.let { Locator(screen, it, located, surface.family) }

    fun clearLocated() { located.clear(); locatedInfo.clear(); described = false }

    private var accessRevision = screen.appAccess.current().revision

    suspend fun checkAppAccess(current: Boolean = true) {
        val state = screen.appAccess.current()
        if (state.revision != accessRevision) {
            clearLocated()
            clearPrimed()
            lastSnapshot = null
            recentSnapshots.clear()
            readAt.clear()
            shown = null
            chain.clear()
            stale = true
            accessRevision = state.revision
        }
        if (current) screen.checkAppAccess()
    }

    /** This snapshotId (read the screen, or find the point by looking at the picture) is issued by this screen. */
    fun owns(snapshotId: String): Boolean = snapshotId in issued || located.has(snapshotId)

    /** This screen has been read several times (reading of the registration number); when judging the effect, it will be known whether it has been read after the action. */
    var reads = 0
        private set

    /**
     * The last screen in the model is outdated: the interface changes after the action, and the result does not have the screen back after the action. The next screen is used to be true.
     */
    var stale = false
        private set

    /** ULTRON-PRO moved the screen itself (sliding a few times): the screen is not allowed in the model ' s hands and is marked out of date. */
    fun movedByUltronPro() { stale = true }

    /**
     * Read a screen and register a number. [internal]: Not for the model (when the description is used to target), which is not obsolete;
     * This screen as it is left behind by the action.([probe] Use it.,Don't read it again.)。
     * When an empty tree is read once, it will wait for [BLANK_RETRY_MS] to read again, using the time when the content is read: the instantaneous failure to read should not be regarded as the screen is really empty.
     */
    suspend fun snapshot(internal: Boolean = false): ScreenSnapshot = screen.snapshot().let { first ->
        // Read the empty tree once: wait and read it again. If it is empty twice, it will be handed over to the judgment. If the page cannot be read immediately, the entire screen should not be judged as unusable and the model should be forced to perform OCR on the entire page.
        val second = if (blankTree(first)) {
            delay(BLANK_RETRY_MS)
            screenAttempt { screen.snapshot() }
        } else null
        (if (second != null && !blankTree(second)) second else first).let { p ->
            (stabilizer?.next(p)?.screen ?: p).also { primed = if (internal) it.snapshotId to p else null }
        }
    }.also {
        reads++
        if (!internal) stale = false
        lastSnapshot = it
        recentSnapshots.addLast(it)
        readAt[it.snapshotId] = System.currentTimeMillis()
        issued[it.snapshotId] = Unit
        while (recentSnapshots.size > RECENT_SNAPSHOTS) recentSnapshots.removeFirst().snapshotId.let { id -> readAt.remove(id) }
    }

    /** There is not a single element with a name in the tree on this screen: it has probably just been cut away/is being redrawn/the nodes have not been spit out yet. It is worth reading again. */
    private fun blankTree(s: ScreenSnapshot): Boolean {
        if (s.protected) return false
        // (a) The window does not read (unreadableApp) again: it is the continuous state of accessibility or access, not the node has not yet been spitted and read again;
        // Put it as a matter of moment to wait for every reading on this App screen to read again.
        if (s.unreadableApp != null) return false
        if (!s.hasWindow) return false
        val named = s.elements.count { it.name.isNotBlank() }
        return s.elements.isEmpty() || (named == 0 && s.elements.size <= 1)
    }

    /** Read a new screen at this time without registering the number or changing the screen in the hands of the model; it cannot be read as null. */
    suspend fun peek(): ScreenSnapshot? = screenAttempt { screen.peek() }

    suspend fun observe(withImage: Boolean, adaptiveImage: Boolean = false, recordFrame: Boolean = true): ToolExecution {
        val s = snapshot()
        val (tree, ocr, ocrStatus) = readTree(s)
        val imageReason = if (adaptiveImage && tree.poor) tree.reason else null
        val sendImage = withImage || imageReason != null
        stabilizer?.latest?.let { shown = it; chain.clear(); chain += it.snapshotId }
        val seen = interfaceRead(s, ocr.orEmpty())
        val (elements, hidden) = ScreenJson.elements(s, modelElementsLimit)
        val shotId = shots.next()
        val content = okObj {
            val w = s.web
            if (w == null) put("currentApp", s.packageName ?: s.unreadableApp)
            else { put("currentSite", UrlHost.of(w.url)); put("url", w.url); put("title", w.title); put("tabId", w.tabId) }
            w?.dialog?.let { put("dialog", dialogJson(it)) }
            put("snapshotId", s.snapshotId)
            put("screenshotId", shotId)
            imageReason?.let { put("imageReason", it) }
            quality(tree)?.let { put("treeQuality", it) }
            ocrStatus?.let { put("ocr", it) }
            put("screenChangedDuringRead", s.changedDuringRead)
            if (s.changedDuringRead) put("note", NOTE_CHANGED_DURING_READ)
            s.opened?.let { put("opened", openedJson(it)) }
            if (s.captureError != null) {
                put("captureError", s.captureError)
                put("hint", HINT_DISPLAY_CAPTURE)
            }
            else if (s.protected) { put("protected", true); put("hint", HINT_PROTECTED) }
            else if (unreadable(s) != null && ocr.isNullOrEmpty()) {
                put("readable", false)
                // Window cannot be read as if the image is not available: it cannot be covered with Back or sent to the user if there is a screenshot and visual positioning.
                put("hint", unreadableHint(s, tree, ocrStatus))
            }
            else if (s.packageName == null && s.elements.isEmpty() && !s.hasWindow) put("hint", Feedback[surface.family.emptyHint])
            else treeHint(tree, ocrStatus)?.let { put("hint", it) }
            put("viewport", buildJsonObject { put("width", s.width); put("height", s.height) })
            put("elements", elements)
            if (surface.id == "phone" && s.windows.isNotEmpty()) put("tree", UiTreeJson.windows(s))
            ocr?.let { put("visibleText", VisibleText.json(it)) }
            if (surface.id == "phone") ScreenMap.json(s, ocr.orEmpty())?.let { put("screenMap", it) }
            val omitted = s.web?.omitted ?: 0
            put("truncated", hidden > 0 || omitted > 0)
            if (omitted > 0) put("omitted", hidden + omitted)
        }
        // No protected or continuous black-all frame gives visual models; the latter still retain readable controls for downgrade.
        val png = if ((sendImage && textOnlyDepth == 0 || (recordFrames && recordFrame && textOnlyDepth == 0)) &&
            !s.protected && s.captureError == null) screen.screenshotPng() else null
        // Only the main model can see the chart; payment pages and regular pages are treated according to the same rule
        val kept = png?.takeIf { visionEnabled }
        shots.remember(Recall(shotId, shots.step, s.packageName, kept, observationText(s, ocr.orEmpty())))
        val image = png.takeIf { sendImage }
        return ToolExecution(content, image = image, frame = png, imageIds = listOfNotNull(image?.let { shotId }), observations = listOf(seen))
    }

    /**
     * The main model can view a frame of the screen at the moment (original image) and its screenshotId, and register it for review. Same rules as screen reading:
     * The protected page will not be screenshot; if there is no App on the screen and the screenshot cannot be taken, it will be null.
     */
    /** Local playback frame: does not rely on the model for viewing pictures, does not register the model screenshot number, and does not update the screen reading status. */
    suspend fun playbackFrame(): ByteArray? = kotlinx.coroutines.withTimeoutOrNull(1_000L) {
        if (!recordFrames || textOnlyDepth != 0) return@withTimeoutOrNull null
        screenAttempt {
            screen.checkAppAccess()
            val s = screen.peek()
            if (s.protected || !s.hasWindow || screen.isProtected()) null else screen.screenshotPng()
        }
    }

    suspend fun currentFrame(): Pair<ByteArray, Int>? {
        if (!visionEnabled) return null
        val s = screenAttempt { screen.peek() } ?: return null
        if (s.protected || s.captureError != null) return null
        if (s.packageName == null && s.elements.isEmpty() && !s.hasWindow) return null
        val png = screenAttempt { if (screen.isProtected()) null else screen.screenshotPng() } ?: return null
        val shotId = shots.next()
        shots.remember(Recall(shotId, shots.step, s.packageName, png, screenText(s)))
        return png to shotId
    }

    /**
     * The main model can display a screen after the action when viewing the picture: the picture and the element table must be at the same time. The model operates according to the ref/snapshotId in the element table, and the picture is only used for understanding.
     * The same as observe: the protected page does not send a picture; it is null when there is no app on the screen.
     */
    suspend fun currentView(): ToolDispatcher.Glance? {
        if (!visionEnabled && !adaptiveVision) return null
        val peeked = screenAttempt { screen.peek() } ?: return null
        if (peeked.packageName == null && peeked.elements.isEmpty() && !peeked.hasWindow) return null
        if (textOnlyDepth > 0) {
            val obs = screenAttempt { observe(withImage = false, recordFrame = false) } ?: return null
            val shotId = (obs.content["screenshotId"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
            return ToolDispatcher.Glance(JsonObject(obs.content - "ok"), null, shotId, obs.observations)
        }
        if (adaptiveVision) {
            val obs = screenAttempt { observe(withImage = false, adaptiveImage = visionEnabled) } ?: return null
            val shotId = (obs.content["screenshotId"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
            return ToolDispatcher.Glance(JsonObject(obs.content - "ok"), obs.image, shotId, obs.observations)
        }
        // First read the element table (register snapshotId), then press this screen to determine whether it can be intercepted: protected pages will not be intercepted
        val obs = screenAttempt { observe(withImage = false) } ?: return null
        val s = lastSnapshot ?: return null
        val shotId = (obs.content["screenshotId"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
        val png = if (s.protected || s.captureError != null) null else screenAttempt { obs.frame ?: if (screen.isProtected()) null else screen.screenshotPng() }
        // I'm looking back at this picture
        val recalls = shots.recalls
        if (png != null) recalls.indexOfLast { it.id == shotId }.takeIf { it >= 0 }?.let { i ->
            val r = recalls[i]; recalls[i] = Recall(r.id, r.step, r.app, png, r.elementsText)
        }
        return ToolDispatcher.Glance(JsonObject(obs.content - "ok"), png, shotId, obs.observations)
    }

    /** After the action is successful, the current screen is attached (the port has waited for the interface change in the action): the element table is put into the screen field, the screen is attached separately, and its screenshotId is written in the result. */
    suspend fun withFrame(r: ToolExecution): ToolExecution {
        val v = currentView() ?: return r
        return r.with(content = JsonObject(r.content + ("screen" to v.content) + ("screenshotId" to JsonPrimitive(v.imageId))), images = listOfNotNull(v.image),
            screenElements = v.content["elements"] as? JsonArray ?: r.screenElements, imageIds = if (v.image != null) listOf(v.imageId) else emptyList(),
            observations = r.observations + v.observations)
    }

    /**
     * After the write operation is successful: wait for the interface to be stable (upper limit [INLINE_SETTLE_MS]) and then read another screen. Compared with the last screen obtained by the model, the difference is put into the screen field.
     * Full volume is issued when base or the most recent full volume screen model is no longer visible. If the screen cannot be read, the action result will be returned as is.
     */
    suspend fun withScreen(r: ToolExecution, tap: Boolean): ToolExecution {
        // The events that are in the middle of reading screens or screens are checked before the next steps.
        val revision = if (tap && surface.id == "phone" && r.changed == true) screenAttempt { screen.uiRevision() } else null
        val stable: Boolean
        val cur = try {
            stable = StepTimer.settle { screen.waitStable(INLINE_SETTLE_MS) }
            snapshot()
            stabilizer!!.latest!!
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.rethrowAppAccess()

            return r
        }
        val v = visible
        // The biggest continuous difference is MAX_CHAIN_DIFFS: the longer the chain, the harder it is to read, the more to keep the round trip when it's compressed
        val seen = chain.isNotEmpty() && chain.size - 1 < MAX_CHAIN_DIFFS && (v == null || chain.all { it in v })
        val s = cur.screen
        val (tree, ocr, ocrStatus) = readTree(s)
        val shotId = shots.next()
        val diff = if (s.protected) {
            // No images and elements visible on protected pages; next start from full volume
            shown = null; chain.clear()
            buildJsonObject {
                put("snapshotId", cur.snapshotId); put("currentApp", s.packageName); put("full", false)
                put("protected", true); put("hint", HINT_PROTECTED)
                put("screenshotId", shotId)
            }
        } else {
            val d = InterfaceUpdate.between(shown, cur, seen, modelElementsLimit)
            shown = cur
            if (d["full"] == JsonPrimitive(true)) chain.clear()
            chain += cur.snapshotId
            JsonObject(d + ("screenshotId" to JsonPrimitive(shotId)) +
                (ocr?.let { mapOf("visibleText" to VisibleText.json(it)) } ?: emptyMap()) +
                (if (surface.id == "phone") ScreenMap.json(s, ocr.orEmpty())?.let { mapOf("screenMap" to it) } ?: emptyMap() else emptyMap()) +
                (if (s.changedDuringRead) mapOf("note" to JsonPrimitive(NOTE_CHANGED_DURING_READ)) else emptyMap()) +
                (s.opened?.let { mapOf("opened" to openedJson(it)) } ?: emptyMap()) +
                (s.web?.dialog?.let { mapOf("dialog" to dialogJson(it)) } ?: emptyMap()) +
                (quality(tree)?.let { mapOf("treeQuality" to JsonPrimitive(it)) } ?: emptyMap()) +
                (ocrStatus?.let { mapOf("ocr" to JsonPrimitive(it)) } ?: emptyMap()) +
                (s.captureError?.let { mapOf("captureError" to JsonPrimitive(it), "hint" to JsonPrimitive(HINT_DISPLAY_CAPTURE)) } ?:
                    (unreadable(s)?.takeIf { ocr.isNullOrEmpty() }?.let {
                        mapOf("readable" to JsonPrimitive(false), "hint" to JsonPrimitive(unreadableHint(s, tree, ocrStatus)))
                    } ?: treeHint(tree, ocrStatus)?.let { mapOf("hint" to JsonPrimitive(it)) } ?: emptyMap())))
        }
        val text = observationText(s, ocr.orEmpty())
        // Just like last time, you don't remember it again, so you don't have to squeeze out earlier
        val read = if (lastRead() != text) interfaceRead(s, ocr.orEmpty()) else null
        // Same rule as observe: no images available; only the main model can see the picture back
        val imageReason = if (adaptiveVision && visionEnabled && tree.poor) tree.reason else null
        val sendImage = visionEnabled && (!adaptiveVision || imageReason != null)
        val png = if ((recordFrames || sendImage) && textOnlyDepth == 0 && !s.protected && s.captureError == null) {
            screenAttempt { screen.screenshotPng() }
        } else null
        val kept = png?.takeIf { visionEnabled }
        shots.remember(Recall(shotId, shots.step, s.packageName, kept, text))
        // Old mode always has a picture; the hierarchical mode onlysamples the image when the element is clearly insufficient.
        val attach = kept?.takeIf { sendImage && r.images.isEmpty() }
        val shownDiff = if (imageReason == null) diff else JsonObject(diff + ("imageReason" to JsonPrimitive(imageReason)))
        return r.with(content = JsonObject(r.content + ("screen" to onSurface(shownDiff))),
            stableRevision = revision?.takeIf { stable && !s.changedDuringRead },
            frame = r.frame ?: png?.takeIf { recordFrames }, images = attach?.let { listOf(it) } ?: r.images,
            screenElements = ScreenJson.elements(s, modelElementsLimit).first, imageIds = if (attach != null) listOf(shotId) else r.imageIds).observing(read)
    }

    /** The interface status before the action (no registration number) and one frame of the picture are used to judge the effect; if it cannot be read, it is null. */
    class EffectProbe internal constructor(before: ScreenSnapshot?, frame: FrameGrid?) {
        var before: ScreenSnapshot? = before
            internal set
        var frame: FrameGrid? = frame
            internal set
    }

    /** The glance before this action is retained before the action is judged and the effect is judged: before the action starts, ULTRON-PRO will re-read it by [reprobe] when he moves the interface again. */
    private var pendingProbe: EffectProbe? = null

    /** The effect of this action has been judged (or not judged). */
    fun probeDone() { pendingProbe = null }

    /**
     * Before the action starts, ULTRON-PRO has moved the interface by itself (scrolling the page slightly while staying on the web page): Take a second look and treat it as the appearance before the action, so as not to count this scrolling as the effect of the action;
     * The screen is also not located in the model and is marked as obsolete. Nothing is done while the effect is being equated.
     */
    suspend fun reprobe() {
        val p = pendingProbe ?: return
        stale = true
        withTimeoutOrNull(EffectTuning.PROBE_MS) { p.before = peek(); p.frame = grid() }
    }

    /** The screen just read to find the target according to the description: the snapshotId and port of the model as they are; valid until taken away by [probe] or invalidated. */
    private var primed: Pair<String, ScreenSnapshot>? = null

    fun clearPrimed() { primed = null }

    /**
     * Take a look before taking action, it will cost at most [EffectTuning.PROBE_MS]; the part that is too late is null (then it will only be judged based on the fact of the port).
     * The action uses the screen that was just read according to the description ([snapshotId] matches). Use it instead of reading it again.
     */
    suspend fun probe(snapshotId: String? = null): EffectProbe {
        val ready = primed?.takeIf { it.first == snapshotId }?.second
        primed = null
        if (ready != null) {
            var frame: FrameGrid? = null
            withTimeoutOrNull(EffectTuning.PROBE_MS) { frame = grid() }
            return EffectProbe(ready, frame).also { pendingProbe = it }
        }
        var before: ScreenSnapshot? = null
        var frame: FrameGrid? = null
        withTimeoutOrNull(EffectTuning.PROBE_MS) { before = peek(); frame = grid() }
        return EffectProbe(before, frame).also { pendingProbe = it }
    }

    private suspend fun grid(): FrameGrid? = screenAttempt { screen.frameGrid() }

    /**
     * After the action is successful, determine its actual effect on the interface state (see [ActionEffect]), write it into the effect field of the result, and give prompts according to the effect; the changed result follows the effect.
     * If the action has been read (and read after [readsAtAction], that is, the interface is included in the result), use that copy. Otherwise: the port has already waited for the interface in the action (the report has not changed or the page has been silent)
     * Just take a look at it without waiting for the interface to stabilize (upper limit [EffectTuning.SETTLE_MS]). If it seems unchanged, wait for [EffectTuning.RECHECK_MS] to re-read (asynchronous update).
     * The entire judgment will take more than [EffectTuning.BUDGET_MS] at most, and when it comes time to draw conclusions based on the facts of the port. Read-only interface, take the picture, do not perform any action.
     * The interface changes and the result does not contain a new interface, the one in the tag model is obsolete ([stale]).
     */
    suspend fun withEffect(
        r: ToolExecution, probe: EffectProbe, verb: Verb, readsAtAction: Int, target: UiElement?, region: List<Int>?, typed: String?,
    ): ToolExecution {
        val c = r.content
        val opened = c["opened"] as? JsonObject
        val port = PortFacts(
            changed = r.changed,
            switchedTo = (c["app_switched"] as? JsonPrimitive)?.content,
            verified = c["verification"] == JsonPrimitive("match"),
            loading = c["settled"] == JsonPrimitive(false),
            onUserScreen = opened?.takeIf { it["onUserScreen"] == JsonPrimitive(true) }?.let { (it["package"] as? JsonPrimitive)?.content },
        )
        val portWaited = r.changed != null || "settled" in c
        val fresh = reads > readsAtAction
        fun judge(after: ScreenSnapshot?, frame: FrameGrid?) = ActionEffect.classify(
            verb, probe.before, after, port, FrameDiff.compare(probe.frame, frame, region), target, typed,
            pressedEnter = c["pressedEnter"] == JsonPrimitive(true), secret = c["secret"] == JsonPrimitive(true),
        )
        var effect: ActionEffect? = judge(null, null)
        // The new "to the maximum" expression in the interface that follows the action
        var limit: String? = null
        withTimeoutOrNull(EffectTuning.BUDGET_MS) {
            if (!fresh && !portWaited) settle(EffectTuning.SETTLE_MS)
            val after = if (fresh) lastSnapshot else peek()
            limit = LimitNotice.find(probe.before, after)
            effect = judge(after, grid())
            if (effect?.kind == EffectKind.NoEffect) {
                // The interface may be updated by step: it's not working until we re-examine it again
                delay(EffectTuning.RECHECK_MS)
                val again = peek()
                limit = limit ?: LimitNotice.find(probe.before, again)
                effect = judge(again, grid())
            }
        }
        // The one where the tree can't read anything (only on the phone: there's no tree enough to use): it doesn't mean that the change is not on the phone
        val e = effect?.let { judged ->
            if (surface.id != "phone") return@let judged
            val quality = probe.before?.let { TreeAdequacy.ofTree(it).quality } ?: lastTree?.quality
            if (judged.kind == EffectKind.NoEffect && ActionEffect.treeBlind(verb, quality, probe.before, target, region)) judged.copy(treeBlind = true) else judged
        } ?: return r
        if ("screen" !in c && e.kind != EffectKind.NoEffect) stale = true
        val changed = e.kind != EffectKind.NoEffect
        val hint = listOfNotNull(limit?.let { Feedback.format("effect.limit_reached", "text" to it.take(LIMIT_TEXT_MAX)) },
            EffectFeedback.hint(e, verb, portSwitched = "app_switched" in c || opened != null),
            Feedback["effect.stale"].takeIf { stale && e.kind != EffectKind.SmallChange }, (c["hint"] as? JsonPrimitive)?.content)
        val content = JsonObject(c - "hint" + ("effect" to e.toJson()) +
            (if ("changed" in c) mapOf("changed" to JsonPrimitive(changed)) else emptyMap()) +
            (if (verb == Verb.Scroll && e.kind == EffectKind.NoEffect) mapOf("atEnd" to JsonPrimitive(true)) else emptyMap()) +
            (if (stale) mapOf("interfaceStale" to JsonPrimitive(true)) else emptyMap()) +
            (limit?.let { mapOf("limitReached" to JsonPrimitive(it.take(LIMIT_TEXT_MAX))) } ?: emptyMap()) +
            (if (hint.isNotEmpty()) mapOf("hint" to JsonPrimitive(hint.joinToString(" "))) else emptyMap()))
        return r.with(content = content, changed = changed)
    }

    /** The last time the screen was read, the trees were enough; the effect was to say "no change" or "no point." */
    private var lastTree: TreeCheck? = null

    /**
     * The tree on this screen is missing a piece or cannot be used (only judged on the mobile phone, the same caliber as the treeQuality in the screen reading results): If you cannot judge accurately by just looking at the tree, press the judgment of the most recent screen reading (reading the text on the screen).
     * If the search input box according to the description cannot be found in the tree, look at the picture accordingly.
     */
    fun treeBlind(s: ScreenSnapshot): Boolean = surface.id == "phone" &&
        (TreeAdequacy.ofTree(s).quality ?: lastTree?.quality).let { it == TreeQuality.Partial || it == TreeQuality.Unusable }

    private suspend fun settle(ms: Long) {
        screenAttempt { screen.waitStable(ms) }
    }

    /** The same App: field that was moved from the user main screen before reading the screen and the same opened field as the action result, with the description. */
    private fun openedJson(o: OpenedElsewhere): JsonObject = JsonObject(o.toJson() + ("note" to JsonPrimitive(openedHint(o))))

    /**
     * Front desk App opens, windows cannot read the description of the model (not "not open" and do not start again); read or do not know who the front desk is.
     */
    private fun unreadable(s: ScreenSnapshot): String? {
        val app = s.unreadableApp ?: return null
        if (s.elements.any { it.meaningful }) return null
        return Feedback.format("unreadable_window", "app" to app)
    }

    /** Window is not readable but, when screenshot is available, keep "do not start again" and re-route with the OCR/ visual back of this tree. */
    private fun unreadableHint(s: ScreenSnapshot, tree: TreeCheck, ocrStatus: String?): String {
        val fallback = treeHint(tree, ocrStatus) ?: return unreadable(s)!!
        return Feedback.format("unreadable_window.fallback", "app" to s.unreadableApp!!, "fallback" to fallback)
    }

    /** The interface status read this time: the text of the readable element, where it is, the title of the web page, and the words in the input box. */
    private fun interfaceRead(s: ScreenSnapshot, ocr: List<VisibleTextLine> = emptyList()): Observation {
        val f = inputFields(s)
        val place = s.web?.url?.let(Place::page) ?: s.packageName?.let(Place::app)
        return Observation(ObsKind.Read, observationText(s, ocr), source = surface.id, place = place, title = s.web?.title,
            trust = if (s.web != null) Trust.Untrusted else Trust.Trusted, inputs = InputHints(f.names, f.focused))
    }

    /**
     * Whether there are enough trees on this screen ([TreeAdequacy]), and the on-screen text that needs to be added (OCR, only leave the ones that are not in the tree, and remove the lines that admit mistakes).
     * When the tree is obviously sufficient and protected, the characters will not be read; when it is judged that it is not accurate, the characters will be read; when the tree is not enough, the characters must be read: the main model of the picture cannot be seen, rely on it,
     * The main model that can see the picture can also use its position to click, and the evidence ledger (answer source, verification) and phone_collect can only get what is written on the screen from here.
     */
    private suspend fun readTree(s: ScreenSnapshot): TreeRead {
        val tree = TreeAdequacy.ofTree(s)
        if (tree.quality == TreeQuality.Adequate || tree.quality == TreeQuality.Protected) return TreeRead(tree, null, null).also { lastTree = it.tree }
        val (ocr, status) = visibleText(s, if (tree.poor) OCR_WAIT_POOR_MS else OCR_WAIT_MS)
        val checked = TreeAdequacy.withText(tree, ocr)
        lastTree = checked
        // The trees are not enough and the text is not on the screen: why, to be honest, the model knows what to look for, not read it again
        return TreeRead(checked, ocr, status.takeIf { quality(checked) != null && ocr.isNullOrEmpty() })
    }

    /**
     * The reasons why there are no words in the tree on the screen, and not a single line is read: empty (the words are not recognized on the screen), illegible (any words recognized are mistaken),
     * timeout (recognition is not completed within the time limit), unavailable (port cannot be provided: no screen, the screen keeps changing), failed (recognition error).
     * It is null when not reading (webpage, protected, no window). The tree changes during the reading process but remains the same: the position of the words comes from the picture itself,
     * The port itself will wait for the screen to stabilize, and will recognize it again if the entire page changes during the recognition process.
     */
    private suspend fun visibleText(s: ScreenSnapshot, waitMs: Long): Pair<List<VisibleTextLine>?, String?> {
        if (surface.id != "phone" || s.protected || s.captureError != null || !s.hasWindow) return null to null
        var timedOut = true
        val raw = try {
            withTimeoutOrNull(waitMs) { screen.readVisibleText().also { timedOut = false } }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { e.rethrowAppAccess(); return null to "failed" }
        if (raw == null) return null to if (timedOut) "timeout" else "unavailable"
        if (raw.isEmpty()) return raw to "empty"
        val legible = VisibleText.legible(raw)
        if (legible.isEmpty()) return legible to "illegible"
        return VisibleText.missing(s, legible) to null
    }

    /** The treeQuality written into the screen reading result: only written on mobile phones and when the tree is not enough (the web page has no on-screen text to supplement). */
    private fun quality(tree: TreeCheck): String? = tree.quality?.takeIf { surface.id == "phone" && tree.poor }?.wire

    /** Instructions for the model when the tree is not enough: where the text on the screen comes from and how to click it; when the picture viewing model is equipped, how to find the icon without words; when the words cannot be read, why and how to find it. */
    private fun treeHint(tree: TreeCheck, ocrStatus: String? = null): String? = when {
        quality(tree) == null -> null
        ocrStatus != null && locator != null -> Feedback.format("tree_poor.no_text.visual", "ocr" to ocrStatus)
        ocrStatus != null -> Feedback.format("tree_poor.no_text", "ocr" to ocrStatus)
        locator != null -> Feedback.format("tree_poor.visual", "tree_poor" to Feedback["tree_poor"])
        else -> Feedback["tree_poor"]
    }

    /**
     * (a) Read the screen again before verification: at this point (no registration number, no ref in the model) and a separate chart is intercepted when [withImage] is not blocked;
     * When reading, add the [extra] provided by the ability (the beginning of the web page text: only the elements in the viewport are read). If it cannot be read, it will still be returned (no observation).
     */
    suspend fun freshLook(withImage: Boolean, extra: (suspend () -> Observation?)? = null): Look {
        val s = screenAttempt { screen.snapshot() }
        val png = if (withImage && s != null && !s.protected && s.captureError == null) {
            screenAttempt { screen.screenshotPng() }
        } else null
        // Read the text on the screen when the trees are not enough: verification depends on what is written on the screen
        val seen = s?.let { interfaceRead(it, readTree(it).ocr.orEmpty()) }?.takeIf { it.text.isNotEmpty() }
        val more = if (s != null) extra?.invoke() else null
        return Look(listOfNotNull(seen, more), png, s?.protected == true)
    }

    /** The "where" report (which is the site on the web page) says: like observe, the mobile phone is not confused with the "where" on the web page. */
    private fun onSurface(o: JsonObject): JsonObject {
        val key = surface.family.placeKey
        if (key == ScreenFamily.APP_PLACE || ScreenFamily.APP_PLACE !in o) return o
        return JsonObject(o.filterKeys { it != ScreenFamily.APP_PLACE } + (key to (o[ScreenFamily.APP_PLACE] ?: JsonNull)))
    }
}

/** The words in the input box on this screen (not the prompt, not the password box), and the one with the input focus; the evidence ledger will use this to distinguish the words filled in by the user when the input box is echoed and accepted. */
internal fun inputFields(s: ScreenSnapshot): InputFields {
    val fields = s.elements.filter { it.editable && !it.hint && !it.secret && it.name.isNotBlank() }
    return InputFields(fields.map { it.name.replace('\n', ' ') }, fields.firstOrNull { it.focused }?.name?.replace('\n', ' '))
}

internal class InputFields(val names: List<String>, val focused: String?)

/** The tree judgment of one screen reading, the added on-screen text, and the reason why the tree is not enough and there is no line of text (see ScreenSession.visibleText). */
internal data class TreeRead(val tree: TreeCheck, val ocr: List<VisibleTextLine>?, val ocrStatus: String?)

/** The text of the elements of the read screen, one line; the first line is the front desk, App. Empty strings are used when there is no text. The password box does not remember words. */
internal fun screenText(s: ScreenSnapshot): String = (elementLines(s) + linkLines(s)).joinToString("\n").take(MAX_READ_CHARS)

/** The position of this screen, webpage title/pop-up box and element text; empty when there is no text. */
private fun elementLines(s: ScreenSnapshot): List<String> {
    val names = s.elements.filter { it.meaningful && it.name.isNotBlank() && !it.secret }.map { it.name.replace('\n', ' ') }
    // The fact that the web title is not in the element is also the fact of the screen (page is given, as is the element text, as is the subject of verification); the web page without the readable element is also kept
    val title = s.web?.title?.takeIf { it.isNotBlank() }?.let { "Web title: ${it.replace('\n', ' ')}" }
    val dialog = s.web?.dialog?.let { "Web Blast (${it.kind}): ${it.message.replace('\n', ' ')}" }
    if (names.isEmpty() && title == null && dialog == null) return emptyList()
    val where = s.web?.let { "Current Page:${it.url}" } ?: "Current App:${s.packageName ?: "Unknown"}"
    return listOfNotNull(where, title, dialog) + names
}

/** The web link targets read by the model (video numbers and product numbers are often only here) are also in this screen; they are always ranked last, and they are cut off when they cannot be placed. */
private fun linkLines(s: ScreenSnapshot): List<String> {
    if (elementLines(s).isEmpty()) return emptyList()
    return s.elements.mapNotNull { e -> e.href?.takeIf { !e.secret && it.isNotBlank() } }.distinct().map { "Linked target: $it" }
}

/** Accessible text is still the primary evidence; native OCR only appends missing screen text in the tree, before link targets. */
private fun observationText(s: ScreenSnapshot, ocr: List<VisibleTextLine>): String {
    if (ocr.isEmpty()) return screenText(s)
    val ocrLines = listOf("Visible text on screen (OCR):") + ocr.map { it.text }
    return (elementLines(s) + ocrLines + linkLines(s)).joinToString("\n").take(MAX_READ_CHARS)
}

internal fun toPx(n: Int, size: Int) = (n * (size - 1) / 999.0).roundToInt()

/** The page pop-up box in the screen reading result: the model must first respond with the dialog of web_interact, and then the page will continue to run. */
internal fun dialogJson(d: PageDialog): JsonObject = buildJsonObject {
    put("kind", d.kind)
    put("message", d.message.take(PageDialog.MAX_MESSAGE))
    d.defaultText?.let { put("defaultText", it.take(PageDialog.MAX_MESSAGE)) }
    put("hint", Feedback["page_dialog"])
}
