package com.wangzan101.ultronpro.core.learn.teach

import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.learn.skills.SkillDrafter
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A manual demonstration.。Only [TeachPhase.Recording] Take the incident.。
 * [Ready] The user has read the instructions.、Not yet.「Start demonstration.」。
 */
@Serializable
enum class TeachPhase {
    Idle, Ready, Recording, Paused, Reviewing, Drafting, Interrupted, Saved;

    /** Watching user operations，Or stop and watch.。No other mission at this time.。 */
    fun blocksTasks(): Boolean = this == Recording || this == Paused

    fun collects(): Boolean = this == Recording
}

enum class TeachEventKind { Click, LongClick, Text, Scroll, Window }

@Serializable
enum class TeachKind { Click, LongClick, Type, Scroll, Window }

/**
 * I'm gonna take a copy of it from the scene.。 [text] Only in the memory is used to determine whether or not you're sensitive.，Do not save in the step。
 * [displayId] 0 is the user main screen。
 */
data class TeachObservation(
    val atMs: Long,
    val kind: TeachEventKind,
    val packageName: String?,
    val className: String?,
    val title: String?,
    val text: String?,
    val description: String?,
    val viewId: String?,
    val password: Boolean,
    val displayId: Int,
)

@Serializable
data class TeachStep(
    val id: Int,
    val atMs: Long,
    val packageName: String?,
    val window: String?,
    val kind: TeachKind,
    val nodeName: String?,
    val viewId: String?,
    val insufficient: Boolean,
    val sensitiveOmitted: Boolean,
    val needsClarification: Boolean,
    val correction: String? = null,
    val explanation: String? = null,
)

@Serializable
data class TeachSession(
    val id: String,
    val goal: String,
    val phase: TeachPhase,
    val steps: List<TeachStep> = emptyList(),
    val truncated: Boolean = false,
    val draftId: String? = null,
    val updatedAt: Long = 0L,
    /** Skills names for users when they are collected。This field is not available at the old session。 */
    val acceptedName: String? = null,
    /** The text was written in a model.（false It's organized according to the rules.）；This field is not available at the old session。 */
    val byModel: Boolean? = null,
) {
    fun step(id: Int): TeachStep? = steps.find { it.id == id }
}

/** User main screen。Other screens.（Tasks on Virtual Screen）I don't remember.。 */
const val TEACH_MAIN_DISPLAY = 0

private const val MAX_STEPS = 24
private const val CLICK_DEDUP_MS = 400L
private const val SCROLL_MERGE_MS = 1_000L
private const val TYPE_MERGE_MS = 2_000L
private const val WINDOW_MERGE_MS = 800L
private val GENERIC_CLASS = setOf(
    "FrameLayout", "LinearLayout", "RelativeLayout", "View", "ViewGroup", "DecorView", "PopupDecorView",
)

/** Could the target be a demonstration topic?。Sensitive content is directly rejected.，No Crash。 */
fun teachGoalAccepted(goal: String): Boolean {
    val t = goal.trim()
    return t.isNotEmpty() && t.length <= 200 && SensitiveFilter.hit(t) == null
}

object TeachTrace {
    /**
     * Not collecting.、Not Main Screen、Yes. UltronPro Personal Interface、Or no bag name.：Return as You are，No new steps。
     */
    fun reduce(session: TeachSession, event: TeachObservation, ownPackage: String): TeachSession {
        if (!session.phase.collects()) return session
        if (event.displayId != TEACH_MAIN_DISPLAY) return session
        val pkg = event.packageName?.trim()?.takeIf { it.isNotEmpty() } ?: return session
        if (pkg == ownPackage) return session
        val safe = if (event.password) {
            event.copy(className = null, title = null, text = null, description = null, viewId = null)
        } else event
        val built = build(session, safe, pkg) ?: return session
        val last = session.steps.lastOrNull()
        if (last != null && merge(last, built, event.atMs)) {
            val merged = last.copy(
                atMs = event.atMs,
                nodeName = last.nodeName ?: built.nodeName,
                viewId = last.viewId ?: built.viewId,
                window = last.window ?: built.window,
                sensitiveOmitted = last.sensitiveOmitted || built.sensitiveOmitted,
                insufficient = if (last.nodeName == null && last.viewId == null) built.insufficient else last.insufficient,
                needsClarification = if (last.nodeName == null && last.viewId == null) built.needsClarification else last.needsClarification,
            )
            return session.copy(steps = session.steps.dropLast(1) + merged, updatedAt = event.atMs)
        }
        if (session.steps.size >= MAX_STEPS) return session.copy(truncated = true, updatedAt = event.atMs)
        return session.copy(steps = session.steps + built, updatedAt = event.atMs)
    }

