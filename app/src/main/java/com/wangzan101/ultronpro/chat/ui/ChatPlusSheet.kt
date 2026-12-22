package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.components.UltronProSheet
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.testTag
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.DirectionalIcon
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.UltronProCard
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.PlainListTheme
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An item in the skill list: the display name and description written in the SKILL.md header of the interface. */
internal data class PlusSkill(val name: String, val display: String, val description: String)

/** The page that is being watched in the "+" panel. */
private enum class PlusView { Main, Photos, Skills, Tasks }

/** The height of the handle at the top of the pop-up window; it must be removed within 82% of the entire screen. */
private val PlusHandleHeight = 22.dp
private val PlusInset = 12.dp

/** The text in the clipboard; null if there is no or only non-text content. */
internal fun readClipboardText(context: Context): String? {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

/**
 * + Enabled panel: Half screens are drawn from the bottom; drag up (or roll) to 82%, drag down, dot mask or return to shut down.
 * Divided into three layers: the top row of four buttons and recent photos, put something into this message; the two big cards in the middle (teaching ULTRON-PRO, skills) decide what to do in this round;
 * The following line is "commonly used" and is used to describe, store lists and processes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatPlusSheet(
    selected: List<PendingAttachment>,
    /** The device supports the operating environment, the ability to attach pictures and files; if not, only the clipboard is left on the first piece, and the next sentence indicates that there is no "cell phone file". */
    canAttach: Boolean = true,
    /** The second block, first line, "Replace the model": write the current model on the right; the line does not appear when it is not matched. */
    mainModel: MainModelUi = MainModelUi(),
    onMainModel: () -> Unit = {},
    /** The following line of "Rethinking" is "Thinking": The main model only appears when it has a thinker slot. */
    onThinking: () -> Unit = {},
    onDismiss: () -> Unit,
    onPicked: (List<String>) -> Unit,
    onToggle: (PendingAttachment) -> Boolean,
    onFull: () -> Unit,
    onDeviceFiles: (() -> Unit)?,
    onPaste: () -> Unit,
    /** The demonstration can only be started when it is empty; the task is null when running, and this line does not appear. */
    onTeach: (() -> Unit)?,
    tasks: List<RecommendedTask>,
    onPickTask: (RecommendedTask) -> Unit,
    onPickSkill: (PlusSkill) -> Unit,
) {
    val context = LocalContext.current
    val attach = rememberAttachLaunchers(onPicked, onToggle, onFull, onDeviceFiles)
    var view by remember { mutableStateOf(PlusView.Main) }
    // Skills read disks; real time is not read until the "Skill" page. The panel is open
    val skills by produceState<List<PlusSkill>?>(null, view) {
        if (view == PlusView.Skills && value == null) {
            value = withContext(Dispatchers.IO) { loadSkills(context) }
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // A simple list of colours, like the settings page: white blocks on the bottom of the grey, unscribble
    PlainListTheme {
    val c = UltronProTheme.colors
    UltronProSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.bg,
        dragHandle = { PlusHandle() },
        scrimColor = Color.Black.copy(alpha = 0.28f),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // The first page is so high that there is no blank; the photos, skills, the usual use of these sub-pages are so large that they reach the full screen 82% (just as high as the handle on the contents)
            val body = (maxHeight * 0.82f - PlusHandleHeight).coerceAtLeast(0.dp)
            val main = view == PlusView.Main
            Column(
                Modifier.fillMaxWidth()
                    .then(if (main) Modifier.heightIn(max = body) else Modifier.height(body))
                    .animateContentSize(if (UltronProTheme.reduceMotion) snap() else tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)),
            ) {
                when (view) {
                    PlusView.Main -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset, vertical = 4.dp),
                    ) {
                        // First: put something in this message. Four buttons and the latest photo are in the same white card
                        UltronProCard {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp)) {
                                if (canAttach) {
                                    QuickButton(UltronProIcons.PhotoCamera, AttachCopy.CAMERA, "plus-camera", attach.camera)
                                    QuickButton(UltronProIcons.Photo, AttachCopy.ALBUM, "plus-album") { view = PlusView.Photos }
                                    QuickButton(UltronProIcons.Paperclip, AttachCopy.FILES, "plus-files", attach.files)
                                }
                                QuickButton(UltronProIcons.Copy, stringResource(R.string.plus_clipboard), "plus-clipboard", onPaste)
                            }
                            val recent = attach.recent.orEmpty()
                            if (canAttach && attach.access != PhotoAccess.None && recent.isNotEmpty()) {
                                PlusRecentRow(recent, selected, attach.toggle, onMore = { view = PlusView.Photos })
                            }
                        }
                        if (!canAttach) {
                            Text(
                                stringResource(R.string.plus_no_attach), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("plus-no-attach"),
                                style = UltronProType.Caption, color = c.ink3,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        // Block 2: How does this wheel work, and what it saves, and then reuses it. The same list as the table
                        UltronProCard {
                            var first = true
                            if (mainModel.available) {
                                PlusRow(
                                    UltronProIcons.Spark, stringResource(R.string.chat_model_switch), null, first = true,
                                    onClick = onMainModel, tag = "plus-model",
                                    trailing = {
                                        val current = when {
                                            mainModel.override == null && !mainModel.fallback ->
                                                stringResource(R.string.chat_model_chip_follow) + (mainModel.label?.let { " · $it" } ?: "")
                                            else -> mainModel.label.orEmpty()
                                        }
                                        Text(current, Modifier.widthIn(max = 160.dp), style = UltronProType.Caption,
                                            color = if (mainModel.fallback) c.warn else c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        RowChevron()
                                    },
                                )
                                first = false
                                if (mainModel.efforts.isNotEmpty() || mainModel.effort != null) {
                                    PlusRow(
                                        UltronProIcons.Leaf, stringResource(R.string.chat_thinking_switch), null,
                                        onClick = onThinking, tag = "plus-thinking",
                                        trailing = {
                                            Text(thinkingLevelText(mainModel), Modifier.widthIn(max = 160.dp), style = UltronProType.Caption,
                                                color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            RowChevron()
                                        },
                                    )
                                }
                            }
                            onTeach?.let { teach ->
                                PlusRow(UltronProIcons.Hand, stringResource(R.string.teach_menu), stringResource(R.string.plus_sub_teach), first = first, onClick = teach, tag = "plus-teach")
                                first = false
                            }
                            PlusRow(UltronProIcons.Book, stringResource(R.string.memory_skills), null, first = first, onClick = { view = PlusView.Skills }, tag = "plus-skills", trailing = { RowChevron() })
                            PlusRow(
                                UltronProIcons.Star, stringResource(R.string.recommendations_title), null,
                                onClick = { view = PlusView.Tasks }, tag = "plus-reuse",
                                trailing = { RowChevron() },
                            )
                            attach.deviceFiles?.takeIf { canAttach }?.let { open ->
                                PlusRow(UltronProIcons.Folder, stringResource(R.string.device_browser_title), null, onClick = open, trailing = { RowChevron() })
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    PlusView.Photos -> PlusPhotosPage(
                        access = attach.access,
                        recent = attach.recent,
                        selected = selected,
                        onToggle = attach.toggle,
                        onGrant = attach.grant,
                        onAlbum = attach.album,
                        onBack = { view = PlusView.Main },
                    )
                    PlusView.Skills -> PlusSkillsPage(
                        skills = skills,
                        onPick = onPickSkill,
                        onBack = { view = PlusView.Main },
                    )
                    PlusView.Tasks -> PlusReusePage(
                        tasks = tasks,
                        onPick = onPickTask,
                        onBack = { view = PlusView.Main },
                    )
                }
            }
        }
    }
}
}

/** Top handle: a 36×5 short horizontal line; the semantics of dragging and clicking are given by Material’s pop-up shell. */
@Composable
private fun PlusHandle() {
    Box(Modifier.fillMaxWidth().height(PlusHandleHeight), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 5.dp).background(UltronProTheme.colors.ink3.copy(alpha = 0.35f), CircleShape))
    }
}

