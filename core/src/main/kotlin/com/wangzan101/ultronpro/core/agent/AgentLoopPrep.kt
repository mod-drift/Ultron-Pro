package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.learn.knowledge.AppCandidates
import com.wangzan101.ultronpro.core.learn.knowledge.ChannelAdvisor
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeEntry
import com.wangzan101.ultronpro.core.learn.memory.MemoryContext
import com.wangzan101.ultronpro.core.learn.memory.ProfileContext
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.learn.knowledge.toolsNote
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.proactive.ObservedContext
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.learn.replay.RouteAnchors
import com.wangzan101.ultronpro.core.screen.map.ScreenMapRender
import com.wangzan101.ultronpro.core.screen.uistate.interfaces
import kotlinx.coroutines.CancellationException
import com.wangzan101.ultronpro.core.general.HISTORY_READ
import com.wangzan101.ultronpro.core.general.VIEW_USER_SCREEN
import com.wangzan101.ultronpro.core.agent.AgentLoop.LoopHistory
import com.wangzan101.ultronpro.core.agent.AgentLoop.LoopOpening
import com.wangzan101.ultronpro.core.agent.AgentLoop.Companion.APP_CANDIDATES_STATE
import com.wangzan101.ultronpro.core.agent.AgentLoop.Companion.STEER_MARKER

//Agent loop: opening and historical preparation, knowledge injection, running status and interjection splicing
internal suspend fun AgentLoop.prepareOpening(raw: String, rawPrior: List<Turn>): LoopOpening {
    // Screen sent by user: This sentence is given to all (the sentence, screenshot, details), and the harvest line in previous rounds; the following sentence is replaced with the following one:
    val shots = UserScreenTurns(userScreens, zone, tools.seesImages, canAskVision = !tools.seesImages && tools.vision != null && tools.definitions().any { it.name == VIEW_USER_SCREEN },
        image = { tools.modelImage(it, null) }, seen = tools::noteUserScreen).also { screens = it }
    user.answerText = shots::asText
    val opening = shots.render(raw)
    val task = opening?.said ?: raw
    taskText = task
    latestWords = ownWords(raw, opening)
    val priorTurns = shots.collapse(rawPrior)
    // The call reminds us that if there's no user, it doesn't count as "the words of previous users."
    earlierGoals = priorTurns.filterNot(NoticeTurn::isNotice).map { it.userText }
    // The last few rounds of users' own words are the same as the ones they say, "Remember the address" that leads to the last round
    earlierGoals.forEach { utterances?.addEarlier(UserWords.said(it, tools)) }
    // The mission from the front desk: the user said it in the front desk conversation, and that's the same thing
    deskWords.forEach { utterances?.addEarlier(UserWords.said(it, tools)) }
    val context = Conversation.context(priorTurns)
    // Only "Previously confirmed from the previous round + Questions from the previous round of helpers recommended /" can be used for memory_save cross-references; earlier rounds and helpers are not included in the original language.
    val confirmation = rawPrior.lastOrNull()
    val proposal = rawPrior.dropLast(1).lastOrNull()
    // This exception is not made when there is a reminder (third-party text) in the conversation: the reminder ends with a question-and-answer period, and the user ' s reply "good" cannot be used as a basis for quoting the content of the notice.
    // The whole of the wheel is left: after several rounds of reminders, the assistant's answer may be reproducing the notice.
    // This mission was not open with the "required from the notice" paragraph: the last round of suggestions might be like that, and the user answered "yes."
    // It is not possible to make what is in it a "user-speaker" memory. It is always the user-speaker who remembers what he says.
    if (confirmation != null && proposal != null && !NoticeTurn.tainted(rawPrior) && observed == null) {
        utterances?.addPreviousConfirmation(UserWords.said(confirmation.userText, tools), proposal.outcome, proposal.status)
    }
    utterances?.add(UserWords.said(opening?.words ?: raw, tools))
    // Memory block: Talk to the previous text before the original task; entries used are recorded in code
    usedMemory = emptyList()
    // If the memory file was not read out last time (the keystore is temporarily unavailable), read it again; if it still cannot be read, no memory file will be used this time.
    // Use Auto for the product path: if the total amount of memory can fit, inject the entire amount (without missing the search), and return to search if it cannot fit.
    val block = memory?.takeIf { it.reloadIfNeeded() }?.let {
        MemoryContext.build(it.items.value, PageValues.plain(task), priorTurns.lastOrNull()?.userText?.let(PageValues::plain), tools.legacy::rewrite,
            mode = MemoryContext.Mode.Auto, contextTokens = model.capabilities.contextTokens)
    }
    if (block?.message != null) {
        usedMemory = block.usedIds
        memory?.markUsed(block.usedIds)
        emit(RunEvent.MemoryUsed(now(), block.usedIds))
    }
    return LoopOpening(task, priorTurns, opening, context, block?.message)
}