    fun remove(session: TeachSession, id: Int): TeachSession =
        session.copy(steps = session.steps.filterNot { it.id == id })

    /** Old versions may store event content marked as sensitive as nodes labels or windows。 */
    fun redactStored(session: TeachSession): TeachSession = session.copy(steps = session.steps.map { step ->
        if (!step.sensitiveOmitted) step else {
            val insufficient = step.kind != TeachKind.Scroll
            step.copy(window = null, nodeName = null, viewId = null,
                insufficient = insufficient, needsClarification = insufficient)
        }
    })

    /** The revisions or notes are sensitive and they are not changed.、No Crash。Empty means removed。 */
    fun annotate(session: TeachSession, id: Int, correction: String?, explanation: String?): TeachEdit {
        val step = session.step(id) ?: return TeachEdit.Missing
        val nextCorrection = cleanNote(correction)
        val nextExplanation = cleanNote(explanation)
        if (nextCorrection is Note.Secret || nextExplanation is Note.Secret) return TeachEdit.Secret
        val updated = step.copy(
            correction = (nextCorrection as? Note.Ok)?.text,
            explanation = (nextExplanation as? Note.Ok)?.text,
        )
        return TeachEdit.Ok(session.copy(steps = session.steps.map { if (it.id == id) updated else it }))
    }

    private fun build(session: TeachSession, event: TeachObservation, pkg: String): TeachStep? {
        val kind = when (event.kind) {
            TeachEventKind.Click -> TeachKind.Click
            TeachEventKind.LongClick -> TeachKind.LongClick
            TeachEventKind.Text -> TeachKind.Type
            TeachEventKind.Scroll -> TeachKind.Scroll
            TeachEventKind.Window -> TeachKind.Window
        }
        val typedSecret = event.text?.takeIf {
            kind == TeachKind.Type && SensitiveFilter.hit(it) != null
        }
        val window = keep(event.title, typedSecret) ?: keep(specificClass(event.className), typedSecret)
        val name = when (kind) {
            TeachKind.Type -> keep(event.description, typedSecret ?: event.text)
            TeachKind.Window -> null
            else -> keep(event.description, typedSecret) ?: keep(event.text, typedSecret)
        }
        val scrub = if (kind == TeachKind.Type) typedSecret ?: event.text else typedSecret
        val viewId = keep(event.viewId?.substringAfterLast('/'), scrub)
        val sensitive = event.password || typedSecret != null ||
            (event.text != null && kind != TeachKind.Type && SensitiveFilter.hit(event.text) != null && name == null)
        val insufficient = when (kind) {
            TeachKind.Click, TeachKind.LongClick, TeachKind.Type -> name == null && viewId == null
            TeachKind.Window -> window == null
            TeachKind.Scroll -> false
        }
        val clarify = insufficient
        return TeachStep(
            id = (session.steps.maxOfOrNull { it.id } ?: 0) + 1,
            atMs = event.atMs,
            packageName = pkg,
            window = window,
            kind = kind,
            nodeName = name,
            viewId = viewId,
            insufficient = insufficient,
            sensitiveOmitted = sensitive,
            needsClarification = clarify,
        )
    }

