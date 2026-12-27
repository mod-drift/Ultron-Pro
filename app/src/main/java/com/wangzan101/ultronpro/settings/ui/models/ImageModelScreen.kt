package com.wangzan101.ultronpro.settings.ui.models

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ImageAspect
import com.wangzan101.ultronpro.core.model.ImageRequest
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.ImageChoice
import com.wangzan101.ultronpro.settings.ImageModelSettings
import com.wangzan101.ultronpro.settings.ImageProtocol
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.canGenerateImages
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.Vendors
import com.wangzan101.ultronpro.ui.components.SelectChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.wangzan101.ultronpro.settings.imageModel
import com.wangzan101.ultronpro.settings.imageProtocol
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
 * Settings › Models › Image Models: For providers that can produce images, one group per company, and models are directly selected; Select the line to the right as "Trial Drawing."
 * Previously, image services added separately on this page were still grouped together, allowing selection and deletion, but no new additions (the transfer station is connected in the "Custom Interfaces" section of the directory).
 * When a company that can produce images hasn't taken any contracts, list the few companies that can do it but haven't taken on it yet; At the bottom, it always says "Add service provider."
 * Not in [com.wangzan101.ultronpro.core.model.ModelRole]: The image model does not participate in conversations, tool calls, or context.
 */
@Composable
fun ImageModelScreen(store: ProviderStore, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit = {}) {
    val context = LocalContext.current
    val settings = remember { ImageModelSettings.get(context) }
    val state by settings.state.collectAsState()
    val providers by store.providers.collectAsState()
    val scope = rememberCoroutineScope()
    val c = UltronProTheme.colors
    val trials = remember(scope) { MediaTrials<ImageChoice>(scope) }
    val tests by trials.states.collectAsState()
    val eligible = providers.filter(Provider::canGenerateImages)
    val choice = state.choice?.takeIf { selected ->
        eligible.any { it.id == selected.providerId } || state.services.any { it.id == selected.providerId }
    }
    val groups = eligible.map { p ->
        val offered = Vendors.of(p)?.imageFor(p)?.models.orEmpty()
        MediaGroup(p.id, ModelsCopy.providerName(p), offered, offered.firstOrNull() ?: "gpt-image-1")
    } + state.services.map { s ->
        MediaGroup(s.id, s.name, emptyList(), "gpt-image-1", onDelete = { settings.removeService(s.id) })
    }

    Page(tr(R.string.role_image), onBack) {
        Text(tr(R.string.image_hint), Modifier.padding(top = 4.dp, bottom = 12.dp), fontSize = 14.5.sp, lineHeight = 22.sp, color = c.ink2)
        GroupCard {
            RadioRow(
                tr(R.string.image_none), selected = choice == null, first = true, subtitle = tr(R.string.image_none_sub),
                onClick = { settings.setChoice(null) },
                modifier = Modifier.testTag("image-none"),
            )
        }
        MediaModelGroups(
            groups, choice?.providerId, choice?.model,
            onPick = { g, m ->
                val protocol = eligible.firstOrNull { it.id == g.id }?.imageProtocol() ?: settings.service(g.id)?.protocol ?: return@MediaModelGroups
                settings.setChoice(ImageChoice(g.id, m, protocol))
            },
            test = choice?.let { tests[it] } ?: MediaTest.Idle,
            onTest = {
                val selected = choice?.takeIf { it == settings.state.value.choice } ?: return@MediaModelGroups
                val caps = settings.capabilities() ?: return@MediaModelGroups
                val port = store.imageModel(selected, caps, settings) ?: return@MediaModelGroups
                trials.start(selected) {
                    try {
                        val response = port.generate(ImageRequest("A small red apple on a white table", ImageAspect.Square, 1))
                        if (response.images.isEmpty()) MediaTest.Failed(tr(R.string.image_test_failed, "no image")) else MediaTest.Ok
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MediaTest.Failed(tr(R.string.image_test_failed, e.message ?: e.javaClass.simpleName))
                    }
                }
            },
            copy = MediaTryCopy(tr(R.string.image_try), tr(R.string.image_trying), tr(R.string.image_service_delete)),
        )
        MediaAddProvider(Ability.Image, VendorFilter.Image, providers, noneConnected = groups.isEmpty(), onAsk = onAsk)
    }
}
