package com.wangzan101.ultronpro.voice.ui

import com.wangzan101.ultronpro.about.DownloadPhase
import com.wangzan101.ultronpro.download.DownloadProgress
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.ResFileTexts
import com.wangzan101.ultronpro.i18n.UiText
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.SpeechFailure
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceLanguage
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttException
import com.wangzan101.ultronpro.voice.ondevice.VoicePackCatalog
import com.wangzan101.ultronpro.voice.ondevice.VoicePackEntry
import com.wangzan101.ultronpro.voice.ondevice.VoicePackFile
import com.wangzan101.ultronpro.voice.ondevice.VoicePackInstaller
import com.wangzan101.ultronpro.voice.ondevice.VoicePackLicense
import com.wangzan101.ultronpro.voice.ondevice.VoicePackStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.After
import org.junit.Before

@OptIn(ExperimentalCoroutinesApi::class)
class VoicePacksViewModelTest {

    private fun entry(id: String, recommendedFor: List<String> = emptyList()) = VoicePackEntry(
        id = id, version = 1, backend = "fake", family = "f", displayName = id,
        languages = listOf("zh", "en"), recommendedFor = recommendedFor,
        files = listOf(VoicePackFile("m.onnx", "model", 100, "00".repeat(32))),
        license = VoicePackLicense("MIT", "LICENSE", "test"), upstream = "https://example.invalid/",
    )

    private class FakeOps(
        override val packs: List<VoicePackEntry>,
        var runnableIds: Set<String> = packs.map { it.id }.toSet(),
        var preflightResult: VoicePackInstaller.Preflight = VoicePackInstaller.Preflight.Ready,
    ) : VoicePackOps {
        val statuses = mutableMapOf<String, VoicePackStatus>()
        val flows = mutableMapOf<String, MutableStateFlow<DownloadProgress>>()
        val started = mutableListOf<String>()
        val deleted = mutableListOf<String>()

        fun flow(id: String) = flows.getOrPut(id) { MutableStateFlow(DownloadProgress(DownloadPhase.Idle, 0, -1)) }
        override fun runnable(entry: VoicePackEntry) = entry.id in runnableIds
        override fun status(entry: VoicePackEntry) = statuses[entry.id] ?: VoicePackStatus.NotInstalled
        override fun preflight(entry: VoicePackEntry) = preflightResult
        override fun download(entry: VoicePackEntry): Boolean {
            started += entry.id
            flow(entry.id).value = DownloadProgress(DownloadPhase.Downloading, 0, entry.totalBytes)
            return true
        }
        override fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress> = flow(entry.id)
        override fun cancel(entry: VoicePackEntry) {
            flow(entry.id).value = DownloadProgress(DownloadPhase.Idle, 0, -1)
        }
        override suspend fun delete(entry: VoicePackEntry) {
            deleted += entry.id
            statuses[entry.id] = VoicePackStatus.NotInstalled
        }
        override val mirrorEnabled = MutableStateFlow(false)
        var mirrorSaves = true
        override fun setMirrorEnabled(on: Boolean): Boolean {
            if (mirrorSaves) mirrorEnabled.value = on
            return mirrorSaves
        }
    }

    private fun TestScope.vm(ops: VoicePackOps, recommended: VoicePackEntry? = null) =
        VoicePacksViewModel(ops, recommended, backgroundScope, io = UnconfinedTestDispatcher(testScheduler))

    @Test fun recommendedPackFirst() = runTest(UnconfinedTestDispatcher()) {
        val packs = listOf(entry("sense", listOf("zh-Hans")), entry("whisper", listOf("tr")), entry("dolphin", listOf("vi")))
        val recommended = OnDeviceLanguage.recommended(VoicePackCatalog("https://example.invalid/", packs), AppLanguage.Turkish)
        val vm = vm(FakeOps(packs), recommended)
        val cards = vm.cards.value
        assertEquals(listOf("whisper", "sense", "dolphin"), cards.map { it.entry.id })
        assertTrue(cards.first().recommended)
        assertFalse(cards.drop(1).any { it.recommended })
    }

