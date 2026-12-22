package com.wangzan101.ultronpro.settings.ui.models

import androidx.compose.foundation.layout.Arrangement
import com.wangzan101.ultronpro.ui.components.pressScale
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.Vendor
import com.wangzan101.ultronpro.settings.Vendors
import com.wangzan101.ultronpro.settings.WebSearchConfig
import com.wangzan101.ultronpro.settings.canGenerateImages
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PillTone
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.SearchField
import com.wangzan101.ultronpro.ui.components.SelectChip
import com.wangzan101.ultronpro.ui.components.StatusPill
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.model.SttSelectionController
import com.wangzan101.ultronpro.voice.model.VoiceAccount
import com.wangzan101.ultronpro.voice.model.VoiceCatalogSnapshot
import com.wangzan101.ultronpro.voice.model.VoiceVendors
import kotlinx.coroutines.flow.MutableStateFlow

private val VOICE = setOf(Ability.Listen, Ability.Speak, Ability.Realtime)

@Composable
internal fun abilityName(a: Ability): String = stringResource(
    when (a) {
        Ability.Chat -> R.string.vendor_ability_chat
        Ability.Image -> R.string.vendor_ability_image
        Ability.Video -> R.string.vendor_ability_video
        Ability.Listen -> R.string.vendor_ability_listen
        Ability.Speak -> R.string.vendor_ability_speak
        Ability.Realtime -> R.string.vendor_ability_realtime
        Ability.Search -> R.string.vendor_ability_search
    },
)

/** "To be used to talk to, to come out, to listen to, to say." */
@Composable
internal fun abilityLine(list: List<Ability>): String =
    stringResource(R.string.vendor_can, list.map { abilityName(it) }.joinToString(" · "))

/** The things that the Key of the added chat service provider can be used for: those with the same Key for table and chat; if you can’t identify which company it is, it will only be counted as chat (if you can draw a picture, it will be counted separately). */
internal fun Provider.keyAbilities(): List<Ability> = Vendors.of(this)?.let { v -> v.abilities.filter(v::sharesKey) }
    ?: listOfNotNull(Ability.Chat, Ability.Image.takeIf { canGenerateImages() })

/**
 * From other pages (photos, video pages, "more service providers" who can do this), the server catalogue of the model page is requested to be opened and sifted as well.
 * Remove this item when the model page appears.
 */
object VendorDirectoryRequest {
    /** If [vendor] is not empty, directly open the Key form for this vendor, otherwise open the directory and filter by [ability]. */
    data class Ask(val ability: Ability, val vendor: String? = null)

    val pending = MutableStateFlow<Ask?>(null)
}

/**
 * Under a certain use page, "can do it, not answer it": the table is for [ability], the unadded number of homes, and the number of people who have ordered to fill in Key.
 */
@Composable
internal fun UnconnectedVendors(
    ability: Ability, providers: List<Provider>, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
    /** Several companies that do not rely on chat service providers (Keling, which only does video): Can you accept it on this page? Have you already received it? */
    ownKeyPage: (Vendor) -> Boolean = { false }, added: (Vendor) -> Boolean = { false },
) {
    val missing = Vendors.offering(ability).filter { v ->
        (v.presets.isNotEmpty() || ownKeyPage(v)) && providers.none { Vendors.of(it) == v } && !added(v)
    }
    GroupLabel(stringResource(R.string.vendor_unconnected))
    GroupCard {
        missing.forEachIndexed { i, v ->
            ListRow(null, v.name, abilityLine(v.abilities), first = i == 0,
                onClick = { onAsk(VendorDirectoryRequest.Ask(ability, v.id)) }, modifier = Modifier.testTag("unconnected-${v.id}")) { RowChevron() }
        }
    }
}

/** Already connected service providers: chat service provider, separately connected voice account, search service with Key filled in. */
internal class AddedVendors(val providers: List<Provider>, val voice: VoiceCatalogSnapshot?, val search: WebSearchConfig?) {
    /** Separately connected voice account (excluding the one for this mobile phone and the one borrowing the key from the chat service provider). */
    val voiceServices = voice?.services.orEmpty().filter {
        it.account is VoiceAccount.VoiceOwned && it.id != SttSelectionController.SYSTEM_STT_SERVICE.id
    }

