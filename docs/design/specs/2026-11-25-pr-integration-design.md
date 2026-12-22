# Functional domain integration design of 19 open PRs

Date: 2026-11-25
Baseline: `main` / `7ff1703f6`
Integrated branch: `integration/pr-batch-2026-11-25`

## 1. Goals and Principles

This job is not to superimpose diff from 19, but to organize them into a complete semantic, structured, independent review and rollback. The final integration must satisfy both:

- Complete functions: normal path, failure path, life cycle, persistence, compatibility and recovery form a closed loop.
- Clear architecture: Use the current main hierarchy and directory, and do not restore old package names, old entries, or replaced architectures.
- Scalable: Establish clear interfaces and strategies at the intersection of two or more PRs, and do not diffuse the special logic of a certain service provider, system version or interface into global assumptions.
- Verifiable: first write tests that can reproduce the problem, and then implement them; each group runs relevant tests, and finally runs the complete CI and necessary equipment acceptance.
- Rollbackable: retain independent submissions by functional area, and do not compress 19 functions into one indivisible giant submission.
- Universal Android: The standard API is the main path, and adaptation is detected based on public capabilities, and no brand private goals are introduced to achieve it.

Not in this range: #847, #846, #836, #818, #722, #677, #308, #294, #277; no re-constructing unrelated modules; no large-scale framework for “structured excellence”.

## 2. Integration method

### Selected method: Functional domain integration branch

Creates a separation between worktree and integrated branches from the latest main. Each functional domain is submitted to the integrated branch after the " Semantic Design Zoom Test Zoom completes Zoom Test Zoom Test Zoom Independent Code Review " . All functions are completed and run full validation, and combined with a combined node submitted by a reserved function into main.

fork does not directly modify the contributor, and does not click on the original PR. The original PR remains the same until the integration version is joined; the integration is followed by a reference to the corresponding function submitting and closing as already integrated. Each function submits the original author of the actual absorbed code with `Co-authored-by`.

### No method selected

- Fix and merge PR by PR: Repeated rebase on the same intersection can easily bring temporary compromises into main.
- Squash all into one commit: poor review, attribution and rollback boundaries.
- Merging first and then refactoring will leave the intermediate version in a known defective state, which violates this goal.

## 3. Overall dependencies and commit boundaries

The sequence is as follows; a non-dependent group may investigate and prepare for testing in parallel, but submit in that order into the integrated branch:

1. #826: Title and stop summary language.
2. 297: HTML session exported.
3. #306: Cover the main model / group by dialogue.
4. #827, #830, #854: Set and General button /'s recent task / search, with three functions to be submitted.
5. 859: Creams up while waking up.
6. #829, #849: Systems TTS engine and sound, extension of OpenAI compatible voice and self-build ASR.
7. #856, #852, #853: Lock screens, shut-down screens, plan UI.
8. #806: Light per-call tool calls. (#808 has been closed on 2026-11-27, without regular compression and fixed input caps, see §4.8.)
9. #804: Stopping the life cycle of /.
10. #803, #811: Call backstage, re-alert and history.
11. 327: Flying Book multiple window channels.
12. #266: ADB reconnect to read-only screens to decide whether to keep two submissions on a practical line.

#306 precedes #806 to avoid rework of model routing and dialogue coverage on old structures; #856 precedes #852/#853 to ensure that lock screen classification has only one set of semantics; #829 precedes #849 to ensure that voice configuration and timbre selection are based on the same directory model.

## 4. Design of each functional domain

### 4.1 Title and stop summary (#826)

- The language is passed into the core from the App locale as an explicit parameter and does not impersonate the user language as the device default language.
- Compatibility paths for `null`/`system` are clearly defined; pseudo language tags cannot be constructed based on a piece of sample text.
- Title length is processed according to the text system, and existing cleanup, timeout and fallback are retained.
- Stop summarization header localization in one function, covering full-width punctuation, existing translations, and Chinese unchanged.
- Acceptance: language commands, fallback, empty title, mixed text, each supported language test and prompt golden.

### 4.2 HTML export (#297)

