package com.wangzan101.ultronpro.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.frontdesk.DeskStep
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import com.wangzan101.ultronpro.core.frontdesk.deskLine
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.ui.components.cardSurface
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/** The most recent steps are listed when the cards are spread, and the earlier harvest line "N steps ahead" is read throughout the "see process". */
private const val CARD_STEPS_SHOWN = 6

/**
 * Each thing sent by the front desk has a card under the round in which it is initiated (see [deskCardKey] for the row key), and [TaskCard] and [TaskDoneRow] for the drawing method.
 * Cards drawn by [DeskTaskView]: The steps are what the task actually does (see [deskActionSteps]), and the questions and buttons you want to handle are in the card ([DeskNeedCard] embedded).
 */
internal fun LazyListScope.deskTaskCards(
    cards: List<DeskTaskView>, highlightKey: String?, reduceMotion: Boolean, vm: ChatViewModel, onDetail: (String) -> Unit,
) {
    cards.forEach { view ->
        val key = deskCardKey(view.taskId)
        item(key) {
            JumpHighlight(highlightKey == key, reduceMotion) {
                if (view.inProgress) DeskTaskCard(view, key, reduceMotion, vm, onDetail)
                else TaskDoneRow(view.title, view.state, key) { onDetail(view.taskId) }
            }
        }
    }
}

@Composable
private fun DeskTaskCard(view: DeskTaskView, key: String, reduceMotion: Boolean, vm: ChatViewModel, onDetail: (String) -> Unit) {
    val style = deskPhaseStyle(view)
    val needsYou = view.state == DeskTaskPhase.NeedsYou && view.need != null
    // The second line is only for the moment: you're going to do what you're doing, line up, write the latest, and you're not doing anything "ready."
    //Do not return to the original sentence (the bubble above is it). While waiting for your phone to be seated, click this to jump to the conversation occupying the phone.
    val line = when (view.state) {
        DeskTaskPhase.NeedsYou -> view.line ?: style.label
        DeskTaskPhase.Queued -> style.label
        else -> view.line
    }
    TaskCard(
        key, view.taskId, view.title, view.state, line, view.jumpTo?.let { to -> { vm.openConversation(to) } }, view.startedAt, view.actions,
        reduceMotion, onStop = { vm.cancelDeskTask(view.taskId) }, onDetail = { onDetail(view.taskId) },
        need = if (needsYou) ({ DeskNeedCard(view, needCardKey(view.taskId), { vm.answerDeskTask(view.taskId, it) }, { vm.cancelDeskTask(view.taskId) }, vm) }) else null,
    )
}

/**
 * A card for a task in progress (it is the card sent by the front desk, or started directly without going through the front desk): when doing or queuing, it is the status point, name, the sentence at this moment and the time.
 * The last few steps are taken. [line] wrote the latest step for null, but has not written "in preparation" yet; [onLine] gave the time to move on.
 * Only the colours you have to handle are orange dots, orange sides, orange words, [need], which is a calinite problem and button. Stop "see process" below; [onDetail] is null without "see process"
 */
