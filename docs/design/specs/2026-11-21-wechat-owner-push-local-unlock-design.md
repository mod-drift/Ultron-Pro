# Active push of WeChat results + native task unlocking opt-in design

Date: 2026-11-21
Status: Pending approval
Research background: research notes in the session (readable branches, list of columns and defects; notes are not in the database and conclusions are all in this specification)

## Intention and Why

Two small but valuable properties are attached to the existing base:

1. ** micro-mail results are actively delivered to **: the micro-mail channel delivery layer (binding, Outbox, weighting) is already in place, and the only tool portal on the side of the model — the user — can actively push the results to the bound owner's micro-letter when the task is clearly stated — “to send me a micro-mail”.
2. ** task unlocked opt-in**: The unlocking authorization currently only has a time-limited / micro-mail source; the current (interface launch) mission has no authorized path. The same work of fork is in Rio 70% (lockback duty, guard notification, interactive count) we just joined in a better form today with main (TaskRelock with WAIT_IDLE width) and only ~90 line is really to be filled.

## Target

- When the F1:Ui source task and the opening task text is clearly "tweet me" the model can be used to push the text to the currently bound owner for private chat; the tool does not appear in the supply when the condition is not met.
- An additional "Clock-to-Class" switch in the F2: settings that is automatically closed is independent of each other with a "Lock-to-Lock" switch; when it is opened, the Ui/ trigger can be unlocked using the home encryption screen.
- All new strings in 11 languages; prompt gold samples are regenerated synchronously.

## non-target

- The model is not selected for the recipient (the delivery target is always private talk to the current bound owner).
- No image/file push (fork only has text).
- The existing semantics of the remote unlock switch are not changed; the two switches do not affect each other.
- Automatically retry without unlocking failure (credential security: stop on failure, switch to manual).

## Anti-target

- Retry injection based on any form of clear text, display, or failure.
- Push tools that appear without clear intention (to prevent models from sending out on their own initiative).
- Repeated delivery (summary deduplication; never automatically resend when delivery result is uncertain).
- Reinvent the wheel with the TaskRelock/lockback system that was just combined today - it must be reused.

## Constraints

- Universal AOSP; no brand exceptions; no traces of external projects appear in code/comments/documents.
- Tool description goes to `core/src/main/resources/prompts/tools/`; gold sample `-PupdateSnapshots` is regenerated (including `*PromptLayoutTest*`).
- Each new string is available in 11 languages.

## Design

### F1 WeChat results are actively pushed

- ** new tool `wechat_send_owner(text)`** (core new file WechatOwnerCapability.kt, then extended to `ChannelOwnerCapability.kt` + `prompts/tools/wechat_send_owner.md`): Risk.Write, tool description clearly "Show success = micro-mail side received, does not mean read; same paragraph run does not duplicate " .
- ** exists a sex gate control (rather than running time check) **: Only when 1 mission is sourced from Ui (excludes the fixed time / sub-mission / micro-mail source) and 2 opening task text is sent to the gate by "clear-lined lead" means the tool is available. The gate: fork version is available only in Chinese (the English version never matches the English task, is bad for non-Chinese users) and long windows are available - **'s version is at least bilingual in Chinese and English without a long cut-off of ** (my decision, fix fork).
- **Sending side** (app new file WechatOwnerSender.kt, later generalized to `ChannelOwnerSender.kt`): Re-verify the binding when sending (enable + account + owner context token + existing private chat thread); change the binding during operation → unavailable, report accordingly. Outbox summary deduplication ensures idempotence; add TOCTOU `accepts` before sending for review (the image path on main already exists, but the text path does not, so you can easily add it).
- **Change points**: `AgentTool`/`TaskTools` registration, `WechatStore` (boundOwnerPeer query), `WechatChannel`, `TaskRun` (supply gate), `ChatViewModel` (the fact passed to the task), `strings_tools.xml` ×11.
- Scale: ~200 lines of new code + ~160 lines of testing.

### F2 native task unlock opt-in

- **Configuration path**: `DeviceAccessConfig/DeviceAccessStore` adds `localEnabled` (default false), which is independent of the remote switch and does not affect each other; `DeviceAccess.unlockLocal` uses the same encryption credential library (revision number verification, never displayed).
- **Authorization Determination**: `taskUnlockAuthorization` Add Ui branch - Ui/trigger task obtains the authorization to unlock the screen when the switch is turned on; the trigger task can use either switch (the interface copy must clearly explain the relationship between the two switches).
- **Guards.(Re-enact the system that you have joined today)**:We must run without a lock and be notified by the guards.(The lockback obligation can hold.,Otherwise, you refuse to unlock the lock.);Review permissions per step,Aborting abort before certificate is entered;`beginLocalAttempt` Dropped tag before input proof -- failed/Cancel/Never try again after a crash;Only the unlocks we're executing will hang back the lock obligation.(The user was unlocked and immediately removed the guards.,No false police...fork There are errors in this area.,Ours. `clearUnlockGuardIfSafe` The behavior is right.,Hold on.);Lock back until all tasks are finished and the user moves the main screen leaves the table empty.(fork It's a police call.,Ours. WAIT_IDLE It's better.,Hold on.)
- **Settings UI**: independent switch + description copy; failed/interrupted boot string (5 keys × 11 languages, lockback string already exists).
- The breakout of the ** behaviour change (to be described in the update) has changed from "mission failure" to "go recoverUnlockFailure" when the **: Ui mission has a mandated path.
- Scale: ~90 lines of changes + ~120 lines of testing.

## Verify

- JVM:`:core:test :app:testDebugUnitTest` All green (including new tests: gate Chinese and English positive and negative, Ui gate existence, deduplication and non-reissue, localEnabled authorization matrix, unlocking failure and manual transfer).
- Gold sample: `*PromptSurface*` + `*PromptLayoutTest*` regenerated.
- Truth (user presence): 1 "XX results text me" to the end; 2 switch switch on the job screen automatically light screen ends the lock; 3 switch sets the job unlocked. The real machine returns to fill the document.

## Risks and Mitigations

| Risk | Mitigation |
|---|---|
| Model abuse to promote harasser owners | Existing door (no tool exists without a clear intent)+ Target fixed is not optional + Heavy |
| The evidence leaks / re-injecting | Enter front-down block mark, stop if failed; re-use existing encryption libraries without adding new access |
| Clear intent missing in languages other than Chinese and English | Gate mode table extended; missing match = tool not present (conservative direction, no error) |
| Confusion of the semantics of the two switches | Sets the text of the page to specify the relationship; trigger mission is sufficient |
