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
/** After one full screen, you can follow up to several different ones. */
private const val MAX_CHAIN_DIFFS = 5
/** After write operations, before reading the screen, and other interface stability limits. */
private const val INLINE_SETTLE_MS = 1500L
/** OCR is a screen reading supplement and cannot indefinitely block the next model call. */
private const val OCR_WAIT_MS = 2000L
/** When the tree is insufficient, the text on the screen is the main material: wait a little longer (port must wait until the screen stops before recognition). */
private const val OCR_WAIT_POOR_MS = 5000L
/** For irreversible determination, you need to find the element according to the screen read to which ref belongs, and keep the most recent ones. */
private const val RECENT_SNAPSHOTS = 8
/** Remember how many snapshotIds have been issued. */
private const val ISSUED_MEMORY = 256
/** The phrase "Reached the limit" in the results was left at most this long. */
private const val LIMIT_TEXT_MAX = 120
/** If you read to an empty tree at once, wait so long to reread again: just cut off the window, redraw, or the accessibility node hasn't been ejected yet—all these will temporarily leave the screen empty. */
private const val BLANK_RETRY_MS = 300L

/** find_visually A point found: what is being found, the original text given, and the words seen by the visual model; Irreversibility judgments must be considered. [unverified]: Relying only on looking at pictures, without supporting evidence. */
internal class Located(val target: String, val text: String?, val seen: String?, val unverified: Boolean = false)

/**
 * The screen reading status of a screen: stable number, the most recent screen the model received and the difference chain, the last few screen readings, and points found by looking at the image. Each screen is one serving,
 * That set of screen tools is only my own; Screen numbering is shared with several replay screens ([shots]).
 */