    private fun merge(last: TeachStep, next: TeachStep, atMs: Long): Boolean {
        if (last.kind != next.kind || last.packageName != next.packageName) return false
        val gap = atMs - last.atMs
        return when (last.kind) {
            TeachKind.Scroll -> gap in 0..SCROLL_MERGE_MS && last.window == next.window
            TeachKind.Type -> gap in 0..TYPE_MERGE_MS && sameField(last, next)
            TeachKind.Click, TeachKind.LongClick -> gap in 0..CLICK_DEDUP_MS && sameField(last, next)
            TeachKind.Window -> gap in 0..WINDOW_MERGE_MS && last.window == next.window
        }
    }

    private fun sameField(a: TeachStep, b: TeachStep): Boolean =
        a.viewId == b.viewId && a.nodeName == b.nodeName
}

sealed interface TeachEdit {
    data class Ok(val session: TeachSession) : TeachEdit
    data object Secret : TeachEdit
    data object Missing : TeachEdit
}

private sealed interface Note {
    data class Ok(val text: String?) : Note
    data object Secret : Note
}

private fun cleanNote(raw: String?): Note {
    val t = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return Note.Ok(null)
    if (SensitiveFilter.hit(t) != null) return Note.Secret
    return Note.Ok(t.take(200))
}

private fun keep(value: String?, secret: String?): String? {
    val v = value?.trim()?.replace('\n', ' ')?.take(80)?.takeIf { it.isNotEmpty() } ?: return null
    if (secret != null && secret.length >= 4 && secret in v) return null
    if (SensitiveFilter.hit(v) != null) return null
    return v
}

private fun specificClass(className: String?): String? {
    val simple = className?.substringAfterLast('.')?.takeIf { it.isNotEmpty() } ?: return null
    if (simple in GENERIC_CLASS) return null
    return simple
}

/** Word for models and drafts in Chinese，Original text without input，And no coordinates.。 */
fun teachLine(step: TeachStep): String {
    val where = listOfNotNull(step.window, step.packageName).joinToString(" · ").ifBlank { "Unknown Interface" }
    val target = step.nodeName ?: step.viewId
    val observed = when (step.kind) {
        TeachKind.Click -> if (target != null) "I'm lighting.「$target」" else "I've been lighting.，No reliable interface node"
        TeachKind.LongClick -> if (target != null) "It's long.「$target」" else "It was a long push.，No reliable interface node"
        TeachKind.Type -> when {
            step.sensitiveOmitted -> "Enter content at protected input position（Unsaved）"
            target != null -> "Yes.「$target」Text is entered（Text not saved）"
            else -> "Text entered in input position without name（Text not saved）"
        }
        TeachKind.Scroll -> "Scroll"
        TeachKind.Window -> if (step.window != null) "Cut「${step.window}」" else "Switch interface，No reliable window information"
    }
    val place = if (step.kind == TeachKind.Window) step.packageName.orEmpty() else where
    return buildString {
        append("[Observe] ").append(observed)
        if (place.isNotBlank() && step.kind != TeachKind.Window) append("（").append(place).append("）")
        if (step.kind == TeachKind.Window && place.isNotBlank()) append("（").append(place).append("）")
        if (step.insufficient) append("。Insufficient information，Could not close temporary folder: %s")
        step.correction?.let { append("。[You're changing it to] ").append(it) }
        step.explanation?.let { append("。[You explained it.] ").append(it) }
    }
}

object TeachSkill {
    const val SOURCE = "demonstrated"
    const val PREFIX = "teach:"
    const val NOT_TRIAL_RUN = "UltronPro It's not a successful run.。"
    const val NOT_ABSENT = "This is the entrance where the demonstration never took place.，That's not the basis for not having that entrance.。"
    const val STOP_IF_UNMATCHED = "When the entry or prefix is not visible on the current interface，Stop using this skill.，Use normal viewing and questioning instead。"
    /** The model is added to the text when it reads the model skills in the trial.。 */
    const val USE_NOTE =
        "[Demonstrated, not trial-run. UltronPro has not successfully replayed this. " +
            "Apply it only when the current screen matches the entrance and preconditions written below. " +
            "If they do not match, stop using this skill and explore or ask. " +
            "An entrance that was not used in the demonstration is not evidence that it does not exist.]"
    const val INDEX_NOTE = "[demonstrated, not trial-run; stop if the screen does not match] "

