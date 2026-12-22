package com.wangzan101.ultronpro.task.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import android.util.Log
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.DEEPSEEK_OFF_PEAK_WINDOWS
import com.wangzan101.ultronpro.core.trigger.ExecutionWindow
import com.wangzan101.ultronpro.core.trigger.toPlanDraft
import com.wangzan101.ultronpro.core.trigger.newPlanDraft
import com.wangzan101.ultronpro.i18n.uiLocale
import kotlin.system.measureTimeMillis
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState
import com.wangzan101.ultronpro.task.FileTriggerStore
import com.wangzan101.ultronpro.task.TriggerRuntime
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.util.UUID
import com.wangzan101.ultronpro.settings.ui.models.pick
import com.wangzan101.ultronpro.settings.ui.models.use

@RunWith(AndroidJUnit4::class)
class PlanEditorDialogTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private fun show(original: TriggerDefinition? = null, saved: MutableList<TriggerDefinition>) {
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                PlanEditorDialog(original, "new-thread", onDismiss = {}, onSave = saved::add, use24Hour = use24Hour)
            }
        }
    }

    private var use24Hour = true

    @Test fun notificationWarningOnlyAppliesToFixedReminders() {
        val mode = InstrumentationRegistry.getArguments().getString("reminderNotifications")
        org.junit.Assume.assumeTrue(mode == "on" || mode == "off")
        show(saved = mutableListOf())
        val warning = compose.onNodeWithTag("reminder-notifications-off")
        warning.assertDoesNotExist()
        compose.onNodeWithTag("plan-editor-reminder").performClick()
        if (mode == "off") warning.assertIsDisplayed() else warning.assertDoesNotExist()
        compose.onNodeWithTag("plan-editor-task").performClick()
        warning.assertDoesNotExist()
    }

    @Test fun multipleDailyClocksShowNextRunAndSurviveEditing() {
        val original = TriggerDefinition("multi", "owner", "Organisation", System.currentTimeMillis() + 3_600_000,
            calendarTime = "08:00", calendarZone = "Asia/Shanghai", reminderText = "Organisation")
        val saved = mutableListOf<TriggerDefinition>()
        show(original, saved)
        // Add two more daily times via the time picker
        compose.onNodeWithTag("plan-editor-clock-add").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-time-ok").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-clock-add").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-time-ok").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-next").performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        java.io.File(context.getExternalFilesDir(null), "schedule357-preview.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("multi", saved.single().id)
        assertEquals("owner", saved.single().threadId)
        assertEquals(listOf("08:00", "09:00", "10:00"), saved.single().calendarClocks())
    }

    @Test fun createsFromVisibleFormWithNextRunLine() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)

        compose.onNodeWithTag("plan-editor-content").performTextInput("Checking for weather")
        compose.onNodeWithTag("plan-editor-next").assertExists()
        compose.onNodeWithTag("plan-editor-interval").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-interval-minutes").performScrollTo().performTextClearance()
        compose.onNodeWithTag("plan-editor-interval-minutes").performTextInput("90")
        compose.onNodeWithTag("plan-editor-next").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)

        val plan = saved.single()
        assertEquals("Checking for weather", plan.goal)
        assertEquals("new-thread", plan.threadId)
        assertNotEquals("new-thread", plan.id)
        assertEquals(90 * 60_000L, plan.intervalMs)
    }

    @Test fun editsExistingPlanWithoutChangingOwnership() {
        val original = TriggerDefinition(
            "existing-id", "existing-thread", "old task",
            Instant.parse("2099-01-01T00:00:00Z").toEpochMilli(),
            conditionGoal = "Ready",
        )
        val saved = mutableListOf<TriggerDefinition>()
        show(original, saved)

        compose.onNodeWithTag("plan-editor-content").performTextClearance()
        compose.onNodeWithTag("plan-editor-content").performTextInput("New Task")
        compose.onNodeWithTag("plan-editor-daily").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)

        val plan = saved.single()
        assertEquals("existing-id", plan.id)
        assertEquals("existing-thread", plan.threadId)
        assertEquals("New Task", plan.goal)
        assertEquals("09:00", plan.calendarTime)
        assertEquals("Ready", plan.conditionGoal)
    }

    @Test fun switchingToFixedReminderRemovesCondition() {
        val original = TriggerDefinition(
            "existing-id", "existing-thread", "old task",
            Instant.parse("2099-01-01T00:00:00Z").toEpochMilli(),
            conditionGoal = "Ready",
        )
        val saved = mutableListOf<TriggerDefinition>()
        show(original, saved)

        compose.onNodeWithTag("plan-editor-reminder").performClick()
        compose.onNodeWithTag("plan-editor-condition").assertDoesNotExist()
        compose.onNodeWithTag("plan-editor-save").performClick()

        val plan = saved.single()
        assertEquals("Old Task", plan.reminderText)
        assertEquals("Old Task", plan.goal)
        assertNull(plan.conditionGoal)
    }

    /** Half-priced time periods do not allow new tasks to be selected; previously created openings open "more" and keep the selection as usual (the next article). */
    @Test fun deepSeekOffPeakIsNotOfferedToNewPlans() {
        show(saved = mutableListOf())
        compose.onNodeWithTag("plan-editor-more").performScrollTo().performClick()
        compose.onNodeWithTag("plan-editor-window-custom").performScrollTo().assertExists()
        compose.onNodeWithTag("plan-editor-window-off-peak").assertDoesNotExist()
    }

    @Test fun deepSeekOffPeakStaysSelectedForPlansThatAlreadyUseIt() {
        val saved = mutableListOf<TriggerDefinition>()
        val original = TriggerDefinition("off-peak", "owner", "Checking for weather", System.currentTimeMillis() + 3_600_000,
            executionWindowZone = "UTC", executionWindows = DEEPSEEK_OFF_PEAK_WINDOWS)
        show(original, saved)
        compose.onNodeWithTag("plan-editor-window-off-peak").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("UTC", saved.single().executionWindowZone)
        assertEquals(DEEPSEEK_OFF_PEAK_WINDOWS, saved.single().executionWindows)
    }

    @Test fun customExecutionWindowCanCrossMidnight() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Checking for weather")
        compose.onNodeWithTag("plan-editor-more").performScrollTo().performClick()
        compose.onNodeWithTag("plan-editor-window-custom").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        // Start, end, clock selector, time zone follows this task
        compose.onNodeWithTag("plan-editor-window-start-pick").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-hour-23").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-minute-0").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").performClick()
        compose.onNodeWithTag("plan-editor-window-end-pick").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-hour-3").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-minute-0").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").performClick()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf(ExecutionWindow(23 * 60, 3 * 60)), saved.single().executionWindows)
        assertEquals(saved.single().executionWindowZone, saved.single().toPlanDraft().zone)
    }

    /**
     * The time for the newly created (or copied) one-time plan has expired: it is not allowed to be saved, and it is prompted to change it to the same time tomorrow. After the change, it can be saved.
     * Only check new times: when the editor has a plan but the time has not moved, the core specifically releases it (see next item), so the new draft is used here.
     */
    @Test fun pastOneShotTimeStaysInEditorUntilMovedToTomorrow() {
        val past = newPlanDraft(System.currentTimeMillis() - 3 * 3_600_000).copy(content = "Test")
        val saved = mutableListOf<TriggerDefinition>()
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                PlanEditorDialog(null, "new-thread", onDismiss = {}, onSave = saved::add, initialDraft = past, use24Hour = true)
            }
        }
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-error").performScrollTo().assertExists()
        assertTrue(saved.isEmpty())

        compose.onNodeWithTag("plan-editor-use-tomorrow").performScrollTo().performClick()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        val plan = saved.single()
        assertTrue(plan.nextAtMs > System.currentTimeMillis())
        assertEquals("new-thread", plan.threadId)
    }

    /** The first time you can get a one-time plan that is out of date, the time is not changed: you can keep it as usual (the core does not check if the "time-old editing" is in the future), and the thread is the same. */
    @Test fun editingPastOneShotWithoutChangingTimeStillSaves() {
        val past = System.currentTimeMillis() - 3_600_000
        val original = TriggerDefinition("past-id", "past-thread", "Test", past)
        val saved = mutableListOf<TriggerDefinition>()
        show(original, saved)
        compose.onNodeWithTag("plan-editor-use-tomorrow").performScrollTo().assertExists()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        val plan = saved.single()
        assertEquals(past, plan.nextAtMs)
        assertEquals("past-thread", plan.threadId)
    }

    /** The shortcut time is from the moment of point down: "15 minutes" after now. */
    @Test fun quickChipUsesTheTimeOfTheTap() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Test")
        val before = System.currentTimeMillis()
        compose.onNodeWithTag("plan-quick-15m").performScrollTo().performClick()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        val delta = saved.single().nextAtMs - before
        assertTrue("$delta", delta in 14 * 60_000L..16 * 60_000L)
    }

    /** There is no need to type when adding a new time: the default is one hour after the last time, and you can delete it with a dot after adding it. */
    @Test fun clockChipsAddAndRemoveTimesWithoutTyping() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Checking for weather")
        compose.onNodeWithTag("plan-editor-daily").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-clock-add").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").performClick()
        compose.onNodeWithTag("plan-editor-clock-0").assertTextContains("09:00", substring = true)
        compose.onNodeWithTag("plan-editor-clock-1").assertTextContains("10:00", substring = true)
        compose.onNodeWithTag("plan-editor-clock-remove-1").performScrollTo().performClick()
        compose.onNodeWithTag("plan-editor-clock-1").assertDoesNotExist()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf("09:00"), saved.single().calendarClocks())
    }

    /** The system is for 12 hours: Chinese places the "/ afternoon" wheel in front of the hour, and select "8:30" as 20:30. */
    @Test fun twelveHourPickerFollowsTheLanguageAndSavesTwentyFourHourClock() {
        use24Hour = false
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Test")
        compose.onNodeWithTag("plan-editor-daily").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-clock-0").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-hour").assertDoesNotExist()
        val period = compose.onNodeWithTag("plan-time-ampm").fetchSemanticsNode().boundsInRoot
        val hour = compose.onNodeWithTag("plan-time-hour12").fetchSemanticsNode().boundsInRoot
        assertTrue(period.left < hour.left)
        compose.onNodeWithTag("plan-time-ampm-1").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-hour12-7").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-minute-30").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").performClick()
        compose.onNodeWithTag("plan-editor-clock-0").assertTextContains("8 p.m. 30", substring = true)
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("20:30"), saved.single().calendarClocks())
    }

    /** The time zone can be searched by deviation: "+9" is the only time zone for +9, and the post-Tokyo plan is to be stored in the Tokyo time zone. */
    @Test fun timezonePickerSearchesByOffsetAndSavesTheZone() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Test")
        compose.onNodeWithTag("plan-editor-daily").performSemanticsAction(SemanticsActions.OnClick)
        // First build the time zone index of this language on the test thread (the same copy will be warmed up in the background when the editor is opened),
        // Selector opens with a ready index and no longer waits for the back-stage thread by overtime; the indexing on the real machine is time-consuming and is recorded in the log.
        val buildMs = measureTimeMillis { PlanZoneIndex.get(uiLocale()) }
        Log.i("PlanEditorDialogTest", "zone index ready in $buildMs ms")
        compose.onNodeWithTag("plan-editor-more").performScrollTo().performClick()
        compose.onNodeWithTag("plan-editor-zone").performScrollTo().performClick()
        compose.onNodeWithTag("plan-zone-list").assertExists()
        compose.onNodeWithTag("plan-zone-search").performTextInput("+9")
        compose.onNodeWithTag("plan-zone-Europe/London").assertDoesNotExist()
        // The list is lazy, Tokyo is not always on the front screen: press key and roll over a little bit.
        compose.onNodeWithTag("plan-zone-list").performScrollToKey("Asia/Tokyo")
        compose.onNodeWithTag("plan-zone-Asia/Tokyo").performClick()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("Asia/Tokyo", saved.single().calendarZone)
    }

    @Test fun swipingWheelSavesTheCenteredMinuteAndCancelKeepsIt() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Test")
        compose.onNodeWithTag("plan-editor-daily").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-clock-0").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-minute").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val center = compose.onNodeWithTag("plan-time-minute").fetchSemanticsNode().boundsInRoot.center.y
        val minute = (0..59).minBy { index ->
            kotlin.math.abs(compose.onNodeWithTag("plan-time-minute-$index").fetchSemanticsNode().boundsInRoot.center.y - center)
        }
        assertTrue(minute > 0)
        compose.onNodeWithTag("plan-time-ok").performClick()
        val selected = "09:%02d".format(java.util.Locale.ROOT, minute)
        compose.onNodeWithTag("plan-editor-clock-0").assertTextContains(selected, substring = true)
        compose.onNodeWithTag("plan-editor-clock-0").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-hour-23").performScrollTo().performClick()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithTag("plan-editor-clock-0").assertTextContains(selected, substring = true)
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(selected), saved.single().calendarClocks())
    }

    @Test fun editingWeeklyClockToDuplicateKeepsOneSavedTime() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Test")
        compose.onNodeWithTag("plan-editor-weekly").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-clock-add").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").performClick()
        compose.onNodeWithTag("plan-editor-clock-1").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-hour-9").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-minute-0").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").performClick()
        compose.onNodeWithTag("plan-editor-clock-0").assertTextContains("09:00", substring = true)
        compose.onNodeWithTag("plan-editor-clock-1").assertDoesNotExist()
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("09:00"), saved.single().calendarClocks())
        assertEquals(1, saved.single().calendarDays.size)
    }

    /** The first time you execute the date + time click area: the selected 23:59 is to be written back into the draft and displayed on the time block. */
    @Test fun dateAndTimePickersWriteTheFirstRunTime() {
        val saved = mutableListOf<TriggerDefinition>()
        show(saved = saved)
        compose.onNodeWithTag("plan-editor-content").performTextInput("Checking for weather")
        compose.onNodeWithTag("plan-editor-first-date-pick").performClick()
        compose.onNodeWithTag("plan-date-picker").assertExists()
        compose.onNodeWithTag("plan-date-ok").performClick()
        compose.onNodeWithTag("plan-editor-first-time-pick").performClick()
        compose.onNodeWithTag("plan-time-hour-23").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-minute-59").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").performClick()

        compose.onNodeWithTag("plan-editor-first-time-pick").assertTextContains("23:59", substring = true)
    }

    @Test fun clockPickerWorksInDarkRtlWithLargeText() {
        val saved = mutableListOf<TriggerDefinition>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(density.density, fontScale = 1.5f),
            ) {
                UltronProTheme(dark = true, reduceMotion = true) {
                    PlanEditorDialog(null, "new-thread", onDismiss = {}, onSave = saved::add, use24Hour = true)
                }
            }
        }
        compose.onNodeWithTag("plan-editor-content").performTextInput("Test")
        compose.onNodeWithTag("plan-editor-daily").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("plan-editor-clock-add").performScrollTo().performClick()
        val hour = compose.onNodeWithTag("plan-time-hour").fetchSemanticsNode().boundsInRoot
        val minute = compose.onNodeWithTag("plan-time-minute").fetchSemanticsNode().boundsInRoot
        assertTrue(hour.left < minute.left)
        compose.onNodeWithTag("plan-time-hour-23").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-minute-59").performScrollTo().performClick()
        compose.onNodeWithTag("plan-time-ok").assertIsDisplayed().performClick()
        compose.onNodeWithTag("plan-editor-clock-1").assertTextContains("23:59", substring = true)
        compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("09:00", "23:59"), saved.single().calendarClocks())
    }

    @Test fun plansPageShowsExecutionWindowDeferredTime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val goal = "Time Test $id"
        val plan = TriggerDefinition(
            id, "window-list-$id", goal, Instant.parse("2099-01-01T02:00:00Z").toEpochMilli(),
            executionWindowZone = "UTC", executionWindows = listOf(ExecutionWindow(10 * 60, 11 * 60)),
        )
        // Format with schedule page: date of interface language + system 12/24 hour system
        val is24Hour = android.text.format.DateFormat.is24HourFormat(context)
        fun format(ms: Long) = formatPlanTime(ms, is24Hour)
        try {
            TriggerRuntime.schedule(context, plan)
            compose.setContent {
                UltronProTheme(dark = false, reduceMotion = true) {
                    PlansScreen(context, onBack = {}, onOpenConversation = {})
                }
            }

            compose.onNodeWithText(format(plan.executionAtOrAfter(plan.nextAtMs)), substring = true)
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(format(plan.nextAtMs), substring = true).assertDoesNotExist()
        } finally {
            TriggerRuntime.remove(context, id)
        }
    }

    @Test fun plansPageDoesNotShowPastDeferredTimeForDueOneShot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val goal = "Time-decommission test $id"
        val before = System.currentTimeMillis()
        val plan = TriggerDefinition(
            id, "due-window-list-$id", goal, before - 3_600_000,
            executionWindowZone = "UTC", executionWindows = listOf(ExecutionWindow(0, 24 * 60)),
        )
        // Format with schedule page: date of interface language + system 12/24 hour system
        val is24Hour = android.text.format.DateFormat.is24HourFormat(context)
        fun format(ms: Long) = formatPlanTime(ms, is24Hour)
        try {
            TriggerRuntime.schedule(context, plan)
            compose.setContent {
                UltronProTheme(dark = false, reduceMotion = true) {
                    PlansScreen(context, onBack = {}, onOpenConversation = {})
                }
            }
            val currentTimes = listOf(before, System.currentTimeMillis()).map(::format).distinct()

            assertTrue(currentTimes.any { text ->
                runCatching { compose.onNodeWithText(text, substring = true).assertExists() }.isSuccess
            })
            compose.onNodeWithText(format(plan.nextAtMs), substring = true).assertDoesNotExist()
        } finally {
            TriggerRuntime.remove(context, id)
        }
    }

    @Test fun plansPageHasManualCreationEntry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                PlansScreen(context, onBack = {}, onOpenConversation = {})
            }
        }

        compose.onNodeWithContentDescription("New Time job").performClick()
        compose.onNodeWithTag("plan-editor-content").assertIsDisplayed()
    }

    @Test fun tappingSmartConditionRowClearsConditionAndCooldownOnSave() {
        editAndReopenSmartCondition(expectedCondition = null) {
            compose.onNode(hasText("Run only when you have met the condition") and hasClickAction()).performScrollTo()
                .performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    @Test fun switchingOffSmartConditionClearsConditionAndCooldownOnSave() {
        editAndReopenSmartCondition(expectedCondition = null) {
            compose.onNodeWithTag("plan-editor-condition-toggle").performScrollTo().performClick()
        }
    }

    @Test fun savingWithSmartConditionOnKeepsEditedConditionAndCooldown() {
        editAndReopenSmartCondition(expectedCondition = "New condition", expectedCooldownMinutes = 45) {
            compose.onNodeWithTag("plan-editor-condition").performScrollTo().performTextReplacement("New condition")
            compose.onNodeWithTag("plan-editor-cooldown").performScrollTo().performTextReplacement("45")
        }
    }

    private fun editAndReopenSmartCondition(
        expectedCondition: String?,
        expectedCooldownMinutes: Int? = null,
        edit: () -> Unit,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val goal = "Smart Condition Test $id"
        val original = TriggerDefinition(
            id, "condition-$id", goal, System.currentTimeMillis() + 86_400_000,
            conditionGoal = "Old Conditions", cooldownMs = 90 * 60_000L,
        )
        try {
            TriggerRuntime.schedule(context, original)
            compose.setContent {
                UltronProTheme(dark = false, reduceMotion = true) {
                    PlansScreen(context, onBack = {}, onOpenConversation = {})
                }
            }
            fun openEditor() {
                compose.onNodeWithText(goal).performScrollTo().performClick()
                compose.onNodeWithText("Edit").performClick()
            }
            val toggle = compose.onNodeWithTag("plan-editor-condition-toggle")
            val condition = compose.onNodeWithTag("plan-editor-condition")
            val cooldown = compose.onNodeWithTag("plan-editor-cooldown")
            openEditor()
            toggle.assertIsOn()
            edit()
            compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)
            openEditor()

            if (expectedCondition == null) {
                // No more, more options are accepted, and then look
                compose.onNodeWithTag("plan-editor-more").performScrollTo().performClick()
                toggle.performScrollTo().assertIsOff()
                condition.assertDoesNotExist()
                cooldown.assertDoesNotExist()
            } else {
                toggle.assertIsOn()
                condition.assertTextContains(expectedCondition)
                cooldown.assertTextContains(expectedCooldownMinutes.toString())
            }
            val persisted = checkNotNull(FileTriggerStore(File(context.filesDir, "triggers-v3.json")).get(id))
            assertEquals(expectedCondition, persisted.conditionGoal)
            assertEquals(expectedCooldownMinutes?.times(60_000L), persisted.cooldownMs)
        } finally {
            TriggerRuntime.remove(context, id)
        }
    }

    @Test fun plansPageShowsRecordedRunsInTheSelectedPlansMenu() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val goal = "Perform record test $id"
        val now = System.currentTimeMillis()
        val store = FileTriggerStore(File(context.filesDir, "triggers-v3.json"))
        try {
            store.upsert(TriggerDefinition(id, "history-$id", goal, now + 3_600_000, intervalMs = 60_000))
            val earlier = checkNotNull(store.claimNow(id, now - 3_600_000))
            store.mark(earlier.key, TriggerWindowState.Failed)
            val latest = checkNotNull(store.claimNow(id, now))
            store.mark(latest.key, TriggerWindowState.Delivered)
            compose.setContent {
                UltronProTheme(dark = false, reduceMotion = true) {
                    PlansScreen(context, onBack = {}, onOpenConversation = {})
                }
            }

            compose.onNodeWithText(goal).performScrollTo().performClick()
            compose.onNodeWithText("Implementation record").performClick()
            compose.onNodeWithText("Okay").assertIsDisplayed()
            compose.onNodeWithText("It didn't work").assertIsDisplayed()
        } finally {
            TriggerRuntime.remove(context, id)
        }
    }

    @Test fun copyFromPlanMenuSavesAnIndependentEnabledPlan() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val goal = "Copy Schedule Test $id"
        val original = TriggerDefinition(id, "copy-test-$id", goal, System.currentTimeMillis() + 86_400_000)
        try {
            TriggerRuntime.schedule(context, original)
            compose.setContent {
                UltronProTheme(dark = false, reduceMotion = true) {
                    PlansScreen(context, onBack = {}, onOpenConversation = {})
                }
            }
            compose.onNodeWithText(goal).performScrollTo().performClick()
            compose.onNodeWithText("Copy").performClick()
            compose.onNodeWithTag("plan-editor-save").performSemanticsAction(SemanticsActions.OnClick)

            val plans = TriggerRuntime.list(context).filter { it.threadId == original.threadId }
            assertEquals(original, plans.single { it.id == id })
            val copy = plans.single { it.id != id }
            assertEquals(goal, copy.goal)
            assertEquals(true, copy.enabled)
        } finally {
            TriggerRuntime.list(context).filter { it.threadId == original.threadId }
                .forEach { TriggerRuntime.remove(context, it.id) }
        }
    }
}
