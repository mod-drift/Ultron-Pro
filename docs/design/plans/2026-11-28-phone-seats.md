# Cellular seat, plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The task of different conversations is open and conducted simultaneously; only the "hot-to-work cell phone" is available at the limited capacity (seat) of the equipment, and no seat is available at the first time to pick up the cell phone, etc., and to indicate which conversation is waiting.

**Architecture:** Registry `TaskCenter` The number of places to be changed from "in accordance with equipment capacity" to the total of wide constants; `PhoneSeats`(Registration) Hold and wait for seating. `connectPhone` First step to get seats, finish with them. `onEnded` Releases. The lock is only for tasks on the seat and the same. Chat pages, services `parallel` Branches always go in parallel, remove serial paths and `parallelTasks` Switches.

**Tech Stack:** Kotlin, kotlinx.coroutines (`CompletableDeferred`), Jetpack Compose, JUnit4 (`app/src/test` local unit test).

**Spec:** `docs/design/specs/2026-11-28-phone-seats-design.md`

## Global Constraints

- Maximum total number: `4` for general devices, `2` for low-memory devices (`ActivityManager.isLowRamDevice`).
- Number of seats = `ParallelCapability.detect(sdk, lowRam, userMax)`: `sdk < 34` → 1; low memory → 1; otherwise `userMax.coerceIn(1, 3)`, default `2`. There is no longer a `secondDisplayFailed` parameter.
- The same conversation works one at a time, and the same workspace mutual exclusion (`sameWorkspaceActive`) does not move.
- The seat is reserved until the end of the task (waiting for the user to answer or take over).
- There is no timeout for waiting for seats, first-come-first-served basis, and can be interrupted by cancellation or suspension.
- The case for the seat:`Wait.%1$s* And I'm out of cell phones *`dialogue title not available `Wait till another mission runs out of cell phones.`English. `Waiting for “%1$s” to finish with the phone` / `Waiting for another task to finish with the phone`。
- Sets the name "Pilots for Mobile Phone Operation" to "/ `Phone tasks at once`", with the subtitle "Applying to App with a virtual screen each; only chatting and web-searching do not make up "/ `Tasks that operate apps each use a virtual screen; chat and web-only tasks don't count`. All versions are shown.
- All new and changed strings must be available in the 13 languages that already have this file under `res/values*/` (following the approach of `strings_pause.xml`).
- code comment, submission information in Chinese; submission information format `feat(task): Problem → Reform (#839)`。
- Put new code into the existing package of `task/`, and do not open a new top-level package.
- Branch: Open `feat/phone-seats` from `main`; this plan and design document are submitted with the first one.

## Review Focus

1. The mission was cancelled (stopping at point, micro-mail "stop" ) and it was moved out of the waiting line and the rest was taken as usual; the seat could not be handed over to the cancelled waiter, causing the seat leak. (Task 1 test `cancelledWaiterDoesNotSwallowSeat`)
2. `connectPhone` → returned immediately after having lost the first cell phone on the same mission (`PhoneUnavailable`, e.g., assistant was not connected) and cannot wait for his own death. (Task 1 test `holderTakingAgainReturnsImmediately`)
3. Cell phone task unlocked and closed while another one of the chat-only missions ran the same lock. (Task 2 Test `phoneUsersIgnoreChatOnlyRuns`)
4. Users move seats from 2 to 1 in settings, both tasks are occupied at this time without robbing the seats, and new arrivals wait to hold below 1 before getting them. (Task 1 Test `shrinkingSeatsDoesNotPreemptButGatesNewTakers`)
5. No title for the seating dialogue (first sentence of the new dialogue is not available)→ Use "Wait for another task to run out of cell phones" and do not display empty quotation marks.Task 3 Test `seatWaitCopyFallsBackWithoutTitle`）

---

