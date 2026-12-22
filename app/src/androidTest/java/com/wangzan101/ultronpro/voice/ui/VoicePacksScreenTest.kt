package com.wangzan101.ultronpro.voice.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.about.DownloadPhase
import com.wangzan101.ultronpro.download.DownloadProgress
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.SpeechSession
import com.wangzan101.ultronpro.voice.model.VoiceAccountResolver
import com.wangzan101.ultronpro.voice.model.VoiceAdapterRegistry
import com.wangzan101.ultronpro.voice.model.VoiceCatalogBackend
import com.wangzan101.ultronpro.voice.model.VoiceCatalogStore
import com.wangzan101.ultronpro.voice.model.VoiceCapability
import com.wangzan101.ultronpro.voice.model.VoiceCredentialStore
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.ondevice.EngineOptions
import com.wangzan101.ultronpro.voice.ondevice.InstalledVoicePack
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceBackends
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceCatalog
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttBackend
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttEngine
import com.wangzan101.ultronpro.voice.ondevice.VoicePackCatalog
import com.wangzan101.ultronpro.voice.ondevice.VoicePackEntry
import com.wangzan101.ultronpro.voice.ondevice.VoicePackFile
import com.wangzan101.ultronpro.voice.ondevice.VoicePackInstaller
import com.wangzan101.ultronpro.voice.ondevice.VoicePackLicense
import com.wangzan101.ultronpro.voice.ondevice.VoicePackStatus
import com.wangzan101.ultronpro.voice.ondevice.VoicePackStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Offline voice package page: The card is downloaded as it is downloaded (not downloaded → downloading, screen reading is progressing → installed), and billing is based on data traffic; ask first;
 * Select the voice package where the files are not in the list "Required download"; the notes page is given "Dick offline speech packages" when there is no engine.
 * Not connected to the Internet: The download is driven by a fake installation operation, and the file is written into the temporary directory by the test itself.
 */