    /** The completed search service (the chat row can already be represented and is no longer in a separate column). */
    val searches = search?.entries.orEmpty().filter { (p, e) ->
        (e.apiKey.isNotBlank() || (p.needsEndpoint && e.endpoint.isNotBlank())) &&
            Vendors.bySearch(p).let { v -> v == null || providers.none { Vendors.of(it) == v } }
    }.keys.toList()

    fun has(v: Vendor): Boolean = providers.any { Vendors.of(it) == v } ||
        voiceServices.any { s -> VoiceVendors.forService(s.id)?.id == v.voice && v.voice != null } ||
        (v.search != null && searches.contains(v.search))
}

/**
 * The service provider page: it lists all the providers that are connected, and each family writes about what this Key can do and what it works for
 * The list of "Additional Service Providers" is distributed directly below, without any further pages.
 * The built-in listening and speaking functions of this phone are listed at the top; chat service providers, separately connected voice accounts, and keyed search services are listed next.
 */
@Composable
internal fun VendorProvidersSection(
    ui: ModelSetupUi, actions: ModelSetupActions, added: AddedVendors,
    directory: VendorDirectoryActions, initialFilter: VendorFilter = VendorFilter.All,
) {
    GroupCard {
        // There's no chat service provider: first, why do you answer?
        if (ui.providers.isEmpty()) {
            ListRow(null, stringResource(R.string.vendor_empty), ModelSetupCopy.LEAD, first = true, modifier = Modifier.testTag("vendor-empty"))
        } else ListRow(UltronProIcons.Phone, stringResource(R.string.vendor_device), abilityLine(listOf(Ability.Listen, Ability.Speak)),
            first = true, onClick = actions.openVoiceCatalog, modifier = Modifier.testTag("vendor-row-device")) {
            if (actions.openVoiceCatalog != null) RowChevron()
        }
        ui.providers.forEach { p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui)
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, abilityLine(p.keyAbilities()) + "\n" + line, first = false, warning = warning) { actions.openProvider(p.id) }
        }
        added.voiceServices.forEach { s ->
            val vendor = VoiceVendors.forService(s.id)?.let { Vendors.byVoice(it.id) }
            val abilities = vendor?.abilities?.filter { it in VOICE } ?: listOf(Ability.Listen, Ability.Speak)
            ListRow(UltronProIcons.Sound, s.name, abilityLine(abilities), onClick = actions.openVoiceCatalog,
                modifier = Modifier.testTag("vendor-row-voice-${s.id}")) { RowChevron() }
        }
        added.searches.forEach { p ->
            ListRow(UltronProIcons.Search, Vendors.bySearch(p)?.name ?: p.wire, abilityLine(listOf(Ability.Search)),
                onClick = actions.openWebSearch, modifier = Modifier.testTag("vendor-row-search-${p.wire}")) { RowChevron() }
        }
    }
    ProbeNote(ui, actions)
    GroupLabel(ModelsCopy.ADD_PROVIDER)
    VendorDirectoryContent(added, initialFilter, directory)
    com.wangzan101.ultronpro.ui.components.FooterNote(ModelsCopy.KEY_NOTE)
}

/** Directory filtering: all, chat, picture, video, voice (listening and listening in real time), search. */
enum class VendorFilter(val abilities: Set<Ability>) {
    All(Ability.entries.toSet()), Chat(setOf(Ability.Chat)), Image(setOf(Ability.Image)), Video(setOf(Ability.Video)),
    Voice(VOICE), Search(setOf(Ability.Search));

    companion object {
        fun of(a: Ability?): VendorFilter = when (a) {
            null -> All
            Ability.Chat -> Chat
            Ability.Image -> Image
            Ability.Video -> Video
            Ability.Search -> Search
            else -> Voice
        }
    }
}

@Composable
internal fun filterName(f: VendorFilter): String = when (f) {
    VendorFilter.All -> stringResource(R.string.vendor_filter_all)
    VendorFilter.Voice -> stringResource(R.string.vendor_filter_voice)
    VendorFilter.Chat -> abilityName(Ability.Chat)
    VendorFilter.Image -> abilityName(Ability.Image)
    VendorFilter.Video -> abilityName(Ability.Video)
    VendorFilter.Search -> abilityName(Ability.Search)
}

/** Where to go after clicking on a store in the directory: if there is a chat preset, go to fill in the Key form, if there is only voice, go to the voice account, and if there is only search, go to the web search. */
class VendorDirectoryActions(
    val pick: (Vendor) -> Unit,
    val signIn: () -> Unit,
    val local: () -> Unit,
    val custom: () -> Unit,
)

