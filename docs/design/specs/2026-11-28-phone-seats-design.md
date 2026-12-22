# Mobile phone seat: Unlimited chatting, only limited tasks of operating mobile phones at the same time

Date: 2026-11-28 . Related: #839

## Why

The release is now "One Job Running, All Other Locks": the sidebar dialogue point is not in, the new button is not responding, the other conversation is only going to wait until the first one is finished. The root is the limit to hanging the wrong layer
The real limitations are the resources to operate mobile phones (virtual screens, focus, memory), but now the "task" is the only one that is available for a simple chat, a web search, and a sandbox.

Targets: Chat, switchover, viewing, new ones can be done at any time, and tasks of different conversations can be performed simultaneously; only "tkökt" can be used to do the same, depending on the capacity of the equipment, and when it is not enough, the steps to use the cell phone, and to say what is waiting.

## What it looks like now (confirmed by reading the code)

- The mobile phone is connected only after it is used: the mobile phone is not connected at the beginning of the task, and the built-in assistant and virtual screen (`LazyPhoneScreen` / `LazyAgentDisplay` of `task/RunPhoneStage.kt`) are connected only when the app is operated for the first time. The task of not touching the mobile phone does not build the screen from beginning to end.
- The mobile phone layer already has resource-level waiting and mutual exclusion: when the second screen fails to be built, the task enters `Held(queued(WAITING_DISPLAY))` and waits for the other screens to be released before building again; two tasks of the same App cannot be opened at the same time (`TaskRegistry.reserve`); clipboard lock, main screen takeover queue (`ResourceScheduler`).
- Two "mission-based" gates:
  1. Register slots: `running.size < limit().max` in `TaskRegistry.tryStart`; `TaskService.limit()` always is 1 when switch is switched on. Switches are only available in the debugging, performance version developers option.
  2. Chat-page Serial Mode: `ChatSession.parallel()` is fake, `ChatViewModel` places the task status of the service without any dialogue directly on the current page (`taskState.collect { … live.onState(s) }`), so it is only possible to lock switch and create new (`canSwitch()`) while busy. Parallelly, it is the path (`shownTask` + `ChatLiveFollow.follow/unpark/parkLive`) to follow the dialogue, to remove, to cut back and to build new ones.

## Goal/Do Not Do/Anti-Goal

Objective
- Tasks of different conversations can be opened and carried out at the same time at any time; switching, viewing, and creating new chat pages are always available.
- The number of seats is set by the capacity of the equipment, the number of mobile phones operating, the number of seats is set by the number of seats; when there is no seat, the task stops at the first place to use the phone, etc., the interface and the notification says, "Wait for another to run out of cell phones."
- The release version and debug version behave the same, remove the `parallelTasks` experimental switch.

Do not do
- Run two things at the same time in the same conversation (still one at a time, and still queue up later).
- Task mutual exclusion rules in the same workspace (same project) do not change (`sameWorkspaceActive`).
- Ask the person waiting for the task to lend out the seat (decided: keep it forever, see below).
- A separate patch, "read-only browsing" - is no longer needed after this design is completed; it is then closed.

Counter-target
- Two tasks compete for the same screen or the same focus, confusing each other.
- After the phone is unlocked by a task, it is still locked because other tasks that do not touch the phone are still running.
- The task is stuck in waiting silently, and the user cannot tell what it is waiting for.
- After users of the release version upgrade, existing single task processes (sending messages, taking over, confirming, and notifying) will be rolled back.

## Plan comparison

A. **Seats are hanging on the "Facescreening" step (using)**: Registry only has a maximum total of width; first operation AppYou can't get a seat while you're preparing to build a screen. `WAITING_DISPLAY` Wait; interfaces are aligned to parallel paths.
Change focus, behavioral visualization; the cost is that the parallel interface path will be the default of all users and will require a serious return.

B. determines whether the mission will be "cell phoned" and decides again that it will not be available: the mission starts with a cell phone (moderated to decide), and is wrong to prevent conversation or overdoes.

C. reserves the existing task-based spaces, raising the default ceiling for the release only: pure chats are still blocked by the task of operating a mobile phone, and Andre 14 is still one at a time, no problem. Do not use it.

## Design (determined part)

**Registration Office**
- `limit()` does not look at `parallelTasks`: the total ceiling is a constant, for example, 4 (low memory device 2), which is out of control only for memory and request protection; by the ceiling, enter the old capacity queue and state "work performed simultaneously is completed and one of them is finished".
- The rules for the same conversation and the same workspace remain unchanged.