internal suspend fun AgentLoop.prepareHistory(opening: LoopOpening): LoopHistory {
    val installed = try { installedApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val labels = installed.toMap()
    openingMark("apps")
    // App, knowledge, skills in original words (marks of small application page values removed; see PageValues); the usual text given to the model is opening.task
    val words = PageValues.plain(opening.task)
    val matched = knowledge?.matchTask(words, Int.MAX_VALUE, installed).orEmpty()
    openingMark("knowledge")
    stages?.prepare(latestWords, installed, matched)
    openingMark("stages")
    // The word may refer to a App:-knowledge entry that has been given a non-repeat name to
    val candidates = AppCandidates.resolve(words, installed, appKinds,
        covered = matched.flatMap { it.packages }.toSet(),
        otherNames = matched.flatMap { listOf(it.display, it.name) + it.aliases }).also { c ->
        if (c.isNotEmpty()) emit(RunEvent.State(now(), APP_CANDIDATES_STATE, c.joinToString(",") { it.pkg }))
    }
    openingMark("candidates")
    val index = if (skills != null && recommendSkills) GuideRecommender.index(skills, words, model.capabilities.contextTokens) else null
    val start = ctx.start(
        opening.task, priorTurns = opening.context?.let { (it.parts.single() as Part.Text).text }?.let { prior ->
            // Say something when you can find out what you read in previous rounds (only when there is a demerit running round and history_read is provided)
            if (tools.definitions().any { it.name == HISTORY_READ }) Feedback.format("history_hint", "turns" to prior) else prior
        },
        memory = listOfNotNull(ProfileContext.render(profileSnapshot), opening.memoryMessage).takeIf { it.isNotEmpty() }?.joinToString("\n\n"),
        observed = observed,
        deskNote = deskNote,
        taskSource = taskSourceNote(provenance.origin),
        channel = listOfNotNull(if (knowledge != null) channelLine(matched) else null, AppCandidates.line(candidates)).joinToString("\n").ifEmpty { null },
        knowledge = matched, knowledgeNote = toolsNote(tools.scriptsOffered()), withLinks = flags.deepLinks,
        miniapps = miniapps,
        skillsIndex = index,
        taskImages = opening.screen?.images.orEmpty(), screens = opening.screen?.details.orEmpty(),
    )
    val history = start.messages.toMutableList()
    openingMark("context")
    // I brought the "from the notice" paragraph: a note. I gave it to him, but he didn't know it was in the end
    observed?.let { emit(RunEvent.State(now(), ObservedContext.RUN_STATE, it.length.toString())) }
    start.knowledge.filter { it.trial }.forEach { emit(RunEvent.State(now(), "knowledge_trial_used", it.name)) }
    // The link is only given when open_link is available and only the ones that actually gave the model
    if (flags.deepLinks) start.knowledge.forEach { tools.allowLinks(it) }
    return LoopHistory(history, labels)
}

/** The task is not what the user said on the spot in the conversation: it is sent by the computer via MCP, triggered automatically or regularly, please explain; the rest (subtasks sent by the user in the conversation, chat channel) are not included. */
internal fun taskSourceNote(origin: RunOrigin): String? = when (origin) {
    RunOrigin.Mcp -> Feedback["task_source.mcp"]
    RunOrigin.Trigger -> Feedback["task_source.trigger"]
    RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Child -> null
}

/** The front-end App/site’s reference materials are added to the history (certainty, no guessing based on keywords); all skill starts have been listed, so there is no need to add them here. Apps with screen images will have a page structure attached to APP.md. */
internal suspend fun AgentLoop.injectKnowledge(history: MutableList<Message>, e: KnowledgeEntry?, pkg: String?) {
    ctx.knowledge(e, toolsNote(tools.scriptsOffered()), flags.deepLinks)?.let { m ->
        if (flags.deepLinks) tools.allowLinks(e!!)
        history += m
        if (e?.trial == true) emit(RunEvent.State(now(), "knowledge_trial_used", e.name))
    }
    // The screenshot is only tried once: before it was re-engineered, no connection, no try or no drawings, no more screen readers
    if (pkg == null || screenMaps == null || !ctx.firstScreenMapAttempt(pkg)) return
    val graph = screenMaps.load(pkg)
    if (graph == null || graph.nodes.isEmpty()) return
    val skeleton = tools.interfaces.peek()?.let { s -> RouteAnchors.texts(s).toSet() }
    ScreenMapRender.renderMapFor(graph, skeleton)?.let { map ->
        history += ctx.screenMap(pkg, map)
    }
}

/**
 * The runtime status of this step is connected to the end of the last message of this step (the one that has not yet been sent), and is cut and folded together with this step;
 * No messages sent will be changed, and the request prefix will only increase gradually. When the last one is an assistant message (which does not happen in the normal process), add a separate one.
 * The version on the web page is read from the version actually used for the current browser tab.
 */
internal suspend fun AgentLoop.appendRuntimeState(history: MutableList<Message>, place: Place?, labels: Map<String, String>, step: Int, pending: String?) {
    val mode = if (place?.kind == PlaceKind.Site) tools.placeMode() else null
    val state = ctx.runtimeState(place, place?.name?.let(labels::get), mode, step, maxSteps, now(), latestWords,
        listOfNotNull(pending, stages?.hint()).takeIf { it.isNotEmpty() }?.joinToString("\n"))
    val last = history.lastOrNull()
    if (last == null || last.role == Role.Assistant) history += Message(Role.User, listOf(state), Author.UltronPro)
    else history[history.lastIndex] = last.copy(parts = last.parts + state)
}

/**
 * The user typed this sentence: the screen description, the page description on the browser page, the paragraph quoted and the attachment line removed (see [UserWords.typed]; all of them taken off) and the text was deleted
 * If there are none, it means the original words; if only the screen is sent, only a paragraph is quoted, only words are selected, and only attachments are attached, it is empty.
 * The sentence given to the model has a fixed English description and interrupt mark, and may be followed by a runtime status. It cannot be used to judge the language used by the user.
 */
internal fun AgentLoop.ownWords(raw: String, shown: UserScreenTurns.Rendered?): String = UserWords.typed(shown?.words ?: raw, tools)

internal suspend fun AgentLoop.channelLine(matched: List<KnowledgeEntry>): String? {
    val facts = channelFacts ?: return null
    val f = try { facts() } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
    return ChannelAdvisor.line(matched, tools.skillCatalog, f)
}

/**
 * Inserts are separate real user lines; they are only appended between steps and never overwrite messages already sent to the model.
 * The clips are replaced with the user's screen at the moment and the opening phrase: the sentence is followed by the screen details, along with the screenshot.
 */
internal suspend fun AgentLoop.appendSteers(history: MutableList<Message>, inbox: RunInbox?): Boolean =
    appendSteers(history, inbox?.takeSteers().orEmpty())

internal suspend fun AgentLoop.appendSteers(history: MutableList<Message>, updates: List<RunInbox.UserSteer>): Boolean {
    updates.forEach { update ->
        val shown = screens?.render(update.text)
        val words = ownWords(update.text, shown)
        if (words.isNotBlank()) latestWords = words
        history += Message(Role.User, listOf(Part.Text("$STEER_MARKER\n${shown?.said ?: update.text}")) + shown?.images.orEmpty(), Author.User)
        shown?.details?.forEach { (source, body) -> history += ctx.userScreen(source, body) }
        utterances?.add(UserWords.said(shown?.words ?: update.text, tools))
        emit(RunEvent.State(now(), RunEvent.State.STEER_RECEIVED, RunEvent.clip(Redactor.text(update.messageId))))
    }
    return updates.isNotEmpty()
}