internal class ScreenSession(
    val surface: Surface,
    stableRefs: Boolean,
    private val visionEnabled: Boolean,
    private val recordFrames: Boolean,
    /** The most recent interface text read (shared across multiple screens); If you read after the action, it's the same as it and won't be memorized again. */
    private val lastRead: () -> String?,
    val shots: Shots,
    vision: VisionService? = null,
    private val adaptiveVision: Boolean = false,
) {
    /** Mobile model results are not truncated by element count; The webpage still uses its own output budget. */
    private val modelElementsLimit get() = if (surface.id == "phone") Int.MAX_VALUE else MAX_ELEMENTS
    val screen: ScreenPort get() = surface.screen
    private var textOnlyDepth = 0

    /** The composite phone command only retains text and state, and the model requests images when needed. */
    suspend fun <T> textOnly(block: suspend () -> T): T {
        textOnlyDepth++
        try { return block() } finally { textOnlyDepth-- }
    }

    val stabilizer = if (stableRefs) RefStabilizer(surface.family.snapshotPrefix) else null
    /** The most recent screen the model obtained (observe or write the screen in the operation result), the base of the difference. */
    private var shown: ModelSnapshot? = null
    /** The snapshotId of the most recent full screen and subsequent differences: the differences can only be understood through this entire chain; if one is missing, full data is sent. */
    private val chain = mutableListOf<String>()
    /** The snapshotId that the model can still see at this moment; null means the loop hasn't been told yet (all visible). */
    var visible: Set<String>? = null
    var lastSnapshot: ScreenSnapshot? = null
    val recentSnapshots = ArrayDeque<ScreenSnapshot>()
    val readAt = mutableMapOf<String, Long>()
    /** This screen has sent out snapshotId (longer than [RECENT_SNAPSHOTS]: the model may use a very early number). */
    private val issued = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > ISSUED_MEMORY
    }

    /** find_visually Points found on this screen (@vN); Clear any write operations on this screen. */
    val located = LocateRegistry()
    val locatedInfo = mutableMapOf<String, Located>()
    /** After writing the operation last time, I looked at describe: during this period, coordinate clicks are treated as points obtained from the diagram. */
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

    /** This snapshotId (the point found by reading the screen or the image is found) is sent by this screen. */
    fun owns(snapshotId: String): Boolean = snapshotId in issued || located.has(snapshotId)

    /** This screen has been read several times (the registration number is read); When judging effects, use this to know whether the action was read after the action. */
    var reads = 0
        private set

    /**
     * The most recent screen in the model's hand is outdated: the interface changes after the action, but the result does not bring back the screen after the action. Remains true until the next screen read.
     */
    var stale = false
        private set

    /** ULTRON-PRO has touched this screen itself (rolled lightly during the pause): the position of the screen in the model's hand is no longer accurate, marked as outdated. */
    fun movedByUltronPro() { stale = true }

    /**
     * Read one screen and register the number. [internal]: Not for the model to see (when searching for targets according to description), the screen in the model's hand remains unchanged or outdated;
     * The port remains on this screen as the "pre-action" for the next action ([probe] uses it and does not read it again).
     * When reading to an empty tree at once, it waits [BLANK_RETRY_MS] to read again, using the time it reads the content: instantaneously it cannot be read and should not be considered as the screen is truly empty.
     */
    suspend fun snapshot(internal: Boolean = false): ScreenSnapshot = screen.snapshot().let { first ->
        // Read to the empty tree once: wait a moment and read again; only if both are empty will the decision be handed over. If you can't read instantly, you shouldn't let the whole screen be deemed unusable and rush the model to the whole page for OCR.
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

    /** There isn't a single named element in the tree on this screen: most likely just cut off, redrawn, or not yet spit out nodes, so it's worth reading again. */
    private fun blankTree(s: ScreenSnapshot): Boolean {
        if (s.protected) return false
        // UnreadableApp (window) does not retry: this is a persistent state at the accessibility service or permission level, not because the node hasn't been exposed yet, so rereading won't read it;
        // Treat it as an instant issue, and with every screen read in this app, it will wait for a reread in vain.
        if (s.unreadableApp != null) return false
        if (!s.hasWindow) return false
        val named = s.elements.count { it.name.isNotBlank() }
        return s.elements.isEmpty() || (named == 0 && s.elements.size <= 1)
    }

    /** At this moment, reread the screen, without registering the number or altering the screen in the model's hands; Cannot read as null. */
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
                // Unreadable windows do not mean the screen is unusable: when there are screenshots and visual positioning, they cannot be covered so that they can only be backed or given to the user.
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
        // Protected or continuously black-black frames do not provide visual models; The latter still retains readable controls for downgrade operations.
        val png = if ((sendImage && textOnlyDepth == 0 || (recordFrames && recordFrame && textOnlyDepth == 0)) &&
            !s.protected && s.captureError == null) screen.screenshotPng() else null
        // Only the main model can view the images before retaining them; The payment page and the regular page are handled according to the same rules
        val kept = png?.takeIf { visionEnabled }
        shots.remember(Recall(shotId, shots.step, s.packageName, kept, observationText(s, ocr.orEmpty())))
        val image = png.takeIf { sendImage }
        return ToolExecution(content, image = image, frame = png, imageIds = listOfNotNull(image?.let { shotId }), observations = listOf(seen))
    }

    /**
     * The main model can view a frame (original image) and its screenshotId at the current moment of the image, and register it for review. Same rules as screen reading:
     * Protected pages are not censored; If there is no app on the screen or you can't capture it, it will be null.
     */
    /** Local playback frames: does not rely on the image model, does not register model screenshot numbers, and does not update screen reading status. */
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
     * After the main model can view the image and perform the action, the screen is displayed: the image and element table must be at the same moment. The model operates according to ref/snapshotId in the element list, and the image is only for understanding and viewing.
     * Same as observe itself: protected pages do not display the screen; Null when there are no apps on the screen.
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
        // First, read the element table (register snapshotId), then click this screen to determine if you can screenshot: protected pages are not captured
        val obs = screenAttempt { observe(withImage = false) } ?: return null
        val s = lastSnapshot ?: return null
        val shotId = (obs.content["screenshotId"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
        val png = if (s.protected || s.captureError != null) null else screenAttempt { obs.frame ?: if (screen.isProtected()) null else screen.screenshotPng() }
        // This one is a supplementary image in the replay scene
        val recalls = shots.recalls
        if (png != null) recalls.indexOfLast { it.id == shotId }.takeIf { it >= 0 }?.let { i ->
            val r = recalls[i]; recalls[i] = Recall(r.id, r.step, r.app, png, r.elementsText)
        }
        return ToolDispatcher.Glance(JsonObject(obs.content - "ok"), png, shotId, obs.observations)
    }

    /** After the action succeeds, attach a screenshot of the current scene (the port has already waited for interface changes in the action): put the element table into the screen field, attach the screen separately, and write its screenshotId in the result. */
    suspend fun withFrame(r: ToolExecution): ToolExecution {
        val v = currentView() ?: return r
        return r.with(content = JsonObject(r.content + ("screen" to v.content) + ("screenshotId" to JsonPrimitive(v.imageId))), images = listOfNotNull(v.image),
            screenElements = v.content["elements"] as? JsonArray ?: r.screenElements, imageIds = if (v.image != null) listOf(v.imageId) else emptyList(),
            observations = r.observations + v.observations)
    }

    /**
     * After the write operation succeeds: wait until the interface stabilizes (upper limit [INLINE_SETTLE_MS]), then read another screen, compare it with the last screen the model received, and put the difference into the screen field.
     * Base or the most recent full screen model is no longer visible when full volume is issued. If the screen cannot be read, it returns the action result as is.
     */
    suspend fun withScreen(r: ToolExecution, tap: Boolean): ToolExecution {
        // While waiting, new events are also cautiously awaited. Events during screen reading or screenshots are checked before the next step begins.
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
        // Send the full data once after MAX_CHAIN_DIFFS consecutive differences: the longer the chain, the harder it is to read, and the more round-trip data must be retained during compression
        val seen = chain.isNotEmpty() && chain.size - 1 < MAX_CHAIN_DIFFS && (v == null || chain.all { it in v })
        val s = cur.screen
        val (tree, ocr, ocrStatus) = readTree(s)
        val shotId = shots.next()
        val diff = if (s.protected) {
            // Protected pages do not see the screen and elements; Next time, start over from the full amount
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
        // If it's the same as the last time you read it, don't repeat it again to avoid pushing out earlier screen-reading sessions
        val read = if (lastRead() != text) interfaceRead(s, ocr.orEmpty()) else null
        // Same rules as observe are: no screenshots when not usable; Only the main model can view the drawings and keep them for review
        val imageReason = if (adaptiveVision && visionEnabled && tree.poor) tree.reason else null
        val sendImage = visionEnabled && (!adaptiveVision || imageReason != null)
        val png = if ((recordFrames || sendImage) && textOnlyDepth == 0 && !s.protected && s.captureError == null) {
            screenAttempt { screen.screenshotPng() }
        } else null
        val kept = png?.takeIf { visionEnabled }
        shots.remember(Recall(shotId, shots.step, s.packageName, kept, text))
        // Old mode always includes screens; Grading mode only attaches the screen when elements are clearly insufficient.
        val attach = kept?.takeIf { sendImage && r.images.isEmpty() }
        val shownDiff = if (imageReason == null) diff else JsonObject(diff + ("imageReason" to JsonPrimitive(imageReason)))
        return r.with(content = JsonObject(r.content + ("screen" to onSurface(shownDiff))),
            stableRevision = revision?.takeIf { stable && !s.changedDuringRead },
            frame = r.frame ?: png?.takeIf { recordFrames }, images = attach?.let { listOf(it) } ?: r.images,
            screenElements = ScreenJson.elements(s, modelElementsLimit).first, imageIds = if (attach != null) listOf(shotId) else r.imageIds).observing(read)
    }

    /** The interface state before the action (without numbering) and a frame of the frame are used to judge the effect; Unreadable is null. */
    class EffectProbe internal constructor(before: ScreenSnapshot?, frame: FrameGrid?) {
        var before: ScreenSnapshot? = before
            internal set
        var frame: FrameGrid? = frame
            internal set
    }

    /** This time, the look before the action is left before the effect is recognized: before the action starts, if ULTRON-PRO moves the interface again, [reprobe] will review it. */
    private var pendingProbe: EffectProbe? = null

    /** The effect of this action is either ruled out (or not judged). */
    fun probeDone() { pendingProbe = null }

    /**
     * Before the action starts, ULTRON-PRO moves the interface itself (page pauses and gently scrolls): take a second look as if it was before the action, so you don't count this as an action effect;
     * The position of the screen in the model's hand was also inaccurate, marked as outdated. Do nothing while waiting for a judgment effect.
     */
    suspend fun reprobe() {
        val p = pendingProbe ?: return
        stale = true
        withTimeoutOrNull(EffectTuning.PROBE_MS) { p.before = peek(); p.frame = grid() }
    }

    /** A screen just for finding the target according to the description: a screen showing the model's snapshotId and port as is; Valid before being taken or voided by [probe]. */
    private var primed: Pair<String, ScreenSnapshot>? = null

    fun clearPrimed() { primed = null }

    /**
     * A glance before the action can cause at most [EffectTuning.PROBE_MS]; The part that is too late is null (after that, only the port facts are judged).
     * The action uses the screen you just read according to the description ([snapshotId] matches correctly) and uses it without reading again.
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
     * After a successful action, it judges its actual effect on the interface state (see [ActionEffect]), writes it into the effect field of the result, and gives a prompt based on the effect; The result changes follow the effect.
     * If the action has already been read ([readsAtAction] and then read again, i.e., the result includes the interface), use that one. Otherwise: the port has already passed the interface in the action (whether it has changed or the page is quiet).
     * Just glance at it directly, and only wait for the interface to stabilize before waiting (limit [EffectTuning.SETTLE_MS]). When it seems unchanged, wait [EffectTuning.RECHECK_MS] to review again (asynchronous update).
     * The entire judgment takes at most [EffectTuning.BUDGET_MS], and when it arrives, the conclusion is based on the fact of the port. Read-only interface, capture the image, no action required.
     * If the interface changes but there is no new interface in the result, mark the model as outdated ([stale]).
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
        // After the action, the interface shows a new phrase "Limit reached" (if you've seen it twice, just have it once: the prompt disappears shortly).
        var limit: String? = null
        withTimeoutOrNull(EffectTuning.BUDGET_MS) {
            if (!fresh && !portWaited) settle(EffectTuning.SETTLE_MS)
            val after = if (fresh) lastSnapshot else peek()
            limit = LimitNotice.find(probe.before, after)
            effect = judge(after, grid())
            if (effect?.kind == EffectKind.NoEffect) {
                // The interface might be updated asynchronously: wait a bit longer and review it again; if it still doesn't change, it counts as ineffective
                delay(EffectTuning.RECHECK_MS)
                val again = peek()
                limit = limit ?: LimitNotice.find(probe.before, again)
                effect = judge(again, grid())
            }
        }
        // The point where the tree can't read the dot (only on the phone judging: Is there enough tree on the webpage to be used?): Not seeing the change doesn't mean you haven't clicked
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

    /** Is the most recent screen reading tree sufficient; When judging effects, you say 'no noticeable change' or 'didn't activate it' based on this. */
    private var lastTree: TreeCheck? = null

    /**
     * One section of the tree on this screen is missing or unusable (only judged on mobile phones, same as treeQuality in screen reading): If the tree judging is inaccurate, judge by the most recent screen read (having read text on the screen).
     * If you can't find the input box in the tree according to the description, use it to look at the image accordingly.
     */
    fun treeBlind(s: ScreenSnapshot): Boolean = surface.id == "phone" &&
        (TreeAdequacy.ofTree(s).quality ?: lastTree?.quality).let { it == TreeQuality.Partial || it == TreeQuality.Unusable }

    private suspend fun settle(ms: Long) {
        screenAttempt { screen.waitStable(ms) }
    }

    /** The app just moved back from the user's home screen before screen reading: the same field as 'opened' in the action results, with an additional explanation. */
    private fun openedJson(o: OpenedElsewhere): JsonObject = JsonObject(o.toJson() + ("note" to JsonPrimitive(openedHint(o))))

    /**
     * Instructions for the model when the frontend app is open but the window cannot be read (not "not opened," do not start again); Null when readable or unknown who the front desk is.
     */
    private fun unreadable(s: ScreenSnapshot): String? {
        val app = s.unreadableApp ?: return null
        if (s.elements.any { it.meaningful }) return null
        return Feedback.format("unreadable_window", "app" to app)
    }

    /** If the window is unreadable but screenshots are available, keep "Do not reboot" and switch to OCR/visual rollback for this tree in subsequent routes. */
    private fun unreadableHint(s: ScreenSnapshot, tree: TreeCheck, ocrStatus: String?): String {
        val fallback = treeHint(tree, ocrStatus) ?: return unreadable(s)!!
        return Feedback.format("unreadable_window.fallback", "app" to s.unreadableApp!!, "fallback" to fallback)
    }

    /** This time, the interface states read: readable element's text, location, webpage title, and text in the input box. */
    private fun interfaceRead(s: ScreenSnapshot, ocr: List<VisibleTextLine> = emptyList()): Observation {
        val f = inputFields(s)
        val place = s.web?.url?.let(Place::page) ?: s.packageName?.let(Place::app)
        return Observation(ObsKind.Read, observationText(s, ocr), source = surface.id, place = place, title = s.web?.title,
            trust = if (s.web != null) Trust.Untrusted else Trust.Trusted, inputs = InputHints(f.names, f.focused))
    }

    /**
     * Check if the tree on this screen is sufficient ([TreeAdequacy]), and the on-screen text to be added (OCR, only keeping lines missing from the tree and removing the mistake line).
     * Do not read characters when trees are clearly sufficient or protected; Judgment is not timely, reading characters before deciding; When there aren't enough trees, always read words: the main model without seeing the graph depends on it,
     * The main model that can read the image can also be used to click its position, and the evidence ledger (answer sources, verification) and phone_collect can only be obtained from here to see what is written on the screen.
     */
    private suspend fun readTree(s: ScreenSnapshot): TreeRead {
        val tree = TreeAdequacy.ofTree(s)
        if (tree.quality == TreeQuality.Adequate || tree.quality == TreeQuality.Protected) return TreeRead(tree, null, null).also { lastTree = it.tree }
        val (ocr, status) = visibleText(s, if (tree.poor) OCR_WAIT_POOR_MS else OCR_WAIT_MS)
        val checked = TreeAdequacy.withText(tree, ocr)
        lastTree = checked
        // There aren't enough trees, and there isn't a single line of text on the screen: honestly explain why, so the model knows to look at the image instead of reading again
        return TreeRead(checked, ocr, status.takeIf { quality(checked) != null && ocr.isNullOrEmpty() })
    }

    /**
     * Text missing from the tree on the screen, and reasons why not even a single line was read: empty (no words recognized on the screen), illegible (all recognized characters are mistaken),
     * timeout (not recognized within the time limit), unavailable (port not provided: no image, constantly changing screen), failed (recognition error).
     * When not read (webpage, protected, no window), it is null. The tree changes during reading and is still read: the position of the characters comes from the image itself,
     * The port will wait for the screen to stabilize, and if the entire page changes during recognition, it will be re-recognized.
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

    /** treeQuality for reading results: only on the phone or when there are not enough trees (webpages do not have on-screen text to supplement). */
    private fun quality(tree: TreeCheck): String? = tree.quality?.takeIf { surface.id == "phone" && tree.poor }?.wire

    /** Instructions to the model when trees are insufficient: where the text on the screen comes from and how to click it; When pairing with a model, explain how to find icons without text; When you can't even read a character, explain why and how to find it. */
    private fun treeHint(tree: TreeCheck, ocrStatus: String? = null): String? = when {
        quality(tree) == null -> null
        ocrStatus != null && locator != null -> Feedback.format("tree_poor.no_text.visual", "ocr" to ocrStatus)
        ocrStatus != null -> Feedback.format("tree_poor.no_text", "ocr" to ocrStatus)
        locator != null -> Feedback.format("tree_poor.visual", "tree_poor" to Feedback["tree_poor"])
        else -> Feedback["tree_poor"]
    }

    /**
     * Take another look before verification: reread this screen now (no registration number, ref in the model's hand is not affected), then take another screenshot when [withImage] (screenshot prevention page is not taken);
     * When read, add an additional [extra] (at the beginning of the webpage body: the screen only contains elements from the viewport). Even if you can't read it, it still returns (no observation).
     */
    suspend fun freshLook(withImage: Boolean, extra: (suspend () -> Observation?)? = null): Look {
        val s = screenAttempt { screen.snapshot() }
        val png = if (withImage && s != null && !s.protected && s.captureError == null) {
            screenAttempt { screen.screenshotPng() }
        } else null
        // When the tree is insufficient, it still reads the text on the screen: what you need to check is what is written on the screen
        val seen = s?.let { interfaceRead(it, readTree(it).ocr.orEmpty()) }?.takeIf { it.text.isNotEmpty() }
        val more = if (s != null) extra?.invoke() else null
        return Look(listOfNotNull(seen, more), png, s?.protected == true)
    }

    /** "Where to be" is reported according to this screen (on the webpage, it's a site): just like observe, the "where" on the phone and the webpage are not confused. */
    private fun onSurface(o: JsonObject): JsonObject {
        val key = surface.family.placeKey
        if (key == ScreenFamily.APP_PLACE || ScreenFamily.APP_PLACE !in o) return o
        return JsonObject(o.filterKeys { it != ScreenFamily.APP_PLACE } + (key to (o[ScreenFamily.APP_PLACE] ?: JsonNull)))
    }
}

/** The text in the input box (not a prompt or password box) on this screen, and the one with input focus; The evidence ledger uses this to distinguish input box echo and the characters entered by users during takeover. */
internal fun inputFields(s: ScreenSnapshot): InputFields {
    val fields = s.elements.filter { it.editable && !it.hint && !it.secret && it.name.isNotBlank() }
    return InputFields(fields.map { it.name.replace('\n', ' ') }, fields.firstOrNull { it.focused }?.name?.replace('\n', ' '))
}

internal class InputFields(val names: List<String>, val focused: String?)

/** Tree determination during a single screen read, the text on the screen to be supplemented, and the reasons when the tree is insufficient and there is no line of text (see ScreenSession.visibleText). */
internal data class TreeRead(val tree: TreeCheck, val ocr: List<VisibleTextLine>?, val ocrStatus: String?)

/** Reading screen element text, one line per line; The first line is the front-end app. If there is no text, it is an empty string. He forgot to remember the words in the password box. */
internal fun screenText(s: ScreenSnapshot): String = (elementLines(s) + linkLines(s)).joinToString("\n").take(MAX_READ_CHARS)

/** The position of this screen, webpage title / pop-up box, and element text; There are no words; time is emptiness. */
private fun elementLines(s: ScreenSnapshot): List<String> {
    val names = s.elements.filter { it.meaningful && it.name.isNotBlank() && !it.secret }.map { it.name.replace('\n', ' ') }
    // The webpage title is not inside the element, which is also a fact on this screen (the page provides it, just like the element's text, which is material to be verified); Webpages without readable elements are also retained
    val title = s.web?.title?.takeIf { it.isNotBlank() }?.let { "Webpage title: ${it.replace('\n', ' ')}" }
    val dialog = s.web?.dialog?.let { "Web page pop-up (${it.kind}): ${it.message.replace('\n', ' ')}" }
    if (names.isEmpty() && title == null && dialog == null) return emptyList()
    val where = s.web?.let { "Current webpage: ${it.url}" } ?: "Current App: ${s.packageName ?: "unknown"}"
    return listOfNotNull(where, title, dialog) + names
}

/** The web link target read by the model (video channels and product numbers are often only here) is also a fact on this screen; Always line up last, and if you can't fit them, cut them off first. */
private fun linkLines(s: ScreenSnapshot): List<String> {
    if (elementLines(s).isEmpty()) return emptyList()
    return s.elements.mapNotNull { e -> e.href?.takeIf { !e.secret && it.isNotBlank() } }.distinct().map { "Link target: $it" }
}

/** Accessible text remains the main evidence; Local OCR only appends screen text missing from the tree, placing it before the link target. */
private fun observationText(s: ScreenSnapshot, ocr: List<VisibleTextLine>): String {
    if (ocr.isEmpty()) return screenText(s)
    val ocrLines = listOf("On-Screen Visible Text (OCR):") + ocr.map { it.text }
    return (elementLines(s) + ocrLines + linkLines(s)).joinToString("\n").take(MAX_READ_CHARS)
}

internal fun toPx(n: Int, size: Int) = (n * (size - 1) / 999.0).roundToInt()

/** The page pop-up in the screen reading result: the model must first respond with web_interact's dialog before the page can continue running. */
internal fun dialogJson(d: PageDialog): JsonObject = buildJsonObject {
    put("kind", d.kind)
    put("message", d.message.take(PageDialog.MAX_MESSAGE))
    d.defaultText?.let { put("defaultText", it.take(PageDialog.MAX_MESSAGE)) }
    put("hint", Feedback["page_dialog"])
}