**Mobile Seat**
- Seats = Device Capability: Anjo 14 has the following or low memory of 1 (View screen does not have an independent focus on / memory); the rest of the settings are "Pilots for simultaneously operating mobile phones", 1-3, default 2. This is now `ParallelCapability.detect`, meaning "no tasks" to "no seats".
- **Time to pick up a seat: the first move on the mission to the cell phone**(Accessor judgement: submitted at the builder's inspection).`AndroidSelfPort` Only ULTRON-PRO Navigate, send a notice in your own interface, without touching your cell phone screen, without taking your seat (reading code confirmation when writing your plan). `LazyPhoneScreen` The phone's all on -- open it. App, system command, event tool — `connectPhone` First step, handcard (in the first place)`TaskGate` It's... `onPhone` Branch, with unmanned unlocks) and pre-feed screens. This way, locks, actions on the main screen, screens are in the seat, Andre. 14 Below (sitting is 1There will be no two tasks that will move the main screen simultaneously. The cost: a single system command will take the seat and accept it.
- Checking and accounting are done in the same lock in the registry (same as `reserve(pkg)`), to prevent both tasks from passing the check at the same time. Seats are recorded in the register (who holds, who is in, etc.) and is no longer inferred with `displayId >= 0`.
- No seats available: release `Held(queued(…))`It says which conversation is in the picture, like "Wait."<Dialogue title>"Employed mobile phone" and this line on a call, capsule or chat page can jump to that conversation (delivering: waiting for time, so that people know where to go to deal with it). Hang up, have a seat to wake up in order to take it down. Waiting without delay (and taking over is consistent) can be cancelled and suspended.
- **The seat will be reserved until the end of the task** (determined by the user): The task will stop and wait for the user to answer, and the seat will not be left when waiting for the user to take over - the apps and progress on the screen are all on this screen. The seats are put together when the screen is released (mission end).
- The second screen failed to build: no more process-level permanent latch (`secondDisplayFailed`). This time, follow the existing logic and wait for other screens to be released before building them; subsequent tasks will be tried according to the number of seats as usual, and if they fail once, they will wait again.

** lock only for mobile phone task **
- Now, when the mission unlocks the cell phone, the "all tasks" are closed in the register. The only one that was ever done was the same price; if it was the same, a long-challenged mission would keep the phone unlocked, and it would be a safe step backwards.
- Changed to only looking at tasks holding a seat or waiting for a seat: when they are all over, they will be locked back as usual. Pure chat tasks do not extend the unlocking time.
- The screen is always on (`KeepAwake`). Each task is taken and put away by itself. It is only held for a while when it is handed over to the next one in the capacity queue. It is not extended across tasks or changed (read the code to confirm when writing the plan).

** always follows the "parallel" of ** where other switch-dependent places
- `TaskRun.parallel` is always true: check whether other tasks are in use before opening the App (`checkOtherTasks`), refresh notifications when the takeover queue changes, and use individual numbers instead of shared `ID_RESULT` for result notifications.
- Chat Page:`ChatSession.parallel()` And keep it true and delete the branches of the rows.`switchTo`/`openConversation`/New/`act` , the path of the serial,`ChatSendOps` The "wait until the last job" part of Lee's story,`ChatViewModel` The one that doesn't even speak to the state. collect；`canSwitch()` There is no more entry of grey in the sidebar and the top bar.
- Settings: Remove the "discretionary dialogue" from the Developer option; replace "work in parallel" with "task to operate the cell phone" on the "task to run" page, all versions showing the use of the 1 for reasons and locking the 1 in the `FeatureFlags` field (remembered when reading old storage).

## Leave it to the implementer to decide

- A specific value for the total cap (4 / low memory 2 is recommended).
- The implementation method of seat waiting (lock + conditional waiting, or the existing polling `delay` writing method) and the details of the wake-up sequence, as long as it is first-served, first-served, and can be cancelled.
- How to display picture-in-picture, capsule, and notifications when waiting for a seat - just use the existing `Held(queued(…))` display.
- Adjustments to related tests after serial path deletion.

## Risk and Verification

- The greatest risk is that the parallel interface path was previously used only for debugging, performance and now is default for all. The acceptance is to cover the entire process (transmission, question answer, confirmation, taking over, cancellation, notification, painting) of the individual task without returning; that the two conversations are held simultaneously with one operating mobile phone; that the second one is stopped on the cell phone "waiting for the end of the cell phone" and automatically connects to the first end; that the seat is also set up on the 1 device; and that the cell phone task is unlocked and closed and then the other chat is kept locked as it is.
- The test machine at hand is Android 14, and the path with seat 1 needs to be simulated by setting the seat to 1; there is no real machine below Android 14, and the unit test covers `detect` and seat assignment.
