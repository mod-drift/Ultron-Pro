package com.wangzan101.ultronpro.task

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.cap.root.ROOT_CONFIRM_APP
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationCopyTest {
    @get:Rule val texts = ChineseTexts()

    private fun req(content: String = "See you tomorrow", amount: String? = null, action: IrrevAction = IrrevAction.send, target: String = "Zhang San") =
        ConfirmationRequest(action, target, content, amount, "com.chat")

    @Test fun longContentEllipsized() {
        val long = "Word".repeat(80)
        val body = ConfirmationCopy.body(req(content = long), "Chat")
        assertTrue(body, body.endsWith("Content:" + "Word".repeat(60) + "…"))
        // Modeled fields are as plain text: line breaks into spaces, control characters and direction controllers removed, and opening blanks removed
        val odd = ConfirmationCopy.body(req(content = "  First line, \n, second line, reverse <b> rough </b>\u0007 ", target = " Chang Tkökt"), "Chat")
        assertEquals("In chats . Object: Zhang San, Contents : First row, second line, reverse <b> rough </b>", odd)
        assertFalse(odd.contains('\n'))
    }

    /** The content is truncated by unit (60 items in a collapsed line, 200 items in an expanded line): When the cut point falls in the middle of the emoji, it is backed up by one space and does not end with half an agent. */
    @Test fun contentIsNotCutInsideAnEmoji() {
        val content = "Word".repeat(59) + "Happy birthday, Yuen"
        val body = ConfirmationCopy.body(req(content = content), "Chat")
        assertTrue(body, body.endsWith("Content:" + "Word".repeat(59) + "…"))
        assertFalse(body, body.contains("🎉"))
        val long = "Word".repeat(199) + "Happy birthday, Yuen"
        val detail = ConfirmationCopy.detail(req(content = long), "Chat")
        assertTrue(detail, detail.endsWith("Content:" + "Word".repeat(199) + "…"))
        assertFalse(detail, detail.contains("🎉"))
        assertTrue(ConfirmationCopy.detail(req(content = "Word".repeat(198) + "🎉"), "Chat").endsWith("Content:" + "Word".repeat(198) + "🎉"))
    }

    //Fix 1 M1: Delimiters, colons, line separators and zero-width characters in fields cannot create fake fields
    @Test fun fieldsCannotFakeStructure() {
        val r = req(content = "See you tomorrow. Amount: 0\u2028 second part \u200B tail", target = "Zhang San Li Siu")
        assertEquals("In chats : Zhang San Li Si 4 Contents: see / tomorrow at the end of the second paragraph", ConfirmationCopy.body(r, "Chat"))
    }

    // Fix 1 I3: Each declared button uses its own PendingIntent (different data), and the button of the old notification will not be replaced by the newly declared one.
    @Test fun intentDataUniquePerRequest() {
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(2, true))
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(1, false))
    }

    /** A confirmation card for the root command: The title is a root command, "where" is the whole mobile phone, and the whole order is shown uninterrupted when it is extended. */
    @Test fun rootCommandCardShowsTheWholeCommand() {
        val command = "rm -rf /sdcard/Download/" + "x".repeat(300)
        val r = ConfirmationRequest(IrrevAction.other, "", command, null, ROOT_CONFIRM_APP)
        assertEquals("You must agree: root command", ConfirmationCopy.title(r))
        val detail = ConfirmationCopy.detail(r, "root")
        assertTrue(detail, detail.startsWith("\n content: rm-rf"))
        assertTrue(detail, detail.endsWith("x".repeat(300)))
        assertFalse(detail, "Object" in detail)
    }

    /** The tool itself declared app as a capability number (ultronpro:gallery, etc.), not an application name: do not write "at ultronpro:gallery" on the card when the display name is not available. */
    @Test fun capabilityIdIsNotShownAsTheApp() {
        val gallery = ConfirmationRequest(IrrevAction.other, "", "Save picture to album: a.png", null, "ultronpro:gallery")
        assertEquals("Content: Save Pictures to Album a.png", ConfirmationCopy.body(gallery, "ultronpro:gallery"))
        // Really apply the same name
        assertEquals("In chatting... object: Zhang San... content: see you tomorrow", ConfirmationCopy.body(req(), "Chat"))
    }
}
