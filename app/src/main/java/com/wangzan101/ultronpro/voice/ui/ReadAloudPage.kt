package com.wangzan101.ultronpro.voice.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.TtsRequest
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.media.streamable
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.VoiceSettings
import com.wangzan101.ultronpro.settings.normalizeVoiceSpeed
import com.wangzan101.ultronpro.settings.ui.models.MediaAddProvider
import com.wangzan101.ultronpro.settings.ui.models.MediaTest
import com.wangzan101.ultronpro.settings.ui.models.MediaTryPill
import com.wangzan101.ultronpro.settings.ui.models.ModelIdStyle
import com.wangzan101.ultronpro.settings.ui.models.Page
import com.wangzan101.ultronpro.settings.ui.models.VendorDirectoryRequest
import com.wangzan101.ultronpro.settings.ui.models.VendorFilter
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import com.wangzan101.ultronpro.ui.components.PageIntro
import com.wangzan101.ultronpro.ui.components.RadioRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.voice.VoicePlayback
import com.wangzan101.ultronpro.voice.VoicePlayer
import com.wangzan101.ultronpro.voice.model.TtsProtocol
import com.wangzan101.ultronpro.voice.model.VoiceCapability
import com.wangzan101.ultronpro.voice.model.VoiceModel
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import com.wangzan101.ultronpro.voice.model.VoiceVoices
import com.wangzan101.ultronpro.voice.model.settingsProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Settings › Models › Read Answers (after voice directory migration): The same as the voice input, picture, and video model pages.
 * "No" at the top (the read button does not appear in the conversation, that is, the main switch of [VoiceSettings] is turned off); the "this phone" group is system speech synthesis;
 * Received a group of models that can be read aloud from the service provider; "Listen" to the right of the selected line, the result is written on the button, and the reason for failure is written below the line.
 * The engine (only system voice), timbre, and speaking speed are hung under the selected line; then "Add Service Provider" and finally "When to Read".
 * When an error occurs, switch to (backup chain) in Model › Advanced Settings › Backup Model; streaming, audio storage, and word count are no longer settings.
 */
