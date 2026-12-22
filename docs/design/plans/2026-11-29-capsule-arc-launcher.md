# Suspension capsule fan-shaped entrance implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Click the capsule to expand a fan-shaped entrance along the edge (status/ask this screen/speak/typing/common tasks/hide). When there is an emergency, click the capsule to deal with it directly; the entrance can be changed and sorted in the settings.

**Architecture:** Add pure logic `CapsuleLauncher`(How does the entrance spell, to whom, to what strings are stored) and `ArcLayout`(buttons where) It's all single.`CapsuleController` One more float window. `arcWindow` Draw fan (in %1)`CapsuleArc.kt`- I'll just press it. `CapsuleArcOps.kt`;transaction cards opened at entrances with new fields `pinned` Designated (new conversations when mandated), no `CapsuleCards.of` . Double click on (`DoubleTap`The project will be completed in the following days:

**Tech Stack:** Kotlin, Jetpack Compose, accessibility overlay (`cap/phone/a11y/OverlayHost`), SharedPreferences (`FeatureFlags`), JUnit4 (`app/src/test` local unit test), `app/src/androidTest` device use case.

**Spec:** `docs/design/specs/2026-11-29-capsule-arc-launcher-design.md` (Prototype: `docs/design/prototypes/2026-11-29-capsule-launcher.html`, see A sector)

## Global Constraints

- No new permissions, no need for `SYSTEM_ALERT_WINDOW`; the sector only uses **one** floating layer window (`OverlayHost.open`), not one for each button.
- Double-click to remove: Click to expand the fan shape immediately, without waiting for `ViewConfiguration.getDoubleTapTimeout()`.
- When there is an emergency (`CapsuleKind.needsYou`) or `HandedOver`, click on the capsule and click `expand()`, and the fan shape will not appear; when the fan shape is open, it becomes an emergency and the fan shape is closed.
- Fixed four default sequences: ask this screen, speak, type, and common tasks. Candidates: New conversation, voice call, teaching ULTRON-PRO, opening ULTRON-PRO, a common task. The status entry and hiding cannot be changed or deleted.
- The "long-speech-in-the-speech" is used by default.
- Fixed four destinations: when there is no task in progress (`CapsuleKind.active` does not count), it is the conversation followed by the idle card (`loadIdle()`); when there is a task in progress, a new conversation is opened (`CardView.Chat(null, fresh = true)`), and that task is not inserted. Long press to speak will not be affected by this, just proceed as you do now.
- Sector geometry (dp): button diameter 46; radius 124, span 150° for ≤5 inlets; radius 165, span 160° for 6 inlets. The angle of the i-th button (starting from 0, from top to bottom) is `θ = -span/2 + i·span/(n-1)`, the center of the circle is the center of the capsule, the center of the button is `x = cx ∓ cos θ·R` (stop on the right to subtract, stop on the left to add), `y = cy + sin θ·R`. The label is on the inside of the button, with a spacing of 8.
- Status entry copy (zh/en):
  - `Watch the progress. · %1$s` / `See progress · %1$s`（`Running`、`Held`）
  - `Look at the results. · %1$s · %2$s` / `See result · %1$s · %2$s`（`Done`、`Failed`、`Cancelled`，%2$s Use existing `capsule_done` / `capsule_failed` / `capsule_stopped`）
  - `Read the backstage pages.` / `See background page`（`KeptPage`）
  - `Look at the alarm. · %1$d Article` / `See reminders · %1$d`（`Notice`♪ With ♪ plurals）
- Entry: Ask this screen / Ask about this screenSpeak. / Talk, type / Type, commonly used tasks (continuation) `recommendations_title`) Hide / HideNew dialogue / New chatVoice call. / Voice call♪ Teach ♪ ULTRON-PRO / Teach ULTRON-PROOpen it. ULTRON-PRO / Open ULTRON-PRO. Set the title "Performance of the capsule"/ `Capsule shortcuts`Switches, "Long press capsules to speak."/ `Hold capsule to talk`"Autonomously."/ `Shows up on its own`
- Add new strings into `res/values*/strings_capsule_launcher.xml`, all 13 languages must be present (follow the method of `strings_capsule.xml`); `python3 tools/i18n/translations.py check` must be passed.
- code comment, submission information in Chinese; submission information format `feat(capsule): Problem → Reform`branch `feat/floating-capsule`(Build); design documents, prototypes and this plan are submitted with the first.
- Put new code into `capsule/` and `capsule/ui/`, and do not open new top-level packages.