- Only true P2 increments are migrated, plugging into the current Export registry, snapshots and asset pipeline.
- The HTML backend maintains default escaping, URL scheme whitelist, and strict CSP; WebView turns off JS, file/content access, and DOM storage by default.
- Preview navigation, AssetLoader root directory, cancellation and destruction cleanup are processed centrally, and old P1 is not copied.
- Acceptance: Malicious Markdown/URL/file name, attachment, cancel, destroy, selected snapshot and current full language.

### 4.3 Conversation-level model coverage (#306)

- The dialog settings store is the only source of persistence for dialog overrides; default means follow global.
- `TaskEnvironment` generates an immutable snapshot at the beginning of the run; modifications during the run only affect the next task.
- Branch conversations copy the coverage snapshot of the source conversation when they are created, and are not linked with the source conversation thereafter; scheduled and channel tasks read the current coverage of the conversation to which they belong each time they are started.
- SameAsMain for Light/Vision points to the main model where the dialogue actually takes effect, rather than bypassing the dialogue to cover back the master global model; backside the global scenario when the override or fail.
- Acceptance: new dialog, running switch, restart, branch, timing, override deletion and model chip.

### 4.4 Settings and buttons (#827, #830, #854)

- #827 Prioritize using local layout to solve the problem of capsule and card buttons; when it is necessary to modify the global button component, maintain the original default visual contract, and enable long text capabilities through explicit parameters.
- #830 Use public `ActivityManager.AppTask.setExcludeFromRecents`; setting writing, system calls and UI status must be consistent, failure cannot silently display success. Reapply on startup and recovery.
- #854 Search items are a stable data model, and matching, sorting, highlighting and navigation are separated; only real openable pages are registered, and existing visibility is followed when capabilities are unavailable.
- Three functions are kept independently, without mixing search, recent tasks and capsule styles into a " setup improvement " .
- Acceptance: Vietnamese and all languages, long text, large font, small screen, deep navigation, return to scroll position, recent task hiding/restoration.

### 4.5 Capsule Awakening (#859)

- Capsule appearance identity includes running identity instead of just comparing visual fields like Running/Failed.
- Before and after the screen is turned off, when the service instance is replaced, when task A ends and task B starts, the collapse/expand status is determined by the same state machine.
- Test cleanup and preference recovery do not affect each other, and a failed shell cleanup cannot contaminate subsequent tests.
- Acceptance: Same appearance but different run, welt auto-hiding, wake-up, service reconstruction and transparency restoration.

### 4.6 Speech engine, timbre and endpoint (#829, #849)

- The engine package name, sound name, recognition language and model ID are of different types, without using a global string to imply multiple states.
- System TTS engine selection is injected through the existing Voice catalog/adapter; engine enumeration and timbre query have timeout, release and default engine fallback.
- The timbre setting results must be checked; model switching and unvoiced timbres are performed in transaction order: the corresponding timbre can only be modified after the model switch is successful, and the old model and timbre will be retained if the model switch fails.
- OpenAI compatible endpoint supports http/https, explicit base path, and non-default ports; default ports are normalized in comparison with ID. Query, fragment, and userinfo are all rejected, and their semantics are not guessed. Legally saved configurations retain the original ID and credential mapping; illegal configurations that must be corrected use explicit, testable migration, and do not silently point the Key to another endpoint.
- STT/TTS/Realtime save models and timbre configurations respectively, and the adapter reads them according to their capabilities, without extending Realtime restrictions to ordinary TTS.
- The new service provider still performs the mainstream credibility review of the project; this group mainly expands the existing protocol and does not introduce a three-party aggregation platform.
- Acceptance: engine failure, timbre failure, model switching and writing failure, HTTP LAN, path/port address, Key reading, language recognition, resource release and real machine synthesis.

### 4.7 Lock screen, screen off execution and plan (#856, #852, #853)

