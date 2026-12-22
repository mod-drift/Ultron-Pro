package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.remote.RemoteSteer
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteTaskRecordTest {
    @Test fun terminalStatesRoundTrip() {
        val states = listOf(
            TaskState.Succeeded("answer"),
            TaskState.Succeeded("answer", verified = false, note = "unchecked", unconfirmed = listOf("a", "b"), reviewed = true),
            TaskState.Succeeded("answer", verified = false, reviewed = false),
            TaskState.Cancelled,
        ) + FailKind.entries.map { TaskState.Failed("why $it", it) }
        for (s in states) assertEquals(s, RemoteTaskRecord.decode(RemoteTaskRecord.encode(s)).state)
    }

    // The words on the disk are fixed, not named; the format that was stored has changed to change here
    @Test fun storedFormatIsIndependentOfDomainNames() {
        assertEquals("""{"type":"failed","reason":"x","kind":"step_limit"}""",
            RemoteTaskRecord.encode(TaskState.Failed("x", FailKind.StepLimit)))
        assertEquals("""{"type":"failed","reason":"x","kind":"token_limit"}""",
            RemoteTaskRecord.encode(TaskState.Failed("x", FailKind.TokenLimit)))
        assertEquals("""{"type":"cancelled"}""", RemoteTaskRecord.encode(TaskState.Cancelled))
    }

    // The evidence book that was answered was not in the remote receipt
    @Test fun sourcesAreNotStored() {
        val s = TaskState.Succeeded("a", sources = listOf(com.wangzan101.ultronpro.core.safety.verify.AnswerSource(1, "screen", null, null, 1)))
        assertEquals(s.copy(sources = emptyList()), RemoteTaskRecord.decode(RemoteTaskRecord.encode(s)).state)
    }

    @Test fun legacyAndUnknownValuesDecodeSafely() {
        // The type of direct serialization field written before integration: the category is named by name
        assertEquals(TaskState.Failed("stopped", FailKind.Interrupted),
            RemoteTaskRecord.decode("""{"type":"failed","reason":"stopped","kind":"Interrupted"}""").state)
        assertEquals(TaskState.Succeeded("a", verified = false, note = "n", unconfirmed = listOf("x")),
            RemoteTaskRecord.decode("""{"type":"done","answer":"a","verified":false,"note":"n","sources":[],"unconfirmed":["x"]}""").state)
        // categories, extra fields written in updated version
        assertEquals(TaskState.Failed("r", FailKind.Environment),
            RemoteTaskRecord.decode("""{"type":"failed","reason":"r","kind":"something_new","extra":1}""").state)
        for (bad in listOf("", "not json", "[]", "{}", """{"type":"paused"}""", """{"type":"done"}""", """{"type":"done","answer":3}"""))
            assertEquals(bad, RemoteTaskRecord.UNREADABLE, RemoteTaskRecord.decode(bad).state)
    }

    @Test fun steersRoundTripAndSkipBrokenEntries() {
        val steers = listOf(RemoteSteer("m1", "joined"), RemoteSteer("m2", "not_applied"))
        assertEquals(steers, RemoteTaskRecord.decodeSteers(RemoteTaskRecord.encodeSteers(steers)))
        assertEquals(listOf(RemoteSteer("m1", "joined")),
            RemoteTaskRecord.decodeSteers("""[{"messageId":"m1","state":"joined","x":1},{"messageId":"m2"},3]"""))
        assertEquals(emptyList<RemoteSteer>(), RemoteTaskRecord.decodeSteers("{"))
    }
}
