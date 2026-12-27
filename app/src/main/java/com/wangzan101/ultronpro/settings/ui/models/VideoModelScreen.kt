package com.wangzan101.ultronpro.settings.ui.models

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import com.wangzan101.ultronpro.ui.openInBrowser
import com.wangzan101.ultronpro.settings.Vendor
import com.wangzan101.ultronpro.settings.Vendors
import com.wangzan101.ultronpro.ui.theme.UltronProType
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ArkSeedance
import com.wangzan101.ultronpro.core.model.OpenAiVideos
import com.wangzan101.ultronpro.core.model.VideoBackend
import com.wangzan101.ultronpro.core.model.VideoBackends
import com.wangzan101.ultronpro.core.model.VideoRequest
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.VideoChoice
import com.wangzan101.ultronpro.settings.VideoProviders
import com.wangzan101.ultronpro.settings.VideoSelection
import com.wangzan101.ultronpro.settings.VideoSettings
import com.wangzan101.ultronpro.settings.videoModel
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.InputRow
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.RadioRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.CancellationException

/**
 * Settings › Models › Video Models: Looks the same as the image model page. Among the service providers that can generate videos ([[VideoProviders.compatible]), each team is assembled,
 * Select the model directly ([VideoBackend.models]), and select the right row with "Trial Generation"; Previously, video services added separately on this page were still grouped together, allowing selection and deletion.
 * Duration, aspect ratio, and clarity are set by ULTRON-PRO each time according to user preferences and are not set here. If the saved choice doesn't match the current provider, explain the reason, and you won't use it in the task.
 * Like speech transcription and sound models, it is not in [com.wangzan101.ultronpro.core.model.ModelRole].
 */
@Composable
fun VideoModelScreen(store: ProviderStore, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit = {}) {
    val context = LocalContext.current
    val settings = remember { VideoSettings.get(context) }
    // For the company that only makes videos (Keling), fill in your own Key page: click in from the directory, or click 'Can do, not yet accepted' on this page
    var keyFor by rememberSaveable { mutableStateOf<String?>(null) }
    val asked by VideoVendorRequest.pending.collectAsState()
    LaunchedEffect(asked) {
        val id = asked ?: return@LaunchedEffect
        VideoVendorRequest.pending.value = null
        // Once you've taken over this company, just look at the list and don't open the Key page
        val backends = Vendors.all.firstOrNull { it.id == id }?.video.orEmpty()
        if (settings.state.value.services.none { it.backendId in backends }) keyFor = id
    }
    val vendor = keyFor?.let { id -> Vendors.all.firstOrNull { it.id == id } }
    if (vendor != null) {
        BackHandler { keyFor = null }
        VideoVendorKeyPage(vendor, settings, onDone = { keyFor = null })
        return
    }
    VideoModelPage(store, settings, onBack, onAsk = { ask ->
        if (ask.vendor != null && Vendors.all.firstOrNull { it.id == ask.vendor }?.let(::ownVideoKeyPage) == true) keyFor = ask.vendor
        else onAsk(ask)
    })
}