- Document recognition to maintain a pure function and conservative classification: PIN, password, SIMk2KT, pattern separate; resource ID is only one of the evidence and does not override the type of text password for the statement with " Digital keyboard next to " .
- `TaskGate` clearly distinguishes the lock screen policies of phone and web/sandbox: web/sandbox tasks can be started and continued when the screen is locked/off; phone tasks must first meet the unlock policy, otherwise they will wait for the user and do not blindly operate after the screen is locked.
- The non-security lock screen only wakes/dismisses when the user has authorized unattended unlocking; PIN/password must have valid credentials and corresponding authorization, and will wait for the user after bounded retries upon failure; pattern, SIM PIN and unclassifiable credential interfaces are always returned to the user and are not automatically attempted.
- CPU wake-up uses an ownership lease: tasks, background workflows and alarm dispatch are held separately and released after all are completed; retained web pages cannot unintentionally extend the task CPU lease.
- Barrier-free late binding, wake/dismiss retries have unified bounded waiting, and do not use temporary delay accumulation everywhere.
- The draft of the schedule editor is the only source of truth: hidden conditions cannot be equal to closed but still saved; relative times use now on click; 12/24 hour format, time zone and across years use the same formatting strategy.
- The certificate Dialog owns window must have a security sign; the switch failed to be visible; the new scheduled chat can be opened while it is not materialized.
- Receiving and inspection: PIN/ password: /SIM, lock screen web/phone, Doze, process re-engineering, awakening lock release, warrant screen, hiding conditions, relative time, multi-year time zone and real instrumentation.

### 4.8 Light tool call (#806); no regular compression and fixed input upper limit (#808 closed)

- Forced tool call and output upper limit are single call options and are not placed on the entire Light client; plain text Light calls are not affected.
- Provider explicitly declares forced-tool/max-token capabilities and downgrades when not supported; 400/422 fallback does not swallow real errors.
- Retries merged twice usage; `task_progress` pseudo-call is verified separately from the first actual action; privileged/final summary/interjected review routes are consistent.
- 2026-11-27 Decision: Not to do #808 Every 15 The steps are compressed and not uniform. 100k Enter the maximum,#808 Quantity Closed. Reason: Regular rewrite of history changes the request prefix provider It's... prompt cache (a) Ineffectiveness;ULTRON-PRO Keep the requested prefix only to be added, only to be compressed by size when approaching the context window, which is the same. Existing folding in turn (in %2)`compactionEveryRounds`) and the compression triggered by size remains the same.
- The prompt transform that needs to be changed is recalculated for each real request, and overflow retry and ordinary retry do not mix the stale state.
- Acceptance: All providers, no support for forced tools, plain text Light, retry usage and combination with #306.

### 4.9 Pause and Resume (#804)

- Persistence paused is the only authoritative state, the current engine state is just a projection; Shizuku, watchdog, repair, pairing and notifications all read the same policy.
- Recheck paused at every asynchronous handoff point, including connections that have passed the start guard but not yet delivered the binder.
- Pause covers running tasks, helpers, auxiliary functions, wireless debugging and automatic recovery; recovery retains pairing materials and does not turn pause into unbinding.
- Cancel the currently executing and queued side effect tasks when paused; the new scheduled trigger is recorded as not being executed due to pause and will not be rerun after resumption. New messages in the channel return to a clear paused state and do not form a hidden queue that will be automatically executed after resumption. Restoration only reopens subsequent new jobs.
- The UI copy only promises the ability to actually pause and does not describe lifecycle pauses as bank-level security isolation.
- Acceptance: Pause during connection, late handoff, transmission mode switching, process restart, auxiliary function and wireless debugging recovery.
- The computer side (CLI / MCP / HTTP) will uniformly return `UNAVAILABLE` and pause instructions through `PauseFlag.refuseRemote()` to mobile phone requests; the dialogue page and suspension capsule (including the front-end model) will block and prompt at the sending point.
- TODO: The desktop companion program (`companions/`) is currently read-only (`CompanionApi` only has GET), and there is no write entry to block; when adding a write entry in the future, you must use `refuseRemote()`, so that the desktop side also receives the same pause statement, instead of failing silently.

### 4.10 call (#803, #811)