## Review Focus

1. The fan turns into a twilight for you to handle (e.g. confirm payment) and the fan closes, the capsule turns into an orange reminder, and it goes straight to the card
2. The changed "A common task" in the settings was then deleted. The default entry to this position is not broken by a fan. (Task 1 Test `deletedSavedTaskFallsBackToDefault`)
3. The capsule is parked at the top or bottom of the screen, with 6 entrances poignantly, each button is in a staveable range, with no pressure on the status bar, navigation bar, and two adjacent. (Task 2 test `sixButtonsStayInsideNearTopAndBottom`, `adjacentButtonsDoNotOverlap`)
4. The mission was to "typify" when running, and the task of the new dialogue was in the same way as the original one; the conversation that the card just sent was followed by, the original one was not plugged in
5. The voice input is set to be free of "talk" in the fan, and the entry in the settings is not shown, and the rest is always lined up and left unempted. (Task 1 test `talkIsDroppedWhenVoiceIsOff`)

---

### Task 1: `CapsuleLauncher` entry list and storage method

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/capsule/CapsuleLauncher.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/capsule/CapsuleLauncherTest.kt`

**Interfaces:**
- Produces:
  - `enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenUltronPro, Saved }`
  - `data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)`: When `Saved`, `taskId` is the id of a common task.
  - `sealed interface ArcItem`：`data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem`、`data class Slot(val slot: LaunchSlot, val label: String) : ArcItem`、`data object Hide : ArcItem`。
  - `object CapsuleLauncher`：
    - `val DEFAULT: List<LaunchSlot>`: four, see Global Constraints for the order.
    - `fun parse(raw: String?): List<LaunchSlot>`, `fun format(slots: List<LaunchSlot>): String`: Save as `AskScreen,Talk,Type,Saved:<id>`; if it cannot be read, it is not 4, or there are duplicates, the whole copy will be returned to `DEFAULT`.
    - `fun opensArc(kind: CapsuleKind): Boolean`: false for `needsYou` and `HandedOver`, true otherwise.
    - `fun items(view: CapsuleView.Shown, statusTitle: String?, slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean): List<ArcItem>`: status entry (not available for `Idle`; `count` for `Notice` takes `view.count`) + four cells + `Hide`. A certain cell is `Saved` but there is no such id in `saved` → replace the `DEFAULT` cell at this position; `Talk` (including the replaced one) is removed when `canTalk` is false. `Slot.label` is the human readable word (`Saved` uses the task title).
    - `fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat`: One thing `kind.active` is `CardView.Chat(null, fresh = true)`, otherwise `idle`.

- [ ] **Step 1: Write failed tests**

```kotlin
@Test fun defaultsAreTheFixedFour()          // parse(null) == DEFAULT == [AskScreen, Talk, Type, Favorites]
@Test fun formatRoundTrips()                 // parse(format(listOf(NewChat, Talk, Saved("t1"), OpenUltronPro))) Come back as you are.
@Test fun brokenStringFallsBackToDefault()   // parse("AskScreen,Talk") / parse("Talk,Talk,Type,Favorites") / parse("x,y,z,w") Both == DEFAULT
@Test fun urgentDoesNotOpenTheArc()          // opensArc(NeedConfirm/NeedTakeover/NeedAnswer/NeedStep/HandedOver) == false;Running/Done/Notice/KeptPage/Idle == true
@Test fun idleHasNoStatusItem()              // view.kind=Idle → items Yes. 4 individual Slot + Hide,Total 5 individual
@Test fun runningAddsStatusOnTop()           // kind=Running, statusTitle="Booking for Saturday." → items[0] == Status(Running, "Booking for Saturday."),Total 6 individual,And finally, Hide
@Test fun noticeStatusCarriesCount()         // view.kind=Notice, view.count=3 → items[0] == Status(Notice, null, 3)
@Test fun deletedSavedTaskFallsBackToDefault() // slots[2]=Saved("gone"),saved Not in there. → I'm sorry. 3 - Yeah. Type
@Test fun talkIsDroppedWhenVoiceIsOff()      // canTalk=false → No, I'm not. entry==Talk The grid.,Idle Time-out 4 individual
@Test fun targetIsFreshWhileATaskIsActive()  // runs One thing. Running → Chat(null, fresh=true);Only Done → idle As is
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: compilation failed, `CapsuleLauncher` is not defined.

