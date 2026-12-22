package com.wangzan101.ultronpro.memory.ui

import androidx.compose.ui.platform.LocalContext
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.ui.components.keepsKeyboard
import com.wangzan101.ultronpro.ui.components.KeyboardDismissArea
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.UltronProNoticeDialog
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.ui.components.ActionSheet
import com.wangzan101.ultronpro.ui.components.BarIconButton
import com.wangzan101.ultronpro.ui.components.EmptyNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.SearchField
import com.wangzan101.ultronpro.ui.components.SegmentedControl
import com.wangzan101.ultronpro.ui.components.SheetAction
import com.wangzan101.ultronpro.ui.components.SubPage
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.skills.ui.SkillImportRequest
import com.wangzan101.ultronpro.skills.ui.SkillImportScreen
import com.wangzan101.ultronpro.skills.ui.SkillsSection


/** Memory pages are grouped by category and subheading: about you, about preferences. The approach is "How to do one thing" on the skills page. */
// The practice (user requests "to do it all the time") is also a memory, placed below the preferences
private val MEMORY_KINDS get() = listOf(MemoryKind.fact to tr(R.string.memory_about_you), MemoryKind.preference to tr(R.string.memory_preferences),
    MemoryKind.procedure to tr(R.string.memory_procedures))


/** The VM of the memory page and skill page is only constructed here (shared by both pages). The first load of memory and personal skills will read the disk and decrypt it. */
@Composable
internal fun rememberMemoryViewModel(runtime: MemoryRuntime): State<MemoryViewModel?> {
    val scope = rememberCoroutineScope()
    val app = LocalContext.current.applicationContext as UltronProApp
    return produceState<MemoryViewModel?>(null, runtime) {
        value = withContext(Dispatchers.IO) {
            val bundled = GuideCatalog.loadBundled()
            MemoryViewModel(
                runtime.store(), runtime.skills(), scope, runtime.file().brokenNotice,
                onForgotten = { id -> runtime.scope.launch(Dispatchers.IO) { runtime.stripMemory(setOf(id)) } },
                runnableScripts = bundled.runnableScripts(),
                builtinSkillNames = bundled.items.map { it.name }.toSet(),
                onSkillRetired = { app.teach.forget(it) },
            )
        }
    }
}

/** Two pages in settings: memory (what ULTRON-PRO knows about you) and skills (what ULTRON-PRO will do). The same VM, each looks at its own part. */
enum class MemoryPart { Memory, Skills }

/** Memory page or skill page. */
@Composable
fun MemoryDataScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    part: MemoryPart = MemoryPart.Memory,
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    when (part) {
        MemoryPart.Memory -> MemoryScreen(vm, onBack)
        MemoryPart.Skills -> SkillsScreen(vm, onBack, importRequest = importRequest, onTeach = onTeach)
    }
}

/**
 * Settings › Data & Privacy › Memory: ULTRON-PRO remembers you. About you, preferences, and practices, write a handwritten note on the last line; click on an item to change it, pin it to the top, or delete it.
 * There is no switch, and all tasks are not cleared; the tasks that have been completed are checked by ULTRON-PRO itself and are not listed here.
 */
@Composable
fun MemoryScreen(vm: MemoryViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ui by vm.ui.collectAsState()
    var searching by rememberSaveable { mutableStateOf(false) }
    SubPage(
        stringResource(R.string.memory_memory), onBack,
        right = { BarIconButton(UltronProIcons.Search, stringResource(R.string.search), { searching = !searching; if (!searching) vm.search("") }) },
    ) {
        ui.brokenNotice?.let {
            GroupCard { Text(stringResource(R.string.memory_unreadable), Modifier.padding(16.dp), style = UltronProType.Caption, color = UltronProTheme.colors.warn) }
        }
        if (searching || ui.query.isNotEmpty()) {
            SearchField(ui.query, vm::search, stringResource(R.string.search), Modifier.testTag("memory-search"))
        }
        MemoryEntries(vm, ui, MEMORY_KINDS)
    }
    MemoryMessage(vm, ui.message)
}

/**
 * Setup Skills: What does ULTRON-PRO do? Only my skills (the last line of import skills); the skills that ULTRON-PRO has drafted itself come in for testing.
 * The practices are on the memory page; App knowledge and operation routes are ULTRON-PRO’s own experience, which you remember and use by yourself and do not appear here.
 */
@Composable
fun SkillsScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    /** Skill files shared by the system: Open the import page to preview it when you come in. */
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    var importing by rememberSaveable(importRequest) { mutableStateOf(importRequest != null) }
    // Return keys when the import page is open (with its own preview layer in the import page, which is the self-relay key)
    BackHandler { if (importing) importing = false else onBack() }
    if (importing) {
        SkillImportScreen(vm, onBack = { importing = false }, request = importRequest)
        return
    }
    val ui by vm.ui.collectAsState()
    SubPage(stringResource(R.string.memory_skills), onBack) {
        SkillsSection(vm, ui.skills, onImport = { importing = true }, onTeach = onTeach)
    }
    MemoryMessage(vm, ui.message)
}

