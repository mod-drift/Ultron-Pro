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

// Agent loop: opening and historical preparation, knowledge injection, running state and interjection
internal suspend fun AgentLoop.prepareOpening(raw: String, rawPrior: List<Turn>): LoopOpening {
    // User-sent screen: This sentence gives the whole (that sentence, screenshot, details), the harvest from previous rounds in one line; Below are all the lines that have been swapped
    val shots = UserScreenTurns(userScreens, zone, tools.seesImages, canAskVision = !tools.seesImages && tools.vision != null && tools.definitions().any { it.name == VIEW_USER_SCREEN },
        image = { tools.modelImage(it, null) }, seen = tools::noteUserScreen).also { screens = it }
    user.answerText = shots::asText
    val opening = shots.render(raw)
    val task = opening?.said ?: raw
    taskText = task
    latestWords = ownWords(raw, opening)
    val priorTurns = shots.collapse(rawPrior)
    // Notifications that if there are no users in that round, it does not count as 'Previous Rounds of User Statements'
    earlierGoals = priorTurns.filterNot(NoticeTurn::isNotice).map { it.userText }
    // In previous rounds, the user's own words count as what the user said: "Remember the address just now" can lead to the address mentioned in the next round
    earlierGoals.forEach { utterances?.addEarlier(UserWords.said(it, tools)) }
    // Tasks sent by the front desk: The user says it in the front desk chat, and the words from that side count as well
    deskWords.forEach { utterances?.addEarlier(UserWords.said(it, tools)) }
    val context = Conversation.context(priorTurns)
    // Only "clear confirmation from the previous round of user confirmation + assistant suggestions/questions from the previous round" can be referenced across memory_save rounds; Earlier rounds and assistants do not accept the original text.
    val confirmation = rawPrior.lastOrNull()
    val proposal = rawPrior.dropLast(1).lastOrNull()
    // If there are notification reminders (third-party text) in the conversation, this exception is not enabled: the reminder ends with a question, and the user's reply of "Okay" cannot be used as a basis for citing the notification content.
    // What you see is all the stored rounds: reminders may still be recounted in the assistant's replies after several rounds.
    // This time, the task also doesn't activate when it includes the "Obtained from notifications" section: the previous suggestion might have followed that section, with the user replying with "Okay."
    // We can't let the events inside become memories 'as the user says.' What users explicitly say (as in the original words of this round) can still be remembered as usual.
    if (confirmation != null && proposal != null && !NoticeTurn.tainted(rawPrior) && observed == null) {
        utterances?.addPreviousConfirmation(UserWords.said(confirmation.userText, tools), proposal.outcome, proposal.status)
    }
    utterances?.add(UserWords.said(opening?.words ?: raw, tools))
    // Memory Block: After the conversation above, before the original quest text; The entries used are recorded by code
    usedMemory = emptyList()
    // If you didn't read the memory file last time (the key base is temporarily unavailable), read it again; If you still can't read it, then this time you don't have memory
    // Product path uses Auto: If the total memory can fit, it will be fully injected (no missing search); if it cannot fit, it will be returned to search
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
    // Find apps by character, use the original word for knowledge, and skills (remove the tags from the mini app page value, see PageValues); The one handed to the model is still opening.task
    val words = PageValues.plain(opening.task)
    val matched = knowledge?.matchTask(words, Int.MAX_VALUE, installed).orEmpty()
    openingMark("knowledge")
    stages?.prepare(latestWords, installed, matched)
    openingMark("stages")
    // The term may refer to installed apps: knowledge entries that have already been given package names should not be given repeatedly
    val candidates = AppCandidates.resolve(words, installed, appKinds,
        covered = matched.flatMap { it.packages }.toSet(),
        otherNames = matched.flatMap { listOf(it.display, it.name) + it.aliases }).also { c ->
        if (c.isNotEmpty()) emit(RunEvent.State(now(), APP_CANDIDATES_STATE, c.joinToString(",") { it.pkg }))
    }
    openingMark("candidates")
    val index = if (skills != null && recommendSkills) GuideRecommender.index(skills, words, model.capabilities.contextTokens) else null
    val start = ctx.start(
        opening.task, priorTurns = opening.context?.let { (it.parts.single() as Part.Text).text }?.let { prior ->
            // Say something when you can find something read in previous rounds (only if there are rounds with demerit runs and history_read are provided).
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
    // Included the "taken from the notice" section: note it (just the length). If you give it, forget it. Don't check if you can let go at the end
    observed?.let { emit(RunEvent.State(now(), ObservedContext.RUN_STATE, it.length.toString())) }
    start.knowledge.filter { it.trial }.forEach { emit(RunEvent.State(now(), "knowledge_trial_used", it.name)) }
    // Links are only given when open_link are available, and only the few copies that actually gave the model are released
    if (flags.deepLinks) start.knowledge.forEach { tools.allowLinks(it) }
    return LoopHistory(history, labels)
}

/** Tasks are not something users say on the spot in conversations: the computer is sent by MCP, automated, or triggered at a scheduled time, with a sentence to explain; The rest (such as user posts and subtasks in conversations and chat channels) are not included. */
internal fun taskSourceNote(origin: RunOrigin): String? = when (origin) {
    RunOrigin.Mcp -> Feedback["task_source.mcp"]
    RunOrigin.Trigger -> Feedback["task_source.trigger"]
    RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Child -> null
}

/** Reference history for front-end apps/sites (deterministic, not based on keyword guessing); All skill openings are listed and will not be added here. Apps with screen images are then connected to a APP.md with a page structure. */
internal suspend fun AgentLoop.injectKnowledge(history: MutableList<Message>, e: KnowledgeEntry?, pkg: String?) {
    ctx.knowledge(e, toolsNote(tools.scriptsOffered()), flags.deepLinks)?.let { m ->
        if (flags.deepLinks) tools.allowLinks(e!!)
        history += m
        if (e?.trial == true) emit(RunEvent.State(now(), "knowledge_trial_used", e.name))
    }
    // Screen image only once tested: deduplication comes first; if no wiring, testing, or no image is available, the screen will not be read or read
    if (pkg == null || screenMaps == null || !ctx.firstScreenMapAttempt(pkg)) return
    val graph = screenMaps.load(pkg)
    if (graph == null || graph.nodes.isEmpty()) return
    val skeleton = tools.interfaces.peek()?.let { s -> RouteAnchors.texts(s).toSet() }
    ScreenMapRender.renderMapFor(graph, skeleton)?.let { map ->
        history += ctx.screenMap(pkg, map)
    }
}

/**
 * The runtime state of this step continues at the end of the last message in this step (the one not sent before), and is clipped and collapsed together with this step;
 * Messages sent remain unchanged, and the request prefix only increases and remains unchanged. The last item is a separate add-on when the assistant message (which does not occur in the normal process).
 * The version on the webpage is read from the version actually used by the browser's current tab.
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
 * In this user's sentence, the words he typed: screen description, browser page description, the citation paragraph, and the attachment line were removed in order (see [UserWords.typed]; Removing all of them when you bring them along),
 * When none exist, it is the exact words; If only the screen is sent, only a paragraph is quoted, only words are selected, and only attachments are included, the text is empty.
 * The sentence given to the model has a fixed English description and interjection marker, and may follow with the runtime state, which cannot be used to determine the user's language.
 */
internal fun AgentLoop.ownWords(raw: String, shown: UserScreenTurns.Rendered?): String = UserWords.typed(shown?.words ?: raw, tools)

internal suspend fun AgentLoop.channelLine(matched: List<KnowledgeEntry>): String? {
    val facts = channelFacts ?: return null
    val f = try { facts() } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
    return ChannelAdvisor.line(matched, tools.skillCatalog, f)
}

/**
 * Interjection is an independent real user line; Only append between two steps, never overwrite messages already sent to the model.
 * The interjection carries the user's current screen and changes to the original opening words: that sentence is accompanied by a screenshot, followed by screen details.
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
