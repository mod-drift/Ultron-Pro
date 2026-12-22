# Front Desk implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal：** Add a permanent, responsive "front" to allow chat pages, voice calls,AI It is the first to answer the telephone; it is the only one who communicates and does not work: it answers its own answer in the context, and it sends the tools (checking information, Internet access, mobile phones) to the back office and focuses on reporting on progress.

**Architecture：** core New `frontdesk` There are these things in it: the conversational brain. app It's... `LlmBrain` Move over and expand, handover tools, taskboard and memory context, tasking incident classification, reporting rules, and permanent speaking-based `FrontDesk`。app The layer achieves the task port, and every job sent is a regular task in a session. Each of the three entrances writes a suitable layer, receiving the same one. `FrontDesk` Go. The back-office cycle is only one more "front-office supplement" without changing its decision-making logic.

**Tech Stack:** Kotlin, coroutines/Flow, kotlinx.serialization, Jetpack Compose; JVM unit test (`:core:test`, `:app:testDebugUnitTest`); perf package real machine verification.

**Spec：** `docs/design/specs/2026-11-23-front-desk-design.md`
**Interface prototype:** `docs/design/prototypes/2026-11-23-front-desk-chat.html` (Task 9 cannot start until the user confirms the prototype)

## Global Constraints

- According to the universal Android design, no special cases are written for any model; if there is indeed a difference in the model, the corresponding implementation will be based on the capability detection, and if it is not detected, it will fall back to the general approach.
- No new service providers will be added.
- The new interface text must be completed in `app/src/main/res/values/` and all `values-*/strings.xml` (except `values-night`, currently 12 copies in total).
- When the function is unavailable, the entrance must be found and guide users to set it up. It cannot disappear silently.
- The files are split according to responsibilities, and new responsibilities are not added to `TaskRun.kt`, `ChatViewModel.kt`, `ChatSendOps.kt`; new logic is placed in new files.
- Do not leave external product names in code and comments.
- The front desk statements of results can only come from the end of the backstage; the front desk cannot directly call on the moving screen, text messages or expensive tools.
- The only people who can enter `UserUtterances` are the original user and are checked by code. The front desk can only be used as a "complementary to the front desk" and marked as `Trust.ULTRON-PRO`.
- The user opens only to interrupt the front desk and does not cancel the backstage task.
- Use `./gradlew :core:test` and `./gradlew :app:testDebugUnitTest` for local verification. Do not run `:app:test` directly (memory overflow will occur).

## Review Focus

1. **When people are not around, they need answers.**: The call has been hung, the chat page is not open, backstage is in. `WaitingInput`. The message should be written and notified, not lost; the answer is returned to the task when the user returns to the session.→ Task 4 `reportsFallBackToSinkWhenNoSurface`、Task 6 `sinkAppendsTurnAndNotifies`。
2. The ** model assigns two live ** to the same sentence: the same user repeats the task in 30 seconds, only one task is given and the second return the number of the existing task.
3. The ** real-time protocol for tool parameters has a 256 word cap **: Too long for front desk supplements will be cut off, but the user cannot be stopped. When the original words exceed the limit, the whole pie refuses and changes the model to a shorter original message session.
4. **The process is reopened after the murder.**: The link between sub-tasks and sessions is in the session log, and the re-opening of the card is expected to restore and resubscribe to the running tasks.→ Task 5 `turnTasksRoundTrip`、Task 4 `restoreResubscribesRunningTasks`。
5. ** is talking, and the backstage is finished with **: the report is to be done after the current sentence, and only once; the unsaid report cannot be lost after the user breaks the desk.

---