@Composable
internal fun MemoryEntries(
    vm: MemoryViewModel, ui: MemoryUi, kinds: List<Pair<MemoryKind, String>>, allowAdd: Boolean = true, showEmpty: Boolean = true,
) {
    var editing by remember { mutableStateOf<Row?>(null) }
    var acting by remember { mutableStateOf<Row?>(null) }
    var adding by remember { mutableStateOf(false) }

    val shown = ui.rows.filter { r -> kinds.any { it.first == r.kind } }
    if (showEmpty && shown.isEmpty()) {
        GroupLabel("")
        EmptyNote(if (ui.query.isBlank()) stringResource(R.string.memory_empty) else stringResource(R.string.not_found))
    }
    kinds.forEach { (kind, label) ->
        val rows = shown.filter { it.kind == kind }
        if (rows.isNotEmpty()) {
            GroupLabel(label)
            GroupCard {
                rows.forEachIndexed { i, r ->
                    MemoryRow(r, first = i == 0, onClick = { acting = r })
                }
            }
        }
    }
    if (allowAdd) {
        // The name of the empty group will leave a blank space, only one card in the distance
        GroupCard(Modifier.padding(top = 8.dp)) {
            ListRow(UltronProIcons.Plus, stringResource(R.string.memory_add), first = true, titleColor = UltronProTheme.colors.ink, tone = TileTone.Accent, onClick = { adding = true })
        }
    }

    acting?.let { r ->
        ActionSheet(
            r.content,
            listOf(
                SheetAction(stringResource(R.string.edit_it)) { editing = r },
                SheetAction(if (r.pinned) stringResource(R.string.unpin) else stringResource(R.string.pin)) { vm.setPinned(r.id, !r.pinned) },
                SheetAction(stringResource(R.string.confirm_delete), destructive = true) { vm.delete(r.id) },
            ),
            onDismiss = { acting = null },
        )
    }
    editing?.let { r ->
        // The search words are not filled out to the user: the original text was kept as it was when the change was made
        EditDialog(stringResource(R.string.edit_it), r.content, onDismiss = { editing = null }) { content, kind -> vm.save(r.id, kind, content, r.keywords) }
    }
    if (adding) {
        EditDialog(stringResource(R.string.memory_add), "", onDismiss = { adding = false }, kinds = kinds) { content, kind -> vm.save(null, kind, content, emptyList()) }
    }
}

@Composable
internal fun MemoryMessage(vm: MemoryViewModel, message: String?) {
    message?.let { m ->
        UltronProNoticeDialog(m, onDismiss = vm::dismissMessage)
    }
}

@Composable
private fun MemoryRow(r: Row, first: Boolean, onClick: (() -> Unit)?) {
    val subtitle = listOfNotNull(
        (if (r.pinned) stringResource(R.string.memory_pinned_prefix) else "") + r.source,
        r.replaces?.let { stringResource(R.string.memory_was, it) },
    ).joinToString("\n")
    androidx.compose.foundation.layout.Box(Modifier.testTag("memory-row")) {
        ListRow(null, r.content, subtitle, first = first, onClick = onClick)
    }
}

@Composable
internal fun Link(text: String, onClick: () -> Unit) {
    Text(text, Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp), style = UltronProType.Hint, fontWeight = FontWeight.Medium, color = UltronProTheme.colors.ink)
}

/**
 * Add/modify a memory. [onSave] If it can be saved, it will return null (the box is turned off). If it cannot be saved, it will return the reason: the reason is displayed in the box, and the typed words and search terms are retained. After modification, save again.
 * When the content is too long, just report the number of words below the input box. You don’t have to wait until you click save to know how many words to delete.
 */
@Composable
private fun EditDialog(
    title: String, content: String, onDismiss: () -> Unit,
    /** Category that can be selected when handwriting is added; if there is only one type or no selection is given, the selection will not be displayed. */
    kinds: List<Pair<MemoryKind, String>> = emptyList(), onSave: (String, MemoryKind) -> String?,
) {
    var kind by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf(content) }
    var problem by remember { mutableStateOf<String?>(null) }
    val length = MemoryStore.storedLength(text)
    val overLength = length > MemoryStore.MAX_CONTENT
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            KeyboardDismissArea { Column {
                if (kinds.size > 1) SegmentedControl(kinds.map { it.second }, kind, { kind = it }, Modifier.padding(bottom = 8.dp), tags = kinds.map { "memory-kind-${it.first.name}" })
                UltronProTextField(
                    text, { text = it; problem = null }, Modifier.fillMaxWidth().keepsKeyboard().testTag("memory-content"),
                    label = { Text(stringResource(R.string.memory_content)) },
                    isError = overLength,
                    supportingText = {
                        Text(stringResource(R.string.memory_length, length, MemoryStore.MAX_CONTENT), Modifier.testTag("memory-length"))
                    },
                )
                problem?.let { Text(it, Modifier.padding(top = 6.dp).testTag("memory-problem"), style = UltronProType.Hint, color = UltronProTheme.colors.bad) }
            } }
        },
        confirmButton = {
            TextButton({
                val reason = onSave(text, kinds.getOrNull(kind)?.first ?: MemoryKind.fact)
                problem = reason
                // It's only a frame. It's not a frame. It's written in a box. It's not a word
                if (reason == null) onDismiss()
            }, Modifier.testTag("memory-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