@Composable
internal fun TaskCard(
    key: String, stateKey: String, title: String, phase: DeskTaskPhase, line: String?, onLine: (() -> Unit)?,
    startedAt: Long?, steps: List<DeskStep>, reduceMotion: Boolean,
    onStop: () -> Unit, onDetail: (() -> Unit)?, need: (@Composable () -> Unit)?,
) {
    val c = UltronProTheme.colors
    val waiting = phase == DeskTaskPhase.NeedsYou
    var expanded by rememberSaveable(stateKey) { mutableStateOf(true) }
    val now = rememberNow(startedAt != null)
    val shape = UltronProShapes.Card
    Column(
        Modifier.fillMaxWidth().padding(bottom = ReplyGap).testTag(key)
            .cardSurface(c, shape)
            .then(if (need != null) Modifier.border(1.dp, c.warnSolid, shape) else Modifier)
            .clip(shape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(
                    enabled = steps.isNotEmpty(),
                    role = Role.Button,
                    onClickLabel = stringResource(if (expanded) R.string.desk_tray_collapse else R.string.desk_tray_expand),
                ) { expanded = !expanded }
                .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusDot(phase, reduceMotion)
            Column(Modifier.weight(1f)) {
                Text(
                    title, style = UltronProType.BodyStrong.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    line ?: steps.lastOrNull()?.text ?: stringResource(R.string.desk_card_preparing),
                    Modifier.padding(top = 1.dp).then(onLine?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier),
                    // This step is the original message of the mission
                    style = TrayText, color = if (waiting) c.warn else c.ink2,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            startedAt?.let { Text(ChatCopy.clock((now - it).coerceAtLeast(0L)), style = ClockText, color = c.ink3, maxLines = 1) }
            // There's something to expand
            if (steps.isNotEmpty()) Icon(UltronProIcons.Chevron, null, Modifier.size(16.dp).rotate(if (expanded) 90f else -90f), tint = c.ink3)
        }
        if (need != null) {
            Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                CompositionLocalProvider(LocalNeedInline provides true) { need() }
            }
        }
        if (expanded && steps.isNotEmpty()) {
            val earlier = (steps.size - CARD_STEPS_SHOWN).coerceAtLeast(0)
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 6.dp)) {
                if (earlier > 0) {
                    Text(
                        stringResource(R.string.desk_card_earlier, earlier), Modifier.padding(start = 18.dp, bottom = 2.dp),
                        style = UltronProType.Hint, color = c.ink3,
                    )
                }
                val shown = steps.takeLast(CARD_STEPS_SHOWN)
                shown.forEachIndexed { i, step ->
                    DeskStepRow(step, startedAt, first = i == 0, last = i == shown.lastIndex, waiting = waiting)
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = c.hair)
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.desk_tray_stop),
                Modifier.clip(UltronProShapes.Pill).clickable(role = Role.Button, onClick = onStop).padding(vertical = 9.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.ink2,
            )
            if (onDetail != null) Text(
                stringResource(R.string.desk_card_detail),
                Modifier.clip(UltronProShapes.Pill).clickable(role = Role.Button, onClick = onDetail).padding(vertical = 9.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.ink2,
            )
        }
    }
}

/** One of the ones that was finished was a gray line.:✓/✕ Name · End of story.,Right "See Process";Step, time in process page,Long names don't squeeze the ending. */
@Composable
internal fun TaskDoneRow(title: String, phase: DeskTaskPhase, key: String, onDetail: (() -> Unit)?) {
    val c = UltronProTheme.colors
    val style = deskPhaseStyle(phase)
    val ok = phase == DeskTaskPhase.Done
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, bottom = ReplyGap - 4.dp).testTag(key)
            .clip(UltronProShapes.Chip).then(onDetail?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(18.dp).background(c.fill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (ok) UltronProIcons.Check else UltronProIcons.Close, null, Modifier.size(11.dp), tint = c.ink2)
        }
        // It's been too long. It's just a "end of the day."
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), style = TrayText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" · ${style.label}", style = TrayText, color = c.ink2, maxLines = 1)
        }
        if (onDetail != null) Text(stringResource(R.string.desk_card_detail), style = TrayText, color = c.ink2, maxLines = 1)
    }
}

/**
 * The actual things done by the task are listed in several steps on the card: use the chat page to ask and answer the same set of statements ([ChatReduce.rows], which is also the tool statement of the running process page),
 * Each step brings the start time of this step. Nothing has been done.
 */
internal fun deskActionSteps(
    activities: List<RunEvent.Activity>, toolLabel: (String) -> String, appLabel: (String) -> String,
): List<DeskStep> {
    if (activities.isEmpty()) return emptyList()
    val startedAt = activities.groupBy { it.step }.mapValues { (_, list) -> list.first().atMs }
    val ex = Exchange("", emptyList(), ExchangeStatus.Working, live = true, activities = activities)
    // Tools not recognized by ToolLabels will return the internal name unchanged.
    val rows = ChatReduce.rows(ex, { name -> toolLabel(name).takeUnless { it == name } ?: tr(R.string.confirm_other) }, appLabel)
    return rows.mapNotNull { row ->
        val failed = row.subtitle.isNotBlank()
        val text = if (failed) "${row.title} · ${row.subtitle}" else row.title
        deskLine(text)?.let { DeskStep(it, startedAt[row.step] ?: 0L, failed, row.step) }
    }
}