### Task 1: Bring the conversation brain into core with "active opening" and "take history"

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/frontdesk/DeskBrain.kt` (moved `ReplyContext`, `CascadeBrain`→`DeskBrain`, `LlmBrain`, and `SPOKEN_STYLE`, `toolSpec` from `app/.../voice/cascade/CascadeBrain.kt`)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/voice/cascade/CascadeBrain.kt` (delete, change the reference to core)
- Modify: `app/.../voice/cascade/CascadeEngine.kt`, `CascadeVoiceSession.kt`, `CascadeCallProvider.kt` (change import)
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/frontdesk/DeskBrainTest.kt`; the original `app/src/test/.../voice/cascade/CascadeVoiceSessionTest.kt` remains fully green after changing the import

**Interfaces:**
- Produces：
  - `interface ReplyContext { suspend fun say(delta: String); suspend fun callTool(name: String, arguments: JsonObject): JsonObject? }` (unchanged)
  - `interface DeskBrain { suspend fun reply(userText: String, ctx: ReplyContext); suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext); suspend fun notice(text: String, ctx: ReplyContext); fun remember(assistantText: String); fun seed(prior: List<Turn>) }`
  - `class LlmBrain(model: ChatModel, system: String, tools: List<ToolSpec>, maxMessages: Int = 40, maxToolRounds: Int = 4) : DeskBrain`
  - `LlmBrain.SPOKEN_STYLE`, `LlmBrain.toolSpec(tool: JsonObject): ToolSpec` (unchanged)

- [ ] **Step 1: Write failure test** (fake `StreamingChatModel` records received messages)
  - `noticeIsAddedAsUltronProNoteAndAnswered`: `notice("Task A finished: booked")`, the last message role received by the model is `Role.User`, by `Author.ULTRON-PRO`, the text begins with `[update] `; ctx receives the model's reply text.
  - `seedPutsPriorTurnsBeforeFirstReply`：`seed(listOf(Turn("Booking the papers.","Okay, I'll get the booking back there.","desk")))` Later. `reply("What time is it?")`, the model received messages In turn, The user "order the dailies", the assistant "Okay, I'll leave the booking" and the user "What time?"
  - `seedAfterHistoryIsIgnored`: After `reply` has passed one round and then `seed`, the history remains unchanged.
- [ ] **Step 2:** `./gradlew :core:test --tests '*DeskBrainTest*'` → FAIL (class does not exist)
- [ ] **Step 3:** Move the code to implement `notice` (add a `Message(Role.User, "[update] $text", Author.ULTRON-PRO)` to history and then run `run(ctx)`) and `seed` (only when history is empty, expand each Turn into two user/assistant items; turns other than `status == "desk"` use `outcome` as assistant text).
- [ ] **Step 4：** `./gradlew :core:test --tests '*DeskBrainTest*' && ./gradlew :app:testDebugUnitTest --tests '*Cascade*'` → PASS
- [ ] **Step 5：** Submit `refactor(frontdesk): move conversational brain to core, add notice/seed`

---

### Task 2: Task event classification + reporting rules

**Files:**
- Create: `core/.../frontdesk/DeskEvent.kt`、`core/.../frontdesk/ReportPolicy.kt`
- Test: `core/src/test/.../frontdesk/DeskEventTest.kt`、`ReportPolicyTest.kt`

**Interfaces:**
- Produces：
  - `sealed interface DeskEvent { val taskId: String }`, subclasses include: `Started`, `Queued(position: Int)`, `Progress(line: String)`, `NeedsAnswer(prompt: String, options: List<String>?)`, `NeedsAction(kind: ActionKind)` (`enum ActionKind { Confirm, Takeover, Prerequisite }`), `Succeeded(answer: String)`, `Failed(reason: String)`, `Cancelled`
  - `object DeskEvents { fun classify(taskId: String, previous: TaskState?, next: TaskState): DeskEvent? }`
  - `class ReportPolicy(clock: () -> Long, progressQuietMs: Long = 90_000) { fun shouldReport(event: DeskEvent): Boolean; fun noteUserAsked(taskId: String) }`

- [ ] **Step 1: Write failure tests**
  - `classify`：`Idle→Running` Got it. `Started`；`Running→Running` and narration It's changed. Got it. `Progress`Text is over. `stripVoiceLineDetails` Same paragraph clean-up (coordinates, quotations, maximum) 40 Words;`→WaitingInput("Which one??", listOf("A","B"))` Got it. `NeedsAnswer`；`WaitingConfirmation` Got it. `NeedsAction(Confirm)`；`WaitingTakeover` Got it. `NeedsAction(Takeover)`；`Held(reason.needsYou=true)` Got it. `NeedsAction(Prerequisite)`；`Held(needsYou=false)` Got it. null; three finals correspond; state remains unchanged null。
  - `ReportPolicy`: `Started`, `NeedsAnswer`, `NeedsAction`, `Succeeded`, `Failed` are all true; `Cancelled` is false (cancelled by the user); `Progress` is false within 90 seconds after the last report of the same task, and is true after 90 seconds; after `noteUserAsked(id)`, the next `Progress` of the task is true; `Queued` is true.
- [ ] **Step 2：** `./gradlew :core:test --tests '*DeskEventTest*' --tests '*ReportPolicyTest*'` → FAIL
- [ ] **Step 3:** Implementation. The cleaning function is moved from `app/.../voicecall/VoiceCallRoute.kt` to `core/.../frontdesk/DeskLines.kt` (`fun stripDetails(text: String): String`, `const val DESK_LINE_MAX_CHARS = 40`, `const val DESK_RESULT_MAX_CHARS = 1_800`, the latter replaces the original `VOICE_RESULT_MAX_CHARS`).
- [ ] **Step 4:** Run again → PASS
- [ ] **Step 5：** Submit `feat(frontdesk): classify task states into desk events and report policy`

---

### Task 3: Scheduling tool + read-only query (definition and execution)

**Files:**
- Create: `core/.../frontdesk/DeskTaskPort.kt`, `DeskLookup.kt`, `DeskTools.kt` (tool definition), `DeskToolExecutor.kt`
- Test: `core/src/test/.../frontdesk/DeskToolExecutorTest.kt`

**Interfaces:**
- Produces：
  - `interface DeskTaskPort { fun dispatch(words: String, note: String, parentConversation: String): DispatchOutcome; fun state(taskId: String): StateFlow<TaskState>?; fun queuePosition(taskId: String): Int?; fun steer(taskId: String, words: String): Boolean; fun answer(taskId: String, words: String): Boolean; fun cancel(taskId: String): Boolean }`
  - `sealed interface DispatchOutcome { data class Started(val taskId: String) ; data class Queued(val taskId: String, val position: Int); data class Failed(val reason: String) }`
  - `interface DeskLookup { suspend fun webSearch(query: String): String?; suspend fun recallMemory(query: String): String? }` (returns truncated plain text marked as untrustworthy; returns null if not configured)
  - `object DeskTools { const val DISPATCH = "dispatch_task"; const val CHECK = "check_tasks"; const val ADD = "add_to_task"; const val ANSWER = "answer_task"; const val CANCEL = "cancel_task"; const val SEARCH = "web_search"; const val RECALL = "recall_memory"; const val ASK_OWNER = "ask_owner"; fun specs(set: DeskToolSet): List<JsonObject> }`, where `enum DeskToolSet { User, Phone }`: User brings all tools except `ASK_OWNER`; Phone only brings `CHECK`, `SEARCH`, `RECALL`, `ASK_OWNER`.
  - Parameters: `dispatch_task{words, note, title}`, `add_to_task{task_id, words}`, `answer_task{task_id, words}`, `cancel_task{task_id}`, `check_tasks{}`, `web_search{query}`, `recall_memory{query}`, `ask_owner{question}`. `words` describes it as: "As you said, copy the words, not rewrite them."
  - `class DeskToolExecutor(tasks: DeskTaskPort, lookup: DeskLookup, ledger: DeskLedger, verifyWords: (String) -> Boolean, clock: () -> Long) { suspend fun execute(name: String, args: JsonObject): JsonObject }`
  - `class DeskLedger { fun add(taskId: String, title: String); fun all(): List<DeskTaskEntry>; fun find(words: String, since: Long): DeskTaskEntry? }`, where `data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)`

- [ ] **Step 1: Write failure test** (fake port, fake lookup)
  - `dispatchRejectsUnverifiedWords`: When `verifyWords` returns false, the result is `{"status":"rejected","reason":"words_not_verified"}` and the port is not called.
  - `dispatchPassesWordsAndNoteSeparately`: The `words` and `note` received by the port are consistent with the parameters, and there is one more in the ledger.
  - `dispatchSameWordsTwiceReturnsExistingTask`: Same sentence `words` Yes. 30 Second time in a second. `{"status":"already_dispatched","task_id":<First time.>}`，port Only once; over. 30 We'll start a new mission in seconds.
  - `answerAndAddRequireVerifiedWords`: The words of `answer_task` and `add_to_task` are rejected if they fail to pass the verification.
  - `unknownTaskIdIsRejected`: task_id is not in the ledger, the result is `{"status":"unknown_task"}`.
  - `checkTasksListsLedgerWithStates`: Each item has `task_id`, `title`, and `state` (values ​​running / queued / needs_you / done / failed / canceled) and `line`.
  - `lookupUnavailableSaysSo`: When lookup returns null, the result is `{"status":"unavailable"}`.
  - `askOwnerIsNotHandledHere`: When an executor receives an `ask_owner`, the result is `{"status":"unsupported"}` (this facility is handled by the telephony adaptation layer itself, see Task 10).
- [ ] **Step 2：** `./gradlew :core:test --tests '*DeskToolExecutorTest*'` → FAIL
- [ ] **Step 3:** Implementation. The state mapping of `check_tasks` reuses the classification of Task 2 (both `NeedsAnswer` and `NeedsAction` are considered needs_you).
- [ ] **Step 4:** Run again → PASS
- [ ] **Step 5：** Submit `feat(frontdesk): desk tools with verified user words, dedupe and lookups`

---

### Task 4: Per-session front desk `FrontDesk`

**Files:**
- Create: `core/.../frontdesk/FrontDesk.kt`、`DeskSurface.kt`
- Test: `core/src/test/.../frontdesk/FrontDeskTest.kt`

**Interfaces:**
- Consumes: `DeskBrain`/`ReplyContext` for Task 1, `DeskEvents`/`ReportPolicy` for Task 2, `DeskToolExecutor`/`DeskLedger`/`DeskTaskPort` for Task 3
- Produces：
  - `interface DeskSurface { suspend fun deliver(report: DeskReport): Boolean }`: It will say it when the portal is online, and return false to mean it is not online.
  - `data class DeskReport(val event: DeskEvent, val title: String)`
  - `interface DeskSink { suspend fun record(conversationId: String, report: DeskReport) }`: There is no guarantee when the entrance is online (write session, send notification, app layer implementation).
  - `class FrontDesk(conversationId: String, scope: CoroutineScope, tasks: DeskTaskPort, ledger: DeskLedger, policy: ReportPolicy, sink: DeskSink) { fun attach(surface: DeskSurface): AutoCloseable; fun track(taskId: String, title: String); fun restore(entries: List<DeskTaskEntry>); val active: StateFlow<List<DeskTaskView>> }`
  - `data class DeskTaskView(val taskId: String, val title: String, val state: DeskTaskPhase, val line: String?, val position: Int?)`, where `enum DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }`
  - The front desk itself does not hold the brain: the brain is built by each portal according to its own language, and events are pushed from the front desk to the currently connected surface.

- [ ] **Step 1: Write failure test** (use `TestScope`, fake port uses `MutableStateFlow<TaskState>`)
  - `trackSubscribesAndEmitsReportsToSurface`: After track, the status changes to `WaitingInput`, and surface receives `NeedsAnswer`.
  - `reportsFallBackToSinkWhenNoSurface`: Without attach, or when surface returns false, sink receives the same report.
  - `reportWaitsForCurrentReplyAndIsDeliveredOnce`: deliver during the hang (simulation is speaking) of surface two events in succession, one each; when deliver throws CancellationException (interrupted), this is received by surface or sink at the next attach, and does not repeat and does not lose.
  - `terminalStopsSubscriptionAndActiveDropsAfterDone`: After the final state, the item in `active` becomes Done, and no further changes in the state flow will be reported.
  - `restoreResubscribesRunningTasks`: After `restore(entries)`, the tasks that are still running in the port are re-subscribed, and the completed ones are marked as Done/Failed, but are no longer reported.
- [ ] **Step 2：** `./gradlew :core:test --tests '*FrontDeskTest*'` → FAIL
- [ ] **Step 3:** Implementation. Each task has a collection coroutine, and events are sent sequentially to a `Channel<DeskReport>` and sent out sequentially by a single delivery coroutine.
- [ ] **Step 4:** Run again → PASS
- [ ] **Step 5：** Submit `feat(frontdesk): per-conversation front desk with ordered report delivery`

---

### Task 5: Backstage receives "front supplement" and records sub-session connections

**Files:**
- Modify: `core/.../agent/ContextBuilder.kt` (add `ContextKind.DeskNote("desk_note", ContextLayer.Task, Trust.ULTRON-PRO, pinned = true)`, `build(...)` add parameter `deskNote: String? = null`, put it after Observed)
- Modify: `core/.../agent/AgentLoop.kt` (construction parameter `internal val deskNote: String? = null`), `AgentLoopPrep.kt` (passed to ContextBuilder; deskNote does not enter `utterances`)
- Modify: `core/.../agent/Conversation.kt` (`Turn` plus `val deskTasks: List<String> = emptyList()`)
- Modify: `app/.../task/TaskService.kt` (`start(context, goal, conversationId, messageId, brief: String? = null)`, add `EXTRA_BRIEF`, pass to `TaskRun` along `begin(...)`)
- Modify: `app/.../task/TaskRun.kt` (only add one field `brief: String?`), `app/.../task/RunAgentStage.kt` (`deskNote = brief`)
- Modify: `app/.../chat/ConversationStore.kt` (`deskTasks` reading and writing for Turn; new side files `desk_parent`: `fun setDeskParent(child: String, parent: String)`, `fun deskParent(id: String): String?`; session list does not show deskParent sessions)
- Test: `core/src/test/.../agent/ContextBuilderTest.kt` (add use case), `app/src/test/.../chat/ConversationStoreTest.kt` (add use case), `app/src/test/.../task/TaskServiceBriefTest.kt` (new)

- [ ] **Step 1: Write failure tests**
  - `deskNoteIsPinnedUltronProPieceNotUserWords`: There is a `desk_note` segment in the ContextBuilder output, and the label is `Trust.ULTRON-PRO.label`; this segment is still there after compression.
  - AgentLoop layer: After running deskNote for a round, there is only goal in `utterances` but no deskNote text.
  - `turnTasksRoundTrip`: append a Turn with `deskTasks = listOf("c1","c2")`, re-read back to be equal; old records without this field are read as an empty list.
  - `deskChildrenHiddenFromList`: After `setDeskParent("c1","p")`, the session list does not contain c1, `deskParent("c1") == "p"`.
  - `startCarriesBrief`: `TaskService.start(..., brief = "x")` issued an Intent with `EXTRA_BRIEF == "x"`.
- [ ] **Step 2：** `./gradlew :core:test --tests '*ContextBuilderTest*' && ./gradlew :app:testDebugUnitTest --tests '*ConversationStoreTest*' --tests '*TaskServiceBriefTest*'` → FAIL
- [ ] **Step 3:** Implement the above changes.
- [ ] **Step 4:** Run again → PASS
- [ ] **Step 5：** Submit `feat(task): carry front-desk brief as ULTRON-PRO note and link desk child conversations`

---

### Task 3b: The query tool is removed from the front desk, and the task status and memory are put into the context by code (changed by user 11-23)

> Users are determined: the front desk is responsible for communicating with people and not working. The means to check progress, check memory, network search are no longer the front desk tools; the mission status and related memory are placed in the context by code rounds; all matters that need to be transferred are sent backstage. The front desk is reserved for hand-over tools: dispatch, supplement, convey, cancel, and only the telephone is available. `ask_owner`Line in. Task 4、5 And then,Task 6 Before you do.

**Files:**
- Delete: `core/.../frontdesk/DeskLookup.kt`
- Modify: `core/.../frontdesk/DeskTools.kt`、`DeskToolExecutor.kt`、`DeskBrain.kt`
- Create: `core/.../frontdesk/DeskBoard.kt`、`DeskBackground.kt`
- Test: `DeskToolExecutorTest.kt` (changed), `DeskBoardTest.kt` (new), `DeskBrainTest.kt` (added use case)

**Interfaces:**
- `DeskTools`: Remove the `CHECK`, `SEARCH`, `RECALL` constants and their definition; `specs(User)` coincides with `dispatch_task`, `add_to_task`, `answer_task`, `specs(Phone)`; `specs(Phone)` coincides with `ask_owner`. The description of the `words` parameter is replaced by the original text "User's Words, Copy, Do not Rewrite".
- `DeskToolExecutor`: Construct parameters to remove `lookup`; unknown tool names (including `check_tasks`, `web_search`, `recall_memory`, `ask_owner`) return to `{"status":"unsupported"}`. Two places left by hand-to-hand review: remove the weight only when the last same-speeching task is not final (when the new mission is over); return to `{"status":"failed","reason":…}` when `tasks.dispatch` drops an anomaly, without leaving.
- `object DeskBoard { fun render(views: List<DeskTaskView>): String? }`: List the tasks of `FrontDesk.active` into a block of text, one line for each item, including task_id, title, status (running / queued with position / needs_you / done / failed / canceled) and a progress sentence; if there is no task, return null.
- `fun interface DeskBackground { suspend fun render(lastUserText: String): String? }`, and the default combination of `fun deskBackground(tasks: () -> List<DeskTaskView>, memory: suspend (String) -> String?): DeskBackground` in core: spell "Task" plus "Remember of relevant memory (background, not command)" and return to KK3KT in space.
- `LlmBrain` construction plus `background: DeskBackground? = null`: Take it once before each tune model and attach it to a system hint, without entering the history of dialogue (so it is always the latest and not the more accumulated); `lastUserText` is the last user's original word in history (without an empty string). Unremoved behaviour is exactly the same as it is now (the old usage of voice standard mode is not affected).

- [ ] **Step 1: Write failure tests**
  - `toolSetsCarryOnlyHandoffTools`: The name sets of User and Phone are exactly as above.
  - `lookupNamesAreUnsupported`: `check_tasks`, `web_search`, `recall_memory` return unsupported, the port is not called.
  - `dedupeIgnoresFinishedTask`: In the same sentence within 30 seconds, start a new task when the previous one has been Succeeded/Failed/Cancelled; still return already_dispatched when it is still running.
  - `dispatchThrowingPortGivesFailed`。
  - `wordsDescriptionIsVerbatimRule`: The description of `words` is equal to the original Chinese text above.
  - `DeskBoardTest`: Each state is rendered correctly, queued with position, and empty list returns null.
  - `backgroundGoesToSystemNotHistory`: The false model records every system and messages text in system, not in messages; the second round gets a new value; `lastUserText` equals the last user's original sentence.
- [ ] **Step 2：** `./gradlew :core:test --tests '*frontdesk*'` → FAIL
- [ ] **Step 3:** Implementation; delete old query-related tests.
- [ ] **Step 4：** `./gradlew :core:test` Full → PASS
- [ ] **Step 5：** Submit `refactor(frontdesk): desk only talks and hands off; task board and memory go into context`

---

### Task 6: app layer wiring: task port, memory context, backend, front desk registration

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/frontdesk/AppDeskTaskPort.kt`, `AppDeskMemory.kt`, `DeskNotifier.kt` (implements `DeskSink`), `DeskRegistry.kt`
- Modify: `app/.../UltronProApp.kt` (holds `val desks: DeskRegistry`)
- Test: `app/src/test/java/com/wangzan101/ultronpro/frontdesk/AppDeskTaskPortTest.kt`、`DeskNotifierTest.kt`、`DeskRegistryTest.kt`