@RunWith(AndroidJUnit4::class)
class VoicePacksScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "voice-packs-ui-test").also { it.deleteRecursively() }

    @After fun clean() {
        root.deleteRecursively()
    }

    private val pack = VoicePackEntry(
        id = "test-pack", version = 1, backend = "fake", family = "f", displayName = "Test voice packs",
        languages = listOf("zh", "en"), recommendedFor = listOf("zh-Hans"),
        files = listOf(VoicePackFile("m.onnx", "model", 100, "00".repeat(32))),
        license = VoicePackLicense("MIT", "LICENSE", "test"), upstream = "https://example.invalid/",
    )

    /** False installation operation: downloads only place the progress as "downloading" and then pushes it from the test. */
    private class FakeOps(override val packs: List<VoicePackEntry>) : VoicePackOps {
        var preflightResult: VoicePackInstaller.Preflight = VoicePackInstaller.Preflight.Ready
        val statuses = mutableMapOf<String, VoicePackStatus>()
        val flow = MutableStateFlow(DownloadProgress(DownloadPhase.Idle, 0, -1))
        val started = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        override fun runnable(entry: VoicePackEntry) = true
        override fun status(entry: VoicePackEntry) = statuses[entry.id] ?: VoicePackStatus.NotInstalled
        override fun preflight(entry: VoicePackEntry) = preflightResult
        override fun download(entry: VoicePackEntry): Boolean {
            started += entry.id
            flow.value = DownloadProgress(DownloadPhase.Downloading, 0, entry.totalBytes)
            return true
        }
        override fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress> = flow
        override fun cancel(entry: VoicePackEntry) {
            flow.value = DownloadProgress(DownloadPhase.Idle, 0, -1)
        }
        override suspend fun delete(entry: VoicePackEntry) {
            deleted += entry.id
            statuses[entry.id] = VoicePackStatus.NotInstalled
        }
        override val mirrorEnabled = MutableStateFlow(false)
        override fun setMirrorEnabled(on: Boolean): Boolean {
            mirrorEnabled.value = on
            return true
        }
    }

    private fun showSection(ops: FakeOps) = compose.setContent {
        UltronProTheme {
            val scope = rememberCoroutineScope()
            val vm = androidx.compose.runtime.remember { VoicePacksViewModel(ops, pack, scope) }
            androidx.compose.foundation.layout.Column { VoicePacksSection(vm) }
        }
    }

    private fun waitTag(tag: String) = compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun stateContains(text: String) = SemanticsMatcher("stateDescription contains $text") {
        it.config.getOrNull(SemanticsProperties.StateDescription)?.contains(text) == true
    }

    @Test fun cardFollowsDownloadToInstalledAndTalkBackReadsProgress() {
        val ops = FakeOps(listOf(pack))
        showSection(ops)
        compose.onNodeWithTag("voice-pack-recommended-test-pack").assertExists()
        compose.onNodeWithTag("voice-pack-download-test-pack").assertTextEquals("Download")

        compose.onNodeWithTag("voice-pack-download-test-pack").performClick()
        assertEquals(listOf("test-pack"), ops.started)
        ops.flow.value = DownloadProgress(DownloadPhase.Downloading, 50, 100)
        waitTag("voice-pack-progress-test-pack")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("voice-pack-progress-test-pack").fetchSemanticsNodes()
                .any { stateContains("50%").matches(it) }
        }
        compose.onNodeWithTag("voice-pack-cancel-test-pack").assertExists()

        ops.statuses["test-pack"] = VoicePackStatus.Installed
        ops.flow.value = DownloadProgress(DownloadPhase.Ready, 100, 100)
        waitTag("voice-pack-delete-test-pack")
        compose.onNodeWithTag("voice-pack-progress-test-pack").assertDoesNotExist()
        compose.onNodeWithTag("voice-pack-status-test-pack").assertTextContains("Downloaded", substring = true)
    }

    /** The package is only "deleted" and is only deleted after a request has been made; there is no longer a downloading address imported from the file. */
    @Test fun installedPackOnlyOffersDeleteAfterAsking() {
        val ops = FakeOps(listOf(pack)).apply { statuses["test-pack"] = VoicePackStatus.Installed }
        showSection(ops)
        compose.onNodeWithTag("voice-pack-download-test-pack").assertDoesNotExist()
        compose.onNodeWithTag("voice-pack-delete-test-pack").performClick()
        assertEquals(emptyList<String>(), ops.deleted)
        compose.onNodeWithTag("voice-pack-delete-confirm").performClick()
        compose.waitUntil(5_000) { ops.deleted == listOf("test-pack") }
        waitTag("voice-pack-download-test-pack")
    }

    /** Download failed, no mirror image opened: hint points to the mirror switch below, the button is "tried again" ; then opens and returns to normal failure tips. */
    @Test fun failedDownloadPointsToTheMirrorSwitchUntilItIsOn() {
        val ops = FakeOps(listOf(pack))
        showSection(ops)
        compose.onNodeWithText("Download through mirror").assertExists()
        ops.flow.value = DownloadProgress(DownloadPhase.Failed, 0, 100)
        waitTag("voice-pack-failed-test-pack")
        compose.onNodeWithTag("voice-pack-failed-test-pack").assertTextContains("Open the mirror switch below", substring = true)
        compose.onNodeWithTag("voice-pack-download-test-pack").assertTextEquals("Try again")

        compose.onNodeWithTag("voice-pack-mirror-switch").performClick()
        assertEquals(true, ops.mirrorEnabled.value)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("The download didn't work. Try again", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("voice-pack-download-test-pack").assertExists()
    }

    @Test fun meteredNetworkAsksBeforeDownloading() {
        val ops = FakeOps(listOf(pack)).apply { preflightResult = VoicePackInstaller.Preflight.ConfirmMetered(pack.totalBytes) }
        showSection(ops)
        compose.onNodeWithTag("voice-pack-download-test-pack").performClick()
        compose.onNodeWithText("Downloading with traffic?").assertExists()
        assertEquals(emptyList<String>(), ops.started)
        compose.onNodeWithTag("voice-pack-metered-confirm").performClick()
        assertEquals(listOf("test-pack"), ops.started)
    }

    private class FakeBackend : OnDeviceSttBackend {
        override val id = "fake"
        override fun supports(family: String) = true
        override fun abiSupported() = true
        override fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine = error("Test Unmounted Models")
    }

    private fun environment(): VoiceModelEnvironment {
        val credentials = VoiceCredentialStore.create(context)
        val catalog = VoiceCatalogStore(
            object : VoiceCatalogBackend {
                override fun read(): String? = null
                override fun write(value: String): Boolean = true
            },
            migrated = true,
        )
        return VoiceModelEnvironment(
            catalog = catalog,
            accountResolver = VoiceAccountResolver(ProviderStore.get(context), credentials),
            registry = VoiceAdapterRegistry(),
            credentials = credentials,
            credentialStore = credentials,
            voicePacks = VoicePackStore(root),
            voicePackCatalog = { VoicePackCatalog("https://example.invalid/", listOf(pack)) },
            voicePackBackends = OnDeviceBackends(listOf(FakeBackend())),
        )
    }

    /** The choice was to keep the machine's voice bag and the file was deleted (e.g. from backup): the label "needs to download" after returning to the page. */
    @Test fun pickerMarksAMissingPackNeedsDownload() {
        val modelFile = File(root, "test-pack/1/m.onnx").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(100)) }
        val env = environment()
        env.catalog.installVoicePack(pack)
        var resumed by mutableIntStateOf(0)
        compose.setContent {
            UltronProTheme {
                val snapshot by env.catalog.state.collectAsState()
                val option = voiceOptions(VoiceCapability.STT, snapshot, emptyList()).single { OnDeviceCatalog.isOnDevice(it.ref) }
                assertEquals(VoiceSource.OnDevice, option.source)
                val badge = voicePackBadge(env, snapshot, resumed)
                Text(badge(option) ?: "None", Modifier.testTag("badge"))
            }
        }
        compose.onNodeWithTag("badge").assertTextEquals("None")
        modelFile.delete()
        resumed++
        compose.onNodeWithTag("badge").assertTextEquals("Download required")
    }

    private class UnavailableVoice(val why: SpeechEngineSpec.Why) : com.wangzan101.ultronpro.voice.VoiceSource {
        override fun spec(): SpeechEngineSpec = SpeechEngineSpec.Unavailable(why)
        override fun start(language: String?): SpeechSession = error("Unavailable engines should not start sessions")
    }

    private fun showSheet(why: SpeechEngineSpec.Why, opened: MutableList<String>) = compose.setContent {
        UltronProTheme {
            val scope = rememberCoroutineScope()
            val vh = androidx.compose.runtime.remember { VoiceHold(UnavailableVoice(why), scope).also { it.sheet = VoiceSheet.Unavailable(why) } }
            VoiceSheetHost(vh, onPickSpeech = { opened += "pick" }, onOpenVoicePacks = { opened += "packs" }, voicePacksAvailable = { true })
        }
    }

    @Test fun missingPackSheetLeadsToVoicePacks() {
        val opened = mutableListOf<String>()
        showSheet(SpeechEngineSpec.Why.VoicePackMissing, opened)
        waitTag("voice-sheet")
        compose.onNodeWithText("Download offline speech packs").performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf("packs"), opened)
    }

    @Test fun noEngineSheetAlsoOffersVoicePacks() {
        val opened = mutableListOf<String>()
        showSheet(SpeechEngineSpec.Why.SystemNoResponse, opened)
        waitTag("voice-sheet-voice-packs")
        compose.onNodeWithTag("voice-sheet-voice-packs").performClick()
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf("packs"), opened)
    }
}
