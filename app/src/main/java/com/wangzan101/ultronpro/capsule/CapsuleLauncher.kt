package com.wangzan101.ultronpro.capsule

import androidx.annotation.StringRes
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.settings.TaskTemplate

/**
 * After clicking on the capsule, four fixed entrances can be placed in the sector; [Saved] is a common task, and [MiniApp] is a small application (both numbers are in [LaunchSlot.taskId]).
 * Only add later: the saved writing method is recognized by name, and the old writing method can still be read back.
 */
enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenUltronPro, Saved, MiniApp;
    /** This slot must be numbered ([LaunchSlot.taskId]): common tasks and small applications. */
    val hasId: Boolean get() = this == Saved || this == MiniApp
}

/** Click on a common task: [Send] to send it directly, [Fill] to fill in the blanks to be filled in the card before sending. */
enum class SavedAction { Send, Fill }

/**
 * Fill in the blank of a common task in the card. The rules are the same as the TaskFillDialog on the dialogue page: [fields] is the item to be filled in the prompt word, up to
 * [TaskTemplate.MAX_FIELDS] (nothing is allowed when [tooMany] is used); [values] and [fields] correspond one to one.
 * Only when every item is filled in (only spaces are not counted) will there be [text], which is the filled-in prompt word and will not be sent with `{{…}}`; otherwise it will be null and the send key cannot be clicked.
 */
data class SavedFill(val task: RecommendedTask, val values: List<String> = List(shownFields(task).size) { "" }) {
    val fields: List<String> get() = shownFields(task)
    val tooMany: Boolean get() = TaskTemplate.fields(task.prompt).size > TaskTemplate.MAX_FIELDS
    val text: String? get() = TaskTemplate.render(task.prompt, fields.zip(values).toMap())

    fun with(index: Int, value: String): SavedFill = copy(values = values.toMutableList().also { it[index] = value })
}

private fun shownFields(task: RecommendedTask) = TaskTemplate.fields(task.prompt).take(TaskTemplate.MAX_FIELDS)

/** Fixed one of the four cells: when [entry] is [LaunchEntry.Saved], [taskId] is the number of the common task, when it is [LaunchEntry.MiniApp], it is the number of the mini application, and the rest are null. */
data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)

/** What's the long capsule doing: [Talk] presses to talk; [Ignore] does nothing ( "Long-click-act"); [Tap] does the same thing as usual (when it's not supposed to talk). */
enum class CapsuleLongPress { Talk, Ignore, Tap }

/** A button in the fan shape, from top to bottom: status entrance (only available when something happens), unseen results, fixed four grids, and hidden. */
sealed interface ArcItem {
    /** The thing the capsule is talking about at the moment: [title] is the title of that thing, [count] is only available when [CapsuleKind.Notice] (the number of reminders that have not been read yet). See [CapsuleLauncher.statusLabel] for the text. */
    data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem

    /**
     * The one that has been completed and has not been seen yet (see [CapsuleModel.unseen]): the capsule has returned to another state (idle, running a new one) and is still there,
     * The card that opened the [conversationId] conversation. [kind] was finished. / stopped, and the word and the icon were the same as the "see results" at the "state entrance."
     */
    data class Result(val kind: CapsuleKind, val title: String?, val conversationId: String) : ArcItem {
        val status: Status get() = Status(kind, title)
    }

    /** Fixed one of the four cells; [label] is the word next to the button that people can see (use its title for common tasks). */
    data class Slot(val slot: LaunchSlot, val label: String) : ArcItem

    /** Is this the "Question this Screen" grid: only this is the size of the grid that is going to be on the regional cut-off, and no other entry points. */
    fun isAskScreen(): Boolean = this is Slot && slot.entry == LaunchEntry.AskScreen

    /** Collect the capsule. It cannot be changed or deleted. */
    data object Hide : ArcItem
}

/**
 * The pure logic of the fan-shaped entrance: how to save the fixed four spaces, which buttons to spell at this moment, and which dialogue the fixed four spaces are sent to. Does not read disk.
 */
