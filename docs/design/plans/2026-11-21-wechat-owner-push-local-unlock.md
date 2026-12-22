# WeChat results are actively pushed + native tasks are unlocked opt-in Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Here. Ui Mission plus "Memble to send results to host micro-mails when the intent is clear" tool;Set the "Run your job while locking" switch with the default switch,Call. localEnabled Unlock the chain of authority.

**Architecture:** F1 capability plug-in mode: core new WechatOwnerCapability (port interface + intent gate + tool definition), app side AndroidWechatOwnerPort implementation (snapshot/recheck/Outbox idempotent), TaskRun injection by source + intent gate control. F2 reuses the TaskRelock/guard system that has been integrated today, and only adds the localEnabled configuration chain (DeviceAccess→DeviceAccessSettings→TaskUnlockPolicy→Settings UI).

**Tech Stack:** Kotlin, coroutines, Jetpack Compose, existing Outbox/WechatStore/TaskRelock base.

**Spec:** `docs/design/specs/2026-11-21-wechat-owner-push-local-unlock-design.md`
**Research manuscript (interface and guardrail details):** In-session research notes (not stored in the database); all required interfaces and guardrails have been copied into the Spec above, and the Spec shall prevail

## Global Constraints

- Generic AOSP, no brand exceptions; no external project names appear in code/comments/documents.
- The visible strings for each new user must be complete in 11 language directories: values, values-zh, values-b+zh+Hant, values-ar/es/fa/in/ja/ko/pt/ru/tr.
- The tool description is in `core/src/main/resources/prompts/tools/`; the golden sample regeneration command must contain two filters at the same time:`./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots` (sizes.txt is owned by PromptLayoutTest).
- Regression command: `./gradlew :core:test :app:testDebugUnitTest` (nudity `:app:test`,OOM).
- Reuse the existing TaskRelock/guard/recovery chain, and do not move another set of lock implementations.
- The new label of ToolLabels must be fully covered by ToolLabelsTest; the new Risk.Write tool must be whitelisted by ToolRiskTest.

## Review Focus

1. English is clear of intent.(“send the result to my WeChat”)We have to hit the gate.(“Don't send me any messages.”/“don't send to my wechat”)We must not hit...fork Chinese only,This plan is to be repaired.(Task 1 Test)。
2. The second dispatch of the same paragraph of text in the same operation is not repeated and returns to the old state (Task 2 sender test).
3. Run the intermediate switch to / to disable the micro-mail channel and must return to unavailable and not send it at any time (Task 2 sender test).
4. The user during the awakening process must turn off the switch before entering the proof (Task 1KT DeviceAccess test).
5. The switch cannot drive a remote switch, and vice versa (Task 3 set-up durability test).

---

