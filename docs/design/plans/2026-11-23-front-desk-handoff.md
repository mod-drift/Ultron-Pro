# Front desk layer implementation: handover instructions (2026-11-23, second handover)

This note can be followed, without looking back at the conversation. The previous transfer (Task3 halfway) has been completed and this version is in its current state.

## 1. Where and where?

- **working directory**: `front-desk` worktree (git worktree, branch `front-desk`, pulled from local main `2e33e150b`). All the work is done here. **Do not touch main, other branches and other worktrees, do not push, do not merge** unless the user personally requests it.
- **Three files to read** (all submitted on this branch):
  - Design (highest basis): `docs/design/specs/2026-11-23-front-desk-design.md`
  - Implementation plan (11 tasks + 3b inserted): `docs/design/plans/2026-11-23-front-desk.md`
  - Chat page prototype (user has approved v2 + variant above the input box): `docs/design/prototypes/2026-11-23-front-desk-chat.html`
- **Progress ledger** (most important, ignored by git, only on disk): `.superpowers/sdd/2026-11-23-front-desk/progress.md`. It contains the preflight form, all rulings (Rulings A–K), submission intervals for each task, and deferred minor issues. **Based on the ledger + `git log`**, do not redo completed tasks based on impressions.
- **Current Status** (HEAD = `c4ac312e2` at the time of writing):

| Tasks | Status | Submit |
|---|---|---|
| 1, talk brain in. core | • Complete, review approved | `4e44b27cf` |
| 2 Task Incident Classification + Reporting Rules | • Complete, review approved | `6fcb6813b` |
| 3 Scheduler + Executor | • Complete, review approved | `ea95da0ef` |
| 3b front desk only speaks + dispatch (user fixes, query tools removed) | • Complete, review approved | `455cb0c19`…`677a7ae66` |
| 4 Permanently by Session | • Complete, review approved | `3db7ef9ff` |
| 5 backstage reception front desk supplement | • Complete, review approved | `1727a6f81` |
| 6 Connect app Layer (Class)1 ♪ When it's done ♪ | ✅ Completed, review approved | `cef4d456f`…`37fb910c3` |
| 7 Fronter Puzzle + Model Selection | • Complete, review approved | `c4ac312e2` |
| 8 voice call to the receptionist | ** implementer sent out, but the work area was still open | Start `c4ac312e2` |
| 9 chat page goes to the front desk (prototype door opened) | Not started | — |
| Front desk on 10 AI | Not started | — |
| 11 Full Return + Truth Validation | Not started | — |

**Task 8 The stall.**: Accomplishor(s)opusThe user stopped shortly after being dispatched and the controller stopped it.**It was still in the code reading phase when it stopped. The workspace was clean and there was no semi-finished.**(validated).**Take the first thing: reassign one. Task 8 Accomplishor**opusBASE = At the time. HEAD) and 2 Take the first of the words. 3 Decision in section (A/AC.254/5/Add.1)Ruling B/F/G/H/I I'll take it.Task 8 It's... brief Other Organiser`.superpowers/sdd/2026-11-23-front-desk/task-8-brief.md`, the report is in the same directory `task-8-report.md`

## 2. Execution method (user selected: subagent-driven)

Using superpowers skills. Each task: send a sub-agent for realization, send a sub-agent for review, have a Critical/Important, and then fix the original implementer next after the adoption book. Do not stop between tasks and ask the user.

**Script** (`skills/subagent-driven-development/scripts/` of the superpowers plug-in in the skills directory, run in the worktree root directory):
- Generate task description: `bash <dir>/task-brief $PWD/docs/design/plans/2026-11-23-front-desk.md N` → Write `task-N-brief.md` (**The brief of 8/9/10/11 has been generated**, directly in `.superpowers/sdd/2026-11-23-front-desk/` Li)
- Generating review package: `bash <dir>/review-package $PWD/docs/design/plans/2026-11-23-front-desk.md <BASE> HEAD`. BASE is a HEAD that was previously recorded by the Pyramids. ** does not use HEAD~1**

**Prepared public file** (in `.superpowers/sdd/2026-11-23-front-desk/`, let the sub-agent read it when dispatching, and the prompt word can be written very short):
- `implementer-rules.md`: Implementer rules + rules for this project (only work in this worktree, localize 12 copies, test commands, etc.)
- `reviewer-rules.md`: review methods and output formats
- `global-constraints.md`: global constraints in the plan

**Model**: Always use **`opus`** (Ruling D: `sonnet` alias is 404 on this account).

**Verification**: Pure core tasks run `./gradlew :core:test`; app tasks (all 8/9/10/11) run `./gradlew :app:testDebugUnitTest` in full (about 20 minutes). **Don’t run naked `:app:test`** (will OOM). It is known that local load jitter can be ignored: `TerminalHubTest` 15s timeout, `McpServerStoreTest.cancelDuringConnectClosesWhatConnected` (diff does not touch the corresponding area).

## 3. Determined ruling (bring it with you when sending out subsequent tasks)