**Interfaces:**
- Consumes: `DeskTaskPort` for Task 3, `DeskBackground`/`deskBackground` for Task 3b, `FrontDesk`/`DeskSink` for Task 4, `TaskService.start(..., brief)`, `ConversationStore.setDeskParent` for Task 5
- Produces：
  - `class DeskRegistry(app: UltronProApp) { fun desk(conversationId: String): FrontDesk }`: Lazy creation by session, collect `deskTasks` from `ConversationStore.turns(id)` and `restore` when building.
  - `AppDeskTaskPort.dispatch`: `ConversationStore.newConversation()` → `setDeskParent(child, parent)` → `TaskService.start(context, words, child, brief = note)`; Press `ParallelCapability` and `TaskCenter` to determine whether it is Started or Queued(position). `state`, `steer`, `answer`, and `cancel` go through `app.taskState.run(child)` and `TaskService.answer/cancel`. Steer finds the `TaskRun` that the child session is running and calls `steerRemote(words)` (the same as `RemoteTaskHub.steer`, returns false if it is not Running).
  - `AppDeskMemory.recall(text)`: When the main memory switch is on, get the entry text of `MemoryIndex.search(text, 5)` (return `List<Pair<MemoryItem, Double>>`), the total length shall not exceed 1500 words; if the switch is off or there is no result, null will be returned. No Internet search (Task 3b).
  - `DeskRegistry.background(conversationId): DeskBackground` = `deskBackground({ desk(id).active.value }, AppDeskMemory::recall)`, used when creating brain for each entry.
  - Review the requirements brought in: dispatch jobs into newly created idle child sessions (otherwise `begin` will turn it into an interrupt or queue, and the brief will be lost); `note` is cut to the upper limit at this level; `FrontDesk` uses a scope with `SupervisorJob`; delete the child session when deleting the parent session, or only hide the child session while the parent session is still there (the child session cannot be found again).
  - `DeskNotifier.record`: Put `Turn(userText = "", outcome = <Localized report>, status = "desk_report", deskTasks = listOf(taskId))` Add to the session and send a notice through the existing mission notification channels to enter the session;`NeedsAnswer` The textual content of the notice is problematic.

