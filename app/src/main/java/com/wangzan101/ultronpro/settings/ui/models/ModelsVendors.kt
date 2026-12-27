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

/** "Can be used for: chat · Image Output · Listen · Say. */
@Composable
internal fun abilityLine(list: List<Ability>): String =
    stringResource(R.string.vendor_can, list.map { abilityName(it) }.joinToString(" · "))

/** What the added chat service provider's Key can do: the same key as the chat server; If you can't identify which company, it's just chat (if you can produce pictures, that's counted separately). */
internal fun Provider.keyAbilities(): List<Ability> = Vendors.of(this)?.let { v -> v.abilities.filter(v::sharesKey) }
    ?: listOfNotNull(Ability.Chat, Ability.Image.takeIf { canGenerateImages() })

/**
 * From other pages (image or video pages, the "More Service Providers That Can Do This") request to open the service provider directory on the model page and filter accordingly.
 * Remove this item when the model page appears.
 */
object VendorDirectoryRequest {
    /** [vendor] is not empty. If not empty, open the key form for that family directly; otherwise, open the directory and press [ability] to filter it. */
    data class Ask(val ability: Ability, val vendor: String? = null)

    val pending = MutableStateFlow<Ask?>(null)
}

/**
 * Under a specific usage page, under "Can do but not yet connected": For those that can be done [ability] but haven't been added yet, click and go directly to fill in the key.
 */
@Composable
internal fun UnconnectedVendors(
    ability: Ability, providers: List<Provider>, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
    /** A few that don't rely on chat service providers (those who only do videos are flexible): Can you connect on this page? Have you already done it? */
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

/** Already connected service providers: chat service providers, separately connected voice accounts, search services with keys. */
internal class AddedVendors(val providers: List<Provider>, val voice: VoiceCatalogSnapshot?, val search: WebSearchConfig?) {
    /** Voice accounts connected separately (excluding those on this phone or those borrowing chat service providers' keys). */
    val voiceServices = voice?.services.orEmpty().filter {
        it.account is VoiceAccount.VoiceOwned && it.id != SttSelectionController.SYSTEM_STT_SERVICE.id
    }

    /** The completed search service (the chat line can already be represented is not listed separately). */
    val searches = search?.entries.orEmpty().filter { (p, e) ->
        (e.apiKey.isNotBlank() || (p.needsEndpoint && e.endpoint.isNotBlank())) &&
            Vendors.bySearch(p).let { v -> v == null || providers.none { Vendors.of(it) == v } }
    }.keys.toList()

    fun has(v: Vendor): Boolean = providers.any { Vendors.of(it) == v } ||
        voiceServices.any { s -> VoiceVendors.forService(s.id)?.id == v.voice && v.voice != null } ||
        (v.search != null && searches.contains(v.search))
}

/**
 * "Service Provider" page: lists all accepted service providers, with each clearly stating what the key can be used for and what tasks it is assigned to;
 * Below, directly open the "Add Service Provider" directory, no need to go to another page.
 * The phone's built-in listening and speaking are listed at the top; Chat service provider, separately connected voice account, search service with a key, and so on.
 */
@Composable
internal fun VendorProvidersSection(
    ui: ModelSetupUi, actions: ModelSetupActions, added: AddedVendors,
    directory: VendorDirectoryActions, initialFilter: VendorFilter = VendorFilter.All,
) {
    GroupCard {
        // Not a single chat service provider exists: first explain why you should take it, then "add service provider"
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

/** Directory filtering: all, chat, image output, video, voice (real-time listening and speaking), search. */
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

/** After clicking a store in the directory, go to the list: if there is a chat preset, fill out the Key form; if there is only voice, go to the voice account; if only search is available, go to the webpage. */
class VendorDirectoryActions(
    val pick: (Vendor) -> Unit,
    val signIn: () -> Unit,
    val local: () -> Unit,
    val custom: () -> Unit,
)

/**
 * "Add Service Provider" directory: search by name at the top, filter by what you can do below; Each company clearly states what they can do, and marks the accepted items as "received."
 * Account login, local model, and custom interface are the small buttons below for filtering, listing only the capabilities needed for this filter:
 * Chat has all three features, but image output only requires a custom interface (OpenAI-compatible relays can also generate images), but video, voice, and search engines are not.
 * When searching, this line is collapsed; if not found, a line of "custom interface" is given.
 */
@Composable
internal fun VendorDirectoryContent(added: AddedVendors, initial: VendorFilter, actions: VendorDirectoryActions) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(initial) }
    // Bringing in filters from other pages (e.g., image page → Pictures): Even when the table of contents is open, switch to this filter
    androidx.compose.runtime.LaunchedEffect(initial) {
        filter = initial
        query = ""
    }
    SearchField(query, { query = it }, stringResource(R.string.vendor_search_hint), Modifier.padding(top = 4.dp, bottom = 10.dp),
        onClear = { query = "" })
    // Filter a row to arrange it, and when you can't place it, slide horizontally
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

/** Three types of connection methods other than service providers listed in the directory; [abilities] is what can be done in the future, deciding under which filter to appear. */
private enum class OtherWay(val abilities: Set<Ability>) {
    SignIn(setOf(Ability.Chat)), Local(setOf(Ability.Chat)), Custom(setOf(Ability.Chat, Ability.Image))
}

/** A small button with three compartments per line: icon plus name; If there are fewer than three, arrange them at one-third of the width; do not fill a full row. */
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
