#Teach ULTRON-PRO to automatically summarize Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Auto-packing of tracks at the end of the demonstration.:Desktop/Icon/The address bar, the mechanical steps, folded into ULTRON-PRO The straight-up approach,The summary page presents the finished product skills directly for user acceptance.

**Architecture:** Added deterministic `TeachRoute.fold` in core (only folds the launcher step, recognizes failure-open), prompt words and `TeachDraft` receive the folded route and instructs the model to rewrite the browser/search mechanical action into direct; app layer `TeachApps` uses system intent to identify the desktop and default browser, `TeachRuntime.end()` automatically triggers cleaning, `TeachScreen` Changed to a stateless page group (introduction/demonstration/arrangement/summary/learned), and reused `SkillReadingView` for the summary text.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit4, Gradle (`:core` pure JVM, `:app` unit/androidTest).

**Spec:** `docs/design/specs/2026-11-22-teach-auto-summary-design.md`

## Global Constraints

- Android General: Only look at the system intent and package name, and it is prohibited to hardcode any launcher/browser/App package name.
- The original text of the demonstration input will not be saved; the password field and sensitive hits will inherit the existing desensitization of `TeachTrace` and will not be released.
- All new/changed strings are synchronized with 12 language files (base en, zh, b+zh+Hant, ja, ko, ar, fa, es, pt, ru, in, tr); `StringResourcesTest` must be green.
- Develop in the worktree branch without touching main; do not change the version number unless it is released.
- Use `./gradlew :app:testDebugUnitTest` for unit test (do not use `:app:test`, it will cause OOM); use `./gradlew :core:test` for core.
- No new screenshots of /; no robotic execution and "self-learning" lines.

## Review Focus

1. Third-party starter (Nova, Lawnchair) or when desktop is not recognized: the route must be kept as it is and no steps within App may be deleted by mistake.
2. Shows that you can start with App (without desktop steps): You cannot synthesize "start" by a package name, and the skills portal is still able to write to App.
3. Switching App: each time it is folded into a "go back with /" and does not allow desktop clicks to write skills or duplicate stacks.
4. A draft is saved but the session is not set (the sorting process is killed): return to `learned_from=<traceId>` by reusing the existing pending draft without repeating or losing track.
5. No model or sorting failed: the summary page gives structured skills and a clear description + retrying / and never returns the original step list.

---

### Task 1: Interactive prototype confirmation (design gate, non-code)

**Files:**
- Create: `/tmp/ultronpro-teach-redesign.html` (local prototype, not stored in the library)

**Interfaces:**
- Consumes: The summary page content and copy of this spec.
- Produces: The user verbally confirms the prototype; the UI implementation of Task 5 will not be entered before confirmation.

- [x] **Step 1: Make a five-state prototype**

Single page HTML, re-enacting the existing ULTRON-PRO visual token (light / dark version, cell phone width): introduction, demonstration, sorting, summary (with folding of tips and five sections), learned. Click to switch between status.

- [x] **Step 2: Show it to the user and wait for confirmation**

Screenshot + Local file path to user;Ask "Is the information level and operation of the summary page correct?" Task 5;Task 2–4 Work could start in parallel.

- [x] **Step 3: Record confirmation**

2026-11-22 confirmed: / Summary / in / has been learned to be prototyped; existing realization (top hint + existing controls) is retained in the demonstration without redoing the layout. The prototype remains in `/tmp/ultronpro-teach-redesign.html`, not in library.

---

### Task 2: Route folding (deterministic)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachRoute.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachRouteTest.kt`