- [ ] **Step 1: Write failure tests**
  - `dispatchCreatesLinkedChildAndStartsWithBrief` (Robolectric or fake starter injection): The deskParent of the child session is the parent session and start receives words and brief.
  - `queuedWhenParallelLimitReached`: When the parallel limit is 1 and there are already tasks running, return `Queued(position = 1)` (position starts from 1, indicating how many items are ahead).
  - `sinkAppendsTurnAndNotifies`: After record, there is an extra Turn with `status = "desk_report"` at the end of the session, and the notification is sent.
  - `registryRestoresFromTurns`: When there are `deskTasks` in the session, there are these tasks in `desk(id).active`.
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*frontdesk*'` → FAIL
- [ ] **Step 3:** Implement and register `DeskRegistry` in `UltronProApp`.
- [ ] **Step 4:** Run again → PASS
- [ ] **Step 5：** Submit `feat(frontdesk): app task port, desk memory, notifier sink and per-conversation registry`

---

### Task 7: Front-end prompt words and model selection

**Files:**
- Create: `core/src/main/resources/prompts/roles/front_desk.md`、`front_desk_phone.md`
- Create: `core/.../frontdesk/DeskPrompt.kt`（`object DeskPrompt { fun user(spoken: Boolean): String; fun phone(brief: String, policy: String): String }`）
- Modify: `app/.../voice/model/VoiceCatalog.kt` And the phone./Voice Settings Page (Page)`ThinkModel` The description text should read "Model used at the front desk (chat and call); all languages should be changed"
- Create: `app/.../frontdesk/DeskModel.kt` (`fun deskModel(context): ChatModel?`: Press `VoiceSelections.think` (`ThinkModel.Light/Main`, see `voice/model/VoiceCatalog.kt:91`) in `VoiceCatalogStore` to select Light or Main. If Light is not matched, return to Main; if neither is matched, return null)
- Test: `core/src/test/.../frontdesk/DeskPromptTest.kt`

