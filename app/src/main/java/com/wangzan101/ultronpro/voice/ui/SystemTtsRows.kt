package com.wangzan101.ultronpro.voice.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.VoiceSettings
import com.wangzan101.ultronpro.ui.components.ActionSheet
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.SheetAction
import com.wangzan101.ultronpro.ui.components.SheetTrailing
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.voice.SystemTtsDiscovery
import com.wangzan101.ultronpro.voice.SystemTtsEngineInfo
import com.wangzan101.ultronpro.voice.SystemTtsVoiceInfo
import com.wangzan101.ultronpro.voice.model.TtsSelectionController
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import java.util.Locale

/**
 * Change the engine used for system reading: first write the engine into the directory, and then clear the timbre back to the default (the timbre name is only valid in one engine);
 * The engine and sounds remain intact when writing fails. Re-selects the current engine's sound.
 */
internal fun chooseSystemTtsEngine(tts: TtsSelectionController, settings: VoiceSettings, engine: String): Boolean {
    val changed = try {
        tts.setSystemEngine(engine)
    } catch (e: Exception) {
        // The catalog cannot be read or written (check VoiceCatalogStore.commit) or the system reading is not registered: nothing is changed.
        return false
    }
    if (changed) settings.setVoice("")
    return changed
}

/** The text of each item in the engine panel: the engine with the same name is followed by the package name to distinguish which one it is. */
internal fun engineLabels(engines: List<SystemTtsEngineInfo>): Map<String, String> {
    val duplicated = engines.groupBy { it.label }.filterValues { it.size > 1 }.keys
    return engines.associate { it.packageName to if (it.label in duplicated) "${it.label} (${it.packageName})" else it.label }
}

/**
 * There are two lines of "Engine" and "Tone" read by the built-in system. The engine column is the speech synthesis engine registered on the mobile phone, and the tone column is the installed tone of the selected engine.
 * All are checked in the background, and only "default" is given when not found. Rows and panels only recognize the names given by the public interface, and do not treat any manufacturer's engine in any special way.
 * When [onAudition] is given, each item in the tone panel has a listening button; playback calls the caller, and when the panel is turned off, adjust [onVoicesClosed] to stop it.
 */
@Composable
internal fun SystemTtsRows(
    voiceModels: VoiceModelEnvironment,
    settings: VoiceSettings,
    onChanged: () -> Unit,
    onAudition: ((SystemTtsVoiceInfo) -> Unit)? = null,
    auditioningVoice: String? = null,
    onVoicesClosed: () -> Unit = {},
    first: Boolean = true,
) {
    val context = LocalContext.current
    val state by settings.state.collectAsState()
    val catalog by voiceModels.catalog.state.collectAsState()
    val engine = remember(catalog) { voiceModels.tts.systemEngine() }
    val engines by produceState(emptyList<SystemTtsEngineInfo>()) { value = SystemTtsDiscovery.engines(context) }
    val voices by produceState<List<SystemTtsVoiceInfo>?>(null, engine) {
        value = null
        val preferred = AppLanguage.resolved(context).speechTag?.let(Locale::forLanguageTag) ?: Locale.getDefault()
        value = SystemTtsDiscovery.voices(context, engine, preferred)
    }
    var enginesOpen by remember { mutableStateOf(false) }
    var voicesOpen by remember { mutableStateOf(false) }
    val labels = engineLabels(engines)

    ListRow(
        null, tr(R.string.voice_tts_engine), first = first, onClick = { enginesOpen = true },
        modifier = Modifier.testTag("tts-engine"),
    ) {
        RowValue(if (engine.isBlank()) tr(R.string.voice_engine_default) else labels[engine] ?: engine)
        RowChevron()
    }
    if (enginesOpen) {
        val actions = listOf(SheetAction(tr(R.string.voice_engine_default)) {
            if (chooseSystemTtsEngine(voiceModels.tts, settings, "")) onChanged()
        }) + engines.map { info ->
            SheetAction(labels[info.packageName] ?: info.label) {
                if (chooseSystemTtsEngine(voiceModels.tts, settings, info.packageName)) onChanged()
            }
        }
        ActionSheet(tr(R.string.voice_tts_engine), actions) { enginesOpen = false }
    }

    val current = voices?.firstOrNull { it.name == state.voice }
    ListRow(null, tr(R.string.voice_voice), onClick = { voicesOpen = true }, modifier = Modifier.testTag("tts-voice")) {
        RowValue(if (state.voice.isBlank()) tr(R.string.voice_voice_default) else current?.displayName ?: state.voice)
        RowChevron()
    }
    if (voicesOpen) {
        val actions = listOf(SheetAction(tr(R.string.voice_voice_default), searchable = false) {
            settings.setVoice("")
            onChanged()
        }) + voices.orEmpty().map { voice ->
            val playing = auditioningVoice == voice.name
            SheetAction(
                voice.displayName,
                trailing = onAudition?.let { play ->
                    SheetTrailing(
                        if (playing) UltronProIcons.Stop else UltronProIcons.Sound,
                        if (playing) tr(R.string.chat_audio_stop) else tr(R.string.voice_audition, voice.displayName),
                    ) { play(voice) }
                },
            ) {
                settings.setVoice(voice.name)
                onChanged()
            }
        }
        ActionSheet(tr(R.string.voice_voice), actions, searchHint = tr(R.string.search)) {
            voicesOpen = false
            onVoicesClosed()
        }
    }
}
