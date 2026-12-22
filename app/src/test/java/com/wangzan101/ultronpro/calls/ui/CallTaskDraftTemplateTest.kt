package com.wangzan101.ultronpro.calls.ui

import com.wangzan101.ultronpro.calls.templates.CallTemplate
import com.wangzan101.ultronpro.core.calls.PhoneCallScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallTaskDraftTemplateTest {
    private val booking = CallTemplate("t1", "Booking", "I'll book you two Friday night", PhoneCallScene.Restaurant.id, "13800000000", "Downstairs, the chute")

    @Test fun usingATemplateFillsTheTaskSceneAndAnEmptyNumber() {
        val draft = CallTaskDraft()
        draft.questions = "Old problem"
        assertTrue(draft.wouldReplaceTask(booking))
        draft.useTemplate(booking)
        assertEquals("I'll book you two Friday night", draft.goal)
        assertEquals("", draft.questions)
        assertEquals(PhoneCallScene.Restaurant, draft.sceneKind)
        assertEquals("13800000000", draft.number)
        assertEquals("Downstairs, the chute", draft.contactName)
        // Change the number to another one. Contact name no longer follows
        draft.number = "13900000000"
        assertEquals("", draft.contactName)
    }

    @Test fun aDifferentNumberIsOnlyReplacedWhenAsked() {
        val draft = CallTaskDraft()
        draft.number = "13900000000"
        assertTrue(draft.templateNumberConflict(booking))
        draft.useTemplate(booking, withNumber = false)
        assertEquals("13900000000", draft.number)
        draft.number = "138 0000 0000"
        assertFalse(draft.templateNumberConflict(booking))
    }

    @Test fun sceneSurvivesSavedStateAndClearUndo() {
        val draft = CallTaskDraft().apply { useTemplate(booking) }
        val restored = with(CallTaskDraft.Saver) { restore(androidx.compose.runtime.saveable.SaverScope { true }.save(draft)!!) }!!
        assertEquals(draft.snapshotFields(), restored.snapshotFields())
        assertEquals("Downstairs, the chute", restored.contactName)
        val cleared = draft.clearText()!!
        assertEquals("", draft.scene)
        assertTrue(draft.undoClear(cleared))
        assertEquals(PhoneCallScene.Restaurant, draft.sceneKind)
        assertEquals("Downstairs, the chute", draft.contactName)
    }
}
