package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.screen.uistate.PageDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageDialogsTest {
    private class Reply : DialogReply {
        val said = mutableListOf<String>()
        override fun accept(text: String?) { said += "accept:${text ?: "-"}" }
        override fun dismiss() { said += "dismiss" }
    }

    @Test fun dialogStaysPendingUntilAnswered() {
        val d = PageDialogs()
        val r = Reply()
        val confirm = PageDialog(PageDialog.CONFIRM, "Are you sure you want to delete it?")
        d.open(confirm, r)
        // I'm not sure
        assertEquals(confirm, d.current)
        assertTrue(r.said.isEmpty())
        assertEquals(DialogAnswer.Answered(confirm, accepted = true, textIgnored = false), d.answer(true, null))
        assertEquals(listOf("accept:-"), r.said)
        assertNull(d.current)
        assertEquals(DialogAnswer.NoDialog, d.answer(true, null))
        assertEquals("Just once", 1, r.said.size)
    }

    @Test fun promptTakesTextOrItsDefault() {
        val d = PageDialogs()
        val r = Reply()
        d.open(PageDialog(PageDialog.PROMPT, "Name", defaultText = "Visitors"), r)
        d.answer(true, "Ming")
        d.open(PageDialog(PageDialog.PROMPT, "Name", defaultText = "Visitors"), r)
        d.answer(true, null)
        assertEquals(listOf("accept: Xiaoming", "accept: visitors"), r.said)
    }

    @Test fun textOnANonPromptOrADismissIsReportedUnused() {
        val d = PageDialogs()
        val r = Reply()
        d.open(PageDialog(PageDialog.ALERT, "hi"), r)
        assertEquals(true, (d.answer(true, "x") as DialogAnswer.Answered).textIgnored)
        d.open(PageDialog(PageDialog.PROMPT, "Name"), r)
        assertEquals(true, (d.answer(false, "x") as DialogAnswer.Answered).textIgnored)
        assertEquals(listOf("accept:-", "dismiss"), r.said)
    }

    @Test fun aNewerDialogDismissesTheOlderOneAndCloseDismissesWhatIsLeft() {
        val d = PageDialogs()
        val first = Reply(); val second = Reply()
        d.open(PageDialog(PageDialog.CONFIRM, "One"), first)
        d.open(PageDialog(PageDialog.BEFORE_UNLOAD, "Two"), second)
        assertEquals(listOf("dismiss"), first.said)
        assertEquals("Two", d.current?.message)
        d.close()
        assertEquals(listOf("dismiss"), second.said)
        assertNull(d.current)
    }
}