    @Test fun meteredConfirmationFlow() = runTest(UnconfinedTestDispatcher()) {
        val pack = entry("sense")
        val ops = FakeOps(listOf(pack), preflightResult = VoicePackInstaller.Preflight.ConfirmMetered(pack.totalBytes))
        val vm = vm(ops)
        vm.download(pack)
        // By flow: no first ask, no beginning
        assertEquals(VoicePackPrompt.Metered(pack, 100), vm.prompt.value)
        assertTrue(ops.started.isEmpty())
        // Cancel: Nothing goes down
        vm.dismissPrompt()
        assertNull(vm.prompt.value)
        assertTrue(ops.started.isEmpty())
        // More, confirm: downloading. There's progress on the card
        vm.download(pack)
        vm.confirmMetered()
        assertNull(vm.prompt.value)
        assertEquals(listOf("sense"), ops.started)
        assertEquals(DownloadPhase.Downloading, vm.cards.value.single().progress?.phase)
        // Cancel download: Progress is gone
        vm.cancel(pack)
        assertNull(vm.cards.value.single().progress)
    }

    @Test fun mirrorSwitchWritesTheSharedSetting() = runTest(UnconfinedTestDispatcher()) {
        val ops = FakeOps(listOf(entry("sense")))
        val vm = vm(ops)
        assertFalse(vm.mirrorEnabled.value)
        vm.setMirrorEnabled(true)
        assertTrue(vm.mirrorEnabled.value)
        assertNull(vm.notice.value)
        vm.setMirrorEnabled(false)
        assertFalse(vm.mirrorEnabled.value)
    }