**Interfaces:**
- Consumes: `TeachStep(id, atMs, packageName, window, kind, nodeName, viewId, insufficient, sensitiveOmitted, needsClarification, ...)`, `TeachKind`, existing `teachLine(step)`.
- Produces:
  - `data class RouteStep(val app: String?, val text: String, val kind: TeachKind?)` — `kind == null` represents the starting/switching step of synthesis; `text` is for prompt words and human reading.
  - `data class RouteApp(val packageName: String, val label: String, val browser: Boolean)`
  - `data class TeachRoute(val steps: List<RouteStep>, val apps: List<RouteApp>, val folded: List<String>)`
  - `object TeachRoute { fun fold(steps: List<TeachStep>, launcherPackages: Set<String>, browserPackages: Set<String>, label: (String) -> String): TeachRoute }`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun foldsLauncherStepsIntoOneDirectLaunch() {
    val steps = listOf(
        step(0, "com.android.launcher3", TeachKind.Window, title = "Desktop"),
        step(1, "com.android.launcher3", TeachKind.Click, node = "Little Red Book"),
        step(2, "com.xingin.xhs", TeachKind.Window, title = "Home Page"),
        step(3, "com.xingin.xhs", TeachKind.Click, node = "Search"),
    )
    val route = TeachRoute.fold(steps, setOf("com.android.launcher3"), emptySet()) { it }
    assertEquals(2, route.steps.size)
    assertTrue(route.steps[0].text.startsWith("Start"))
    assertTrue(route.steps[1].text.contains("tT
    assertEquals(2, route.folded.size)
    assertTrue(route.folded.any { it.contains("Little Red Book") })
    assertEquals(listOf("com.xingin.xhs"), route.apps.map { it.packageName })
}

@Test fun appSwitchMidDemoBecomesOneSwitchStep() { /* A → launcher → B ⇒ "Change B"; Only one consecutive desktop step folds */ }

@Test fun unknownLauncherLeavesEveryStepUntouched() {
    // launcherPackages is empty: keep the number of steps in one-to-one correspondence with text lines, and folded is empty
}

@Test fun demoStartedInsideAnAppDoesNotInventALaunchStep() { /* First steps are: App Internal ⇒ Do not synthesize start step */ }

@Test fun marksTheDefaultBrowserForThePrompt() { /* Step-In-SpeechBack ⇒ apps Lee. browser=true */ }
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :core:test --tests 'com.wangzan101.ultronpro.core.learn.teach.TeachRouteTest'`
Expected: FAIL, `TeachRoute` is not defined.

- [ ] **Step 3: Implement `TeachRoute.fold`**

Rule:Walking through the steps;The name of the package is in `launcherPackages` Direct discard and recording `folded`(Use `teachLine` People's words.,"The desktop has been lit with a little red book.");When a package from the starter goes to a non-starter and is different from the package of the previous retention step,Insert composite step before retention step - First time start <label>,Switch to "Replace" <label>,Back to the bag before "Go back." <label>;`apps` Re-load in the order of appearance.,`browser` Remove `browserPackages` Hit.`label` By Caller(Empty tab back-ack name)

- [ ] **Step 4: Run the test to confirm it passed**

Run: with StepK2KT. Expected: PASS.

- [ ] **Step 5: Submit**

```bash
git add core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachRoute.kt core/src/test/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachRouteTest.kt
git commit -m "feat(teach): fold launcher steps into direct app launches"
```

---

### Task 3: Use the folding route for prompt words and drafts

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/teach/Teach.kt:312-421`(`TeachDraft`)
- Modify: `core/src/main/resources/prompts/roles/teach_skill.md`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachDraftTest.kt`

**Interfaces:**
- Consumes: Task 2 of `TeachRoute / RouteStep / RouteApp`.
- Produces:
  - `TeachDraft.request(session: TeachSession, route: TeachRoute): String`
  - `TeachDraft.assemble(session: TeachSession, route: TeachRoute, name: String): String`
  - `TeachDraft.draft(session: TeachSession, route: TeachRoute, model: ChatModel?, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String>, nameTaken: (String) -> Boolean, nowMs: Long): PersonalSkill?`
  - New `TeachSkill.PREFIX` usage unchanged.

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun requestTellsTheModelToUseDirectLaunchesAndLinks() {
    val req = TeachDraft.request(session(), route())
    assertTrue(req.contains("Start com.xingin.xhs"))
    assertTrue(req.contains(" Directly open "))
    assertTrue(req.contains("Don't write.") && req.contains("Desktop"))
}

@Test fun requestCarriesTheFoldedHumanSteps() {
    assertTrue(TeachDraft.request(session(), route()).contains("Pressed ULTRON-PRO I'm not sure I'm gonna be able to get through this."))
}

@Test fun localAssemblyNeverMentionsTheDesktop() {
    val md = TeachDraft.assemble(session(), route(), "xhs-search")
    assertFalse(md.contains(" Desktop "))
    assertTrue(md.contains("Start com.xingin.xhs"))
}

@Test fun localAssemblyKeepsTheEvidenceCaveats() {
    val md = TeachDraft.assemble(session(), route(), "xhs-search")
    assertTrue(md.contains(TeachSkill.NOT_ABSENT))
    assertTrue(md.contains(TeachSkill.NOT_TRIAL_RUN))
    assertTrue(md.contains(TeachSkill.STOP_IF_UNMATCHED))
}
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :core:test --tests 'com.wangzan101.ultronpro.core.learn.teach.TeachDraftTest'`
Expected: FAIL (write error: signature not matched).

- [ ] **Step 3: Change `request` and `assemble`**

- `request`:Output TargetApp: <label>(<pkg>)<Browser? Yes.>"Pressed ULTRON-PRO I'm not sure I'm gonna be able to get through this.:<folded>"and the course of the road(Synthetic steps text);Remove Original launcher Output of the step;Keeps "text entered is not saved".
- `assemble`:The entry section should readULTRON-PRO Directly activated. <First app>」;Step `route.steps`;Successfully awarded package name for last retention step/Window;caveats Keep as it is.;Do not appear again at the end of the front/icon.
- `draft`: Add one more `route` parameter and pass it to both.

- [ ] **Step 4: Rewrite the rule section of the prompt word `teach_skill.md`**

Add after the current output format and the five requests (replaces the "not step-by-step macro" clause as more specific):

```
Some of the demonstrations are just because people are doing , and they're not knowledge :
- returns to the desktop, finds icons, and click on App Quote to "start / Open <App>" , does not write desktops and icons.
- Open browser, point bar, input, point search → "Open" <Link>"or "in" <Site> Search;Specific Links/Keywords provided by request,It's not saved in the demonstration.
- Point input box, input, submission → Synth One Step "Input" <Contents> The blogger says:
Keeps the : portal, the specific button, options, the argument, when to stop.
Waiting, rolling and writing on the same screen, and returning without meaning.
```

- [ ] **Step 5: Run the test to confirm it passed**

Run: with StepK2KT. Expected: PASS.

- [ ] **Step 6: Submit**

```bash
git add core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/teach/Teach.kt core/src/main/resources/prompts/roles/teach_skill.md core/src/test/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachDraftTest.kt
git commit -m "feat(teach): summarize demonstrated routes with direct actions"
```

---

### Task 4: Automatically organize and collect

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/teach/TeachApps.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/teach/TeachRuntime.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/teach/ui/TeachScreen.kt` (only the call point is changed to ensure it can be compiled; the layout will be redone in Task 5)
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachPending.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachPendingTest.kt`

**Interfaces:**
- Consumes: Task 2/3;`PersonalSkills.drafts()[id]`、`approve(id)`、`reject(id)`;`ConfirmationNotifier.appLabel(context, pkg)`。
- Produces:
  - `object TeachApps { fun launchers(context: Context): Set<String>; fun defaultBrowsers(context: Context): Set<String>; fun label(context: Context, packageName: String): String }`
  - `object TeachPending { fun find(drafts: Map<String, PersonalSkill>, traceId: String): Pair<String, PersonalSkill>? }` (matches `learned_from == TeachSkill.PREFIX + traceId`)
  - `TeachUi(session, notice, hint, draft: PersonalSkill? = null, folded: List<String> = emptyList(), basic: Boolean = false, acceptedName: String? = null)`
  - `TeachSession(..., acceptedName: String? = null)`
  - `TeachRuntime.end()` automatically organizes; `TeachRuntime.accept()`; deletes `generate()/annotate()/remove()`.

- [ ] **Step 1: Write `TeachPending` failed test**

```kotlin
@Test fun findsTheDraftAlreadyStoredForTheSameTrace() {
    val drafts = mapOf("d1" to skill(learnedFrom = "teach:t-1", name = "a"), "d2" to skill(learnedFrom = "teach:t-2", name = "b"))
    assertEquals("d1", TeachPending.find(drafts, "t-1")?.first)
}
@Test fun ignoresDraftsFromOtherTraces() { assertNull(TeachPending.find(mapOf("d1" to skill(learnedFrom = "teach:t-2")), "t-1")) }
```

Run: `./gradlew :core:test --tests '*TeachPendingTest'` → FAIL; achieve PASS.

- [ ] **Step 2: Implement `TeachApps`**

`launchers`: `queryIntentActivities(intent, 0)` for `ACTION_MAIN + CATEGORY_HOME`, abnormally retreating empty collection. `defaultBrowsers`: `ACTION_VIEW` + `http://`; empty collection method. `label` directly turns `ConfirmationNotifier.appLabel`. All `internal`.

- [ ] **Step 3: Change `TeachRuntime`**

- `end()`: Set phase to `Drafting` and immediately run `scope.launch { summarize(snapshot) }` instead of just stopping at Reviewing.
- `summarize` = The body of the original `generate()`: first `TeachPending.find(skills.drafts(), snapshot.id)` is reused, otherwise `build(snapshot)`;`build` uses `TeachRoute.fold(snapshot.steps, TeachApps.launchers(app), TeachApps.defaultBrowsers(app), { TeachApps.label(app, it) })`;After completion, phase `Reviewing`, `draftId` is placed, `_ui` is brought with `draft/folded/basic` (basic = unconfigured model).
- `accept()`: The verification draft is still → `skills.approve(draftId)` → `acceptedName` is written into session, phase `Saved`, saved and published; fails to `TeachNotice.DraftFailed`.
- `recover()`: `Drafting` and "`Reviewing` without draftId" are re-recognised; `Reviewing` takes and releases from `drafts()` when draftId has it; no draft → maintains `Reviewing` + TeachNotice.DraftFailed is found.
- Removed UI references to `generate()/annotate()/remove()` and `TeachEdit`; `discard()` still rejects drafts and deletes tracks.

- [ ] **Step 4: Change the call point of `TeachScreen` (temporary version)**

Remove the call and article by article editor for `generate()`/`annotate()`/`remove()`; `Drafting` shows "in the process of sorting " , `Reviewing` has a draft that shows `SkillReadingView` directly with a "Close " button (minimum use, Task5) and resets the layout and file by the original.

- [ ] **Step 5: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 6: Submit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/teach/TeachApps.kt app/src/main/java/com/wangzan101/ultronpro/teach/TeachRuntime.kt app/src/main/java/com/wangzan101/ultronpro/teach/ui/TeachScreen.kt core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachPending.kt core/src/test/kotlin/com/wangzan101/ultronpro/core/learn/teach/TeachPendingTest.kt
git commit -m "feat(teach): summarize automatically after demonstration"
```

---

### Task 5: Page revision and copywriting

**Files:**
- Rewrite: `app/src/main/java/com/wangzan101/ultronpro/teach/ui/TeachScreen.kt`
- Modify: `app/src/main/res/values*/strings_teach.xml` (12 files)
- Test: `app/src/androidTest/java/com/wangzan101/ultronpro/ui/TeachScreenTest.kt`(new)

**Interfaces:**
- Consumes: Task 4 It's... `TeachUi`、`TeachRuntime.accept/discard/resume/end/pause`;`SkillReadingView(markdown)`、`skillPreviewBody(markdown)`、`FrontMatter.parse`。
- Produces (stateless, testable):
  - `internal data class TeachSummaryView(val display: String, val description: String, val body: String, val folded: List<String>, val basic: Boolean)`
  - `internal fun TeachSummaryPage(view, onAccept, onRedo, onDiscard)`
  - `internal fun TeachIntroPage(goal, hint, notice, onGoal, onStart)`
  - `internal fun TeachDonePage(name, description, onBackToChat, onTeachAgain)`
  - `TeachScreen` only does state distribution and runtime calls.

- [ ] **Step 1: Write UI failed test**

```kotlin
@Test fun summaryShowsTheSkillSectionsAndFoldedNote() {
    compose.setContent { UltronProTheme { TeachSummaryPage(fixture(), {}, {}, {}) } }
    compose.onNodeWithText("The entrance.").assertIsDisplayed()
    compose.onNodeWithText("How do you get it done?").assertIsDisplayed()
    compose.onNodeWithText("Auto-recovered 2 A hand-only step.").assertIsDisplayed()
    compose.onNodeWithTag("teach-accept").assertHasClickAction()
}
@Test fun summaryWithoutFoldedStepsHidesTheNote() { /* folded = emptyList ⇒ Node does not exist */ }
@Test fun summaryWithoutModelExplainsTheLocalSummary() { /* basic = true ⇒ This is the description. */ }
@Test fun acceptButtonCallsBack() { /* Points teach-accept ⇒ Rewind 1 Number of times */ }
@Test fun introStartCallsBack() { /* Points teach-start ⇒ Rewind */ }
@Test fun donePageOffersChatAndTeachAgain() { /* Both buttons are shown */ }
```

Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.wangzan101.ultronpro.ui.TeachScreenTest`
Expected: FAIL (TeachSummaryPage is not defined).

- [ ] **Step 2: Write copy (zh benchmark)**

Add / replacement (`strings_teach.xml`):
- `teach_intro_body`, "You do it all, I'll look around." After auto-packing, it's for next time
- `teach_disclosure_short` "Only on this phone; passwords, authentication codes, payment not recorded."
- `teach_summarizing` "is sorting out skills..."
- `teach_summary_head` "Take care of it as ULTRON-PRO itself, not replay your operation."
- `teach_folded_n` "Atttentioned %1$d's hand-only steps."
- `teach_basic_note` "This time, without a model, it's organized according to the rules of the machine. It's better to understand when it's made up."
- `teach_accept`, "Take this skill."
- `teach_redo`「Demonstrate again」
- `teach_retry`「Teach it again」
- `teach_accepted_title`「Learned」
- `teach_accepted_body` "%1$s" is already working. Next time I say something like this, I'll think of it first
- `teach_back_chat`「return to conversation」
- `teach_teach_again`「Teach one more thing」
- `teach_no_steps_again`, "This time you don't see the operation, do you want to do it again?"
- Removed `teach_review`, `teach_generate`, `teach_correct`, `teach_clarify`, `teach_remove`, `teach_insufficient_note`, `teach_draft_ready`, `teach_open_drafts` which are no longer used.

The remaining 11 languages are translated in the same semantics; Arabic is sensitive to plural forms, all `%1$s/%1$d` placeholders are consistent.

- [ ] **Step 3: Rewrite `TeachScreen.kt`**

- Introduction:Top Bar + Note for the card + Target Input(App Existing Input Styles)+ `Start demonstration.`;After the start `moveTaskToBack` Keep the status quo.
- Demonstration in progress and interrupted: Keep the existing `Live`/`Interrupted` layout and buttons (it has been confirmed not to be redone), and no step list will be displayed.
- Organizing: Description text + Cancel, no step list will be displayed.
- Summary: TeachSummaryPage(view, onAccept, onRedo, onDiscard);`display/description` is taken from `FrontMatter.parse(draft.markdown)`, and the body uses `skillPreviewBody`.
- Learned: TeachDonePage(name, description, onBackToChat, onTeachAgain); use `onBack` to reply to the conversation.
- Demonstrate again: `runtime.discard()`, and then introduce the target `prefill`.
- `testTag`:`teach-form/teach-goal/teach-start/teach-summary/teach-folded/teach-accept/teach-redo/teach-discard/teach-done`。

- [ ] **Step 4: Run tests with i18n**

Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.wangzan101.ultronpro.ui.TeachScreenTest` → PASS。
Run: `./gradlew :app:testDebugUnitTest` → PASS (including `StringResourcesTest`).

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/teach/ui/TeachScreen.kt app/src/main/res/values*/strings_teach.xml app/src/androidTest/java/com/wangzan101/ultronpro/ui/TeachScreenTest.kt
git commit -m "feat(teach): show an auto-written skill instead of raw steps"
```

---

### Task 6: Real machine end-to-end and regression

**Files:** No code changes (unless bugs are found).

**Interfaces:**
- Consumes: All products from the first five tasks.
- Produces: Equipment verification conclusions; bugs found are returned to the corresponding tasks for repair.

- [x] **Step 1: Install and run the real machine demonstration**

`./gradlew :app:installDebug`; Start with A94VUT2C28001694, show "Open the little red book → search and retrofit open the first collection → finished". Cutshot confirms: summarise the first step is "Start the little red book" without "desktop KK3KT icon"; folding hints are in a reasonable number; full of five sections.

- [x] **Step 2: Acceptance and Availability**

The "take this skill" has been learned; the "entertainment" has been developed; the "set of memory skills" has been developed to confirm that it exists in a trial state; and the conversation has been returned to say, "Strike it again with the skills you have just learned" and to confirm that skills can be retrieved to /.

- [ ] **Step 3: Web page example (this machine is limited and cannot be completed on a real machine)**

Demonstrate a web operation (the default browser search) that is summarized as "Opening / Search" without address bar steps; if the model is not rewritten, record prompt evidence and fix Task 3.

This machine is known: the dots on the Edge/WebView page do not produce TYPE_VIEW_CLICKED, only the Window steps are captured when presenting the browser, and the post "No steps left behind" are folded without real operation, and the page "No steps left behind" (a single check of the window - only has been added). The browser rewrite rules are currently covered only by `TeachDraftTest`; the only item that can be filled after the WebView event is received by the collector.

- [x] **Step 4: Failure and Recovery**

- 0 Step: End immediately after start → Show "No Operation" to start again.
- Killed during sorting: Press return/kill ULTRON-PRO during sorting, re-enter ULTRON-PRO → Automatically continue sorting or display and try again, the track will not be lost.
- No Model: temporary cut to an unconfigured model? If cost is high, replace it with the + code review of the Task 3 machine, and only the model path is seen on the real machine.

- [x] **Step 5: Return**

Run: `./gradlew :core:test :app:testDebugUnitTest` → PASS。
Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.wangzan101.ultronpro.ui.TeachScreenTest,com.wangzan101.ultronpro.chat.ui.ChatAttachmentsTest` → PASS。
Run: `./gradlew :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin` → PASS。
Do not do full connectedAndroidTest.

- [x] **Step 6: Submit (if any minor repairs are required)**

```bash
git add -A
git commit -m "fix(teach): device-test follow-ups"
```
