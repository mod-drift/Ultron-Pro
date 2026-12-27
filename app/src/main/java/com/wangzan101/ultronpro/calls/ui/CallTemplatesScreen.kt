package com.wangzan101.ultronpro.calls.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.calls.CallScenes
import com.wangzan101.ultronpro.calls.templates.CallTemplate
import com.wangzan101.ultronpro.calls.templates.CallTemplateStore
import com.wangzan101.ultronpro.core.calls.PhoneCallScene
import com.wangzan101.ultronpro.ui.components.*
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Call template: Save a task for each type of phone calls you often make. On the outbound dialing page, you can fill in the target with one click and then change it according to the actual situation; when the Agent dials, the user names the template, and the model fills in the task according to it.
 * (See AndroidPhoneCallPort.callTemplates). There are no built-in templates. The template can have a category (PhoneCallScene), and the call prompt word will have one more line
 * "What do the other parties often ask on this type of call" (see CallScenes).
 */

/** How to display the number saved in the template: "Zhang San 138..." or only the number; if not saved, it will be empty. */
internal fun templateNumberLabel(t: CallTemplate): String =
    if (t.number.isBlank()) "" else listOf(t.contact, "\u2066${t.number}\u2069").filter { it.isNotBlank() }.joinToString(" ")

@Composable
internal fun sceneLabel(scene: PhoneCallScene?): String =
    stringResource(scene?.let(CallScenes::label) ?: R.string.call_scene_none)

// ---------------------------------------------------------------- Select row in outbound page

/** The line below the target on the outbound page: Select one from the template, fill in the target with the task, and the category will be brought along; if there is no template, click it to create a new one. */
@Composable
internal fun CallTemplatePickerRow(store: CallTemplateStore, draft: CallTaskDraft, enabled: Boolean, onManage: () -> Unit) {
    val templates by store.items.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf<CallTemplate?>(null) }
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    fun pick(t: CallTemplate) {
        if (draft.wouldReplaceTask(t) || draft.templateNumberConflict(t)) replacing = t else draft.useTemplate(t)
    }
    val scene = draft.sceneKind
    ListRow(
        UltronProIcons.ListChecks, stringResource(R.string.calls_task_template),
        detail = if (scene == null) stringResource(if (templates.isEmpty()) R.string.calls_task_template_new else R.string.calls_task_template_pick) else null,
        onClick = { if (templates.isEmpty()) onManage() else picking = true }.takeIf { enabled },
        modifier = Modifier.testTag("call-task-template"),
    ) {
        if (scene != null) StatusPill(sceneLabel(scene), PillTone.Accent)
        RowChevron()
    }
    if (picking) {
        val noneLabel = stringResource(R.string.calls_task_template_clear_scene)
        val manageLabel = stringResource(R.string.calls_task_template_manage)
        val sceneNames = PhoneCallScene.entries.associateWith { stringResource(CallScenes.label(it)) }
        ActionSheet(
            stringResource(R.string.calls_task_template_sheet),
            buildList {
                templates.forEach { t ->
                    val parts = listOfNotNull(t.name, t.sceneKind?.let(sceneNames::getValue), templateNumberLabel(t).ifEmpty { null })
                    add(SheetAction(parts.joinToString(" · ")) { pick(t) })
                }
                if (scene != null) add(SheetAction(noneLabel, searchable = false) { draft.scene = "" })
                add(SheetAction(manageLabel, UltronProIcons.Gear, searchable = false) { onManage() })
            },
            searchHint = stringResource(R.string.calls_task_template_search),
            onDismiss = { picking = false },
        )
    }
    replacing?.let { t ->
        TemplateReplaceDialog(t, draft, onConfirm = { withNumber -> draft.useTemplate(t, withNumber); replacing = null },
            onDismiss = { replacing = null })
    }
}