- [ ] **Step 3: Write `CapsuleLauncher.kt`** according to the Interfaces above

- [ ] **Step 4: Run the test to confirm it passed**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: PASS

- [ ] **Step 5: Submit** (the first submission, bring design documents, prototypes, and this plan)

```bash
git add app/src/main/java/com/wangzan101/ultronpro/capsule/CapsuleLauncher.kt app/src/test/java/com/wangzan101/ultronpro/capsule/CapsuleLauncherTest.kt docs/design/specs/2026-11-29-capsule-arc-launcher-design.md docs/design/plans/2026-11-29-capsule-arc-launcher.md docs/design/prototypes/2026-11-29-capsule-launcher.html
git commit -m "feat(capsule): A little capsule can only be used to spread one card. → First, we'll spell the sector entrance and send it to who."
```

### Task 2: `ArcLayout` Sector geometry

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/capsule/ArcLayout.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/capsule/ArcLayoutTest.kt`

**Interfaces:**
- Consumes: `DockSide`（`CapsuleDock.kt`）。
- Produces:
  - `data class ArcSpot(val x: Int, val y: Int)`: button center, pixel, screen coordinates.
  - `object ArcLayout`：
    - `const val BUTTON_DP = 46`
    - `fun radiusDp(n: Int): Int`（≤5 → 124，6 → 165）、`fun spanDeg(n: Int): Int`（≤5 → 150，6 → 160）
    - `fun spots(n: Int, side: DockSide, cx: Int, cy: Int, top: Int, bottom: Int, density: Float): List<ArcSpot>`: Calculate according to the formula of Global Constraints; then translate the whole up and down so that the upper edge of the top button ≥ `top` and the lower edge of the bottom button ≤ `bottom` (if it cannot fit, `top` shall prevail). `top`/`bottom` is the upper and lower edge of `DockArea` after getting rid of the system bar.

- [ ] **Step 1: Write failed test** (density=3f, screen 1080×2400, swingable range top=120, bottom=2280, capsule center cx=1000)

```kotlin
@Test fun fiveAndSixUseDifferentRadius()       // radiusDp(5)==124, radiusDp(6)==165, spanDeg(5)==150, spanDeg(6)==160
@Test fun rightSideFansLeftward()              // side=Right, cy=1200 → All spot.x < cx;The center one is left.
@Test fun leftSideMirrors()                    // side=Left, cx=80 → Every one. spot.x - cx == -(Same input to the right. spot.x - 1000)
@Test fun adjacentButtonsDoNotOverlap()        // n=5 and n=6:Two centers in the vicinity. >= 46*3
@Test fun sixButtonsStayInsideNearTopAndBottom() // cy=130 and cy=2270, n=6:Every one. spot.y-69 >= 120 and spot.y+69 <= 2280
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*ArcLayoutTest*'`
Expected: compiled failed.

- [ ] **Step 3: Write `ArcLayout.kt`**

- [ ] **Step 4: Run the test to confirm passing** (same command as above, PASS)

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/capsule/ArcLayout.kt app/src/test/java/com/wangzan101/ultronpro/capsule/ArcLayoutTest.kt
git commit -m "feat(capsule): The fan button will be cut off by the screen. → I'm gonna put it in the frame, you know, in the frame."
```

### Task 3: Access to portal settings

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/FeatureFlags.kt` (next to the capsule items, about lines 384–440)

**Interfaces:**
- Consumes: `CapsuleLauncher.parse/format`、`LaunchSlot`（Task 1）。
- Produces (on `FeatureFlags`):
  - `fun capsuleSlots(): List<LaunchSlot>`, `fun setCapsuleSlots(slots: List<LaunchSlot>)`, `fun capsuleSlotsChanges(): Flow<List<LaunchSlot>>`, key `CAPSULE_SLOTS`.
  - `fun capsuleHoldToTalk(): Boolean` (default true), `fun setCapsuleHoldToTalk(on: Boolean)`, `fun capsuleHoldToTalkChanges(): Flow<Boolean>`, key `CAPSULE_HOLD_TO_TALK`, use existing `booleanChanges`.
  - The writing method is according to the `capsuleCardScale` group: `commit()`, `callbackFlow` + `distinctUntilChanged()`.