### Task 1: `PhoneSeats` seat allocation

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/task/PhoneSeats.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/task/PhoneSeatsTest.kt`

**Interfaces:**
- Produces:
  - `class PhoneSeats(private val count: () -> Int)`
  - `suspend fun take(owner: String, onWait: (holders: List<String>) -> Unit)`: hold for direct return; take the available seats immediately; otherwise change once `onWait(Current holders in order of ownership)` . Move out of the queue when cancelled (or`finally` The same lock is handled within the same room) and the next one is transferred if the seat has been given to it.
  - `fun release(owner: String)`: Release the seat (no error will be reported if it is not held), and the vacated seats will be given to the waiters on a first-come, first-served basis until the number of holds reaches `count()`.
  - `fun holders(): List<String>`、`fun waiting(): List<String>`、`fun holds(owner: String): Boolean`
  - All queries and modifications are in `synchronized(this)`; wakeup uses one `CompletableDeferred<Unit>` per waiter.

- [ ] **Step 1: Write failed test** (`runTest` + `launch`, advanced with `advanceUntilIdle()`)

```kotlin
@Test fun takesFreeSeatImmediately()            // count=2: take("a"), take("b") It's all out of tune. onWait;holders()==["a","b"]
@Test fun thirdWaitsUntilRelease()              // count=2: c Tranquility onWait(["a","b"]) Hanging after;release("a") Back c Back;holders()==["b","c"]
@Test fun waitersAreServedInOrder()             // count=1: b、c In turn;release("a") → b Get it.c Still waiting()
@Test fun holderTakingAgainReturnsImmediately() // count=1: take("a") Twice.,Second time, no. onWait
@Test fun cancelledWaiterDoesNotSwallowSeat()   // count=1: b、c Wait.;Cancel b It's... job;release("a") → c Got it.;waiting() Empty
@Test fun releaseRacingCancelPassesSeatOn()     // count=1: b Wait.;release("a") and cancel(b) It's happening in the same dispatcher. → Eventually. holders() is empty or ["b"],And then... take("c") I can get it.(No leaks.)
@Test fun shrinkingSeatsDoesNotPreemptButGatesNewTakers() // count 2→1 Time a、b They're all in.;c Wait.;release("a") Back c Still waiting.;release("b") Back c Got it.
@Test fun releaseOfNonHolderIsNoop()
```

- [ ] **Step 2:** Running `./gradlew :app:testDebugUnitTest --tests '*PhoneSeatsTest'`, expected compilation failure (`PhoneSeats` does not exist).
- [ ] **Step 3:** Achieved `PhoneSeats.kt`(Note to the document header: The seat is the space for "the simultaneous operation of the mobile phone" as in the design document).
- [ ] **Step 4:** Run the same command again and expect all PASS.
- [ ] **Step 5:** Submit (with this plan and design document):`feat(task): Plus cell phone seating PhoneSeatsFirst, wait, then cancel. (#839)`

### Task 2: Change the registration area to the upper limit of the total number + seats, and lock it back to only view tasks using mobile phones

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskRegistry.kt`（`TaskCenter`）
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/ParallelCapability.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskQueueOps.kt:49-54`（`limit()`）
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskCenterState.kt:83-90`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskRelockOps.kt:33`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskService.kt` (delete `parallel` field, `center` construct)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskLaunchOps.kt:79,129` (twice `parallel = …`, replace the outdated note "Page dialogue"
- Test: `TaskRegistryTest.kt`、`ParallelCapabilityTest.kt`

**Interfaces:**
- Consumes: `PhoneSeats`（Task 1）
- Produces:
  - `TaskCenter` constructs new parameter `seatCount: () -> Int = { 1 }`, attribute `val seats = PhoneSeats(seatCount)`.
  - Add `seats.release(keyOf(run))` next to `resources.releaseOwner(keyOf(run))` in `onEnded(run)`; the seats that are canceled in the queue (`queued.removeAll` branch) do not involve seats.
  - `@Synchronized fun phoneUsers(ignore: R? = null): List<R>`: The key in `runs()` is in `seats.holders()` or `seats.waiting()` and is not `ignore`.
  - `object TaskCapacity { const val TOTAL = 4; const val LOW_RAM = 2; fun max(lowRam: Boolean): Int }`, placed in `ParallelCapability.kt`.
  - `ParallelCapability.detect(sdk: Int, lowRam: Boolean, userMax: Int): ParallelLimit` (remove the fourth parameter and `SECOND_DISPLAY_FAILED`, string `parallel_second_display_failed`).
  - `TaskService.limit(): ParallelLimit = ParallelLimit(TaskCapacity.max(lowRam), null)`; new `TaskService.seatLimit(): ParallelLimit` = `detect(...)` and write `taskState._parallelLimit`; `center` passes `seatCount = { seatLimit().max }`.
  - `TaskCenterState` deletes `secondDisplayFailed` and `markSecondDisplayFailed()`; `_parallelLimit` is retained and the meaning is changed to the number of seats (KDoc changed).
  - `TaskRelockOps.runsRemain()` changed to `center.phoneUsers(ignore).isNotEmpty()`.

- [ ] **Step 1: Write/modify failed tests**
  - `TaskRegistryTest`: `overLimitQueues` and other existing quota tests are reserved (still use `limit`, meaning the total number); new
    - `phoneUsersIgnoreChatOnlyRuns`: both a and b are Started; `seats.take(a.key)`; `phoneUsers()` == `[a]`; `phoneUsers(ignore = a)` is empty.
    - `endingRunReleasesItsSeat`: seatCount=1, a takes a seat, b waits for a seat (`launch`); b gets a seat after `onEnded(a)`.
  - `ParallelCapabilityTest`: Delete the example of "second screen failed" and reset the rest with three parameters; add `TaskCapacity.max(false) == 4`, `max(true) == 2`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests '*TaskRegistryTest' --tests '*ParallelCapabilityTest'`, expected compilation failure.
- [ ] **Step 3:** Click Interfaces to change the code. The `TaskRun` construct still receives the `parallel` parameter to Task 3 and then deletes it - `TaskService.center` in this task passes `true`.
- [ ] **Step 4:** The same command PASS; `./gradlew :app:compileDebugKotlin` passes.
- [ ] **Step 5:** Submitted:`feat(task): Change the total number of tasks to a wide constant ceiling, mobile seating in the registry; locking is for cell phone assignments only (#839)`

### Task 3: Pick up a seat when you answer the phone for the first time, and write down who you are waiting for when waiting for a seat

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/TaskState.kt` (`GateReason` plus `ref`)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/RunPhoneStage.kt` (take the seat at the beginning of `connectPhone`; the branch that failed to build the second screen)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskRun.kt` (delete `parallel` construction parameters and KDoc)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/RunAgentStage.kt:246`, `TaskQueueOps.kt:30` (`parallel` branch runs in parallel: constant refresh, constant use `nextResultId()`; `ID_RESULT` will be deleted if there is no reference anymore)
- Create: `app/src/main/java/com/wangzan101/ultronpro/task/SeatWaitCopy.kt`
- Modify: `app/src/main/res/values*/strings_task.xml` (add `task_waiting_seat`, `task_waiting_seat_other`; delete `parallel_second_display_failed`)
- Test: `app/src/test/java/com/wangzan101/ultronpro/task/SeatWaitCopyTest.kt`

**Interfaces:**
- Consumes: `TaskCenter.seats`（Task 2）
- Produces:
  - `GateReason(code, why, resumable, needsYou, val ref: String? = null)`: `ref` is "the conversation that we've been able to jump to," and only the seating is available.
  - `internal fun seatWaitCopy(title: String?): String` (`title.isNullOrBlank()` → `task_waiting_seat_other`, otherwise `task_waiting_seat`).
  - First line of `connectPhone` (after SDK check, before `sharedShell.acquire()`):
    `service.center.seats.take(key) { holders -> publish(TaskState.Held(GateReason.queued(seatWaitCopy(title(holderConv))).copy(ref = holderConv))) }`，
    `holderConv` = `holders.first()` corresponding to a mission, `conversationId` (`service.center.byKey`), `title` uses `ConversationStore.shared(service).title(id)`. Take the status before release etc. (as in the `WAITING_DISPLAY` paragraph, take a seat and write down `runState._state.value`).
  - The branch that fails to create a screen is changed to: `if (!service.otherRunHasDisplay(this)) throw e`, no longer `markSecondDisplayFailed()`, and the rest (`WAITING_DISPLAY` is rebuilt after waiting) remains unchanged.
  - `AndroidScreen(checkOtherTasks = true)`。

- [ ] **Step 1: Writing Failed Tests** `SeatWaitCopyTest`：`seatWaitCopyNamesHolder`（"Buying food." → "Buy food"`seatWaitCopyFallsBackWithoutTitle`（null and "  " → Equals other The case. `tr()` A single-detection approach takes a string.
- [ ] **Step 2:** Run `--tests '*SeatWaitCopyTest'`, expected failure.
- [ ] **Step 3:** Implemented by Interfaces; `./gradlew :core:test :app:compileDebugKotlin`.
- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest --tests '*SeatWaitCopyTest' --tests '*TaskRegistryTest'` PASS。
- [ ] **Step 5:** Submitted:`feat(task): First time I've got a seat in front of my cell phone, I've stopped at "Wait till the conversation" is over, and the second screen fails to return one once. (#839)`

### Task 4: Click on the prompt for waiting for a seat to jump to the dialogue about occupying a seat.

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskNotifications.kt` (click intent of task notification)
- Modify: Where the chat page displays the task status line (the component that renders the `Held` status line under `chat/ui/`, find it with `grep -rn "GateReason\|\.why" app/src/main/java/com/wangzan101/ultronpro/chat/ui`)
- Modify: Click on the floating capsule (`grep -rn "openApp(" app/src/main/java/com/wangzan101/ultronpro` to find where the dialog opens)

**Interfaces:**
- Consumes: `GateReason.ref`（Task 3）
- Produces: `internal fun TaskState.jumpTarget(own: String): String` = `(this as? TaskState.Held)?.reason?.ref ?: own` (put next to `SeatWaitCopy.kt`), which is used in three clicks to determine which dialog to open.

- [ ] **Step 1:** Add `jumpTargetPrefersRef` in `SeatWaitCopyTest` (Held with ref → ref; Running → own).
- [ ] **Step 2:** Run the test and expect failure.
- [ ] **Step 3:** Implement `jumpTarget` and receive three clicks; the line on the chat page can be clicked when `ref != null`, click `switchTo(ref)`.
- [ ] **Step 4:** Test PASS, `./gradlew :app:compileDebugKotlin` passes.
- [ ] **Step 5:** Submitted:`feat(task): "Wait till the conversation is over" to the conversation that took place on the trigger. (#839)`

### Task 5: Leave only parallel paths on the chat page

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatSession.kt:112-127` (Delete `parallelOn`, `parallel()`, `refreshParallel()`, `parallelFlag`; `ownTask()` changed to `shownTask.value?.first == _ui.value.conversationId`)
- Modify: `ChatViewModel.kt:102-103` (delegate `parallelFlag` parameters), `:355` (delegate collect without dialogue set), `:356` (delegate `session.parallel()`), `:427` (delegate KK8KT and caller grey-drop logic, and caller by "simplable "
- Modify: `ChatConversationOps.kt` (`switchTo` deletes the serial fallback; `openConversation` directly deletes the serial code after `return switchTo(id)`, retaining the beginning `deskParent` and `clearUnnumberedMainChoice`; `newConversation` only retains the parallel branch; `:323` constant `store.newConversation()`)
- Modify: `ChatSendOps.kt:307-…` (delete the whole section "Waiting for the previous job" and `pendingStart` if this is not useful), `:428` (`act` only leaves the scoped path, delete `serial` parameters and change all calls)
- Modify: `ChatLiveFollow.kt:240` (constant `unpark(id)`)
- Modify: `UltronProApp.kt:581` (delete `parallelFlag = …`)
- Modify: `res/values*/` delete `chat_wait_previous_task` (if there are no other references)
- Modify: PR #928 The added `DrawerBusyHint.kt` is not on main and is not involved; change the `enabled` of `canSwitch()` in the side bar/top bar to constant true or delete the parameter (`grep -rn "canSwitch" app/src/main`)
- Test: `ChatViewModelTest.kt`、`DeskChatOpsTest.kt`

**Interfaces:**
- Consumes: None (pure interface)
- Produces: `ChatViewModel` construct is missing `parallelFlag`; `act(scoped: (String) -> Unit)`.

- [ ] **Step 1:** Change test: Delete only the examples of serial behaviour (in construction) `parallelFlag = { false }` "Don't switch while busy."/New ); original `parallelFlag = { true }` . Save the parameter after it has been removed. `switchingWhileAnotherConversationRunsKeepsItsTask`(If there is a parallel use of the equivalent, no new examples are added).
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests '*ChatViewModelTest' --tests '*DeskChatOpsTest'`, expected compilation failure.
- [ ] **Step 3:** Press Files to delete the serial branch.
- [ ] **Step 4:** The same command PASS; `./gradlew :app:testDebugUnitTest` Full PASS.
- [ ] **Step 5:** Submitted:`feat(chat): Task is running in the middle sidebar, new buttons are still on the grey side → Chat pages will be only path-driven, switch, view, and create new ones whenever possible (#839)`

### Task 6: Settings and switches

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/SpeedFlags.kt:10,19,51` (remove `parallelTasks`; keys in old storage are ignored when parsing)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/ui/DeveloperOptionsScreen.kt:38` (delete line); delete strings `dev_parallel`, `dev_parallel_sub`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/ui/SettingsScreen.kt:193,257-262` (`parallel` is always `ParallelSetting(parallelMax, detect(sdk, lowRam, parallelMax))`, delete `runtimeLimit` related to the second screen judgment)
- Modify: Change `parallel: ParallelSetting?` in `DuringWorkScreen.kt` to non-empty (if there is only one caller)
- Modify: `res/values*/strings_settings.xml` to Global Constraints; `parallel_needs_14` for `strings_task.xml` to `parallel_needs_14` and `parallel_low_ram` to "System Phone" (in Chinese: "System also needs Andre 14 or an updated system") "Systems are small, only one App"
- Modify: `FeatureFlags.kt:60` KDoc changed to seat meaning
- Test: `DeveloperSwitchesTest.kt`, parsing test of `SpeedFlags` in core (if any)

- [ ] **Step 1:** Change the test: `DeveloperSwitchesTest` removes `parallel-tasks`; core adds `legacyParallelTasksKeyIsIgnored` (old JSON containing `"parallelTasks":true` can be parsed, and the other fields remain the same).
- [ ] **Step 2:** `./gradlew :core:test :app:testDebugUnitTest --tests '*DeveloperSwitchesTest'`, expected failure.
- [ ] **Step 3:** Press Files to change. `grep -rn "parallelTasks" app core` should yield no results.
- [ ] **Step 4:** `./gradlew :core:test :app:testDebugUnitTest :app:lintDebug` passed.
- [ ] **Step 5:** Submitted:`feat(settings): "Significant tasks" are only in the developers' switches. → Replace "the task of operating the cell phone" with "the task of operating the cell phone" in all versions. parallelTasks Switch (#839)`

### Task 7: Real machine return and PR

Tester: Anzor 14 (`svc power stayon true` is kept, without locking screens, without inputting PIN). When you are packed with debug, you press the following table and the result is written in the PR description.

- [ ] The complete process of a single task: sending messages, model questions and answers, confirmation, takeover, cancellation, result notification, picture-in-picture - the same as before the change.
- [ ] Conversation A is operating the App, switch to Conversation B for pure chat and send messages → both sides are in progress at the same time; switch back to A to see its progress.
- [ ] During the task, you can enter other dialogues, new dialogues, new projects, or new top bar → in the sidebar.
- The [ ] settings have seats adjusted to 1: A operations B also open App → B displaying "A Titles" as "A has finished cell phone"; this line jumps to A; A ends with B automatically.
- [ ] Stop B while waiting for a seat → B stops immediately, A is not affected.
- [ ] Lock screen back (the user needs to be present to cooperate with the unlock authorization, and we do not need to enter the PIN): If it cannot be arranged, write it in the PR that it has not been verified, and rely on the `phoneUsersIgnoreChatOnlyRuns` single test coverage.
- [ ] `./gradlew :app:testDebugUnitTest :core:test :app:lintDebug` All green; push `feat/phone-seats`, open PR, text states: Close #928 Not merged, release version user behavior changes, not verified on real devices below Android 14.