- Background standby uses public JobScheduler/notification/permission mechanism. User-enabled status is retained across reboots and temporary loss of permissions, and can be automatically re-armed when permissions are restored; explicit stopping cancels subsequent automatic recovery until the user enables it again. Complete exit follows existing exit semantics and does not implicitly resurrect.
- Notification routing only expands the existing settings page and does not create a second set of background state machines.
- Dial pad cursor/selection, delete, clear undo and history filtering are UI state logic and do not change SIM, outbound call review and lock screen outbound call boundaries.
- Acceptance: Doze, Restart, Permission Change, Explicit Stop, Real Dial, Selection Backspace, Clear Undo and Filter Reset.

### 4.11 Feishu multiple windows (#327)

- Reuse the current `Channel`, Outbox, RunInbox, TaskCenter and persistent deduplication without creating a second executor.
- Window selection is only routing information; reply, append, and cancel simultaneously check the owner, window, and run numbers. Expired nonces do not apply to new tasks.
- Other sources such as local/scheduled are read-only. Only windows created by Feishu are allowed to be controlled by Feishu; payment and takeover are still returned to the mobile phone.
- Old binding migration retains the ownership of the original channel: the session originally created by Feishu is migrated to a default window owned by Feishu and retains the selection; sessions from local or other sources are read-only and do not gain control of Feishu due to binding migration. After the default window is deleted, the old buttons and controls are rejected, and the user must explicitly create or select a window.
- Migration of old bindings, clear card text, private chat restrictions, and no resending of unknown results remain clear.
- Acceptance: multi-window parallel/queuing, expiration button, delete window, owner boundary, network cut, lock screen, restart, real card callback.

### 4.12 ADB reconnection and read-only screen reading (#266)

- The ADB server port, stale endpoint post-bounded scan, and candidate verification use the current `core/src/main/kotlin/com/wangzan101/ultronpro/core/device/adb/` and do not restore the old package.
- Read-only read-screen shell UID and UiAutomation expose capabilities, mask passwords, limit nodes and depth, and do not suppress accessibility services.
- The two capabilities only retain one submission when the shared connection life cycle is really necessary, otherwise they submit separately.
- Acceptance: non-default server, bounded scanning after rejection, USB plugging and unplugging, virtual screen display id, password non-disclosure and continuous telemetry.

## 5. Testing and Review Thresholds

Before each function is submitted:

1. Revert the problem of the original PR with the regression test; confirm that the test failed in the old realization.
2. Run affected core/app/CLI/relay tests, resource checks and compilations.
3. Conduct an independent code review to check accuracy, structure, project rules and irrelevant changes; and review the problems identified after they have been repaired.
4. Updates the corresponding architecture / user document without leaving the expired dependency note.

Before final integration:

- Run full local validation equivalent to GitHub CI.
- Device tests that can be automated must be actually executed, not just compiled; real device/external service acceptance that cannot be executed must be clearly listed as unverified and cannot be declared complete.
- When there is no acceptance evidence for the real paths of lock screen, voice, pause, call, Feishu, and ADB, they will not be merged into main directly.
- Final review of the full commit sequence and cumulative diffs to confirm there are no entrained artifacts, keys, old directory fallbacks, or extraneous formatting.

## 6. Current verification resources and limitations

- A connectable Android device has been detected and can be used to test build acceptance; actual installation and use cases that will change system settings must first explain the impact, use test data, and do not read or use real credentials.
- This machine currently does not have `go`, and relay construction and testing cannot be started temporarily; the tool must be completed and run before integration, and it will not be counted as passed.
- Available credentials for real model services, third-party TTS, SIM/calling and Feishu test tenants have not yet been confirmed. The parts that can be completed using local fake services and instrumentation are completed first; when there is no evidence of the real external path, it is explicitly left as unverified, and the acceptance conclusion is not forged.

## 7. Merge, Signature and Rollback

- Feature commits remain atomic; commit messages describe behavior, architecture, and validation, with `Co-authored-by` from actual contributors.
- The final merge commit submitted using the reserved function will not be fully squashed.
- Close the 19 original PRs after merging them, and submit comments pointing to the corresponding functions; they will not be closed midway through the integration.
- When any function needs to be rolled back, revert the corresponding function submission first to avoid affecting other capabilities in the same batch.
- If main advances during integration, regularly rebase the integration branch and rerun affected tests; do not resolve conflicts by forcibly overwriting main.
