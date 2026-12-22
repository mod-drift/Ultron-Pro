package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.GeneratedAudio
import com.wangzan101.ultronpro.core.agent.GeneratedPhoto
import com.wangzan101.ultronpro.core.agent.GeneratedVideo
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.learn.memory.MemoryNote
import com.wangzan101.ultronpro.core.learn.memory.NoteKind
import com.wangzan101.ultronpro.core.learn.skills.SkillNote
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationCodecTest {
    @get:Rule val tmp = TemporaryFolder()

    /** The original handwritten field table looks like (each field has; null, empty list, false is not written). */
    private val legacy = """[
        "userText": "outcome": "Sing": "status": "succeeded": "note": "n", "runId": "r1", "result": "success", "verified":true, "verified"
         "remoteTaskId":"rt","outcomeSystemType":"sys",
         "memoryNotes":[{"kind":"added","memoryId":"m1","undoToken":"u1"},{"kind":"pending","memoryId":"m2","pendingId":"p2"}],
         "usedMemory": ["m3"], "unconfirmed": ["x"], "steers": ["Hurry up," "interruptedReplies": ["Speaks Half-Speech"], "finishedReplies":["The whole sentence"],
         "groups":["g"],"deskTasks":["d1"],"callId":"c1","edited":true,"editHistory":["old"],"keptPage":"h","keptPageClosed":"closed",
         "atMs":1700000000000,
         "audios":[{"path":"/workspace/out/audio/a.mp3","durationMs":1200,"text":"draft","atMs":5}],
         "photos":[{"path":"/workspace/out/images/a.png","width":10,"height":20,"prompt":"cat","atMs":6}],
         "videos": ["path": "/workspace/out/video/a.mp4", "durationMs": "3000": "width":30, "height":40", "prompt": "DOG", "atMs":7"],
         "miniapps":[{"id":"app","name":"accounting","batch":2}],
         "skillNotes":[{"text":"Learned","draftId":"d"},{"text":"Disable","suspended":"s"}],
         "files":[{"name":"a.txt","size":3,"savedAs":"ULTRON-PRO/a.txt","uri":"content://a","sha256":"abc"}]},
        "userText": "old record" "status": "failed"; "files": ["name": "b.txt"},
        "outcome": "No userText bad round," "status": "failed",
        "Not an object."
    ]"""

    private val expected = Turn(
        "Check the weather", "Sunny", "succeeded", note = "n", runId = "r1",
        memoryNotes = listOf(MemoryNote(NoteKind.added, "m1", "u1", null), MemoryNote(NoteKind.pending, "m2", null, "p2")),
        usedMemory = listOf("m3"),
        skillNotes = listOf(SkillNote("I've learned", draftId = "d"), SkillNote("Disable", suspended = "s")),
        unconfirmed = listOf("x"), result = "success", steers = listOf("Come on"), interruptedReplies = listOf("Half"),
        finishedReplies = listOf("Full sentence"), groups = listOf("g"), keptPage = "h", keptPageClosed = "closed",
        audios = listOf(GeneratedAudio("/workspace/out/audio/a.mp3", 1200, "Draft", 5)),
        photos = listOf(GeneratedPhoto("/workspace/out/images/a.png", 10, 20, "Cat", 6)),
        videos = listOf(GeneratedVideo("/workspace/out/video/a.mp4", 3000, 30, 40, "Dog", 7)),
        miniapps = listOf(MiniAppMark("app", "Recording", 2)),
        atMs = 1700000000000, verified = true, remoteTaskId = "rt", outcomeSystemType = "sys",
        deskTasks = listOf("d1"), callId = "c1", edited = true, editHistory = listOf("Old"),
    )
    private val file = SharedFile("a.txt", 3, "ULTRON-PRO/a.txt", "content://a", "abc")

    @Test fun legacyFileReadsThroughTheStore() {
        val dir = tmp.newFolder()
        File(dir, "old.json").writeText(legacy)
        val records = ConversationStore(dir).records("old")
        assertEquals(listOf(expected to listOf(file), Turn("Old record", "", "failed") to listOf(SharedFile("b.txt"))), records)
    }

    @Test fun roundTripKeepsEveryFieldAndOmitsDefaults() {
        val records = listOf(expected to listOf(file), Turn("Old record", "", "failed") to emptyList())
        val text = ConversationCodec.encode(records)
        assertEquals(records, ConversationCodec.decode(text))
        assertEquals("""["userText": "old record""""status: "failed"]""", ConversationCodec.encode(records.drop(1)))
    }

    @Test fun nonArrayIsUnreadable() {
        assertNull(ConversationCodec.decode("{}"))
    }
}
