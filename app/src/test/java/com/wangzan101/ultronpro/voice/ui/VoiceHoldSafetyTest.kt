package com.wangzan101.ultronpro.voice.ui

import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.SpeechEvent
import com.wangzan101.ultronpro.voice.SpeechSession
import com.wangzan101.ultronpro.voice.VoiceSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceHoldSafetyTest {
    @get:Rule val texts = ChineseTexts()

    private class FakeSession(
        override val events: Flow<SpeechEvent> = emptyFlow(),
    ) : SpeechSession {
        var cancelled = 0
        var released = 0
        override val live = true
        override fun release() { released++ }
        override fun cancel() { cancelled++ }
    }

    @Test fun `safeVoiceSpec handles null exceptions and rethrows cancellation`() {
        assertEquals(SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.Off), safeVoiceSpec(null))

        val throwing = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = throw IllegalStateException("provider init failed")
            override fun start(language: String?): SpeechSession = error("unused")
        }
        assertEquals(SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.ProviderGone), safeVoiceSpec(throwing))

        val cancelled = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = throw CancellationException("cancelled")
            override fun start(language: String?): SpeechSession = error("unused")
        }
        var rethrown = false
        try {
            safeVoiceSpec(cancelled)
        } catch (_: CancellationException) {
            rethrown = true
        }
        assertTrue(rethrown)
    }

    @Test fun `spec throwing marks engine unavailable and explainUnavailable opens sheet`() = runTest {
        var started = 0
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = throw IllegalStateException("boom")
            override fun start(language: String?): SpeechSession {
                started++
                return FakeSession()
            }
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        assertFalse(vh.engineUsable)
        vh.explainUnavailable()
        assertEquals(VoiceSheet.Unavailable(SpeechEngineSpec.Why.ProviderGone), vh.sheet)

        vh.sheet = null
        vh.begin()
        assertFalse(vh.holding)
        assertEquals(0, started)
        assertEquals(VoiceSheet.Unavailable(SpeechEngineSpec.Why.ProviderGone), vh.sheet)
    }

    @Test fun `start throwing leaves no stuck holding state and shows failure toast`() = runTest {
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
            override fun start(language: String?): SpeechSession = throw IllegalStateException("start failed")
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        vh.begin()
        assertFalse(vh.holding)
        assertNotNull(vh.toast)
        assertNull(vh.sheet)
    }

    @Test fun `start throwing cancellation is rethrown without leaving holding state`() = runTest {
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
            override fun start(language: String?): SpeechSession = throw CancellationException("stop")
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        var rethrown = false
        try {
            vh.begin()
        } catch (_: CancellationException) {
            rethrown = true
        }
        assertTrue(rethrown)
        assertFalse(vh.holding)
    }

    @Test fun `event collector failure clears holding state and cancels session`() = runTest {
        val session = FakeSession(events = flow { throw IllegalStateException("stream broken") })
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
            override fun start(language: String?): SpeechSession = session
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        vh.begin()
        assertTrue(vh.holding)
        runCurrent()
        assertFalse(vh.holding)
        assertTrue(session.cancelled > 0)
    }

    @Test fun `unavailable engine preserves sheet behavior without calling start`() = runTest {
        var started = 0
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.NoSystemNoModel)
            override fun start(language: String?): SpeechSession {
                started++
                return FakeSession()
            }
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        vh.begin()
        assertFalse(vh.holding)
        assertEquals(0, started)
        assertEquals(VoiceSheet.Unavailable(SpeechEngineSpec.Why.NoSystemNoModel), vh.sheet)
    }

    @Test fun `abort clears holding cancels session and allows a new start`() = runTest {
        val first = FakeSession(events = emptyFlow())
        var starts = 0
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
            override fun start(language: String?): SpeechSession {
                starts++
                return first
            }
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        vh.begin()
        assertTrue(vh.holding)
        vh.abort()
        assertFalse(vh.holding)
        assertTrue(first.cancelled > 0)

        vh.begin()
        assertTrue(vh.holding)
        assertEquals(2, starts)
        vh.abort()
        assertFalse(vh.holding)
    }

    @Test fun `restart cancels the previous collector and session`() = runTest {
        val sessions = listOf(FakeSession(), FakeSession())
        var index = 0
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
            override fun start(language: String?): SpeechSession = sessions[index++]
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        vh.begin()
        runCurrent()
        assertTrue(vh.holding)
        vh.end()
        assertFalse(vh.holding)
        vh.hold.reset()
        vh.begin()
        runCurrent()
        assertTrue(vh.holding)
        assertTrue(sessions[0].cancelled > 0)
        vh.abort()
        assertFalse(vh.holding)
    }

    @Test fun `cancellation during startup clears the previous collector and session`() = runTest {
        val first = FakeSession(events = emptyFlow())
        var calls = 0
        val source = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
            override fun start(language: String?): SpeechSession {
                calls++
                if (calls == 2) throw kotlinx.coroutines.CancellationException("cancelled during start")
                return first
            }
        }
        val vh = VoiceHold(source, backgroundScope, clock = { 0L })

        vh.begin()
        runCurrent()
        assertTrue(vh.holding)
        vh.end()
        assertFalse(vh.holding)

        var cancelled = false
        try {
            vh.begin()
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(vh.holding)
        assertTrue(first.cancelled > 0)
    }
}