/**
 * A row in the panel: icon block, title, a description, with an arrow or something else on the right.
 * [first] does not draw a dividing line when it is the first line of the card; the dividing line starts from the text.
 */
@Composable
private fun PlusRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    first: Boolean = false,
    onClick: () -> Unit,
    tag: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .then(if (first) Modifier else Modifier.drawBehind {
                val x = 50.dp.toPx()
                drawLine(c.hair, Offset(x, 0f), Offset(size.width, 0f), strokeWidth = 0.5.dp.toPx())
            })
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = c.ink2)
        Column(Modifier.weight(1f)) {
            Text(title, style = UltronProType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = UltronProType.Caption, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke(this)
    }
}

/** The line at the top of the second-level page: return, title, and links on the right. */
@Composable
private fun SheetHead(title: String, onBack: () -> Unit, trailing: (@Composable RowScope.() -> Unit)? = null) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            DirectionalIcon(UltronProIcons.Back, stringResource(R.string.back), Modifier.size(16.dp), tint = c.ink)
        }
        Text(title, Modifier.weight(1f), style = UltronProType.Label, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.invoke(this)
    }
}

/** The link to the second-tier page ( "All photos" "Reform scope") is a small link. */
@Composable
private fun SheetLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier.clip(UltronProShapes.Tile).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
        style = UltronProType.Hint, color = UltronProTheme.colors.accent,
    )
}