- [ ] **Step 1: Follow the writing method of `capsuleCardScale` / `capsuleHideAtEdge` and add these two groups ** (the logic has been tested in Task 1, no separate test is written here)

- [ ] **Step 2: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Submit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/settings/FeatureFlags.kt
git commit -m "feat(capsule): The fan entrance is not stored. → Write down the order of four and long speech switches."
```

### Task 4: Fan floating layer and click

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/capsule/CapsuleArc.kt` (sector-shaped Compose interface)
- Create: `app/src/main/java/com/wangzan101/ultronpro/capsule/CapsuleArcOps.kt` (open, close, swing window)
- Modify: `CapsuleController.kt` (field, `capsuleWindowVisibility`, double click in class note), `CapsuleGestures.kt:19-56` (`tapCapsule`, delete `tap`), `CapsuleRender.kt` (`openWindows`, `hide`, `render`). The "Screenscreen" self-defined operation on the screen of the capsule is not double-clicked, but kept.
- Delete: `app/src/main/java/com/wangzan101/ultronpro/capsule/DoubleTap.kt`, and `ScreenSendTest.kt` to test `DoubleTap` use cases
- Test: `app/src/test/java/com/wangzan101/ultronpro/capsule/CapsuleWindowVisibilityTest.kt`, `CapsuleLauncherTest.kt` (add `urgentClosesTheArc`)
- Test (device): `app/src/androidTest/java/com/wangzan101/ultronpro/capsule/CapsuleArcTest.kt`

**Interfaces:**
- Consumes: `CapsuleLauncher.items/opensArc`（Task 1）、`ArcLayout.spots`（Task 2）、`flags.capsuleSlots()`（Task 3）、`UltronProApp.recommendedTasks.tasks`。
- Produces (on `CapsuleController`):
  - `internal var arcWindow: OverlayWindow?`, `internal var arcOpen by mutableStateOf(false)`, `internal var arcItems by mutableStateOf<List<ArcItem>>(emptyList())`, `internal var arcPage by mutableStateOf(ArcPage.Fan)`, `enum class ArcPage { Fan, Saved }` (`Saved` to Task 5 list of frequently used tasks).
  - `internal fun CapsuleController.openArc()`, `internal fun CapsuleController.closeArc()`, `internal fun CapsuleController.onArcItem(item: ArcItem)` (in this task, only `Status` → `closeArc(); expand()` and `Hide` → `closeArc(); actions.hideCapsule()`; the rest will be picked up in Task 5).
  - Add `fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)` in `CapsuleLauncher` (pure logic, used in `render`).
  - `capsuleWindowVisibility(expanded: Boolean, cardOut: Boolean, closing: Boolean, arcOpen: Boolean)`: The capsule window is not visible when `arcOpen`.
  - `@Composable internal fun CapsuleController.ArcOverlay()`: Press `arcItems` Draw buttons and labels, position from `ArcLayout.spots` minus top left corner of window; status entry with theme base (green bottom done), "Question this screen" solid theme colour, hide the lightest; click outside the button → `closeArc()`;eachbuttonunderreadscreen `Role.Button`, the full label. `contentDescription`, in order of listing;`UltronProTheme.reduceMotion` Do not release the action effects.

- [ ] **Step 1: Write failed tests**

```kotlin
// CapsuleWindowVisibilityTest
@Test fun capsuleHidesWhileArcIsOpen()   // capsuleWindowVisibility(false, false, false, arcOpen=true).capsule == false
// CapsuleLauncherTest
@Test fun urgentClosesTheArc()           // closesOnChange(true, NeedConfirm) == true;closesOnChange(true, Running) == false;closesOnChange(false, NeedConfirm) == false
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleWindowVisibilityTest*' --tests '*CapsuleLauncherTest*'`
Expected: compiled failed.