/** Before applying, please ask: There are other tasks already written in the draft, or the number saved in the template is different from the number already filled in (there is an extra check "Replace the number with...", which is checked by default). */
@Composable
private fun TemplateReplaceDialog(t: CallTemplate, draft: CallTaskDraft, onConfirm: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val askNumber = draft.templateNumberConflict(t)
    var withNumber by remember(t.id) { mutableStateOf(true) }
    UltronProDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("call-template-replace-dialog"),
        title = { Text(stringResource(R.string.calls_task_template_replace_title, t.name)) },
        text = {
            Column {
                if (draft.wouldReplaceTask(t)) Text(stringResource(R.string.calls_task_template_replace_body))
                if (askNumber) Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp)
                        .toggleable(withNumber, role = Role.Checkbox) { withNumber = it }
                        .testTag("call-template-replace-number"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(withNumber, onCheckedChange = null)
                    Text(stringResource(R.string.calls_task_template_replace_number, templateNumberLabel(t)), Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton({ onConfirm(if (askNumber) withNumber else draft.number.isBlank()) }, Modifier.testTag("call-template-replace")) {
                Text(stringResource(R.string.calls_task_template_use))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// --------------------------------------------------------------------- Management page

@Composable
internal fun CallTemplatesScreen(store: CallTemplateStore, onBack: () -> Unit) {
    val templates by store.items.collectAsState()
    val loadFailed by store.loadFailed.collectAsState()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<CallTemplate?>(null) }
    var saving by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    val failedLabel = stringResource(R.string.call_templates_save_failed)
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    BackHandler { if (draft != null) { if (!saving) draft = null } else onBack() }

    fun run(action: () -> Unit) {
        saving = true
        editorError = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(action).isSuccess }
            saving = false
            if (ok) draft = null else editorError = failedLabel
        }
    }

    PageScaffold(stringResource(R.string.call_templates_title), onBack, Modifier.testTag("call-templates").imePadding()) {
        PageIntro(stringResource(R.string.call_templates_intro))
        if (loadFailed) NoticeBanner(stringResource(R.string.call_templates_load_failed), Modifier.padding(bottom = 12.dp))
        UltronProButton(stringResource(R.string.call_templates_add), { editorError = null; draft = CallTemplate("", "", "") },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-template-add"),
            enabled = !loadFailed && templates.size < CallTemplateStore.MAX_TEMPLATES)
        if (templates.isNotEmpty()) GroupCard(Modifier.testTag("call-template-list")) {
            templates.forEachIndexed { i, t ->
                key(t.id) {
                    ListRow(null, t.name, t.task.replace('\n', ' '), first = i == 0, titleMaxLines = 1,
                        detail = t.sceneKind?.let { sceneLabel(it) },
                        onClick = { editorError = null; draft = t }, modifier = Modifier.testTag("call-template-${t.id}")) { RowChevron() }
                }
            }
        }
    }

    draft?.let { row ->
        TemplateEditor(row, saving, editorError, onChange = { editorError = null }, onDismiss = { if (!saving) draft = null },
            onSave = { edited -> run { store.save(edited) } },
            onDelete = if (row.id.isBlank()) null else ({ run { store.remove(row.id) } }))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateEditor(
    row: CallTemplate, saving: Boolean, saveError: String?, onChange: () -> Unit,
    onDismiss: () -> Unit, onSave: (CallTemplate) -> Unit, onDelete: (() -> Unit)?,
) {
    val c = UltronProTheme.colors
    var name by remember(row) { mutableStateOf(row.name) }
    var task by remember(row) { mutableStateOf(row.task) }
    var scene by remember(row) { mutableStateOf(row.sceneKind) }
    var number by remember(row) { mutableStateOf(row.number) }
    var contact by remember(row) { mutableStateOf(row.contact) }
    var contactNumber by remember(row) { mutableStateOf(row.number) }
    var numberProblem by remember(row) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(row) { mutableStateOf(false) }
    val noPicker = stringResource(R.string.calls_pick_contact_none)
    val unusable = stringResource(R.string.calls_pick_contact_unusable)
    val pickContact = rememberPhoneContactPicker { picked ->
        when {
            picked == null -> numberProblem = noPicker
            picked.number == null -> numberProblem = unusable.format(picked.raw)
            else -> { number = picked.number; contact = picked.name; contactNumber = picked.number; numberProblem = null; onChange() }
        }
    }
    val numberBad = number.isNotBlank() && com.wangzan101.ultronpro.calls.CallPolicy.outgoingNumber(number) == null
    val taskTooLong = task.trim().length > CallTemplateStore.MAX_TASK_CHARS
    UltronProDialog(onDismissRequest = onDismiss, Modifier.imePadding().testTag("call-template-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(stringResource(if (row.id.isBlank()) R.string.call_templates_add else R.string.call_templates_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                UltronProTextField(name, { name = it.take(CallTemplateStore.MAX_NAME_CHARS); onChange() }, Modifier.testTag("call-template-name"),
                    enabled = !saving, label = { Text(stringResource(R.string.call_templates_name)) }, singleLine = true)
                UltronProTextField(task, { task = it; onChange() }, Modifier.testTag("call-template-task"),
                    enabled = !saving, label = { Text(stringResource(R.string.call_templates_task)) },
                    supportingText = { Text("${task.trim().length} / ${CallTemplateStore.MAX_TASK_CHARS}") },
                    isError = taskTooLong, minLines = 3, maxLines = 7)
                Text(stringResource(R.string.call_templates_scene), style = UltronProType.Label, color = c.ink2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf<PhoneCallScene?>(null) + PhoneCallScene.entries).forEach { s ->
                        SelectChip(sceneLabel(s), scene == s, { scene = s; onChange() },
                            Modifier.testTag("call-template-scene-${s?.id ?: "none"}"), small = true, enabled = !saving)
                    }
                }
                if (scene != null) Text(stringResource(R.string.call_templates_scene_note), style = UltronProType.Hint, color = c.ink3)
                UltronProTextField(number, { number = it.take(40); numberProblem = null; onChange() }, Modifier.testTag("call-template-number"),
                    enabled = !saving, label = { Text(stringResource(R.string.call_templates_number)) }, singleLine = true,
                    isError = numberBad || numberProblem != null,
                    supportingText = {
                        val shownContact = contact.takeIf { it.isNotBlank() && number == contactNumber }
                        when {
                            numberProblem != null -> Text(numberProblem!!)
                            numberBad -> Text(stringResource(R.string.calls_task_number_hint))
                            shownContact != null -> Text(shownContact)
                        }
                    },
                    trailingIcon = {
                        IconButton(pickContact, enabled = !saving, modifier = Modifier.testTag("call-template-pick-contact")) {
                            Icon(UltronProIcons.Person, stringResource(R.string.calls_pick_contact), tint = c.ink3)
                        }
                    })
                saveError?.let { Text(it, style = UltronProType.Hint, color = c.bad) }
                if (onDelete != null) TextButton({ confirmDelete = true }, Modifier.testTag("call-template-delete"), enabled = !saving) {
                    Text(stringResource(R.string.call_templates_delete), color = c.bad)
                }
            }
        },
        confirmButton = {
            TextButton({
                onSave(row.copy(name = name, task = task, scene = scene?.id.orEmpty(), number = number,
                    contact = contact.takeIf { number == contactNumber }.orEmpty()))
            }, Modifier.testTag("call-template-save"),
                enabled = !saving && name.isNotBlank() && task.isNotBlank() && !taskTooLong && !numberBad) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onDismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) } })

    if (confirmDelete && onDelete != null) {
        UltronProDialog(onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.call_templates_delete_confirm, row.name)) },
            confirmButton = {
                TextButton({ confirmDelete = false; onDelete() }, Modifier.testTag("call-template-delete-confirm")) {
                    Text(stringResource(R.string.call_templates_delete), color = c.bad)
                }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } })
    }
}
