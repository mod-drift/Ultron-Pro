package com.wangzan101.ultronpro.core.trigger

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The format of the plan file is compatible: the fields added later have default values, the old file will be read as usual, and the unused fields will not be written out. */
class TriggerFileCompatTest {
    @Test fun oldTriggerFileStillLoads() {
        // Planner file written before adding small application fields (no miniappId, miniappFeed)
        val old = """{triggers:["id": "t1", "threadId": "th"; "goal": "Look at the weather", "nextAtMs":1000, "intervalMs":60000}],""" +
            """"windows":[{"triggerId":"t1","dueAtMs":1000,"claimedAtMs":1000,"state":"Delivered"}]}"""
        val snapshot = Json.decodeFromString(TriggerSnapshot.serializer(), old)
        val t = snapshot.triggers.single()
        assertEquals("Look at the weather", t.goal)
        assertNull(t.miniappId)
        assertNull(t.miniappFeed)
        // The usual plan doesn't bring those two keys back. The old App read it back
        val written = Json.encodeToString(TriggerSnapshot.serializer(), snapshot)
        assertFalse(written, written.contains("miniapp"))
        assertEquals(snapshot, Json.decodeFromString(TriggerSnapshot.serializer(), written))
    }

    @Test fun miniappFieldsRoundTrip() {
        val t = TriggerDefinition("t1", "th", "Price", 1000, intervalMs = 60_000, miniappId = "ledger-1a2b", miniappFeed = "bank")
        val back = Json.decodeFromString(TriggerDefinition.serializer(), Json.encodeToString(TriggerDefinition.serializer(), t))
        assertEquals(t, back)
    }
}