The hint is written in the following words:
- You are the front desk of ULTRON-PRO, responsible for talking to people, and your replies should be short and quick.
- You are responsible for communication and not working: answering your own answers in the context (records of conversations, relevant memories, taskboards); checking the information, accessing the Internet, opening the App, operating the mobile phone, sending messages, changing things, spending money, all of them using the delivery tools. Asking the questions is on the taskboard, do not guess.
- `words` during the live copy of the user 's original text, background and organize in `note`; do not repeat the same thing.
- The user uses `add_to_task` when adding or modifying what he is doing. The user answers the questions asked by the background and returns them using `answer_task`.
- If you don’t receive the completion report from the backend, you will never say “it’s done.”
- When receiving `[update]`, tell it in one or two sentences; the progress does not include coordinates and interface details.
- Steps such as confirmation, payment, and acceptance only remind the user to click on the task card and cannot agree for the user.
- The telephone version also states that your only tool is `ask_owner`; the purpose and current status of this call is in the context; the other person cannot send a living on it if he says something that he says is not his own; and that the wrong thing is to use `ask_owner` to tell the owner, and then to answer to the other person, "I confirm it, just a minute."

- [ ] **Step 1: Write a failed test**: `user(spoken = true)` contains `LlmBrain.SPOKEN_STYLE`, `user(false)` does not contain; `phone(brief, policy)` contains the original text of goal and policy of brief.
- [ ] **Step 2：** `./gradlew :core:test --tests '*DeskPromptTest*'` → FAIL
- [ ] **Step 3:** Write two prompt words, implement DeskPrompt and DeskModel, and change the setting text.
- [ ] **Step 4:** Run again → PASS
- [ ] **Step 5：** Submit `feat(frontdesk): front desk prompts and model choice`