### Task 1: F1 core——WechatOwnerCapability and intent gate

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/wechat/WechatOwnerCapability.kt`
- Create: `core/src/main/resources/prompts/tools/wechat_send_owner.md`
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/tool/AgentTool.kt` (Verb enumeration)
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/cap/wechat/WechatOwnerRequestTest.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/cap/wechat/WechatOwnerToolTest.kt`

**Interfaces:**
- Produces (subsequent task dependencies, signature nailing):
  - `interface WechatOwnerPort { suspend fun send(text: String): WechatOwnerResult }`
  - `data class WechatOwnerResult(val status: Status, val message: String? = null) { enum class Status { Delivered, Uncertain, Failed, Unavailable } }`
  - `fun explicitWechatOwnerRequest(goal: String): Boolean`
  - `class WechatOwnerCapability(private val port: WechatOwnerPort?) : CapabilityProvider`(id uses `"wechat_owner"`; when port is null, no tool is provided, and sections are also empty)
  - Tool name `wechat_send_owner`, parameters `text` (1–4000 words), Risk.Write, offScreen, logged
  - `Verb.WechatSendOwner` (Add one to the AgentTool.kt enumeration, placed adjacent to each other alphabetically)

- [ ] **Step 1: Write failure test WechatOwnerRequestTest**

The assertion (two sets of Chinese and English models + no exclusion + long sentence uninterrupted):
- `explicitWechatOwnerRequest("Send me a message for today's news bulletin.")` == true
- `explicitWechatOwnerRequest("Check the delivery.,I was sent a message.")` == true
- `explicitWechatOwnerRequest("summarize my emails and send the result to my WeChat")` == true
- `explicitWechatOwnerRequest("Send the results to my tweets.,By the way, make an alarm at 8:00 a.m. to remind me to take my umbrella and leave.")` == true(Long sentences beyond 18 Word window still hit)
- `explicitWechatOwnerRequest("Don't push the results to my wi-twilight.")` == false
- `explicitWechatOwnerRequest("don't send anything to my wechat")` == false
- `explicitWechatOwnerRequest("Let's see what's in the text.")` == false(Read wi-fi. ≠ Sending a message.)
- `explicitWechatOwnerRequest("How's the weather today?")` == false

- [ ] **Step 2: Run `./gradlew :core:test --tests '*WechatOwnerRequest*' -q` to confirm that all compilations failed (the class does not exist)**

- [ ] **Step 3: Implement WechatOwnerCapability.kt**

Three parts, all self-descript language:
1. `WechatOwnerPort` / `WechatOwnerResult` (for signature see Interfaces).
2. `explicitWechatOwnerRequest(goal)`:Chinese mode(Send verbs ×"My wispect./I believe in it.")+ English Mode(send/deliver × my wechat),Each one with a negative prefix exclusion(No, no./Don't./No need./don't/do not/never);**Do not do word-number distance window**(Fix fork Missing defect of long sentence). Two groups to achieve Regex,Modesheet is a file level private val,(c) Enhancing language at a later stage.
3. `WechatOwnerCapability`: sections gives a self-written code of conduct to port when it is empty and tools are available (only once if the user so requests; only once the final result and uncertainty is issued; interface acceptance is read; failure / is not automatically re-issued when it is not sure that it is reported as true; no micro-mail App or browser is allowed to be used as a proxy). execute to port.send, using status to map okK9KT, message.

- [ ] **Step 4: Write tool description `prompts/tools/wechat_send_owner.md`**

2-3 line in English (same style as the description of the existing tool): Send the final result to the master's bound typographical chat; only once when the user specifically requests it; do not repeat the same text; delivered is not read, and fails to speak as it should.

- [ ] **Step 5: Add `WechatSendOwner` to the Verb of AgentTool.kt; write WechatOwnerToolTest and run green**

WechatOwnerToolTest:port is empty; tools() contains wechat_send_owner and Risk.Write when null is faked; text super 4000 is rejected; and port returns Unavailable with isError and the message is true.
Run: `./gradlew :core:test --tests '*WechatOwner*' -q` all green.

- [ ] **Step 6: Commit**

`feat(wechat): The owner's result is a portal of power and apparent intent.(core)`