object CapsuleLauncher {
    /** The four boxes when it has not been set and cannot be read: ask this screen, speak, type, and common tasks. */
    val DEFAULT: List<LaunchSlot> = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }

    private const val SLOTS = 4

    /** Read back the saved four cells (see [format] for the format); if it cannot be read, it is not four, or there are duplicates, it will be returned to [DEFAULT] in full, and not in half. */
    fun parse(raw: String?): List<LaunchSlot> {
        val slots = raw?.split(',')?.map { slot(it) ?: return DEFAULT } ?: return DEFAULT
        return if (slots.size == SLOTS && slots.distinct().size == SLOTS) slots else DEFAULT
    }

    /** Save As `AskScreen,Talk,Type,Saved:<Numbering>`;The one with the little app is... `MiniApp:<Numbering>`。 */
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
     * The screen's "What's the Capacitor doing?": the capsule flashes a line, it opens ULTRON-PRO, and the fan is the extension entrance
     * When an urgent matter is handed over to you, you should still start to look at it.
     */
    fun tapLabel(kind: CapsuleKind, noteOpensUltronPro: Boolean): String = when {
        noteOpensUltronPro -> tr(R.string.capsule_voice_open)
        opensArc(kind) -> tr(R.string.capsule_arc_open_shortcuts)
        else -> tr(R.string.capsule_expand)
    }

    /** The microscope is not fanned: an emergency, App has been handed over to you to open the card as usual. */
    fun opensArc(kind: CapsuleKind): Boolean = !kind.needsYou && kind != CapsuleKind.HandedOver

    /**
     * Buttons in the sector at this moment: status entry ([CapsuleKind.Idle] is absent; [CapsuleKind.Notice] is accompanied by the number of unseen items) + unseen results ([unseen],
     * Capsule does not repeat when it refers to that item at the moment) + four cells ([resolve]) + hide.
     * [canTalk] is off when it's false (no voice).
     * [miniApps] is a small application (numbered name) that is now available; for null, it means that it is not read yet, that the small application is left in the box, and that is used in the "small application" box.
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
     * What is the actual four grids at the moment (same length as [slots]): the slot in which the frequently used tasks that have been swapped in has been deleted, replaced by the first default entry ([DEFAULT]) that is not in the four grids,
     * The defaults are that the other entrances ([EXTRA]) are not run over by the other ones, and many of them are not broken into; [canTalk] is not replaced by "talking" for false.
     * The line on the settings page states what it has been replaced with, and this will be used as the calculation. The same applies to small applications: [miniApps] is read (not null) and is deleted if it is not in it;
     * Don't touch it until you read it.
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
     * The four grids saved when the small application [appId] is deleted: the grid with it is replaced by [resolve]. The deleted grid will be replaced by the entrance (it is not the default entrance of the four grids, then use other entrances);
     * The other grids will not move and will return to their original state if they are not nailed.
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

    /** Words next to the status entry:Watch the progress, watch the results.(I got it. / It didn't work out. / It stopped.), check the backstage page, and check the alarms. No task name is available(Space)It's not that paragraph. */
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
            // Urgent, no fan in hand, no status when free: no way to get here, as you can see
            CapsuleKind.HandedOver, CapsuleKind.NeedTakeover, CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer,
            CapsuleKind.NeedStep, CapsuleKind.Idle -> progress()
        }
    }

    /** When the fan shape is opened, the capsule becomes a point where it is about to unfold the card directly (urgent matter, handed over to your hand): the fan shape is folded, not covering the matter. */
    fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)

    /** Fixed four spaces to which dialogue is sent: open a new dialogue when there is a task that has not yet ended, and do not insert that thing; otherwise, it is the one followed by the idle card ([idle]). */
    fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat = busyTarget(runs) ?: idle

    /** You don’t need to read the disk to know who to send it to: if there is a task that has not yet ended, it is a new conversation (see [target]); otherwise, it is null, and the one following the free card must be read first. */
    fun busyTarget(runs: List<CardRun>): CardView.Chat? =
        if (runs.any { it.kind.active }) CardView.Chat(null, fresh = true) else null

    /** After clicking the entrance and waiting for the disk to be read, this does not count: it does not count if the capsule is gone ([kind] is null), it becomes an emergency, or it is handed over to you (no fan-shaped appearance). */
    fun keepsLaunch(kind: CapsuleKind?): Boolean = kind != null && opensArc(kind)

    /** What to do when a common task is clicked: If it is marked to be filled in ([RecommendedTask.fillIn]), and if there are really gaps to be filled in the prompt word, fill it in first, otherwise it will be sent directly (the same as the selection method on the dialogue page). */
    fun savedAction(task: RecommendedTask): SavedAction =
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) SavedAction.Fill else SavedAction.Send

    /** Entrances that can be changed into the fixed four grids and are not among the default four (common tasks are counted separately, see [candidates]). */
    private val EXTRA = listOf(LaunchEntry.NewChat, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenUltronPro).map { LaunchSlot(it) }

    /**
     * What can be changed when clicking on a grid in the settings: new conversation, voice call, teaching ULTRON-PRO, opening ULTRON-PRO, each common task ([saved]), the default four is not in the fourth grid at the moment.
     * Those already in the four cells (including the dotted cell) are not listed, and replacing them will not collide with other cells.
     */
    fun candidates(slots: List<LaunchSlot>, saved: List<RecommendedTask>): List<LaunchSlot> =
        (EXTRA + saved.map { LaunchSlot(LaunchEntry.Saved, it.id) } + DEFAULT).filter { it !in slots }.distinct()

    /** Replace [index] cell with [slot]. When [slot] is already in a special cell and [index] is not in four cells, it will be returned as it is: the four saved ones will always be unique (otherwise [parse] will return to the default). */
    fun replace(slots: List<LaunchSlot>, index: Int, slot: LaunchSlot): List<LaunchSlot> {
        if (index !in slots.indices || slots.withIndex().any { (i, s) -> i != index && s == slot }) return slots
        return slots.toMutableList().also { it[index] = slot }
    }

    /** A number in the settings list(Drag Sorting With),It's the same writing as it's left.,For example, `Type`、`Saved:<Numbering>`、`MiniApp:<Numbering>`;Four without repeating.,No. */
    fun key(slot: LaunchSlot): String = format(listOf(slot))

    /** Rearrange the four grids according to the order of dragging [keys] (see [key]); if [keys] is not an arrangement of these four grids, return it as it is. */
    fun reorder(slots: List<LaunchSlot>, keys: List<String>): List<LaunchSlot> {
        val byKey = slots.associateBy(::key)
        if (keys.size != slots.size || keys.toSet() != byKey.keys) return slots
        return keys.map(byKey::getValue)
    }

    /** What do you do with the capsule: do it when you can't talk ([canTalk] for false); watch if you can talk, you can't talk with the capsule and do nothing. */
    fun longPress(canTalk: Boolean, holdToTalk: Boolean): CapsuleLongPress = when {
        !canTalk -> CapsuleLongPress.Tap
        holdToTalk -> CapsuleLongPress.Talk
        else -> CapsuleLongPress.Ignore
    }

    /** Fixed the name of an entry in four grids (common to settings pages and sectors); [LaunchEntry.Saved] If you want to use the title of that common task, here is just a brief introduction. */
    fun label(entry: LaunchEntry): String = when (entry) {
        LaunchEntry.AskScreen -> tr(R.string.capsule_arc_ask_screen)
        LaunchEntry.Talk -> tr(R.string.capsule_arc_talk)
        LaunchEntry.Type -> tr(R.string.capsule_arc_type)
        LaunchEntry.Favorites -> tr(R.string.recommendations_title)
        LaunchEntry.NewChat -> tr(R.string.capsule_arc_new_chat)
        LaunchEntry.VoiceCall -> tr(R.string.capsule_arc_voice_call)
        LaunchEntry.Teach -> tr(R.string.capsule_arc_teach)
        LaunchEntry.OpenUltronPro -> tr(R.string.capsule_arc_open_ultronpro)
        // The usual task type uses the task title, see [items]; come here and show the caller without the title
        LaunchEntry.Saved -> tr(R.string.recommendations_title)
        // The little app's using his name. See [items]; use this when the name is not read yet
        LaunchEntry.MiniApp -> tr(R.string.miniapp_flag_title)
    }
}
