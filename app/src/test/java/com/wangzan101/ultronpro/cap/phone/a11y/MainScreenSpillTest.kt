package com.wangzan101.ultronpro.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent
import com.wangzan101.ultronpro.cap.phone.a11y.MainScreenSpill.InUse
import com.wangzan101.ultronpro.cap.phone.a11y.MainScreenSpill.PullBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenSpillTest {
    private val since = 10_000L
    private val window = 6_000L
    private val launchers = setOf("com.home")
    private val home = launchers + "com.wangzan101.ultronpro"

    private fun arrival(
        task: Int = 7, pkg: String? = "com.chat", at: Long = since + 500, from: Int = MainScreenSpill.NEW,
        sameTask: Boolean = false, standard: Boolean = true, now: Int = MainScreenSpill.MAIN, user: Int = 0,
    ) = MainScreenSpill.Arrival(task, pkg, user, at, from, sameTask, standard, now)

    private fun decide(
        vararg a: MainScreenSpill.Arrival,
        topBefore: Int = 3,
        taps: List<MainScreenSpill.Tap> = emptyList(),
        userActiveBefore: Boolean = false,
    ) = MainScreenSpill.decide(a.toList(), since, window, topBefore, home, taps, launchers, userActiveBefore)

    @Test fun newTaskOnTheMainScreenRightAfterTheActionIsPulledBack() {
        assertEquals(listOf(PullBack(arrival())), decide(arrival()))
    }

    @Test fun backgroundTaskOnTheMainScreenBroughtToFrontIsPulledBackToo() {
        // The system pulls the existing App backstage task to the front desk, without creating a new task
        val a = arrival(from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(a)), decide(a))
    }

    @Test fun outsideTheWindowIsNotThisAction() {
        assertTrue(decide(arrival(at = since - 1)).isEmpty())
        assertTrue(decide(arrival(at = since + window + 1)).isEmpty())
    }

    @Test fun launcherUltronProAndNonStandardPagesAreNotSpills() {
        assertTrue(decide(arrival(pkg = "com.home")).isEmpty())
        assertTrue(decide(arrival(pkg = "com.wangzan101.ultronpro")).isEmpty())
        assertTrue(decide(arrival(standard = false)).isEmpty())
        assertTrue(decide(arrival(pkg = null)).isEmpty())
    }

    @Test fun taskMovedFromAnotherDisplayIsATakeoverNotASpill() {
        // Takeover (this task or another) is to move the task from the ULTRON-PRO screen to the main screen
        assertTrue(decide(arrival(from = 5)).isEmpty())
    }

    @Test fun taskNoLongerOnTheMainScreenIsLeftAlone() {
        assertTrue(decide(arrival(now = 5)).isEmpty())
        assertTrue(decide(arrival(now = -1)).isEmpty())
    }

    @Test fun userTappingTheMainScreenMeansTheUserOpenedIt() {
        val other = MainScreenSpill.Tap(since + 400, "com.other")
        assertTrue(decide(arrival(at = since + 900), taps = listOf(other)).isEmpty())
    }

    @Test fun userActivityJustBeforeTheActionIsConservative() {
        // The user just moved on the main screen before the action started (the two actions between are counted only, no specific time): attribution is unclear, no pull-back, and the user is using it
        val a = arrival(at = since + 900)
        assertEquals(listOf(InUse(a)), decide(a, userActiveBefore = true))
        // I didn't do it before: I pulled it back
        assertEquals(listOf(PullBack(a)), decide(a, userActiveBefore = false))
    }

    @Test fun systemTouchWithoutASemanticClickKeepsTheUsersAppOnTheMainScreen() {
        // If the system delivers a touch event, it is additional evidence to the control click
        assertTrue(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_TOUCH_INTERACTION_START))
        assertFalse(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))
        val touch = MainScreenSpill.Tap(since + 400, null)
        assertTrue(decide(arrival(at = since + 900), taps = listOf(touch)).isEmpty())
    }

    @Test fun returningHomeBeforeOpeningAnAppKeepsTheUsersAppOnTheMainScreen() {
        val desktop = arrival(task = 2, pkg = "com.home", at = since + 200, from = MainScreenSpill.MAIN)
        val opened = arrival(at = since + 900)
        // The main screen navigation of the desktop and the notice bar before the entry is clicked is sufficient to prove the user entrance
        assertTrue(decide(desktop, opened).isEmpty())
        // ULTRON-PRO 's own main screen page is not a desktop and cannot handle the real Agent spill as a user
        val ultronpro = arrival(task = 2, pkg = "com.wangzan101.ultronpro", at = since + 200, from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(opened)), decide(ultronpro, opened))
    }

    @Test fun switchingViaRecentsOrNonStandardNavKeepsTheUsersAppOnTheMainScreen() {
        // standard=false also confirms user switch application on main screen when the latest task is carried by an independent system component (not in homePackages)
        val recents = arrival(task = 2, pkg = "com.android.systemui", at = since + 200, from = MainScreenSpill.MAIN, standard = false)
        val opened = arrival(at = since + 900)
        assertTrue(decide(recents, opened).isEmpty())
        // Non-standard pages moved from the virtual screen are not counted when the user navigates the home screen
        val fromVirtual = arrival(task = 2, pkg = "com.android.systemui", at = since + 200, from = 5, standard = false)
        assertEquals(listOf(PullBack(opened)), decide(fromVirtual, opened))
    }

    @Test fun typingInTheArrivedAppKeepsItOnTheMainScreen() {
        assertTrue(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED))
        val a = arrival(pkg = "com.tencent.mm", at = since + 900)
        val typing = MainScreenSpill.Tap(since + 1_200, "com.tencent.mm")
        assertEquals(listOf(InUse(a)), decide(a, taps = listOf(typing)))
    }

    @Test fun userActiveDetectsMainScreenInteractionsAfterArming() {
        // No baseline (-1) and inactive before action: no error
        assertFalse(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = -1L, currentInteractions = 5L))
        // Count unchanged: remain inactive
        assertFalse(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = 5L, currentInteractions = 5L))
        // The main screen interaction count increases during lateSpill: it will be processed conservatively according to user activity immediately, and the frozen false will no longer be used.
        assertTrue(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = 5L, currentInteractions = 6L))
        // Keep true as it was active
        assertTrue(MainScreenSpill.userActive(userActiveBefore = true, baselineInteractions = 5L, currentInteractions = 5L))
    }

    @Test fun userTappingThePopupItselfLeavesItThere() {
        // The user clicks on the window when it comes up (point on screen): the user is using it, not moving
        val a = arrival(at = since + 900)
        assertEquals(listOf(InUse(a)), decide(a, taps = listOf(MainScreenSpill.Tap(since + 1_500, "com.chat"))))
        // Other App windows: I don't know, move back as usual
        assertEquals(1, decide(a, taps = listOf(MainScreenSpill.Tap(since + 1_500, "com.other"))).size)
    }

    @Test fun previousTopComingBackIsNotASpill() {
        // The one that moved out, the top one was exposed
        assertTrue(decide(arrival(task = 3, from = MainScreenSpill.MAIN), topBefore = 3).isEmpty())
    }

    @Test fun newPageInTheAppTheUserIsUsingIsReportedNotMoved() {
        val a = arrival(task = 3, sameTask = true, from = MainScreenSpill.MAIN)
        assertEquals(listOf(InUse(a)), decide(a, topBefore = 3))
    }

    @Test fun systemQuestionIsLeftForTheUserAndNothingElseIs() {
        val leave = MainScreenSpill.Handling.LeaveForUser
        val move = MainScreenSpill.Handling.Move
        // The system chooser, or the options in the window of the system package, are available to users for the two-fold App: selection, never remove, never reopen
        assertEquals(leave, MainScreenSpill.handling(systemPackage = true, systemPicker = true, optionsMatch = false))
        assertEquals(leave, MainScreenSpill.handling(systemPackage = true, systemPicker = false, optionsMatch = true))
        // System Settings type of regular system page, regular App: to be moved back
        assertEquals(move, MainScreenSpill.handling(systemPackage = true, systemPicker = false, optionsMatch = false))
        assertEquals(move, MainScreenSpill.handling(systemPackage = false, systemPicker = false, optionsMatch = true))
    }

    @Test fun appPickedByTheUserIsWhatCameUpAfterTheQuestionClosed() {
        val gone = since + 20_000
        val chooser = arrival(task = 8, pkg = "android", at = since + 300)
        val picked = arrival(task = 9, at = gone - 200)
        val pick = { list: List<MainScreenSpill.Arrival> -> MainScreenSpill.picked(list, 8, gone, 1_000, 3_000, 3, home) }
        assertEquals(picked, pick(listOf(chooser, picked)))
        // The user just asked for the option
        assertEquals(picked, MainScreenSpill.picked(listOf(picked), 8, gone, 1_000, 3_000, 3, home))
        // The original one exposed after closing the selection box does not count: the user closed the question
        assertEquals(null, pick(listOf(chooser, arrival(task = 3, at = gone, from = MainScreenSpill.MAIN))))
        // The selection box came out long before it was shut down
        assertEquals(null, pick(listOf(arrival(task = 9, at = gone - 5_000))))
        // The App that was originally on the main screen backstage was pulled to the front desk: the selected one
        val existing = arrival(task = 12, at = gone + 400, from = MainScreenSpill.MAIN, user = 128)
        assertEquals(existing, pick(listOf(chooser, existing)))
    }

    @Test fun pickedAppNeedsTheUserForAPasswordOrASecureUnreadablePage() {
        assertTrue(MainScreenSpill.needsUser(passwordField = true, readable = true, secureWindow = false))
        assertTrue(MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = true))
        // The tree can't read anything. App doesn't have to be handled by the user. Move back as usual
        assertEquals(false, MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = false))
        assertEquals(false, MainScreenSpill.needsUser(passwordField = false, readable = true, secureWindow = false))
    }

    @Test fun accountServiceWithoutLauncherIsAUserStep() {
        val auth = setOf("com.example.accounts", "com.example.chat")
        // System account login service: a certifier is registered, no desktop icon is available, a credit mark is passed on the main screen, a full page screen is validated, and no password box is left to the user
        assertTrue(MainScreenSpill.authenticatorUi("com.example.accounts", auth, hasLauncher = false))
    }

    @Test fun authenticatorAppWithLauncherIsMovedBackAsBefore() {
        val auth = setOf("com.example.accounts", "com.example.chat")
        // Chat App registers the authenticationer for the sync contacts, but it has desktop icons: session, sharing page on the main screen, moving back and forth as usual, without leaving the authentication
        assertFalse(MainScreenSpill.authenticatorUi("com.example.chat", auth, hasLauncher = true))
        // Packages that are not authenticators and do not have desktop icons are not counted
        assertFalse(MainScreenSpill.authenticatorUi("com.example.helper", auth, hasLauncher = false))
    }

    @Test fun oneVerdictPerTaskInOrder() {
        val chooser = arrival(task = 8, pkg = "android", at = since + 300)
        val first = arrival(task = 7, at = since + 200)
        val again = arrival(task = 7, at = since + 600, sameTask = true, from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(chooser), PullBack(again)), decide(again, first, chooser))
    }

    private fun starter(pkg: String, from: String) = """
ACTIVITY MANAGER STARTER (dumpsys activity starter)
mLastHomeActivityStartRecord:
  packageName=com.home processName=com.home
  launchedFromUid=0 launchedFromPackage=null launchedFromFeature=null userId=0
mLastStarter:
  mCurrentUser=0
  mStartActivity:
    packageName=$pkg processName=$pkg
    launchedFromUid=10100 launchedFromPackage=$from launchedFromFeature=null userId=0
    Intent { act=android.intent.action.MAIN cat=[android.intent.category.LAUNCHER] cmp=$pkg/.Main bnds=[10,20][30,40] }
"""

    @Test
    fun appTheUserOpenedFromALaunchSurfaceIsNotPulledBack() {
        val surfaces = launchers + "com.android.systemui"
        assertTrue(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.chat", "com.home")), surfaces))
        assertTrue(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.chat", "com.android.systemui")), surfaces))
        // If the task (assistant, other App) is started, the last start is not it, and cannot be read: it still counts as the action.
        assertFalse(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.chat", "com.android.shell")), surfaces))
        assertFalse(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.mail", "com.home")), surfaces))
        assertFalse(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart("no starter"), surfaces))
    }
}
