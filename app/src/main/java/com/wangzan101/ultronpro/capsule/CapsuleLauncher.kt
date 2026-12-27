package com.wangzan101.ultronpro.capsule

import androidx.annotation.StringRes
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.settings.TaskTemplate

/**
 * After clicking on the capsule, four fixed entrances can be placed in the sector; [Saved] is a common task, [MiniApp] is a small application (the numbers are all in [LaunchSlot.taskId]).
 * Only add later: the saved writing method is recognized by name, and the old writing method can still be read back.
 */
enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenUltronPro, Saved, MiniApp;
    /** This box should be numbered ([LaunchSlot.taskId]): common tasks and small applications. */
    val hasId: Boolean get() = this == Saved || this == MiniApp
}

/** Clicked on a common task: [Send] to send it directly, [Fill] to fill in the blanks in the card before sending. */
enum class SavedAction { Send, Fill }

/**
 * Fill in the blank of a common task in the card. The rules are the same as the TaskFillDialog on the dialogue page: [fields] is the item to be filled in the prompt word, the most
 * [TaskTemplate.MAX_FIELDS] (nothing is allowed when [tooMany]); [values] and [fields] correspond one to one.
 * Only when every item is filled in (only blanks are not counted) will there be [text], which is the filled-in prompt word and will not be sent with `{{…}}`; otherwise it will be null and the send button cannot be clicked.
 */
data class SavedFill(val task: RecommendedTask, val values: List<String> = List(shownFields(task).size) { "" }) {
    val fields: List<String> get() = shownFields(task)
    val tooMany: Boolean get() = TaskTemplate.fields(task.prompt).size > TaskTemplate.MAX_FIELDS
    val text: String? get() = TaskTemplate.render(task.prompt, fields.zip(values).toMap())

    fun with(index: Int, value: String): SavedFill = copy(values = values.toMutableList().also { it[index] = value })
}

private fun shownFields(task: RecommendedTask) = TaskTemplate.fields(task.prompt).take(TaskTemplate.MAX_FIELDS)

/** Fixed one of the four cells: When [entry] is [LaunchEntry.Saved], [taskId] is the number of the common task, when it is [LaunchEntry.MiniApp], it is the number of the small application, and the rest are null. */
data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)

/** What to do if you press and hold the capsule: [Talk] Press and hold to speak; [Ignore] Do nothing (turn off "Long press and hold the capsule to speak"); [Tap] Treat it as a click (when you can't speak in the first place). */
enum class CapsuleLongPress { Talk, Ignore, Tap }

/** A button in the fan shape, from top to bottom: status entrance (only available when something happens), unseen results, fixed four grids, and hidden. */
sealed interface ArcItem {
    /** The thing the capsule is talking about at the moment: [title] is the title of that thing, [count] only exists when [CapsuleKind.Notice] (the number of reminders that have not been read yet). See [CapsuleLauncher.statusLabel] for text. */
    data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem

    /**
     * The one that has been completed and has not been seen yet (see [CapsuleModel.unseen]): the capsule has returned to another state (idle, running a new one) and is still there,
     * Click on the card to open [conversationId] that conversation. [kind] It means Done / Not Done / Stopped. The words and icons are the same as the "View Result" of the status entry.
     */
    data class Result(val kind: CapsuleKind, val title: String?, val conversationId: String) : ArcItem {
        val status: Status get() = Status(kind, title)
    }

    /** One of the four fixed cells; [label] is the word next to the button that people can see (use its title for common tasks). */
    data class Slot(val slot: LaunchSlot, val label: String) : ArcItem

    /** Is it the "Ask this screen" box: Only by long pressing this box can you enter the area to take a screenshot, and there are no other entrances. */
    fun isAskScreen(): Boolean = this is Slot && slot.entry == LaunchEntry.AskScreen

    /** Put away the capsule. It cannot be changed or deleted. */
    data object Hide : ArcItem
}

/**
 * The pure logic of the fan-shaped entrance: how to save the fixed four spaces, which buttons to spell at this moment, and which dialogue the fixed four spaces are sent to. Does not read disk.
 */
