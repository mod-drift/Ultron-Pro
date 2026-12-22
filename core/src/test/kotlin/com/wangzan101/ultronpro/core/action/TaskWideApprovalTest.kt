package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.cap.image.ImagePort
import com.wangzan101.ultronpro.core.cap.image.SavedImage
import com.wangzan101.ultronpro.core.cap.image.StoredImage
import com.wangzan101.ultronpro.core.cap.phonedata.PhoneDataPort
import com.wangzan101.ultronpro.core.cap.phonedata.PhoneDataWrite
import com.wangzan101.ultronpro.core.model.GeneratedImage
import com.wangzan101.ultronpro.core.model.ImageCapabilities
import com.wangzan101.ultronpro.core.model.ImageReference
import com.wangzan101.ultronpro.core.model.ImageRequest
import com.wangzan101.ultronpro.core.model.ImageResponse
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.vision.LocScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "The same kind of job is allowed in this mission": the same type (actions, App, object) is asked no more for the second time, and the same type, change of object, new task is asked for the same; only the confirmation of the cost does not give this option. */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskWideApprovalTest {
    private class Gallery : ImagePort {
        override val modelName = "test"
        override val capabilities = ImageCapabilities(supportsEdit = false)
        val saved = mutableListOf<String>()
        override suspend fun generate(request: ImageRequest): ImageResponse = error("unused")
        override suspend fun readReference(path: String): ImageReference = error("unused")
        override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage = error("unused")
        override suspend fun saveToGallery(path: String, name: String?): SavedImage {
            saved += path
            return SavedImage("Pictures/ULTRON-PRO/x.png", "content://x", 4)
        }
    }

    private class Phone : PhoneDataPort {
        val sent = mutableListOf<String>()
        val written = mutableListOf<String>()
        override suspend fun read(kind: String, args: JsonObject) = JsonObject(emptyMap())
        override suspend fun write(kind: String, args: JsonObject): JsonObject {
            written += "$kind ${args["id"]}"
            return buildJsonObject { put("ok", JsonPrimitive(true)) }
        }
        override suspend fun sendSms(to: String, text: String, sim: String?): JsonObject {
            sent += "$to:$text"
            return buildJsonObject { put("ok", JsonPrimitive(true)) }
        }
    }

    private var seq = 0
    private fun call(name: String, args: String) = ModelReply(listOf(Part.ToolCall("c${++seq}", name, args)), StopReason.ToolUse, null)
    private fun save(path: String) = call("image_save", """{"path":"$path"}""")
    private fun sms(to: String, text: String) = call("sms_send", """{"to":"$to","text":"$text"}""")
    private fun deleteContact(id: String) = call("phone_data_write", """{"kind":"contact_delete","id":"$id"}""")
    private val done get() = com.wangzan101.ultronpro.core.testing.answerReply("Okay")

    private fun loop(m: FakeModel, port: Gallery, gate: ConfirmationGate = ConfirmationGate()) = AgentLoop(
        m, toolDispatcher(LocScreen(), image = port, imageSaveEnabled = true, imageAskBeforeSave = true), "BASE", confirmations = gate,
    )

    private fun loop(m: FakeModel, phone: Phone) = AgentLoop(m, toolDispatcher(LocScreen(), phoneData = phone), "BASE", confirmations = ConfirmationGate())

    /** Run one mission and answer with [answer] each time you stop at confirmation; return the card to "the same person allowed" every confirmation. */
    private suspend fun TestScope.runAnswering(l: AgentLoop, answer: ConfirmChoice): List<Boolean> {
        val asked = mutableListOf<Boolean>()
        val run = async { l.run("Memory") }
        while (true) {
            advanceUntilIdle()
            val s = l.state.value as? TaskState.WaitingConfirmation ?: break
            asked += s.taskWide
            l.answerConfirmation(answer)
        }
        run.await()
        return asked
    }

    @Test fun sameKindIsNotAskedAgainAfterAllowingForTheTask() = runTest {
        val port = Gallery()
        val l = loop(FakeModel(save("/workspace/out/images/a.png"), save("/workspace/out/images/b.png"), done), port)
        // Only once. The card was "All the same"; both were in the bank
        assertEquals(listOf(true), runAnswering(l, ConfirmChoice.Task))
        assertEquals(listOf("/workspace/out/images/a.png", "/workspace/out/images/b.png"), port.saved)
    }

    @Test fun allowingOnceStillAsksTheNextTime() = runTest {
        val port = Gallery()
        val l = loop(FakeModel(save("/workspace/out/images/a.png"), save("/workspace/out/images/b.png"), done), port)
        assertEquals(listOf(true, true), runAnswering(l, ConfirmChoice.Once))
        assertEquals(2, port.saved.size)
    }

    @Test fun aNewTaskAsksAgain() = runTest {
        val port = Gallery()
        val gate = ConfirmationGate()
        val first = loop(FakeModel(save("/workspace/out/images/a.png"), done), port, gate)
        assertEquals(listOf(true), runAnswering(first, ConfirmChoice.Task))
        val second = loop(FakeModel(save("/workspace/out/images/b.png"), done), port, gate)
        assertEquals(listOf(true), runAnswering(second, ConfirmChoice.Task))
        assertEquals(2, port.saved.size)
    }

    @Test fun anotherKindIsStillAsked() {
        val gate = ConfirmationGate()
        val gallery = ConfirmationRequest(IrrevAction.other, "", "Save picture to album: a.png", null, "ultronpro:gallery")
        assertEquals(com.wangzan101.ultronpro.core.safety.gate.DeclareResult.Pending, gate.declare(gallery, gallery.app, taskWide = true))
        gate.decide(ConfirmChoice.Task, 1)
        // Similar: content (file name) is different
        assertTrue(gate.allowsForTask(gallery.copy(content = "Save picture to album: b.png")))
        // App, action, object, other type
        assertFalse(gate.allowsForTask(gallery.copy(app = "ultronpro:movies")))
        assertFalse(gate.allowsForTask(gallery.copy(action = IrrevAction.delete)))
        assertFalse(gate.allowsForTask(gallery.copy(target = "Zhang San")))
        // Zhang San-hai and Lee Si-hai are not the same
        val toZhang = ConfirmationRequest(IrrevAction.send, "Zhang San", "See you tomorrow", null, "ultronpro:x")
        gate.declare(toZhang, toZhang.app, taskWide = true)
        gate.decide(ConfirmChoice.Task, 2)
        assertTrue(gate.allowsForTask(toZhang.copy(content = "I'll change it to the day after tomorrow")))
        assertFalse(gate.allowsForTask(toZhang.copy(target = "Li Siu")))
    }

    // Texting, deleting, asking the user; consenting to do so
    @Test fun smsAndSingleDeletesAskFirst() = runTest {
        val phone = Phone()
        val l = loop(FakeModel(sms("10086", "Call-checking"), deleteContact("A"), done), phone)
        assertEquals(listOf(false, false), runAnswering(l, ConfirmChoice.Once))
        assertEquals(listOf("10086: Telephone check"), phone.sent)
        assertEquals(1, phone.written.size)
    }

    @Test fun deniedSmsAndDeleteDoNotRun() = runTest {
        val phone = Phone()
        val l = loop(FakeModel(sms("10086", "Call-checking"), deleteContact("A"), done), phone)
        assertEquals(listOf(false, false), runAnswering(l, ConfirmChoice.Deny))
        assertTrue(phone.sent.isEmpty())
        assertTrue(phone.written.isEmpty())
    }

    @Test fun onlySpendingMoneyDoesNotOfferIt() {
        val ask = ConfirmationRequest(IrrevAction.other, "", "x", null, "ultronpro:x")
        assertTrue(Risk(ActionRisk.Change, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.External, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Irreversible, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Unknown, ask = ask).taskWide)
        assertTrue(PhoneDataWrite.approvalRisk(buildJsonObject { put("kind", JsonPrimitive("app")); put("op", JsonPrimitive("clear_data")) }).taskWide)
        // No money paid; no money declared on screen (only when paid) or paid, see PaymentOnlyAskTest
        assertFalse(Risk(ActionRisk.Change, payment = true, ask = ask).taskWide)
        assertFalse(Risk(ActionRisk.Irreversible, payment = true).taskWide)

        // When the card didn't give it, it was only this time
        val gate = ConfirmationGate()
        gate.declare(ask, ask.app, taskWide = false)
        gate.decide(ConfirmChoice.Task, 1)
        assertFalse(gate.allowsForTask(ask))
    }
}