    fun sessionId(learnedFrom: String?): String? =
        learnedFrom?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.takeIf { ID.matches(it) }

    fun isDemonstrated(skill: PersonalSkill): Boolean {
        if (skill.source == SOURCE) return true
        return FrontMatter.parse(skill.markdown).first["source"] == SOURCE
    }

    /** Only the source is a demonstration.、And track numbers match.，We'll delete that trail after the audit.。The other skill is not to touch it.。 */
    fun retiresTrace(skill: PersonalSkill, traceId: String): Boolean =
        isDemonstrated(skill) && sessionId(skill.learnedFrom) == traceId

    val ID = Regex("[a-f0-9]{32}")
}

/**
 * A visible control without notice permission must be available when collecting or suspending，It can be suspended or terminated.。
 * You can't start without the control.；The controls disappear and the collection stops.。
 */
object TeachWatch {
    fun allowsCollecting(controlVisible: Boolean): Boolean = controlVisible

    fun afterControlLost(phase: TeachPhase): TeachPhase = when (phase) {
        TeachPhase.Recording, TeachPhase.Paused -> TeachPhase.Interrupted
        else -> phase
    }
}

/** Dissensitization summary of the model sent，Or a draft that's directly from this machine.。 */
object TeachDraft {
    /** The skills that you've been able to pull out.，And whether it's a model or not.（You're just doing what you're supposed to do.）。 */
    data class Result(val skill: PersonalSkill, val byModel: Boolean)