@Composable
private fun VideoModelPage(store: ProviderStore, settings: VideoSettings, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit) {
    val state by settings.state.collectAsState()
    val providers by store.providers.collectAsState()
    val scope = rememberCoroutineScope()
    val c = UltronProTheme.colors
    val trials = remember(scope) { MediaTrials<VideoChoice>(scope) }
    val tests by trials.states.collectAsState()
    val compatible = VideoProviders.compatible(providers)
    val selection = VideoProviders.resolve(state.choice, providers, state.services)
    val target = when (selection) {
        is VideoSelection.Ready -> selection.target
        is VideoSelection.NoModel -> selection.target
        else -> null
    }
    val choice = state.choice
    val backends = compatible.associate { (p, b) -> p.id to b } +
        state.services.mapNotNull { s -> VideoBackends.of(s.backendId)?.let { s.id to it } }
    val groups = compatible.map { (p, b) -> MediaGroup(p.id, ModelsCopy.providerName(p), b.models, b.modelHint) } +
        state.services.map { s ->
            val b = VideoBackends.of(s.backendId)
            MediaGroup(s.id, s.name, b?.models.orEmpty(), b?.modelHint ?: "", onDelete = { settings.removeService(s.id) })
        }

    Page(tr(R.string.role_video), onBack) {
        Text(tr(R.string.video_hint), Modifier.padding(top = 4.dp, bottom = 12.dp), fontSize = 14.5.sp, lineHeight = 22.sp, color = c.ink2)
        if (selection is VideoSelection.Stale) FooterNote(tr(R.string.video_choice_stale), Modifier.padding(bottom = 8.dp))
        GroupCard {
            RadioRow(
                tr(R.string.video_none), selected = choice == null, first = true, subtitle = tr(R.string.video_none_sub),
                onClick = { settings.setChoice(null) },
                modifier = Modifier.testTag("video-none"),
            )
        }
        MediaModelGroups(
            groups, target?.id, choice?.model?.takeIf { target != null },
            onPick = { g, m ->
                val b = backends[g.id] ?: return@MediaModelGroups
                settings.setChoice(VideoChoice(g.id, m, b.id))
            },
            test = choice?.let { tests[it] } ?: MediaTest.Idle,
            onTest = {
                val current = choice?.takeIf { it == settings.state.value.choice } ?: return@MediaModelGroups
                val ready = VideoProviders.resolve(current, store.providers.value, settings.state.value.services) as? VideoSelection.Ready
                    ?: return@MediaModelGroups
                val port = store.videoModel(current, settings)
                val caps = ready.capabilities
                trials.start(current) {
                    if (port == null) return@start MediaTest.Failed(tr(R.string.video_test_failed, tr(R.string.video_test_no_key)))
                    try {
                        val out = port.generate(
                            VideoRequest(
                                "A red apple slowly rotating on a white table",
                                caps.durations.first, caps.aspects.first(),
                                caps.resolutions.minBy { r -> r.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE },
                            ),
                        )
                        if (out.url == null && out.bytes == null) MediaTest.Failed(tr(R.string.video_test_failed, "no video")) else MediaTest.Ok
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MediaTest.Failed(tr(R.string.video_test_failed, e.message ?: e.javaClass.simpleName))
                    }
                }
            },
            copy = MediaTryCopy(tr(R.string.video_try), tr(R.string.video_trying), tr(R.string.video_service_delete)),
            idleNote = tr(R.string.video_test_note),
        )
        MediaAddProvider(Ability.Video, VendorFilter.Video, providers, noneConnected = groups.isEmpty(), onAsk = onAsk, ownKeyPage = ::ownVideoKeyPage)
    }
}

/** In the directory, I clicked on a company that only makes videos: the video page opens its Key page. */
object VideoVendorRequest {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/** Only making videos, no chat interface, and connecting separately on the video page (Keling). */
internal fun ownVideoKeyPage(v: Vendor): Boolean =
    v.presets.isEmpty() && v.video.any { VideoBackends.of(it)?.defaultBaseUrl != null }

/** For a company that only makes videos, fill in the Key page: The address is the official one from this company. Enter the key and save. After saving it, select the first model and return to the video model page. */
@Composable
private fun VideoVendorKeyPage(vendor: Vendor, settings: VideoSettings, onDone: () -> Unit) {
    val c = UltronProTheme.colors
    val context = LocalContext.current
    val backend = vendor.video.firstNotNullOfOrNull { VideoBackends.of(it) } ?: return
    val url = backend.defaultBaseUrl ?: return
    var key by rememberSaveable { mutableStateOf("") }
    Page(vendor.name, onDone) {
        GroupCard(Modifier.padding(top = 8.dp)) {
            // The address is from this official company, only showing and not allowing changes
            androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(tr(R.string.models_url), style = UltronProType.Body, color = c.ink)
                Text(url, Modifier.padding(top = 4.dp), fontSize = 13.5.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = c.ink2)
            }
            InputRow("API Key", key, onChange = { key = it }, placeholder = "sk-…", secret = true, first = false, modifier = Modifier.testTag("video-vendor-key"))
        }
        vendor.keyUrl?.let { site ->
            Text(
                ModelSetupCopy.KEY_WEBSITE + " ↗",
                Modifier.padding(start = 16.dp, top = 8.dp).clickable { openInBrowser(context, site) },
                style = UltronProType.Caption, color = c.ink,
            )
        }
        FooterNote(tr(R.string.models_key_note))
        UltronProButton(
            tr(R.string.save),
            onClick = { settings.addService(vendor.name, url, key.trim(), backend.id, backend.models.first()); onDone() },
            enabled = key.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("video-vendor-save"),
        )
    }
}