- [ ] **Step 3: Change `capsuleWindowVisibility`, add `closesOnChange`, and run the test to PASS**

- [ ] **Step 4: Connect the sector window**
  - `openWindows`: Add `arcWindow = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), ::closeArc) { ArcOverlay() }` after the card window; if it cannot be added, the whole group will be abandoned like the card window. Normally `setVisible(false)`. `hide()`, when the service is changed (starting with `render`), it will be removed together, `arcOpen = false`.
  - `openArc()`: It is not necessary to read `loadIdle()`; use `model.cardRuns()` to change the `run.goal` line of the one mentioned in the capsule at the moment (the one facing `view.runKey`) into `statusTitle`, spelled `arcItems`; press the outer box of `ArcLayout.spots` (add the label width and leave it inside, press first when the label width is insufficient) 160dp left) to set the window, `setVisible(true)`, `arcOpen = true`, `syncWindowVisibility()`.
  - `closeArc()`: `arcOpen = false`, `arcPage = ArcPage.Fan`, window `setVisible(false)`, `syncWindowVisibility()`.
  - `render`: `if (CapsuleLauncher.closesOnChange(arcOpen, shown.kind)) closeArc()`; when the sector is open, `arcItems` will be reassembled according to the new status (for example, the progress has changed, the work is completed).
  - `tapCapsule`: The prompt section does not move; then `resetTaps()`, `arcOpen` → `closeArc()`; otherwise `opensArc(v.kind)` → `openArc()`, otherwise `expand()`. Delete `tap(touch)`, `taps`, `tapJob`, `Touch`, `capsuleTouch` (`resetTaps()` is left and changed to only clear the pending state related to long press, or delete it entirely and change the calling point, whichever change is less determined when reading the code).
  - Delete `DoubleTap.kt` and its test cases; change the part about double-clicking in the class comment to talk about sectors.

- [ ] **Step 5: Device use case `CapsuleArcTest`** (follow the writing method of `CapsuleContentTest` and directly render the content part of `ArcOverlay`)

```kotlin
@Test fun idleShowsFiveButtonsInOrder()     // Read screen nodes in order Ask this screen, talk, type, often used tasks, hide
@Test fun tappingBlankSpaceCloses()         // A blank between two buttons → onClose He was transferred once.,No button echo
@Test fun statusLabelIsReadInFull()         // Running + "Booking for Saturday." → There's a node. contentDescription == "Watch the progress. · Booking for Saturday."
```

- [ ] **Step 6: Example of local monometric and compiler equipment**

Run: `./gradlew :app:testDebugUnitTest --tests '*Capsule*' :app:assembleDebugAndroidTest`
Expected: PASS，BUILD SUCCESSFUL

- [ ] **Step 7: Submit**

```bash
git add -A app/src/main/java/com/wangzan101/ultronpro/capsule app/src/test/java/com/wangzan101/ultronpro/capsule app/src/androidTest/java/com/wangzan101/ultronpro/capsule
git commit -m "feat(capsule): You need to double-click the capsule and open a card. → Click to spread the fan along the side immediately. Urgently, as usual."
```

### Task 5: Where does each entry point go?

**Files:**
- Modify: `CapsuleArcOps.kt` (rest of `onArcItem` branches), `CapsuleArc.kt` (common task list of `ArcPage.Saved`), `CapsuleController.kt` (field `pinned`), `CapsuleRender.kt:38` (`card = …`), `CapsuleRender.kt` `resetCard`, `CapsuleInputOps.kt` (`previewScreen`, `submit`), `CapsuleTalkOps.kt` (`sendSpoken`)
- Test: `app/src/test/java/com/wangzan101/ultronpro/capsule/CapsuleLauncherTest.kt`