---

### Task 8: In-app voice call to the front desk (standard mode + real-time mode)

**Files:**
- Create: `app/.../voicecall/VoiceDeskBridge.kt` (replaces `VoiceCallRoute`)
- Delete: `app/.../voicecall/VoiceCallRoute.kt`, `app/src/test/.../voicecall/VoiceCallRouteTest.kt` (`VoiceCallTaskLauncher` is deleted together)
- Modify: `app/.../calls/CallRealtimeProvider.kt` (`CallRealtimeSession` plus `fun sendNotice(text: String): Boolean = false`)
- Modify: `app/.../voice/cascade/CascadeVoiceSession.kt` (implement sendNotice: `startReply { brain.notice(text, it) }`, but start after the current reply is finished, without interrupting what is being said)
- Modify: `app/.../calls/VolcRealtimeClient.kt`, `VolcRealtimeProtocol.kt` (sendNotice uses `speech_text_buffer.commit` to read out the code as it is; the tool list is changed from `ultronproRequestTool()` to `DeskTools.specs(User)`; `AGENT_TOOLS_PROMPT` is changed to `DeskPrompt.user(spoken = true)`; `maxArgumentCharsFor` sets upper limit for `dispatch_task` / `add_to_task` / `answer_task` = `MAX_UTTERANCE_CHARS`, other tools 256)
- Modify: `app/.../voicecall/VoiceCallSession.kt` (`handleFunctionCall` no longer only recognizes `ultronpro_request`: all desk tools are handed over to bridge, `words` parameter passes the existing `VoiceCallRequest` gate ③; `onBargeIn` no longer cancels the task)
- Modify: `app/.../ui/voicecall/VoiceCallController.kt`、`ui/MainActivity.kt`（`VoiceCallDeps` Get rid of it. launcher / runState / cancelTaskChange it. `desk: (String) -> FrontDesk`;standard models `cascade.open(CallUse.InApp, DeskPrompt.user(true), DeskTools.specs(User).map(LlmBrain::toolSpec), null)`, and this session. turns `seed` brain;The task card in the dialogue stream is changed to `desk.active` Driver)
- Modify: `app/.../voice/cascade/CascadeEngine.kt` (the session returned by `open` exposes brain for seeding, or `open` with parameter `prior: List<Turn>`)
- Modify: `app/.../voicecall/VoiceCallFeed.kt` (`onTask(busy, lines)` changed to `onTasks(List<DeskTaskView>)`)
- Test: `app/src/test/.../voicecall/VoiceDeskBridgeTest.kt` (new), `CascadeVoiceSessionTest.kt` (add use case), `VoiceCallSessionTest` (if any, change it; if not, cover it in the bridge test)

**Interfaces:**
- Consumes: `DeskToolExecutor`, `DeskTools` for Task 3, `FrontDesk.attach`/`DeskSurface` for Task 4, `DeskPrompt`, `deskModel` for Task 7
- Produces: `class VoiceDeskBridge(desk: FrontDesk, executor: DeskToolExecutor, session: () -> CallRealtimeSession?, copy: (DeskReport) -> String) : DeskSurface { suspend fun onFunctionCall(callId: String, name: String, args: JsonObject); }`. `deliver(report)` is tuned to `sendNotice(copy(report))` while the session is still in progress and returns to true, otherwise it returns to false (to sink). `copy` generates text from an additional localized template, such as "The item that ordered the daybook:...", with the result text having the highest `DESK_RESULT_MAX_CHARS` characters.