    fun request(session: TeachSession, route: TeachRoute): String = buildString {
        appendLine("Objective:${plain(session.goal)}")
        appendLine("This is the same manual folding route.。Back to Desktop、Find Icon、The only thing that opens a browser like this is a man doing something that's been omitted.。")
        route.apps.forEach { app ->
            appendLine("App: ${app.label}(${app.packageName})${if (app.browser) "，It's the default browser for this phone." else ""}")
        }
        if (route.folded.isNotEmpty()) appendLine("Pressed UltronPro I'm not sure I'm gonna be able to get through this.:${route.folded.joinToString("；")}")
        appendLine("Collapse rules:")
        appendLine("- Back to Desktop、Find Icon、Light it up. App It's just people doing it.:UltronPro Open it directly. App,Do not write desktops and icons。")
        appendLine("- Open Browser、Point Address Bar、Input、Point Search:Written「Open it directly. <Link>」or「Yes. <Site> Search」;Links and keywords are provided by request when used,No stored in the demonstration。")
        appendLine("- Point Input Box、Input、Submit:Synth One Step「Input <Contents> and submit」。")
        appendLine("- Only the entry point for the real decision.、Specific buttons、Options、The sentence and the conditions of cessation;Wait、Repeat Scroll、Unmeaning return unwritten。")
        appendLine("The text entered was not saved。Do not make coordinates.、Password、Authentication code or payment content。")
        appendLine("Every step comes from the same demonstration.。The source is only observed.、You changed it.、You explained it.。The entry without writing cannot be assumed to exist.。")
        if (session.truncated) appendLine("More steps.，Only keep the previous ${session.steps.size} Step。")
        route.steps.forEachIndexed { i, step -> appendLine("${i + 1}. ${step.text}") }
        if (session.steps.none { it.needsClarification }) appendLine("No additional user-described steps required。")
    }

    fun assemble(session: TeachSession, route: TeachRoute, name: String): String {
        val apps = route.apps.map { it.packageName }.distinct().take(8).joinToString(", ") { "\"$it\"" }
        val explained = session.steps.mapNotNull { it.explanation }
        val body = buildString {
            appendLine("## The entrance.")
            appendLine("Application：${plain(session.goal)}")
            val first = route.apps.firstOrNull()
            if (first != null) appendLine("UltronPro Open it directly. ${first.label}（${first.packageName}）。Just put the current conditions on this real interface.。")
            else appendLine("This time, it's not available. App The entrance.。Just put the current conditions on this real interface.。")
            explained.forEach { appendLine("[You explained it.] $it") }
            appendLine("It's only three sources.：Observed、You explained it.、And what's shown as speculation.。This is a model.，No other speculation.。")
            appendLine("## Steps")
            if (route.steps.isEmpty()) appendLine("（There's no visible step left.）")
            route.steps.forEachIndexed { i, step -> appendLine("${i + 1}. ${step.text}") }
            appendLine("These are the entry leads and the operational strategy.，Not a Coordinate Macro。")
            appendLine(TeachSkill.NOT_ABSENT)
            appendLine("## It's a place where you can make mistakes.")
            val thin = session.steps.filter { it.insufficient }
            if (thin.isEmpty()) appendLine("This time, the steps left behind are all interface names or windows.。")
            else appendLine("Yes. ${thin.size} Insufficiency of step information，Can not re-letter as clicking on a coordinates。")
            if (session.truncated) appendLine("The operation in the back didn't leave the article behind.。")
            appendLine(TeachSkill.NOT_ABSENT)
            appendLine("## How do you get it done?(Verification of evidence)")
            val last = session.steps.lastOrNull()
            if (last != null) appendLine("[Observe] Stop at the end of the demonstration. ${last.packageName.orEmpty()} ${last.window.orEmpty()}。")
            appendLine(TeachSkill.NOT_TRIAL_RUN)
            appendLine("## When to stop, give it to the user.")
            appendLine(TeachSkill.STOP_IF_UNMATCHED)
            appendLine("In respect of payments、Stop at sending or lower order to the user。")
        }
        val md = buildString {
            appendLine("---")
            appendLine("name: $name")
            appendLine("display: ${yaml(session.goal.ifBlank { "Demonstration" }.take(24))}")
            appendLine("description: ${yaml(session.goal.ifBlank { "Access and practices from a manual demonstration" }.take(80))}")
            appendLine("apps: [$apps]")
            appendLine("aliases: []")
            appendLine("source: ${TeachSkill.SOURCE}")
            appendLine("learned_from: ${TeachSkill.PREFIX}${session.id}")
            appendLine("---")
            append(body.trim())
        }
        return ensureCaveats(md)
    }

    /** And the model text adds three sentences.，And forced out.，Avoid writing the unreached entrance as non-existent or claiming successful run-off.。 */
    fun ensureCaveats(md: String): String {
        var text = md
        if (TeachSkill.NOT_ABSENT !in text) text = insertBefore(text, "How do you get it done?", TeachSkill.NOT_ABSENT)
        if (TeachSkill.NOT_TRIAL_RUN !in text) text = insertBefore(text, "When to stop, give it to the user.", TeachSkill.NOT_TRIAL_RUN)
        if (TeachSkill.STOP_IF_UNMATCHED !in text) text = text.trimEnd() + "\n" + TeachSkill.STOP_IF_UNMATCHED
        return text
    }

    fun acceptsModel(md: String): Boolean {
        if ("It's a test run." in md && TeachSkill.NOT_TRIAL_RUN !in md) return false
        if (SensitiveFilter.hit(md) != null) return false
        return true
    }

    /**
     * Give it the dissensitization summary if you have a model.；When scripts are not available or models are not available，The one that we put together on this machine.。
     * Return skills are always pending confirmation.，And it's marked from the demonstration.；[Result.byModel] It's a model to tell us if the body is written.。
     */
    suspend fun draft(
        session: TeachSession,
        route: TeachRoute,
        model: ChatModel?,
        toolNames: Set<String>,
        scriptTool: String?,
        runnableScripts: Set<String>,
        nameTaken: (String) -> Boolean,
        nowMs: Long,
    ): Result? {
        if (route.steps.none { it.kind != null } || !teachGoalAccepted(session.goal)) return null
        val fromModel = model?.let { ask(it, session, route) }?.let { raw ->
            val body = PersonalSkills.withoutField(SkillDrafter.stripFence(raw), "updates")
            // 「It's a test run.」Check the prototype draft.:We'll fill in the source tips and check them out.,That's what's been covered.,I'll never find out.。
            if (!acceptsModel(body)) return@let null
            val caveated = ensureCaveats(body)
            caveated.takeIf { SkillDrafter.validate(caveated, toolNames, scriptTool, runnableScripts) == null }
        }
        val base = fromModel ?: assemble(session, route, "placeholder")
        val useModel = fromModel != null && SkillDrafter.validate(base, toolNames, scriptTool, runnableScripts) == null
        val md0 = if (useModel) base else assemble(session, route, "placeholder")
        if (SkillDrafter.validate(md0, toolNames, scriptTool, runnableScripts) != null) return null
        val name = freshName(session.id, nameTaken)
        val md = PersonalSkills.withField(
            PersonalSkills.withField(PersonalSkills.withName(md0, name), "source", TeachSkill.SOURCE),
            "learned_from", TeachSkill.PREFIX + session.id,
        )
        if (SkillDrafter.validate(md, toolNames, scriptTool, runnableScripts) != null) return null
        return Result(
            skill = PersonalSkill(
                name = name,
                markdown = md,
                status = SkillStatus.pending,
                learnedFrom = TeachSkill.PREFIX + session.id,
                replacesDraftOf = null,
                createdAt = nowMs,
                outcomes = emptyList(),
                source = TeachSkill.SOURCE,
            ),
            byModel = useModel,
        )
    }

    private suspend fun ask(model: ChatModel, session: TeachSession, route: TeachRoute): String? = try {
        val reply = model.complete(
            Prompts.role("teach_skill"),
            listOf(Message(Role.User, listOf(Part.Text(request(session, route))), Author.UltronPro)),
            emptyList(),
        )
        reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim().takeIf { it.isNotEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun freshName(id: String, taken: (String) -> Boolean): String {
        val stem = "demo-" + id.take(8)
        if (!taken(stem)) return stem
        var n = 2
        while (taken("$stem-$n") && n < 50) n++
        return "$stem-$n"
    }

    private fun insertBefore(md: String, headingPrefix: String, line: String): String {
        val lines = md.replace("\r\n", "\n").split("\n").toMutableList()
        val at = lines.indexOfFirst { it.trimStart().startsWith("## $headingPrefix") || it.trimStart().startsWith("##$headingPrefix") }
        if (at < 0) return md.trimEnd() + "\n" + line
        lines.add(at, line)
        return lines.joinToString("\n")
    }
}

private fun plain(s: String) = s.replace('`', '\'').replace(Regex("\\s+"), " ").trim()

private fun yaml(s: String) = "\"" + plain(s).replace("\\", "\\\\").replace("\"", "'") + "\""

object TeachCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(session: TeachSession): String = json.encodeToString(TeachSession.serializer(), session)
    fun decode(text: String): TeachSession = json.decodeFromString(TeachSession.serializer(), text)
}

/** Only allowed for confirmation.，Direct Enabled。 */
object TeachPublish {
    fun toPending(store: PersonalSkills, id: String, skill: PersonalSkill) {
        require(skill.status == SkillStatus.pending) { "demonstrated skill must stay pending" }
        require(TeachSkill.isDemonstrated(skill)) { "not a demonstrated skill" }
        require(TeachSkill.sessionId(skill.learnedFrom) != null) { "missing teach session" }
        store.putPending(id, skill.copy(status = SkillStatus.pending))
    }
}