@Composable
internal fun ReadAloudPage(
    voiceModels: VoiceModelEnvironment,
    settings: VoiceSettings,
    store: ProviderStore,
    onBack: () -> Unit,
    onAsk: (VendorDirectoryRequest.Ask) -> Unit,
) {
    val context = LocalContext.current
    val voiceVm = rememberVoiceCatalogViewModel(voiceModels)
    val providers by store.providers.collectAsState()
    val state by settings.state.collectAsState()
    val catalog by voiceModels.catalog.state.collectAsState()
    val selection = catalog.selections.tts
    val off = !state.enabled
    val selectedModel = selection?.let { ref -> catalog.models.firstOrNull { it.tts != null && it.serviceId == ref.serviceId && it.id == ref.modelId } }

    // Audition in the tone panel: only one piece is played at the same time, and it will stop when the panel is turned off, the model is changed, and the page is left.
    val player = remember { VoicePlayer(context) }
    val playback by player.state.collectAsState()
    var auditioningVoice by remember { mutableStateOf<String?>(null) }
    var auditionStarted by remember { mutableStateOf(false) }
    var auditionJob by remember { mutableStateOf<Job?>(null) }
    fun stopAudition() {
        auditionJob?.cancel()
        auditionJob = null
        auditioningVoice = null
        auditionStarted = false
        player.stop()
    }
    LaunchedEffect(playback) {
        if (auditioningVoice != null) {
            if (playback is VoicePlayback.Loading || playback is VoicePlayback.Playing) {
                auditionStarted = true
            } else if (auditionStarted && (playback is VoicePlayback.Idle || playback is VoicePlayback.Error)) {
                auditioningVoice = null
                auditionStarted = false
            }
        }
    }
    DisposableEffect(player, selection) { onDispose { stopAudition(); voiceVm.stopAllProbes() } }
    val previewScope = key(selection) { rememberCoroutineScope() }
    fun audition(voice: String, locale: Locale? = null) {
        if (auditioningVoice == voice) return stopAudition()
        val ref = selection ?: return
        val protocol = selectedModel?.tts?.protocol?.settingsProtocol() ?: return
        val model = try {
            voiceModels.tts.createTts(context, ref, settings.capabilities(protocol))
        } catch (_: VoiceModelError) {
            return
        }
        auditionJob?.cancel()
        voiceVm.stopAllProbes()
        auditioningVoice = voice
        auditionStarted = false
        val request = TtsRequest(voiceSample(context, locale), voice, state.speed, "wav")
        auditionJob = previewScope.launch {
            try {
                player.play(model, request, streaming = streamable(state.speed))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (auditioningVoice == voice) {
                    auditioningVoice = null
                    auditionStarted = false
                }
            }
        }
    }

    Page(tr(R.string.voice_hub_tts), onBack) {
        // The reading model that has been deactivated by the service provider has been removed from the directory, and the reading model returns to the system voice: prompt once, click to clear
        if (catalog.shutDownNotice.isNotEmpty()) {
            GroupCard(Modifier.testTag("voice-tts-shut-down")) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    Text(
                        tr(R.string.voice_tts_shut_down, catalog.shutDownNotice.joinToString(", ")),
                        style = UltronProType.Caption, color = UltronProTheme.colors.ink2,
                    )
                    TextButton(onClick = { voiceModels.catalog.clearShutDownNotice() }) { Text(tr(R.string.ok_got_it)) }
                }
            }
        }
        PageIntro(tr(R.string.read_aloud_hint))
        GroupCard {
            RadioRow(
                tr(R.string.models_off), selected = off, first = true,
                onClick = { stopAudition(); voiceVm.stopAllProbes(); settings.setEnabled(false) },
                subtitle = tr(R.string.read_aloud_off_note), modifier = Modifier.testTag("read-aloud-off"),
            )
        }

        val all = voiceOptions(VoiceCapability.TTS, catalog, providers)
        val pick: (VoiceOption) -> Unit = { option ->
            stopAudition()
            selectReadAloud(voiceModels, settings, voiceVm.ensureInCatalog(option))
            settings.setEnabled(true)
        }
        @Composable
        fun option(option: VoiceOption, title: String, subtitle: String, first: Boolean, mono: Boolean) {
            val selected = !off && option.ref == selection
            TtsRow(
                title, subtitle, selected, first, mono, option, voiceVm,
                onPick = { pick(option) },
                onTest = {
                    stopAudition()
                    voiceVm.tryChoice(
                        option, tr(R.string.voice_try_sample),
                        TtsRequest(voiceSample(context), state.voice.ifBlank { null }, state.speed),
                    )
                },
            )
            if (selected && selectedModel != null) {
                // Several lines following the selected model: indent to align with the name
                Column(Modifier.padding(start = 34.dp)) {
                    VoiceRows(
                        selectedModel, voiceModels, settings,
                        onChanged = { stopAudition(); voiceVm.stopProbe(option.ref) },
                        onAudition = ::audition, auditioningVoice = auditioningVoice, onVoicesClosed = { stopAudition() },
                    )
                }
            }
        }

        all.firstOrNull { it.source == VoiceSource.Device }?.let { system ->
            GroupLabel(tr(R.string.voice_this_phone))
            GroupCard {
                option(
                    system, tr(R.string.voice_system_tts),
                    listOf(tr(R.string.voice_trait_offline), tr(R.string.voice_trait_free)).joinToString(" · "),
                    first = true, mono = false,
                )
            }
        }
        all.filter { it.source is VoiceSource.ChatAccount || it.source is VoiceSource.Service }
            .groupBy { (it.source as? VoiceSource.ChatAccount)?.name ?: (it.source as VoiceSource.Service).name }
            .forEach { (name, options) ->
                GroupLabel(name)
                GroupCard {
                    options.forEachIndexed { i, o ->
                        val note = (o.traits.mapNotNull { traitText(it) } + tr(R.string.voice_trait_paid)).joinToString(" · ")
                        option(o, voiceModelDisplayName(o.model), note, first = i == 0, mono = true)
                    }
                }
            }
        MediaAddProvider(Ability.Speak, VendorFilter.Voice, providers, noneConnected = false, onAsk = onAsk)

        if (!off) {
            GroupLabel(tr(R.string.read_aloud_when))
            GroupCard {
                ListRow(
                    null, tr(R.string.voice_auto_read), first = true,
                    trailing = { UltronProSwitch(state.autoRead, settings::setAutoRead) },
                )
                ListRow(
                    null, tr(R.string.voice_speak_tool), subtitle = tr(R.string.voice_speak_tool_note),
                    trailing = { UltronProSwitch(state.speakTool, settings::setSpeakTool) },
                )
            }
        }
    }
}