There are the originals in the books, and the tasks that follow are used here:
- **Ruling A**: `DeskBrain.seed(prior)` only takes effect when the history is empty. Each Turn expands into user (userText is not empty) + assistant (outcome is not empty), regardless of status.
- **Ruling B**: The cleaning function calls it in core `DeskLines.stripDetails`; `VoiceCallRoute`, and confirms that no other callers are left hanging when Task 8 deletes `VoiceCallRoute`. Result upper limit constant `DESK_RESULT_MAX_CHARS = 1_800`.
- **Ruling C**: The prototype has been approved (v2 + variant in the processing bar above the input box, 11-23 18:03), **Task 9 door has been opened**, just follow the prototype.
- **Ruling E**: Only change core tasks without running the full app.
- **Ruling F** (Task 3 actual interface): `DeskLedger.add(entry: DeskTaskEntry)`; `DeskToolExecutor` construction with `conversationId: String` + `onDispatched: (DeskTaskEntry) -> Unit = {}`; `DISPATCH_DEDUPE_MS = 30_000L`; The tool result shape is fixed (`started{task_id}` / `queued{task_id, position}` / `failed{reason}` / `ok` / `not_accepted` / `rejected{reason}` / `unknown_task` / `already_dispatched{task_id}` / `unavailable` / `unsupported`).
- **Ruling G**: `FrontDesk.track(taskId, title)` does not write the ledger (executor writes); app wiring `onDispatched = { desk.track(it.taskId, it.title) }`.
- **Ruling H**: interrupted report goes to the next hanging surface, otherwise it will enter the sink immediately (written into the session, not repeated) - `FrontDesk.deliver` already has this behavior, and it will be triggered when the `deliver` of the bridge returns false.
- **Ruling I (modified by user 11-23)**: The front desk only talks + dispatches tasks. User tool = dispatch/add/answer/cancel; Phone tool = ask_owner only; Query tool (check_tasks/web_search/recall_memory) has been removed, taskboard + memory is put into context by code via DeskBackground. **No task is allowed to bring back the query tool. **
- **Ruling J**: The background block is a temporary trailing message (the system keeps bytes stable and cached); the memory is checked once for each user sentence; the task board shows the latest ≤3 lines of progress of ongoing/to-be-answered tasks.
- **Ruling K**: The model adapter has the opt-in uncached message flag, and the moving cache point is placed before the uncached block; the default request leaves the bytes unchanged.
- **Task 6 It's... Ruling**：desk It's... steer Go to the locals. `run.steer`It's not the original plan. `steerRemote`♪ That's ♪ MCP (d) Special).
- Take a look at the real code signature before sending each task, and don’t copy the original plan.
- Distribution order:**`8 → 10 → 9 → 11 → Final, full branch`**。

## 4. Remaining mission points

- **Task 8 (Voice call to the front desk)**: Delete `VoiceCallRoute`/`VoiceCallTaskLauncher` and its test; create `VoiceDeskBridge`; `CallRealtimeSession.sendNotice`; two sets of cascade + real-time (Volc); `onBargeIn` no longer cancels the task; the dialogue flow task card is changed to be driven by `desk.active`. There are two deferreds in the ledger that need to be verified in this task: desk_report row rendering and sink notification rely on `ReportPolicy` throttling (do not create a second throttling in the bridge).
- **Task 9 (Chat page goes to the front desk)**: Follow the prototype, the door is open (Ruling C).
- **Task 10 (AI phone front desk)**: `PhoneDesk` only has `ask_owner`; the owner replies with notification `RemoteInput` (minSdk 29 meets API 24+); `OwnerReplyReceiver` is registered in the Manifest and is not exported.
- **Task 11(real machine)**: Fight perf Package (%2)`./gradlew :app:assemblePerf`The official version is this variant.debug The project is being conducted by the Ministry of Education and Culture, which is responsible for the development of the project.**The user can do it by the phone.**`adb shell cmd package compile -f -m speed com.wangzan101.ultronpro` Force AOT(Note:`cmd compile` It doesn't exist on this plane. Use it. `cmd package compile`) The test machine is HONOR ANP-AN00A94VUT2C28001694Android 14) . `LiveRunTest` The user does not run the auto-run, and the real item is written in the acceptance document "to the real machine."
- **Final review of all branches**: After all tasks are completed, follow the `references/final-review.md` of the skill and use the strongest model. All `minor (deferred)` in the ledger are submitted to final sorting.
- When you're done, ask the user how to fit, and ** not to get to main**.

## 5. Other notes

- There are also untracked old copies of these three documents left before the worktree was built in the main repository (`docs/superpowers/{specs,plans,prototypes}/2026-11-23-front-desk*`). The official version is on the branch (it has been moved to `docs/design/` along with the directory hierarchy of main). The old copy will be deleted when it is merged. Don’t move it now.
- The main perf package (0.1.51, versionCode 52, `a85b8a7be`) has been installed on the test machine for user experience and has nothing to do with this branch.
- The rules of the project are found in the `CLAUDE.md` and maintenance memory of the warehouse root directory, Claude (general Anjory, no small crowd service provider, root repair, new interface prototype, etc.).
- Each time a task is completed, a line `Task N: complete (commits a..b, review clean)` is added to the ledger, and minor problems are recorded as `Task N: minor (deferred): …`.
- The code and comments are in Chinese, following the surrounding style; the submission information is written according to the task brief.