### Task 2: F1 app - sender, binding query, TOCTOU review, assembly

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/wechat/WechatOwnerSender.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/wechat/WechatStore.kt` (add boundOwnerPeer at the end)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/wechat/WechatChannel.kt` (add accepts review before text path is sent)
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/assembly/TaskTools.kt` (toolDispatcher plus wechatOwner parameter + provider registration)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskRun.kt` (gated injection at tool assembly)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatViewModel.kt`(ToolLabels +1 line)
- Modify: `app/src/main/res/values*/strings_tools.xml` (11 directories, +1 entry each)
- Test: `app/src/test/java/com/wangzan101/ultronpro/wechat/WechatOwnerSenderTest.kt`
- Modify: `app/src/test/java/com/wangzan101/ultronpro/wechat/WechatStoreTest.kt`(+1), ToolRiskTest whitelist

**Interfaces:**
- Consumes: `WechatOwnerPort`/`WechatOwnerResult`/`explicitWechatOwnerRequest`/`WechatOwnerCapability` for Task 1.
- Produces: `fun WechatStore.boundOwnerPeer(): WechatPeer?` (Four conditions: enabled + account + owner contextToken non-empty + existing thread; return null if not satisfied).

- [ ] **Step 1: Write failure test WechatOwnerSenderTest**

Using false store/ false channel (the existing test of the same fake as WechatStoreTest:
- Normal path: The owner is bound when taking a snapshot, and is still there when sending → status Delivered, the Outbox delivery id is in the form of `owner-send:<runKey>:` prefix.
- Invalid binding: Change the bound account after the snapshot → send returns Unavailable, and the channel has not been called once (use count fake assertion 0 times).
- Idempotent: Call send twice with the same runKey and the same context → the second time returns the state of the first time, and the channel is only called once.
- Uncertain No resending: The first delivery result is Uncertain, then the same text is adjusted → Still Uncertain, the channel is still 1 time.

- [ ] **Step 2: Run `./gradlew :app:testDebugUnitTest --tests '*WechatOwnerSender*' -q` to confirm that the compilation failed**

- [ ] **Step 3: Implementation**

- `WechatStore.boundOwnerPeer()` (~10 lines, see Interfaces for semantics).
- `WechatOwnerSender.kt`:`class AndroidWechatOwnerPort(app: UltronProApp, private val runKey: String) : WechatOwnerPort`——Snapshot when constructing expectedAccount+expectedPeer; reread when sending store comparison (does not match → Unavailable, not sent); delivery id `owner-send:<runKey>:<sha256(threadId+text).take(16)>`; Idempotent via outbox.deliver; Delivered/Uncertain/Failed is mapped according to the delivery result.
- `WechatChannel.kt`: Text sending path is filled with IO block before the real API (photo path is identical, copying its decision pattern; entry isAlive checks to keep the reservation).

- [ ] **Step 4: Assembly and Gating**

- `TaskTools.toolDispatcher(...)`: add the parameter `wechatOwner: WechatOwnerPort? = null`; the providers list is added according to the existing object: CapabilityProvider method: `WechatOwnerCapability(wechatOwner)`; allTools is appended (refer to the writing method of adjacent capabilities).
- `TaskRun.kt` tool assembly: `wechatOwner = if (provenance.origin == RunOrigin.Ui && !conditionCheck && explicitWechatOwnerRequest(task)) AndroidWechatOwnerPort(app, runKey) else null` (runKey uses the unique key that the run has, if not, use conversationId+start time).
- `ChatViewModel.kt` ToolLabels:`"wechat_send_owner" to R.string.tool_wechat_owner`。
- 11 for a values directory, strings_tools.xml plus `tool_wechat_owner` (English defaults the syntax "To My Micro-Intelligence" and translations in the same file style as the one that exists).

- [ ] **Step 5: Run test + Regenerate gold sample**

```
./gradlew :app:testDebugUnitTest --tests '*Wechat*' -q
./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots -q
./gradlew :core:test -q
```
All Green (ToolRiskTest register under the White List if new tools are blocked).

- [ ] **Step 6: Commit**

`feat(wechat): The main pilot results are a distribution transmitter and a door-to-door assembly(app)`

### Task 3: F2——localEnabled Unlock authorization chain and setting switch

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/device/DeviceAccess.kt` (store interface plus localEnabled/beginLocalAttempt; unlock to split local shunt)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/DeviceAccessSettings.kt` (config add fields, setLocalEnabled, beginLocalAttempt, persistence)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskUnlockPolicy.kt` (add localUnlockEnabled parameter + Ui branch)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskRun.kt` (unlock block selected by source unlockLocal; failed copywriting three branches)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/device/ui/DeviceAccessSection.kt` (add localTasks variant)
- Modify: sets the "Practice Run" page (`SettingsSubPages.DuringWorkScreen` and `SettingsScreen`, hanger switch)
- Modify: `app/src/main/res/values*/strings_device_access.xml` (11 directories, +5 keys each: device_local_group/title/sub/foot/unlock_failed)
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/device/DeviceAccessTest.kt`(+3)
- Test: `app/src/test/java/com/wangzan101/ultronpro/settings/DeviceAccessSettingsTest.kt`(+1)
- Test: `app/src/test/java/com/wangzan101/ultronpro/task/TaskUnlockPolicyTest.kt`(+2)

**Interfaces:**
- Produces: `DeviceAccessStore.localEnabled: Boolean`、`DeviceAccessStore.beginLocalAttempt(): Boolean`(Interface Default Realization Return false);`TaskUnlockPolicy(localUnlockEnabled: () -> Boolean = { false }, ...the rest is the same.)`。

- [ ] **Step 1: Write failure test (core DeviceAccessTest +3)**

- Local independent authorization: when remote enabled=false and localEnabled=true, local offloading allowed() is true and remote offloading is false.
- Withdraw permission during wake-up: allowed() is reread before each operation - when the first time is true and the second time is false, the process is terminated before credentials are entered (fake credential injection count is 0).
- Even if the screen is off but not locked, it counts: when the screen is off but there is no security lock, performedUnlock is true (our `woke || !wasSecure` semantics, supplementary case is nailed).

- [ ] **Step 2: Write failure tests (app two places)**

DeviceAccessSettingsTest + 1: localEnabled independent and enduring (writing true does not affect enabled; beginAttempt is not connected to blocked).
TaskUnlockPolicyTest + 2: Ui source authorizes real-time collection with localUnlockEnabled (lambda) (every call recheck); no Mcp source is authorized under any switch combination.

- [ ] **Step 3: Run three test classes to confirm compilation/assertion failure**

`./gradlew :core:test --tests '*DeviceAccess*' -q; ./gradlew :app:testDebugUnitTest --tests '*DeviceAccessSettings*' --tests '*TaskUnlockPolicy*' -q`

- [ ] **Step 4: Implement core + app authorization chain**

- `DeviceAccess.kt`:store Interface plus two members(Default false);`unlock(authorized)`/`unlockLocal(authorized)` Merge to Private `unlockUsing(local, …)`,`allowed()`/`prepare()` Press local Diversion,Go ahead and get the proof. begin*Attempt;"No, do it."local "Going back early."(We're on our side. performedUnlock Semantics Overwrite)。
- `DeviceAccessSettings.kt`:config adds `localEnabled` (default is false, persistence is backward compatible with the default); `setLocalEnabled` (when writing fails, close and delete the file and then throw it); `beginLocalAttempt` (independent blocked key).
- `TaskUnlockPolicy.kt`: Add `localUnlockEnabled: () -> Boolean = { false }`;`origin == Ui && localUnlockEnabled()` → Authorization (determine lambda to be rechecked every time it is called, not cached).
- `TaskRun.kt` Unlock block: `origin ∈ {Ui, Trigger} && settings.localEnabled` Go to unlockLocal; add the `device_local_unlock_failed` branch to the failure copy (the guard/lockback/recovery logic will not change).

- [ ] **Step 5: Set UI + String**

- `DeviceAccessSection.kt`: Add `localTasks: Boolean = false` parameter variant (replace the group name/switch line/footnote with 5 new key text, and reuse the entire section of the credential editing area).
- The task runs page mount switch (transmit DeviceAccessSettings, footnote does not affect the remote switch with the "Cabled to the computer").
- 11 languages strings_device_access.xml +5 keys each.

- [ ] **Step 6: Run green all associated tests**

`./gradlew :core:test --tests '*DeviceAccess*' -q; ./gradlew :app:testDebugUnitTest --tests '*DeviceAccess*' --tests '*TaskUnlockPolicy*' -q`

- [ ] **Step 7: Commit**

`feat(device): This is a job to unlock. opt-in Switches and authorization chains`

### Task 4: Full return

- [ ] **Step 1:** `./gradlew :core:test :app:testDebugUnitTest --console=plain -q` All green (exit 0)
- [ ] **Step 2:** If TerminalHubTest times out for 15s and hangs alone and diff does not touch app/terminal: handle jitter according to the known environment (memory terminalhub-test-local-flake), rerun this type to confirm