**Interfaces:**
- Consumes: `CapsuleLauncher.target`（Task 1）、`arcPage`/`closeArc`（Task 4）、`UltronProApp.recommendedTasks.tasks`、`actions.voiceChat/teach/hideCapsule`、`open(null)`。
- Produces:
  - `internal var pinned: CardView.Chat?`: The chat card specified by the entrance. In `render`, `card = if (expanded) pinned ?: CapsuleCards.of(...) else null`; `resetCard()` is cleared; it is cleared after `startIn` (cards are followed by `follow` to see the answer).
  - Add `fun savedAction(task: RecommendedTask): SavedAction` in `CapsuleLauncher`, `enum class SavedAction { Send, Fill }`: `fillIn` is true and is `Fill`.
  - `internal var talkInto: CardView.Chat?`: where to go after this part of the fan "talking" ; when you press your voice null。
  - `internal fun CapsuleController.previewScreen(into: CardView.Chat? = null)`, `internal fun CapsuleController.sendSpoken(text: String, into: CardView.Chat? = null)`: Use it when `into` is given, no longer select `CapsuleCards.of`.
  - `internal suspend fun CapsuleController.launchTarget(): CardView.Chat = CapsuleLauncher.target(model.cardRuns(), loadIdle())`

- [ ] **Step 1: Write failed tests**

```kotlin
@Test fun savedTaskWithoutBlanksIsSentStraightAway()  // savedAction(RecommendedTask("t","Check the delivery.","Check the delivery.", fillIn=false)) == Send
@Test fun savedTaskWithBlanksOpensTheCardToFill()      // fillIn=true → Fill
@Test fun typingDuringARunStartsANewConversation()     // target(runs=[Running Yes. c1], idle=Chat("c1", current=true)) It's... target Properties == null(New one.);runs is empty == "c1"
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*CapsuleLauncherTest*'`
Expected: compiled failed.

- [ ] **Step 3: Add `savedAction` and run to PASS**

- [ ] **Step 4: Connect `onArcItem` to other branches** (first `closeArc()`, in `scope.launch` `val t = launchTarget()`)
  - `AskScreen` → `previewScreen(into = t)` (the logic of hiding the floating layer before taking a screenshot remains unchanged; `open()` in `previewScreen` is preset with `pinned = t`).
  - `Talk` → Set `talkInto = t`, `beginTalk(byTouch = false)`; clear `sendSpoken(text, into = talkInto)` in `spoken`. Long press to talk does not set `talkInto`, the same as before.
  - `Type` → `pinned = t; open(); refresh(); openInput()`。
  - `NewChat` → Same as `Type`, but `pinned = CardView.Chat(null, fresh = true)`.
  - `Favorites` → `arcPage = ArcPage.Saved` (without turning on a sector window, in place of a list: write "Direct" or "To start" on the right side of each line of task; →`open(null)` enter ULTRON-PRO when no common task is available →`open(null)` enters ULTRON-PRO). Line one: `Send` → `submit(t, CardInputKind.Start, task.prompt, t.target)`, `showNote(CapsuleVoice.sent(CardInputKind.Start, task.title), …)`; `Fill` → `pinned = t; open(); inputUi = inputUi.copy(draft = task.prompt); refresh(); openInput()`.
  - `Saved` (the one changed in the settings) → Click the same line as above.
  - `VoiceCall` → `actions.voiceChat()`；`Teach` → `actions.teach()`；`OpenUltronPro` → `open(null)`。
  - `pinned = null` after branch `startIn` in `CardInputKind.Start` in `submit`.

- [ ] **Step 5: Compile + local unit test**

Run: `./gradlew :app:testDebugUnitTest --tests '*Capsule*' :app:assembleDebug`
Expected: PASS，BUILD SUCCESSFUL

- [ ] **Step 6: Submit**

```bash
git add -A app/src/main/java/com/wangzan101/ultronpro/capsule app/src/test/java/com/wangzan101/ultronpro/capsule
git commit -m "feat(capsule): The fan entrance is down. → Ask this screen, talk, type, often connected to a task, and when the task runs, you start a new conversation"
```