object CapsuleLauncher {
    /** The four boxes when it has not been set up or cannot be read: ask this screen, speak, type, and commonly used tasks. */
    val DEFAULT: List<LaunchSlot> = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }

    private const val SLOTS = 4

    /** Read back the saved four cells (see [format] for the format); if it cannot be read, it is not four, or there are duplicates, it will be returned to [DEFAULT] in full, not half. */
    fun parse(raw: String?): List<LaunchSlot> {
        val slots = raw?.split(',')?.map { slot(it) ?: return DEFAULT } ?: return DEFAULT
        return if (slots.size == SLOTS && slots.distinct().size == SLOTS) slots else DEFAULT
    }

    /** Save as 'AskScreen,Talk,Type,Saved:<Number>'; the small application cell is 'MiniApp:<Number>'. */
    fun format(slots: List<LaunchSlot>): String =
        slots.joinToString(",") { if (it.entry.hasId) "${it.entry.name}:${it.taskId}" else it.entry.name }

    private fun slot(token: String): LaunchSlot? {
        val name = token.substringBefore(':')
        val id = token.substringAfter(':', missingDelimiterValue = "")
        val entry = LaunchEntry.entries.firstOrNull { it.name == name } ?: return null
        return when {
            entry.hasId -> if (id.isBlank()) null else LaunchSlot(entry, id)
            ':' in token -> null
            else -> LaunchSlot(entry)
        }
    }

    /**
     * "What does clicking on the capsule do" read on the screen: there is a sentence flashing on the capsule, when you click it to open ULTRON-PRO, it opens ULTRON-PRO; the fan-shaped shape ([opensArc]) is the expansion entrance;
     * When an urgent matter is handed over to you, you should still look at it in detail.
     */
    fun tapLabel(kind: CapsuleKind, noteOpensUltronPro: Boolean): String = when {
        noteOpensUltronPro -> tr(R.string.capsule_voice_open)
        opensArc(kind) -> tr(R.string.capsule_arc_open_shortcuts)
        else -> tr(R.string.capsule_expand)
    }

    /** Can't get out of the sector when clicking the capsule: If there is an emergency and the app has been handed over to you, just unfold the card directly as usual. */
    fun opensArc(kind: CapsuleKind): Boolean = !kind.needsYou && kind != CapsuleKind.HandedOver

    /**
     * The buttons in the sector at this moment: status entry (none when [CapsuleKind.Idle]; with the number of unread items when [CapsuleKind.Notice]) + unread results ([unseen],
     * The capsule is referring to that item at the moment (not repeated) + four grids ([resolve]) + hidden.
     * "Speak" is removed when [canTalk] is false (voice is not turned on).
     * [miniApps] is the current small application (number → name); if it is null, it means that it has not been read yet. Leave the small application box as it is and use "small application" to find out.
     */
    fun items(view: CapsuleView.Shown, statusTitle: String?, slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean,
              miniApps: Map<String, String>? = null, unseen: List<CardRun> = emptyList()): List<ArcItem> {
        val status = if (view.kind == CapsuleKind.Idle) null
        else ArcItem.Status(view.kind, statusTitle, if (view.kind == CapsuleKind.Notice) view.count else 0)
        val results = unseen.filter { it.run.key != view.runKey }
            .map { ArcItem.Result(it.kind, oneLineTitle(it.run.goal), it.run.conversationId) }
        val four = resolve(slots, saved, canTalk, miniApps).mapNotNull { slot ->
            when (slot.entry) {
                LaunchEntry.Saved -> saved.firstOrNull { it.id == slot.taskId }?.let { ArcItem.Slot(slot, it.title) }
                LaunchEntry.MiniApp -> ArcItem.Slot(slot, miniApps?.get(slot.taskId)?.takeIf { it.isNotBlank() } ?: label(slot.entry))
                else -> ArcItem.Slot(slot, label(slot.entry))
            }
        }.filter { canTalk || it.slot.entry != LaunchEntry.Talk }
        return listOfNotNull(status) + results + four + ArcItem.Hide
    }

    /** The task target is pressed into one line as the title on the entrance; blank is null. */
    fun oneLineTitle(goal: String): String? = goal.replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }

    /**
     * What is the actual space in the four cells at the moment (same length as [slots]): the space in which the frequently used tasks have been deleted is replaced by the first default entry that is not in the four cells ([DEFAULT]),
     * The default ones are all there and then use other entrances ([EXTRA]), which will not conflict with other grids, and there will be more than one grid; when [canTalk] is false, it will not be replaced by the unused "talk".
     * The line on the settings page states what it has been replaced with, so that's what counts. The same applies to the grid of small applications: [miniApps] is read (not null) and is deleted if it is not in it;
     * Don't move it until you read it.
     */
    fun resolve(slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean, miniApps: Map<String, String>? = null): List<LaunchSlot> {
        fun gone(slot: LaunchSlot) = when (slot.entry) {
            LaunchEntry.Saved -> saved.none { it.id == slot.taskId }
            LaunchEntry.MiniApp -> miniApps != null && slot.taskId !in miniApps
            else -> false
        }
        val taken = slots.filterNot(::gone).toMutableSet()
        return slots.map { slot ->
            if (!gone(slot)) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    /**
     * The four grids saved when the mini application [appId] is deleted: the grid pinned to it is replaced by [resolve]. The deleted grid will be replaced by the entrance (it is not the default entrance of the four grids, and then use other entrances);
     * The other grids will not move and will return to their original state when not nailed.
     */
    fun unpin(slots: List<LaunchSlot>, appId: String, canTalk: Boolean): List<LaunchSlot> {
        val mine = LaunchSlot(LaunchEntry.MiniApp, appId)
        if (mine !in slots) return slots
        val taken = slots.filter { it != mine }.toMutableSet()
        return slots.map { slot ->
            if (slot != mine) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    /** The words next to the status entry: Check the progress, check the results (completed/not completed/stopped), check the background web page, and check the reminders. If you can't get the task name (blank), don't include that paragraph. */
    fun statusLabel(item: ArcItem.Status): String {
        val title = item.title?.takeIf { it.isNotBlank() }
        fun progress() = if (title == null) tr(R.string.capsule_arc_progress_untitled) else tr(R.string.capsule_arc_progress, title)
        fun result(@StringRes state: Int) = if (title == null) tr(R.string.capsule_arc_result_untitled, tr(state))
            else tr(R.string.capsule_arc_result, title, tr(state))
        return when (item.kind) {
            CapsuleKind.Running, CapsuleKind.Held -> progress()
            CapsuleKind.Done -> result(R.string.capsule_done)
            CapsuleKind.Failed -> result(R.string.capsule_failed)
            CapsuleKind.Cancelled -> result(R.string.capsule_stopped)
            CapsuleKind.KeptPage -> tr(R.string.capsule_arc_kept_page)
            CapsuleKind.Notice -> trPlural(R.plurals.capsule_arc_notices, item.count)
            // Urgent matter, no sector will appear when it is handed over to you ([opensArc]), and there will be no status entry when idle ([items]): If you can't get here, just follow the progress.
            CapsuleKind.HandedOver, CapsuleKind.NeedTakeover, CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer,
            CapsuleKind.NeedStep, CapsuleKind.Idle -> progress()
        }
    }

    /** When the fan shape is open, the capsule becomes like a point where it is about to unfold the card directly (urgent matter, hand it to you): the fan shape is folded, not covering that thing. */
    fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)

    /** Fixed four boxes are sent to which dialogue: open a new dialogue when there is a task that has not yet ended, and do not insert that thing; otherwise, it is the one following the free card ([idle]). */
    fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat = busyTarget(runs) ?: idle

    /** You don't need to read the disk to know who to send it to: if there is a task that has not yet ended, it is a new conversation (see [target]); otherwise it is null, and the one following the free card must be read first. */
    fun busyTarget(runs: List<CardRun>): CardView.Chat? =
        if (runs.any { it.kind.active }) CardView.Chat(null, fresh = true) else null

    /** When you click on the entry and wait for the disk to be read, it doesn't count: the capsule is gone ([kind] is null), it becomes an emergency, or it is handed over to you (it doesn't look like a fan). */
    fun keepsLaunch(kind: CapsuleKind?): Boolean = kind != null && opensArc(kind)

    /** What to do when a common task is clicked: If it is marked to be filled in ([RecommendedTask.fillIn]), fill it in first if there are really blanks to be filled in the prompt word, otherwise it will be sent directly (same as the selection method on the dialogue page). */
    fun savedAction(task: RecommendedTask): SavedAction =
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) SavedAction.Fill else SavedAction.Send

    /** Entrances that can be changed into a fixed four grids but are not among the default four (common tasks are not counted, see [candidates]). */
    private val EXTRA = listOf(LaunchEntry.NewChat, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenUltronPro).map { LaunchSlot(it) }

    /**
     * What can be changed when clicking on a grid in the settings: new conversation, voice call, teaching ULTRON-PRO, opening ULTRON-PRO, each common task ([saved]), the default four is not in the fourth grid at the moment.
     * The ones already in the four cells (including the dotted cell) are not listed, and they will not collide with other cells if they are replaced.
     */
    fun candidates(slots: List<LaunchSlot>, saved: List<RecommendedTask>): List<LaunchSlot> =
        (EXTRA + saved.map { LaunchSlot(LaunchEntry.Saved, it.id) } + DEFAULT).filter { it !in slots }.distinct()

    /** Replace the [index] cell with [slot]. When [slot] is already in the special cell and [index] is not in the fourth cell, it will be returned as it is: there will always be four unique ones saved (otherwise [parse] will be returned to the default). */
    fun replace(slots: List<LaunchSlot>, index: Int, slot: LaunchSlot): List<LaunchSlot> {
        if (index !in slots.indices || slots.withIndex().any { (i, s) -> i != index && s == slot }) return slots
        return slots.toMutableList().also { it[index] = slot }
    }

    /** The number of a cell in the settings list (for drag sorting) is the same as the saved one, for example 'Type', 'Saved:<Number>', 'MiniApp:<Number>`; the four cells are not repeated, and the numbers are not repeated. */
    fun key(slot: LaunchSlot): String = format(listOf(slot))

    /** Rearrange the four grids according to the order of dragging [keys] (see [key]); if [keys] is not an arrangement of these four grids, it will return as it is. */
    fun reorder(slots: List<LaunchSlot>, keys: List<String>): List<LaunchSlot> {
        val byKey = slots.associateBy(::key)
        if (keys.size != slots.size || keys.toSet() != byKey.keys) return slots
        return keys.map(byKey::getValue)
    }

    /** What to do by long pressing the capsule: When you can't speak ([canTalk] is false), you still press it; when you can speak, see whether "Long press the capsule to speak directly" is turned on ([holdToTalk]), or turn it off and do nothing. */
    fun longPress(canTalk: Boolean, holdToTalk: Boolean): CapsuleLongPress = when {
        !canTalk -> CapsuleLongPress.Tap
        holdToTalk -> CapsuleLongPress.Talk
        else -> CapsuleLongPress.Ignore
    }

    /** Fixed the name of an entrance in the four grids (common to setting pages and sectors); [LaunchEntry.Saved] If you want to use the title of that common task, here is just a brief introduction. */
    fun label(entry: LaunchEntry): String = when (entry) {
        LaunchEntry.AskScreen -> tr(R.string.capsule_arc_ask_screen)
        LaunchEntry.Talk -> tr(R.string.capsule_arc_talk)
        LaunchEntry.Type -> tr(R.string.capsule_arc_type)
        LaunchEntry.Favorites -> tr(R.string.recommendations_title)
        LaunchEntry.NewChat -> tr(R.string.capsule_arc_new_chat)
        LaunchEntry.VoiceCall -> tr(R.string.capsule_arc_voice_call)
        LaunchEntry.Teach -> tr(R.string.capsule_arc_teach)
        LaunchEntry.OpenUltronPro -> tr(R.string.capsule_arc_open_ultronpro)
        // Use the task title in the commonly used task box, see [items]; when you get here, it means that the caller did not bring a title.
        LaunchEntry.Saved -> tr(R.string.recommendations_title)
        // Use its name in the small application box, see [items]; use this when the name has not been read yet
        LaunchEntry.MiniApp -> tr(R.string.miniapp_flag_title)
    }
}