    @Test fun mirrorSwitchThatCannotSaveSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val ops = FakeOps(listOf(entry("sense"))).apply { mirrorSaves = false }
        val vm = vm(ops)
        vm.setMirrorEnabled(true)
        assertFalse(vm.mirrorEnabled.value)
        assertEquals(VoicePackNotice.MirrorSaveFailed, vm.notice.value)
    }

    @Test fun noSpaceShowsMessageWithoutStarting() = runTest(UnconfinedTestDispatcher()) {
        val pack = entry("sense")
        val ops = FakeOps(listOf(pack), preflightResult = VoicePackInstaller.Preflight.NoSpace(needed = 500, free = 10))
        val vm = vm(ops)
        vm.download(pack)
        assertEquals(VoicePackNotice.NoSpace(500, 10), vm.notice.value)
        assertNull(vm.prompt.value)
        assertTrue(ops.started.isEmpty())
        assertNull(vm.cards.value.single().progress)
    }

    @Test fun unsupportedDeviceHidesSection() = runTest(UnconfinedTestDispatcher()) {
        val ops = FakeOps(listOf(entry("sense"), entry("whisper")), runnableIds = emptySet())
        val vm = vm(ops)
        assertFalse(vm.visible)
        assertTrue(vm.cards.value.isEmpty())
    }

    /**
     * The package was broken (size, status or Installed) "Redownload" and go on the same download path, with the same version covering the package;
     * The choice is removed from the backup chain without being deleted (which would change the choice to "automatic" and remove it), and the selection is not re-elected.
     */
    @Test fun redownloadOnInstalledPackDownloadsWithoutDeleting() = runTest(UnconfinedTestDispatcher()) {
        val pack = entry("sense")
        val ops = FakeOps(listOf(pack)).apply { statuses["sense"] = VoicePackStatus.Installed }
        val vm = vm(ops)
        assertEquals(VoicePackStatus.Installed, vm.cards.value.single().status)
        vm.download(pack)
        assertEquals(listOf("sense"), ops.started)
        assertTrue(ops.deleted.isEmpty())
        assertEquals(DownloadPhase.Downloading, vm.cards.value.single().progress?.phase)
        // Finished downloading: It’s still installed and has never been deleted.
        ops.flow("sense").value = DownloadProgress(DownloadPhase.Ready, 100, 100)
        assertEquals(VoicePackStatus.Installed, vm.cards.value.single().status)
        assertNull(vm.cards.value.single().progress)
        assertTrue(ops.deleted.isEmpty())
    }

    @Test fun downloadFinishingRefreshesStatus() = runTest(UnconfinedTestDispatcher()) {
        val pack = entry("sense")
        val ops = FakeOps(listOf(pack))
        val vm = vm(ops)
        vm.download(pack)
        ops.statuses["sense"] = VoicePackStatus.Installed
        ops.flow("sense").value = DownloadProgress(DownloadPhase.Ready, 100, 100)
        val card = vm.cards.value.single()
        assertEquals(VoicePackStatus.Installed, card.status)
        assertNull(card.progress)
    }

    @Test fun deleteUpdatesTheCard() = runTest(UnconfinedTestDispatcher()) {
        val pack = entry("sense")
        val ops = FakeOps(listOf(pack)).apply { statuses["sense"] = VoicePackStatus.Installed }
        val vm = vm(ops)
        assertEquals(VoicePackStatus.Installed, vm.cards.value.single().status)

        vm.delete(pack)
        assertEquals(listOf("sense"), ops.deleted)
        assertEquals(VoicePackStatus.NotInstalled, vm.cards.value.single().status)
    }

    private var savedTexts: com.wangzan101.ultronpro.i18n.UiTexts? = null

    @Before fun saveTexts() {
        savedTexts = UiText.source
    }

    @After fun restoreTexts() {
        UiText.source = savedTexts
    }

    private fun onDeviceFailure(kind: OnDeviceSttException.Kind) =
        VoiceCopy.failure(SpeechFailure.Provider(VoiceModelError.from(OnDeviceSttException(kind, "native detail"), packId = "p")))

    @Test fun onDeviceFailureShowsCorruptPackCopy() {
        UiText.source = ResFileTexts.chinese
        assertEquals("Voice pack is broken. Please redownload", onDeviceFailure(OnDeviceSttException.Kind.Corrupt))
        // The damage package was identified in another error
        val wrapped = VoiceModelError.OnDeviceFailed("On-device recognition failed", RuntimeException(OnDeviceSttException(OnDeviceSttException.Kind.Corrupt, "bad")))
        assertEquals("Voice pack is broken. Please redownload", VoiceCopy.failure(SpeechFailure.Provider(wrapped)))
        UiText.source = ResFileTexts.english
        assertFalse(onDeviceFailure(OnDeviceSttException.Kind.Corrupt).contains("native detail"))
        // This is not a voice bag: same sentence as when you can't talk
        assertEquals(VoiceCopy.unavailable(SpeechEngineSpec.Why.VoicePackMissing), VoiceCopy.failure(SpeechFailure.Provider(VoiceModelError.PackMissing("x"))))
    }

    /** Timeout, insufficient memory, device cannot run, decoding error, cancellation, model released: re-downloading is useless, it just says please try again, and does not reveal the reason in English. */
    @Test fun otherOnDeviceFailuresShowGenericRetryCopy() {
        UiText.source = ResFileTexts.chinese
        for (kind in listOf(OnDeviceSttException.Kind.Timeout, OnDeviceSttException.Kind.OutOfMemory, OnDeviceSttException.Kind.Unsupported, OnDeviceSttException.Kind.Failed)) {
            assertEquals(kind.name, "Offline recognition failed. Try again", onDeviceFailure(kind))
        }
        val plain = listOf(
            VoiceModelError.OnDeviceFailed("On-device recognition took longer than 30000 ms"),
            VoiceModelError.OnDeviceFailed("On-device recognition was cancelled", kotlinx.coroutines.CancellationException("x")),
            VoiceModelError.OnDeviceFailed("On-device model was released", IllegalStateException("released")),
        )
        plain.forEach { assertEquals(it.detail, "Offline recognition failed. Try again", VoiceCopy.failure(SpeechFailure.Provider(it))) }
        UiText.source = ResFileTexts.english
        val english = onDeviceFailure(OnDeviceSttException.Kind.Timeout)
        assertFalse(english.contains("native detail"))
        assertFalse(english == VoiceCopy.failure(SpeechFailure.Provider(VoiceModelError.from(OnDeviceSttException(OnDeviceSttException.Kind.Corrupt, "x"), "p"))))
    }

    @Test fun voicePackHintActionOnlyForNoEngineCases() {
        assertTrue(VoiceCopy.offersVoicePacks(SpeechEngineSpec.Why.NoSystemNoModel))
        assertTrue(VoiceCopy.offersVoicePacks(SpeechEngineSpec.Why.SystemNoResponse))
        assertTrue(VoiceCopy.offersVoicePacks(SpeechEngineSpec.Why.VoicePackMissing))
        assertFalse(VoiceCopy.offersVoicePacks(SpeechEngineSpec.Why.Off))
        assertFalse(VoiceCopy.offersVoicePacks(SpeechEngineSpec.Why.OnDeviceUnsupported))
    }
}