/** Those words in the subtitle of the service provider model: Start reading immediately / Read after the entire paragraph is generated (charges will be charged based on usage). */
@Composable
private fun traitText(trait: VoiceTrait): String? = when (trait) {
    VoiceTrait.StreamingRead -> tr(R.string.voice_trait_streaming_read)
    VoiceTrait.WholeRead -> tr(R.string.voice_trait_whole_read)
    else -> null
}

/** One line of reading models that can be selected: name, how to pronounce it (subtitle), "listen" on the right when selected, and the reasons for failure are written below. */
@Composable
private fun TtsRow(
    title: String, subtitle: String, selected: Boolean, first: Boolean, mono: Boolean,
    option: VoiceOption, viewModel: VoiceCatalogViewModel, onPick: () -> Unit, onTest: () -> Unit,
) {
    val probes by viewModel.probes.collectAsState()
    val fp = option.takeIf { it.offer == null }?.let { viewModel.probeFingerprint(it.ref) }
    val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
    RadioRow(
        title, selected = selected, onClick = onPick, subtitle = subtitle, first = first,
        titleStyle = if (mono) ModelIdStyle else UltronProType.Body,
        modifier = Modifier.testTag("voice-choice-${option.ref.serviceId}-${option.ref.modelId}"),
        below = if (selected && probe is VoiceProbeUi.Failed) {
            { Text(voiceErrorText(probe.error), Modifier.padding(top = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = UltronProTheme.colors.bad) }
        } else null,
    ) {
        if (selected) {
            val test = when (probe) {
                VoiceProbeUi.Idle -> MediaTest.Idle
                VoiceProbeUi.Verified -> MediaTest.Ok
                is VoiceProbeUi.Failed -> MediaTest.Failed("")
                else -> MediaTest.Running
            }
            MediaTryPill(
                test, tr(R.string.voice_try_tts), tr(R.string.voice_try_reading),
                onTest = { if (probe.isActive) viewModel.stopProbe(option.ref) else onTest() },
                stoppable = true, tag = "read-aloud-try",
            )
        }
    }
}

/** Select the lines below the model: the system voice is the engine, timbre, and speaking speed; the service provider model is the timbre and speaking speed. */
@Composable
private fun VoiceRows(
    model: VoiceModel, voiceModels: VoiceModelEnvironment, settings: VoiceSettings,
    onChanged: () -> Unit, onAudition: (String, Locale?) -> Unit, auditioningVoice: String?, onVoicesClosed: () -> Unit,
) {
    val state by settings.state.collectAsState()
    if (model.tts?.protocol == TtsProtocol.AndroidSystem) {
        SystemTtsRows(
            voiceModels, settings, onChanged = onChanged,
            onAudition = { onAudition(it.name, it.locale) }, auditioningVoice = auditioningVoice,
            onVoicesClosed = onVoicesClosed, first = false,
        )
    } else {
        var voicesOpen by remember { mutableStateOf(false) }
        ListRow(null, tr(R.string.voice_voice), onClick = { voicesOpen = true }, modifier = Modifier.testTag("tts-voice")) {
            RowValue(state.voice.ifBlank { tr(R.string.voice_voice_default) }.let { VoiceVoices.label(model, it) })
            RowChevron()
        }
        if (voicesOpen) {
            VoicePickerSheet(
                VoiceVoices.withCurrent(VoiceVoices.tts(model), state.voice),
                onPick = { settings.setVoice(it); onChanged() },
                onDismiss = { voicesOpen = false; onVoicesClosed() },
                model = model,
                onAudition = { onAudition(it, null) },
                auditioningVoice = auditioningVoice,
            )
        }
    }
    NumericSettingRow(
        label = tr(R.string.voice_speed),
        value = state.speed.toString(),
        placeholder = "1.0",
        keyboard = KeyboardType.Decimal,
        parseValid = { it.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f } != null },
        onSave = { raw ->
            raw.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f }?.let { v ->
                settings.setSpeed(normalizeVoiceSpeed(v))
                onChanged()
            }
        },
    )
}