/**
 * The list of "Add service providers": search by name and screen below; each family writes what it can do and has already taken the "taken".
 *Account login, local model, and custom interface are small buttons in the row below to filter, and only those that are useful for this filtering ability are listed:
 * There are three types of chat, and there is only a custom interface for picture output (OpenAI compatible relay can also output pictures), but there is no video, voice, or search.
 * When searching, this line closes and if you cannot find it, give a line "Custom interface".
 */
@Composable
internal fun VendorDirectoryContent(added: AddedVendors, initial: VendorFilter, actions: VendorDirectoryActions) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(initial) }
    // Bring in filtering from other pages (such as picture page → picture): even when the directory is already open, switch to this filtering
    androidx.compose.runtime.LaunchedEffect(initial) {
        filter = initial
        query = ""
    }
    SearchField(query, { query = it }, stringResource(R.string.vendor_search_hint), Modifier.padding(top = 4.dp, bottom = 10.dp),
        onClear = { query = "" })
    // Scratch line line and slide when you can't get it out
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VendorFilter.entries.forEach { f ->
            SelectChip(filterName(f), filter == f, { filter = f }, Modifier.testTag("vendor-filter-${f.name}"))
        }
    }
    val q = query.trim()
    val ways = OtherWay.entries.filter { w -> w.abilities.any { it in filter.abilities } }
    if (q.isEmpty() && ways.isNotEmpty()) OtherWaysRow(ways, actions, Modifier.padding(bottom = 14.dp))
    val shown = Vendors.all.filter { v ->
        v.abilities.any { it in filter.abilities } && (q.isEmpty() || v.name.contains(q, ignoreCase = true) ||
            v.presets.any { it.contains(q, ignoreCase = true) })
    }
    if (shown.isEmpty()) {
        com.wangzan101.ultronpro.ui.components.FooterNote(stringResource(R.string.vendor_none))
        if (OtherWay.Custom in ways) GroupCard(Modifier.padding(top = 12.dp)) {
            ListRow(UltronProIcons.Link, stringResource(R.string.vendor_custom), stringResource(R.string.vendor_custom_sub), first = true,
                onClick = actions.custom, modifier = Modifier.testTag("vendor-custom")) { RowChevron() }
        }
    } else {
        GroupCard {
            shown.forEachIndexed { i, v ->
                val separate = v.abilities.filter { it in v.separate }
                val sub = abilityLine(v.abilities) + if (separate.isNotEmpty()) {
                    "\n" + stringResource(R.string.vendor_separate, separate.map { abilityName(it) }.joinToString(" · "))
                } else ""
                ListRow(null, v.name, sub, first = i == 0, onClick = { actions.pick(v) },
                    modifier = Modifier.testTag("vendor-${v.id}")) {
                    if (added.has(v)) StatusPill(stringResource(R.string.vendor_added), PillTone.Neutral)
                    RowChevron()
                }
            }
        }
    }
}

/** Three connection methods other than service providers in the directory; [abilities] are things that can be used to do after connection, and determine which filter it will appear under. */
private enum class OtherWay(val abilities: Set<Ability>) {
    SignIn(setOf(Ability.Chat)), Local(setOf(Ability.Chat)), Custom(setOf(Ability.Chat, Ability.Image))
}

/** Small buttons with three spaces in a row: icon plus name; when there are less than three, they are also arranged one-third wide and do not fill up a row. */
@Composable
private fun OtherWaysRow(ways: List<OtherWay>, actions: VendorDirectoryActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ways.forEach { w ->
            when (w) {
                OtherWay.SignIn -> WayButton(UltronProIcons.Person, stringResource(R.string.vendor_signin), actions.signIn, "vendor-signin")
                OtherWay.Local -> WayButton(UltronProIcons.Phone, stringResource(R.string.vendor_local), actions.local, "vendor-local")
                OtherWay.Custom -> WayButton(UltronProIcons.Link, stringResource(R.string.vendor_custom), actions.custom, "vendor-custom")
            }
        }
        repeat(OtherWay.entries.size - ways.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun RowScope.WayButton(icon: ImageVector, label: String, onClick: () -> Unit, tag: String) {
    val c = UltronProTheme.colors
    Row(
        Modifier.weight(1f).height(40.dp).pressScale().clip(RoundedCornerShape(12.dp)).background(c.surface)
            .clickable(onClick = onClick).padding(horizontal = 6.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = c.ink2)
        Text(label, fontSize = 13.5.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