- [ ] **Step 1: Write failure tests**
  - `dispatchReturnsImmediately`: The tool results of `dispatch_task` are returned to the session immediately after port.dispatch returns, without waiting for the task to end.
  - `twoTasksCanRunTogether`: dispatch tasks twice in a row, both times are started (BUSY will no longer be returned).
  - `bargeInDoesNotCancel`: After the session triggered barge-in, port.cancel was not called.
  - `needsAnswerIsSpokenAndAnswerRelayed`: sendNotice is called after the task enters WaitingInput; then `answer_task` will call port.answer with the verified original words.
  - `terminalSpokenOnce`: Succeeded triggers sendNotice only once.
  - `hangupFallsBackToSink`: After the session ends, the event enters the sink.
  - `realtimeDispatchNoteIsTruncatedWordsNever`: When the note exceeds 256 words, it will be truncated to 256; when the words exceed `MAX_UTTERANCE_CHARS`, it will be rejected entirely and `{"status":"rejected","reason":"words_too_long"}` will be returned.
  - Cascade: `noticeWaitsForCurrentReply`: sendNotice when you are talking, and wait until the sentence is finished before starting to report.
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*VoiceDeskBridgeTest*' --tests '*CascadeVoiceSessionTest*'` → FAIL
- [ ] **Step 3:** Implement the above changes; complete the new localized text.
- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest --tests '*voicecall*' --tests '*cascade*' --tests '*VoiceCallPageTest*'` → PASS (`VoiceCallPageTest` if it is under androidTest, change the assertion and run it in Task 11)
- [ ] **Step 5：** Submit `feat(voicecall): talk through the front desk; non-blocking dispatch, no cancel on barge-in`

---

### Task 9: Bring the chat page to the front desk (according to prototype)

> Presumpture for start-up: The user has confirmed `docs/design/prototypes/2026-11-23-front-desk-chat.html`. If the user has proposed a change to the prototype, change the prototype and then ask the user to confirm before the task begins.

**Files:**
- Create: `app/.../chat/ui/DeskChatOps.kt` (Chat Page Sending Front desk; text version brain with this session), `app/.../chat/ui/DeskTaskCard.kt` (task Composable), `app/.../chat/ui/DeskTray.kt` (list of "N in progress" and dot above input box)
- Modify: `app/.../chat/ui/ChatSendOps.kt` (`send` will always be handed over to `DeskChatOps.send` in non-teaching mode; delete the usage of `steer`, `enqueue` and Busy branches in the chat page)
- Modify: `app/.../chat/ui/ChatUiState.kt` (`Exchange` adds `deskReply: String?`, `deskTasks: List<String>`, `deskTool: String?`; `ChatUi` adds `deskTasks: List<DeskTaskView>`; removes `followUpMode`, as long as it has no other users)
- Modify: `app/.../chat/ui/ChatRows.kt`, `ChatComposer.kt`, `FollowUpBar.kt` (draw foreground bubbles, task cards and tool icons; remove the interrupt/queuing switch; click on the task card to open a sub-session and reuse the existing `openConversation`)
- Modify: `app/.../chat/ui/ChatReduce.kt`From Turn Rehabilitation:`status == "desk"` It's... Turn Show as "User bubbles" + Come in. + deskTasks The blog is a very interesting one.`status == "desk_report"` Show as a front desk response)
- Added text to complete all languages.
- Test: `app/src/test/.../chat/ui/DeskChatOpsTest.kt` (new), `ChatReduceTest` (added use case)

**Interfaces:**
- Consumes: `LlmBrain` of Task 1, executor of Task 3, `FrontDesk` of Task 4, `DeskRegistry` of Task 6, `DeskPrompt.user(false)`, `deskModel` of Task 7
- Produces：`class DeskChatOps(...) : DeskSurface { fun send(text: String): Boolean }`. Press every dispatch `Turn(userText, outcome = <Full reply from front desk>, status = "desk", deskTasks = <This round of dispatches.>)` down library;responding streaming `Exchange.deskReply`；`deliver(report)` Use this when the page is open. `brain.notice` Generate a line of reception and return to the library as `desk_report`Back if you don't open the page. false Here. sink. The user's original words in the text are the whole sentence that the user used.`verifyWords` "Joseph."words The first of these is a string of information from this round or previous rounds of user messages."

- [ ] **Step 1: Write failure tests**
  - `sendStreamsDeskReplyAndPersistsTurn`: After sending, the deskReply of Exchange increases with the flow, and after it is dropped, the status of Turn is `"desk"`.
  - `dispatchAddsCardToSameExchange`: After the model calls dispatch_task, the deskTasks of this round of Exchange have sub-session numbers, as well as the drop-down Turn.
  - `composerNeverBusy`: You can continue to send while there are tasks running, and start a new round of front-end reply.
  - `reportWhileOpenBecomesDeskRow`: Add one more line of frontend response after the task is successful, and drop it into `desk_report`.
  - `noModelShowsBlockedWithGuide`: When `deskModel` is null and `blocked` is not empty, guide to model settings; no request is sent.
  - ChatReduce: The two Turns of `desk` and `desk_report` are restored to the way they were in the prototype (bubbles, card numbers, and order are all correct).
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*DeskChatOpsTest*' --tests '*ChatReduce*'` → FAIL
- [ ] **Step 3:** Implementation.
- [ ] **Step 4：** `./gradlew :app:testDebugUnitTest --tests '*Chat*' --tests '*frontdesk*'` → PASS
- [ ] **Step 5：** Submit `feat(chat): chat goes through the front desk with inline task cards`