/**
 * The latest photos from the first card: the latest four thumbnails, the last one "More" goes to the "Most recent photos" page.
 * Click to select or cancel the large chart (the selection remains unchanged); [onPreview] uses the App self-taped view page for empty hours.
 */
@Composable
internal fun PlusRecentRow(
    recent: List<PendingAttachment>,
    selected: List<PendingAttachment>,
    onToggle: (PendingAttachment) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    onPreview: ((PendingAttachment) -> Unit)? = null,
) {
    val preview = onPreview ?: rememberPhotoPreview()
    Row(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        recent.take(4).forEach { p ->
            Box(Modifier.weight(1f)) {
                RecentCell(p, AttachTray.order(selected, p.uri), onClick = { onToggle(p) }, onPreview = { preview(p) })
            }
        }
        MorePhotosTile(onMore)
    }
}

/** The "More" at the end of the recent photo: a brick as big as the thumbnail, with a line added to the icon. Words are omitted and lines are not broken. */
@Composable
private fun RowScope.MorePhotosTile(onClick: () -> Unit) {
    val c = UltronProTheme.colors
    Box(
        Modifier.weight(1f).aspectRatio(1f).clip(UltronProShapes.Tile).background(c.fill)
            .clickable(role = Role.Button, onClick = onClick).testTag("plus-more-photos"),
        contentAlignment = Alignment.Center,
    ) {
        // icon with weight but not full: Column first text, squared by icon, not word down
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(UltronProIcons.Photos, null, Modifier.weight(1f, fill = false).size(22.dp), tint = c.ink2)
            Text(
                AttachCopy.MORE, Modifier.testTag("plus-more-photos-label"),
                style = UltronProType.Caption, color = c.ink2, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Secondary page of the photo album: four columns of recent photos (click once to select, the serial number is in the upper right corner; click again to cancel; long press to see the enlarged picture, the selection status remains unchanged). [onGrant] is when permission is not given to the photo. */
@Composable
internal fun PlusPhotosPage(
    access: PhotoAccess,
    recent: List<PendingAttachment>?,
    selected: List<PendingAttachment>,
    onToggle: (PendingAttachment) -> Unit,
    onGrant: () -> Unit,
    onAlbum: () -> Unit,
    onBack: () -> Unit,
) {
    val c = UltronProTheme.colors
    val preview = rememberPhotoPreview()
    Column(Modifier.fillMaxSize().padding(horizontal = PlusInset)) {
        SheetHead(
            title = if (access == PhotoAccess.Partial) AttachCopy.RECENT_PARTIAL else AttachCopy.RECENT,
            onBack = onBack,
            trailing = {
                if (access == PhotoAccess.Partial) SheetLink(AttachCopy.CHANGE, onGrant)
                SheetLink(AttachCopy.ALL, onAlbum)
            },
        )
        when {
            access == PhotoAccess.None -> Column(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Text(AttachCopy.NEED_ACCESS, style = UltronProType.Caption, color = c.ink2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                UltronProButton(AttachCopy.GRANT, onGrant, kind = ButtonKind.Primary, size = ButtonSize.Medium)
                Text(AttachCopy.GRANT_HINT, style = UltronProType.Hint, color = c.ink3, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            recent == null -> Box(Modifier.fillMaxSize())
            recent.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(AttachCopy.NO_PHOTOS, style = UltronProType.Caption, color = c.ink3)
            }
            else -> LazyVerticalGrid(
                GridCells.Fixed(4),
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
            ) {
                items(recent, key = { it.uri }) { p ->
                    RecentCell(p, AttachTray.order(selected, p.uri), onClick = { onToggle(p) }, onPreview = { preview(p) })
                }
            }
        }
    }
}

/** Secondary page on skills: one to put "using this skills" in the input box, back to the dialogue page. */
@Composable
private fun PlusSkillsPage(skills: List<PlusSkill>?, onPick: (PlusSkill) -> Unit, onBack: () -> Unit) {
    val c = UltronProTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset)) {
        SheetHead(title = stringResource(R.string.memory_skills), onBack = onBack)
        when {
            skills == null -> Box(Modifier.fillMaxWidth())
            skills.isEmpty() -> Text(
                stringResource(R.string.plus_skills_empty),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                style = UltronProType.Caption, color = c.ink3,
            )
            else -> UltronProCard {
                skills.forEachIndexed { i, skill ->
                    PlusRow(UltronProIcons.Book, skill.display, skill.description, first = i == 0, onClick = { onPick(skill) })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Second level of " Usual Tasks " : Common Job List, click one entry box and do not automatically send. */
@Composable
private fun PlusReusePage(
    tasks: List<RecommendedTask>,
    onPick: (RecommendedTask) -> Unit,
    onBack: () -> Unit,
) {
    val c = UltronProTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset)) {
        SheetHead(title = stringResource(R.string.recommendations_title), onBack = onBack)
        if (tasks.isEmpty()) {
            Text(
                stringResource(R.string.recommendations_empty),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                style = UltronProType.Caption, color = c.ink3,
            )
        } else {
            UltronProCard {
                tasks.forEachIndexed { i, task ->
                    PlusRow(UltronProIcons.Star, task.title, com.wangzan101.ultronpro.task.ui.promptPreview(task.prompt), first = i == 0, onClick = { onPick(task) })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** The buttons in the first row: the icon and the line of text below, the whole block can be clicked. */
@Composable
private fun RowScope.QuickButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    Column(
        Modifier.weight(1f).clip(UltronProShapes.Tile).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = c.ink)
        Text(label, style = UltronProType.Caption, color = c.ink2, maxLines = 1)
    }
}

/** Accepted personal skills; disabled ones are not listed (it is no longer used), and the display name and description are taken from the SKILL.md header. */
private fun loadSkills(context: Context): List<PlusSkill> {
    val files = (context.applicationContext as? UltronProApp)?.memory?.skills() ?: return emptyList()
    return files.list()
        .filter { it.status != SkillStatus.suspended }
        .map { s ->
            val meta = FrontMatter.parse(s.markdown).first
            PlusSkill(
                name = s.name,
                display = (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name,
                description = (meta["description"] as? String).orEmpty(),
            )
        }
}