### Task 6: Long-click speech switch and set the page "Pilot opening the entrance to the capsule"

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/capsule/ui/CapsuleEntriesScreen.kt`
- Create: `app/src/main/res/values*/strings_capsule_launcher.xml` (13 languages)
- Modify: `CapsuleLayout.kt` `applyDrag()` (long press only hangs when `canTalk() && flags.capsuleHoldToTalk()`), `CapsuleController.start()` (close `capsuleHoldToTalkChanges()` → `applyDrag()`; close `capsuleSlotsChanges()` → Re-spell when the fan is open)
- Modify: `capsule/ui/CapsuleSettingsScreen.kt` (add one line to enter a new page), `settings/ui/SettingsScreen.kt` (`SettingsPage.CapsuleEntries`), `settings/ui/SettingsSearchIndex.kt`, `settings/ui/SettingsFocusKey.kt`
- Test (device): `app/src/androidTest/java/com/wangzan101/ultronpro/capsule/CapsuleEntriesScreenTest.kt`

**Interfaces:**
- Consumes: `flags.capsuleSlots/setCapsuleSlots/capsuleHoldToTalk/setCapsuleHoldToTalk`（Task 3）、`LaunchEntry`（Task 1）、`UltronProApp.recommendedTasks.tasks`。
- Produces: `@Composable fun CapsuleEntriesScreen(onBack: () -> Unit)`：
  - The first set of "Autonomous" shows up: state entrance, hidden, grey, not point.
  - A fixed set of four cells: icons per row + name + drag handles; drag and drop in the order above the handle (two custom moves "up" and down in each line under the read screen); click a row of popup candidates (new conversations, voice calls, ULTRON-PRO, opening ULTRON-PRO, each frequently used task, and four default entry points not currently in four), and replace this box with this one; it is not listed in the box.
  - The next line of switches is "Long-click capsules to speak directly."
  - Save changes to `setCapsuleSlots` on the spot.

- [ ] **Step 1: Write device use case**

```kotlin
@Test fun showsFixedFourInSavedOrder()   // Preset slots=[Type, AskScreen, Talk, Favorites] → In four lines, in turn. Typing, asking about this screen, talking, common tasks.
@Test fun swappingASlotSavesIt()         // "Typ"→ Select "New Dialogue"→ flags.capsuleSlots()[0] == LaunchSlot(NewChat)
@Test fun moveDownActionReorders()       // Read screen custom operation "Down" in line 1 → slots First two swaps
@Test fun holdToTalkSwitchSaves()        // Light a switch. → flags.capsuleHoldToTalk() == false
```

- [ ] **Step 2: Write `CapsuleEntriesScreen` and string, access settings**

- [ ] **Step 3: Compile device use cases and run translation check**

Run: `./gradlew :app:assembleDebugAndroidTest && python3 tools/i18n/translations.py check`
Expected: BUILD SUCCESSFUL; translation check is open.

- [ ] **Step 4: Submit**

```bash
git add -A app/src/main/java/com/wangzan101/ultronpro/capsule app/src/main/java/com/wangzan101/ultronpro/settings app/src/main/res app/src/androidTest/java/com/wangzan101/ultronpro/capsule
git commit -m "feat(capsule): The fan entrance is not changed. → Set up Riga's "Punch the entrance to the capsule" and press the long button to close."
```

### Task 7: Documentation and overall verification

**Files:**
- Modify: `docs/features.md`, `docs/features.en.md` (the capsule section is changed to a fan-shaped entrance), `docs/dev/capsule-controls.md` (double-click the sentence to delete it, and add fan-shaped and entrance settings)

- [ ] **Step 1: Update three documents**

- [ ] **Step 2: Full local verification**

Run:
```bash
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
python3 tools/i18n/translations.py check
```
Expected: All PASS / BUILD SUCCESSFUL。

- [ ] **Step 3: Real machine acceptance** (If you can connect to the mobile phone, do it. If you can’t, please indicate that you didn’t do it when you delivered it.)
  - The capsules are parked on the right and left, respectively at the top, middle and bottom of the screen: the 5 and 6 entrances are completely within the screen and do not overlap.
  - Dark, light colour; system " remove animation" is directly visible when it is open.
  - TalkBack: Read in order from top to bottom, and the status entry reads out the task name.
  - Enter each entry point; click on the blank space of the sector to close it, and the app below is not clicked.
  - The mission was "typist" when running: a new conversation was created, and the original mission was not cut off.
  - When the fan is open, it will trigger once and ask you to confirm: when the fan is closed and the capsule turns orange, click it to go directly to the confirmation card.
  - After hiding, it can be retrieved from the quick settings tile and settings page.

- [ ] **Step 4: Submit**

```bash
git add docs/features.md docs/features.en.md docs/dev/capsule-controls.md
git commit -m "docs(capsule): The document also contains double-clicks and cards to expand. → Change to sector entrance and entrance settings"
```