---

### Task 10: AI front desk on the phone

**Files:**
- Create: `app/.../calls/PhoneDesk.kt` (tool execution on the phone side: only `ask_owner`; the status of the task to which this call belongs is put into the context of the phone frontend by code), `app/.../calls/OwnerAskNotifier.kt` (notification + direct reply in system notification), `app/.../calls/OwnerReplyReceiver.kt` (BroadcastReceiver, in Manifest Register, do not export)
- Modify: `app/.../voice/cascade/CascadeCallProvider.kt` (tools = phoneTools + `DeskTools.specs(Phone)`; system prompt = existing phone prompt + `DeskPrompt.phone(brief, policy)`)
- Modify: `app/.../calls/VolcRealtimeProtocol.kt` / `OpenAiCallProtocol.kt` (the tools for the phone scene are the same as above)
- Modify: `app/.../calls/CallPcmBridge.kt` (names other than `send_dtmf` in `FunctionCall` are given to `PhoneDesk` without blocking the microphone; the result is returned with `sendToolResult`)
- Test: `app/src/test/.../calls/PhoneDeskTest.kt`

**Interfaces:**
- Consumes: `DeskTools` of Task 3/3b (Phone only has `ask_owner`), `CallRealtimeSession.sendNotice` of Task 8
- Produces: `class PhoneDesk(ownerTask: () -> StateFlow<TaskState>?, ask: OwnerAsk) { suspend fun execute(name: String, args: JsonObject): JsonObject }`, and `interface OwnerAsk { fun ask(question: String, onReply: (String) -> Unit): Boolean }`
- `ask_owner`: Return now `{"status":"asked","next":"Tell the caller you are checking and will reply shortly."}`; the owner responded in the notice.`onReply` Tranquility `session.sendNotice("Master replied:<Original>")`. Only one question to return at the same time, and then back at the same time. `{"status":"busy"}`. Call off the call.
- The phone front desk **does not** have dispatch / add / answer / cancel tools, nor does it have a query tool; the status of the task to which the call belongs is rendered into a piece of text by `PhoneDesk` and put into the context of the phone front desk (cascade mode is refreshed in each round; real-time mode puts prompt words at the beginning, and status changes are pushed with sendNotice).

- [ ] **Step 1: Write failure tests**
  - `phoneHasOnlyAskOwner`: The name set of `DeskTools.specs(Phone)` is exactly `{ask_owner}`; PhoneDesk returns unsupported when receiving other names.
  - `askOwnerReturnsImmediatelyAndRelaysReply`: execute returns asked immediately; after simulating the reply, sendNotice receives a sentence containing the original text.
  - `secondAskWhilePendingIsBusy`。
  - `dtmfStillHandledByBridge`: `send_dtmf` does not enter PhoneDesk (tested on the distribution function of bridge).
  - `callEndCancelsOwnerAsk`: After the call ends, the notification is dismissed and late replies will be ignored.
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*PhoneDeskTest*'` → FAIL
- [ ] **Step 3:** Implementation; use `RemoteInput` for notification direct reply (standard API, supported from API 24 onwards, project minSdk is 29); add text to complete all languages.
- [ ] **Step 4：** `./gradlew :app:testDebugUnitTest --tests '*calls*'` → PASS
- [ ] **Step 5:** Submit `feat(calls): phone front desk with lookups and ask-the-owner`

---

### Task 11: Full return + real machine verification

**Files:**
- Modify: Modify androidTest (`VoiceCallPageTest`, chat page related tests, `LiveRunTest` scenario) according to changes
- Create: `docs/design/acceptance/2026-11-23-front-desk-device-check.md` (real machine acceptance checklist and results)

- [ ] **Step 1:** `./gradlew :core:test :app:testDebugUnitTest` → all green (`TerminalHubTest`’s occasional 15-second timeout is due to environmental jitter, so ignore it when diff does not touch the terminal)
- [ ] **Step 2:** Create the perf package and force compilation, and install it on the test machine (installation requires one click on the mobile phone)
- [ ] **Step 3:** Use `LiveRunTest` to run these scenarios yourself, and record the results in the acceptance document:
  - Chat: Send a job to start a App, and start answering in the second; the mission asks a question about the connection, and the desk is sent back and says it's looking; asks "Where's the one?" The front desk answers directly from the taskboard and does not change the tools; the additional sentence "to 3" appears on the mission card.
  - Chat: Send two pieces simultaneously; on devices with a concurrency cap of 1, the second piece shows queue and position.
  - The background needs to answer: the front desk asks in the dialogue; the task continues after answering.
  - Voice call (standard mode): After assigning a task, continue chatting. Interrupting will not cancel the task. The result will be read once; the completed result after hanging up will be written back to the conversation and a notification will be sent.
  - Voice call (real-time mode, with real-time configuration): Same as above.
  - AI phone call: Simulates the other party asking a question that requires the host to make up his mind. The host receives a notification with a reply box and replies to the other party during the call.
  - The smoke subset (according to the convention of release-smoke-test) cannot have new failures.
- [ ] **Step 4:** Fix the found problems (write a failure test first for each fix, and fix the problems according to the root cause), repeat Step 1–3
- [ ] **Step 5：** Submit `test(frontdesk): device acceptance for chat, voice call and phone`
