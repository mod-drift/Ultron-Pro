package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.settings.TaskTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Click on the fan-shaped entrance after opening the capsule: how to save the fixed four boxes, how to find out if you read it incorrectly, which buttons should be spelled out at this moment, and which dialogue should be sent to the four fixed boxes. Pure logic, no disk reading.
 */
class CapsuleLauncherTest {
    @get:Rule val texts = ChineseTexts()

    private val idle = CapsuleView.Shown(CapsuleKind.Idle, "")
    private val lastChat = CardView.Chat("c-old", title = "Tickets")

    private fun slots(items: List<ArcItem>) = items.filterIsInstance<ArcItem.Slot>().map { it.slot }

    @Test fun defaultsAreTheFixedFour() {
        val four = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }
        assertEquals(four, CapsuleLauncher.DEFAULT)
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse(null))
    }

    @Test fun formatRoundTrips() {
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.OpenUltronPro))
        assertEquals("NewChat,Talk,Saved:t1,OpenUltronPro", CapsuleLauncher.format(mine))
        assertEquals(mine, CapsuleLauncher.parse(CapsuleLauncher.format(mine)))
    }

    @Test fun miniAppSlotRoundTrips() {
        // The little apps have the same number as the usual tasks.:`MiniApp:<Numbering>`
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type))
        assertEquals("MiniApp:ledger-3f9a,Talk,Saved:t1,Type", CapsuleLauncher.format(mine))
        assertEquals(mine, CapsuleLauncher.parse(CapsuleLauncher.format(mine)))
        assertEquals("MiniApp:ledger-3f9a", CapsuleLauncher.key(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a")))
        // No number; old writings read as usual
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,MiniApp:"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,MiniApp"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,Ledger:x"))
        val old = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.OpenUltronPro))
        assertEquals(old, CapsuleLauncher.parse("NewChat,Talk,Saved:t1,OpenUltronPro"))
    }

    @Test fun miniAppSlotShowsItsName() {
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        // The name is read: In the name of the little app
        val named = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true, miniApps = mapOf("ledger-3f9a" to "Recording"))
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), "Recording"), named[0])
        // Not yet read: The grid is left, the "Small App" is used to cover the floor, not deleted
        val unknown = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true)
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), "Small applications"), unknown[0])
        // Read but not this little app: the same as the deleted usual task, and replace it with the default entry for the 4Gri
        val gone = CapsuleLauncher.resolve(mine, emptyList(), canTalk = true, miniApps = emptyMap())
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), gone[0])
    }

    @Test fun brokenStringFallsBackToDefault() {
        // Not four, duplicated, unrecognizable: default to whole portion, do not spell half portion
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("Talk,Talk,Type,Favorites"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("x,y,z,w"))
        // I don't recognize a regular job without a number
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,Saved:"))
    }

    @Test fun urgentDoesNotOpenTheArc() {
        listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedTakeover, CapsuleKind.NeedAnswer, CapsuleKind.NeedStep, CapsuleKind.HandedOver)
            .forEach { assertFalse(it.name, CapsuleLauncher.opensArc(it)) }
        listOf(CapsuleKind.Running, CapsuleKind.Done, CapsuleKind.Notice, CapsuleKind.KeptPage, CapsuleKind.Idle)
            .forEach { assertTrue(it.name, CapsuleLauncher.opensArc(it)) }
    }

    @Test fun urgentClosesTheArc() {
        // The fan is turned into an emergency when it's open: put it away; it's not an emergency or the fan is not open: it's not moving
        assertTrue(CapsuleLauncher.closesOnChange(true, CapsuleKind.NeedConfirm))
        assertFalse(CapsuleLauncher.closesOnChange(true, CapsuleKind.Running))
        assertFalse(CapsuleLauncher.closesOnChange(false, CapsuleKind.NeedConfirm))
    }

    @Test fun idleHasNoStatusItem() {
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(5, items.size)
        assertEquals(CapsuleLauncher.DEFAULT, slots(items))
        assertEquals(ArcItem.Hide, items.last())
        // The label is a word for people to read
        assertEquals(listOf("Ask this screen", "Talk", "Typing", "Common Tasks"), items.filterIsInstance<ArcItem.Slot>().map { it.label })
    }

    @Test fun runningAddsStatusOnTop() {
        val view = CapsuleView.Shown(CapsuleKind.Running, "I'm working on it", count = 1)
        val items = CapsuleLauncher.items(view, "Booking for Saturday", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(ArcItem.Status(CapsuleKind.Running, "Booking for Saturday"), items[0])
        assertEquals(6, items.size)
        assertEquals(ArcItem.Hide, items.last())
    }

    @Test fun unseenResultStaysInTheArcAfterIdle() {
        val done = CardRun(CapsuleRun("a", "c-a", TaskState.Succeeded("Okay"), goal = "I'll book two tickets for Saturday"), CapsuleKind.Done, "")
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertEquals(ArcItem.Result(CapsuleKind.Done, "Booked Saturday tickets, two", "c-a"), items[0])
        assertEquals("Look, we're gonna have to book the tickets on Saturday, two tickets, and we're done", CapsuleLauncher.statusLabel((items[0] as ArcItem.Result).status))
        assertEquals(CapsuleLauncher.DEFAULT, slots(items))
        // There's a new one running: progress, follow
        val running = CapsuleView.Shown(CapsuleKind.Running, "I'm working on it", count = 1, runKey = "b")
        val busy = CapsuleLauncher.items(running, "- Get toothpaste", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertEquals(listOf(ArcItem.Status(CapsuleKind.Running, "- Get toothpaste"), ArcItem.Result(CapsuleKind.Done, "Booked Saturday tickets, two", "c-a")), busy.take(2))
        // The capsule is talking about that. It's only the state entrance
        val lingering = CapsuleView.Shown(CapsuleKind.Done, "It's done", runKey = "a")
        val once = CapsuleLauncher.items(lingering, "Booking for Saturday", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertTrue(once.none { it is ArcItem.Result })
    }

    @Test fun noticeStatusCarriesCount() {
        val view = CapsuleView.Shown(CapsuleKind.Notice, "", count = 3)
        val items = CapsuleLauncher.items(view, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(ArcItem.Status(CapsuleKind.Notice, null, 3), items[0])
    }

    @Test fun deletedSavedTaskFallsBackToDefault() {
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.OpenUltronPro))
        val saved = listOf(RecommendedTask("t1", "Check the delivery", "Check the delivery for me"))
        val items = CapsuleLauncher.items(idle, null, mine, saved, canTalk = true)
        val got = items.filterIsInstance<ArcItem.Slot>()
        // The deleted one: the first one is not at the four-legged default entrance
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), got[2].slot)
        // The one that's still here with the task title
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.Saved, "t1"), "Check the delivery"), got[1])
        assertEquals(4, got.size)
    }

    @Test fun deletedSavedTaskNeverDropsAnEntry() {
        // The default entry for this position is already in place: no bump, not many
        val mine = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(
            listOf(LaunchEntry.Type, LaunchEntry.Talk, LaunchEntry.AskScreen, LaunchEntry.Favorites),
            slots(CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true)).map { it.entry },
        )
        // Two deleted: one each, and one without bumping into the other
        val two = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "a"), LaunchSlot(LaunchEntry.Saved, "b"), LaunchSlot(LaunchEntry.Type))
        assertEquals(
            listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Favorites, LaunchEntry.Type),
            slots(CapsuleLauncher.items(idle, null, two, emptyList(), canTalk = true)).map { it.entry },
        )
    }

    @Test fun deletedSavedTaskUsesAnExtraOnceEveryDefaultIsTaken() {
        // No need to speak when you don't have a voice: the other three default entrances are in Beagle, instead of the first one that hasn't been used
        val mine = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        assertEquals(listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.NewChat)),
            CapsuleLauncher.resolve(mine, emptyList(), canTalk = false))
        assertEquals(4, slots(CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = false)).size)
        // The default entrance is occupied, and the new conversation is in the booth: Go back
        val more = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Saved, "gone"))
        val noTalk = listOf(LaunchSlot(LaunchEntry.Favorites)) + more.drop(1)
        assertEquals(LaunchSlot(LaunchEntry.Talk), CapsuleLauncher.resolve(more, emptyList(), canTalk = true)[3])
        assertEquals(LaunchSlot(LaunchEntry.Favorites), CapsuleLauncher.resolve(more, emptyList(), canTalk = false)[3])
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), CapsuleLauncher.resolve(noTalk, emptyList(), canTalk = false)[3])
        val full = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        assertEquals(LaunchSlot(LaunchEntry.Type), CapsuleLauncher.resolve(full, emptyList(), canTalk = false)[3])
        val extras = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        val withNewChat = listOf(LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(LaunchSlot(LaunchEntry.NewChat), CapsuleLauncher.resolve(extras, emptyList(), canTalk = false)[3])
        assertEquals(LaunchSlot(LaunchEntry.NewChat), CapsuleLauncher.resolve(withNewChat, emptyList(), canTalk = false)[0])
    }

    @Test fun talkIsDroppedWhenVoiceIsOff() {
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = false)
        assertTrue(slots(items).none { it.entry == LaunchEntry.Talk })
        assertEquals(4, items.size)
        // The one that was deleted was not a useless one
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenUltronPro))
        val swapped = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = false)
        assertEquals(listOf(LaunchEntry.NewChat, LaunchEntry.AskScreen, LaunchEntry.Type, LaunchEntry.OpenUltronPro), slots(swapped).map { it.entry })
        val noAsk = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenUltronPro))
        assertEquals(listOf(LaunchEntry.AskScreen, LaunchEntry.Favorites, LaunchEntry.Type, LaunchEntry.OpenUltronPro),
            slots(CapsuleLauncher.items(idle, null, noAsk, emptyList(), canTalk = false)).map { it.entry })
    }

    @Test fun unpinningADeletedMiniAppFillsTheSlotWithAFreeEntry() {
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        // The box is stored as a default entry for the four gr when the application is deleted, as does the settings page, the fan by "deleted"
        assertEquals(CapsuleLauncher.resolve(mine, emptyList(), canTalk = true, miniApps = emptyMap()), CapsuleLauncher.unpin(mine, "ledger-3f9a", canTalk = true))
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), CapsuleLauncher.unpin(mine, "ledger-3f9a", canTalk = true)[0])
        // The usual application, the usual one, is still; return as it is when it's not nailed
        val two = listOf(LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.MiniApp, "b-0002"), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type))
        assertEquals(listOf(LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type)),
            CapsuleLauncher.unpin(two, "b-0002", canTalk = true))
        assertEquals(two, CapsuleLauncher.unpin(two, "c-0003", canTalk = true))
        // You don't change "talk" to "talk" without saying it
        val noAsk = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenUltronPro))
        assertEquals(LaunchSlot(LaunchEntry.Favorites), CapsuleLauncher.unpin(noAsk, "a-0001", canTalk = false)[1])
    }

    @Test fun tapLabelSaysTheCapsuleOpensShortcuts() {
        // I've been able to see the screens, and I've been able to see them, and I've been able to see them
        for (kind in listOf(CapsuleKind.Idle, CapsuleKind.Running, CapsuleKind.Held, CapsuleKind.Done, CapsuleKind.Failed, CapsuleKind.KeptPage, CapsuleKind.Notice)) {
            assertEquals(kind.name, "Expand the entrance", CapsuleLauncher.tapLabel(kind, noteOpensUltronPro = false))
        }
        // It's urgent. When you hand it over, you can open the card as usual
        for (kind in listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer, CapsuleKind.NeedTakeover, CapsuleKind.NeedStep, CapsuleKind.HandedOver)) {
            assertEquals(kind.name, "Let's see this thing out", CapsuleLauncher.tapLabel(kind, noteOpensUltronPro = false))
        }
        // The capsule is flashing and it opens, and it's always the same as before
        assertEquals("Open ULTRON-PRO", CapsuleLauncher.tapLabel(CapsuleKind.Idle, noteOpensUltronPro = true))
    }

    @Test fun statusLabelReadsTheState() {
        assertEquals("- Watch the progress. - Book the tickets on Saturday", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Running, "Booking for Saturday")))
        assertEquals("Look, we're gonna have a Saturday ticket", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Done, "Booking for Saturday")))
        assertEquals("Read the backstage pages", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.KeptPage, null)))
        assertEquals("Check out the 3", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Notice, null, 3)))
        assertEquals("Look, we're gonna have a Saturday ticket, and it's not working", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Failed, "Booking for Saturday")))
        assertEquals("Check the results", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Cancelled, "Booking for Saturday")))
        assertEquals("- Watch the progress. - Book the tickets on Saturday", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Held, "Booking for Saturday")))
    }

    @Test fun statusLabelWithoutTitleDropsTheTitle() {
        // No empty "..." when the task name is not available (or only blanks)
        assertEquals("Watch the progress", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Running, null)))
        assertEquals("Watch the progress", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Held, "  ")))
        assertEquals("Look at the results", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Done, null)))
        assertEquals("Look at the results. It didn't work", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Failed, "")))
    }

    @Test fun targetIsFreshWhileATaskIsActive() {
        val run = CapsuleRun(key = "r1", conversationId = "c1", state = TaskState.Idle)
        val running = CardRun(run, CapsuleKind.Running, "I'm working on it")
        val done = CardRun(run, CapsuleKind.Done, "It's done")
        assertEquals(CardView.Chat(null, fresh = true), CapsuleLauncher.target(listOf(done, running), lastChat))
        assertEquals(lastChat, CapsuleLauncher.target(listOf(done), lastChat))
        assertEquals(lastChat, CapsuleLauncher.target(emptyList(), lastChat))
    }

    @Test fun savedTaskWithoutBlanksIsSentStraightAway() {
        assertEquals(SavedAction.Send, CapsuleLauncher.savedAction(RecommendedTask("t", "Check the delivery", "Check the delivery", fillIn = false)))
        // Marks the blanks to fill in, the hints are not to be filled in: there is no fill-out, just send them (same as the dialogue page)
        assertEquals(SavedAction.Send, CapsuleLauncher.savedAction(RecommendedTask("t", "Check the delivery", "Check the delivery", fillIn = true)))
    }

    @Test fun savedTaskWithBlanksOpensTheCardToFill() {
        assertEquals(SavedAction.Fill, CapsuleLauncher.savedAction(RecommendedTask("t", "Check the delivery", "Check for delivery", fillIn = true)))
    }

    @Test fun aRunningTaskSkipsTheIdleLoad() {
        val running = CardRun(CapsuleRun(key = "r1", conversationId = "c1", state = TaskState.Idle), CapsuleKind.Running, "I'm working on it")
        val done = CardRun(CapsuleRun(key = "r2", conversationId = "c2", state = TaskState.Idle), CapsuleKind.Done, "It's done")
        // There's a mission going on: it's a new conversation without reading the disk. It's on the light
        assertEquals(CardView.Chat(null, fresh = true), CapsuleLauncher.busyTarget(listOf(done, running)))
        // Not doing it: the one that goes after the free card
        assertEquals(null, CapsuleLauncher.busyTarget(listOf(done)))
        assertEquals(null, CapsuleLauncher.busyTarget(emptyList()))
    }

    @Test fun launchIsDroppedWhenTheCapsuleTurnsUrgentOrGoes() {
        // The capsule that read the disk became an emergency, handed it to you, or it was gone: not now
        listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer, CapsuleKind.NeedStep, CapsuleKind.NeedTakeover, CapsuleKind.HandedOver)
            .forEach { assertFalse(it.name, CapsuleLauncher.keepsLaunch(it)) }
        assertFalse(CapsuleLauncher.keepsLaunch(null))
        listOf(CapsuleKind.Idle, CapsuleKind.Running, CapsuleKind.Done, CapsuleKind.Notice, CapsuleKind.KeptPage)
            .forEach { assertTrue(it.name, CapsuleLauncher.keepsLaunch(it)) }
    }

    @Test fun savedFillCannotSendUntilEveryBlankIsFilled() {
        val fill = SavedFill(RecommendedTask("t", "Sending things", "Send {{items} to {address}}", fillIn = true))
        assertEquals(listOf("Items", "Address"), fill.fields)
        assertEquals(null, fill.text)
        assertEquals(null, fill.with(0, "Books").text)
        // Only the spaces don't count
        assertEquals(null, fill.with(0, "Books").with(1, "  ").text)
        val text = fill.with(0, "Books").with(1, "Beijing").text
        assertEquals("Send the book to Beijing", text)
        assertFalse(text!!.contains("{{"))
    }

    @Test fun savedFillWithTooManyBlanksNeverSends() {
        val prompt = (1..TaskTemplate.MAX_FIELDS + 1).joinToString(" ") { "{Keytköt}" }
        var fill = SavedFill(RecommendedTask("t", "Too much", prompt, fillIn = true))
        assertTrue(fill.tooMany)
        assertEquals(TaskTemplate.MAX_FIELDS, fill.fields.size)
        fill.fields.indices.forEach { fill = fill.with(it, "x") }
        assertEquals(null, fill.text)
    }

    @Test fun candidatesSkipWhatIsAlreadyInTheFour() {
        val saved = listOf(RecommendedTask("t1", "Check the delivery", "Check the delivery"), RecommendedTask("t2", "Order takeout", "Order takeout"))
        val mine = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "t2"), LaunchSlot(LaunchEntry.Favorites))
        // New conversations, voice calls, ULTRON-PRO, open ULTRON-PRO, every common task, default four not four; already gone in four
        assertEquals(
            listOf(
                LaunchSlot(LaunchEntry.VoiceCall), LaunchSlot(LaunchEntry.Teach), LaunchSlot(LaunchEntry.OpenUltronPro),
                LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Talk),
            ),
            CapsuleLauncher.candidates(mine, saved),
        )
    }

    @Test fun replacingASlotNeverMakesADuplicate() {
        val four = CapsuleLauncher.DEFAULT
        assertEquals(
            listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites)),
            CapsuleLauncher.replace(four, 0, LaunchSlot(LaunchEntry.NewChat)),
        )
        // Instead of the existing, transfrontier: the same as always, there are always four that do not repeat
        assertEquals(four, CapsuleLauncher.replace(four, 0, LaunchSlot(LaunchEntry.Talk)))
        assertEquals(four, CapsuleLauncher.replace(four, 4, LaunchSlot(LaunchEntry.NewChat)))
        assertEquals(four, CapsuleLauncher.replace(four, -1, LaunchSlot(LaunchEntry.NewChat)))
    }

    @Test fun reorderFollowsTheDraggedKeys() {
        val four = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Favorites))
        val keys = four.map(CapsuleLauncher::key)
        assertEquals(listOf("Type", "Saved:t1", "Talk", "Favorites"), keys)
        assertEquals(listOf(four[1], four[0], four[2], four[3]), CapsuleLauncher.reorder(four, listOf(keys[1], keys[0], keys[2], keys[3])))
        // It is not an arrangement of these four grids (less, more, unrecognizable): remain unchanged
        assertEquals(four, CapsuleLauncher.reorder(four, keys.take(3)))
        assertEquals(four, CapsuleLauncher.reorder(four, listOf(keys[0], keys[0], keys[2], keys[3])))
        assertEquals(four, CapsuleLauncher.reorder(four, listOf("NewChat", keys[1], keys[2], keys[3])))
    }

    @Test fun holdToTalkOffMakesLongPressDoNothing() {
        assertEquals(CapsuleLongPress.Talk, CapsuleLauncher.longPress(canTalk = true, holdToTalk = true))
        // Turns off the "long duct-tape": long do nothing
        assertEquals(CapsuleLongPress.Ignore, CapsuleLauncher.longPress(canTalk = true, holdToTalk = false))
        // I can't even talk
        assertEquals(CapsuleLongPress.Tap, CapsuleLauncher.longPress(canTalk = false, holdToTalk = true))
        assertEquals(CapsuleLongPress.Tap, CapsuleLauncher.longPress(canTalk = false, holdToTalk = false))
    }
}
