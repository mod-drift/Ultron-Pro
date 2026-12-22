# Set up home page information streamlining Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the confirmed settings homepage prototype as a single-line entry, while retaining all dynamic status and exception handling information.

**Architecture:** Only modify the parameters of the homepage `ListRow` call point and success status card, and do not change the shared components. Second-level and third-level pages continue to use their respective subtitles as they are.

**Tech Stack:** Kotlin、Jetpack Compose、Android Compose UI instrumentation tests。

**Spec:** `docs/design/specs/2026-11-22-settings-home-clarity-design.md`

## Global Constraints

- Only the homepage is changed and other pages are not processed.
- Preserve functionality, classification, navigation, dynamic values, and exception status descriptions.
- Do not delete string resources still used by other pages.
- Do not submit code unless the user requests otherwise.

## Review Focus

- Success status cards should be concise, but exception status still has problem details and fix actions; overridden by existing `statusCardTurnsIntoFixPrompt`.
- Static subtitles cannot remain when all optional entrances appear at the same time; this will be covered by the new test in this task.
- Dynamic values such as models, phone actions, notifications, versions, capsules and archives cannot disappear; they are covered by existing state tests and new assertions.
- Home page click and switch behavior cannot be affected by visual deletions; overridden by existing `homeRowsOpenTheirPages`.
- The description of the task run and other subpages cannot be changed; qualify the file and call site by final diff and run the entire `SettingsScreenTest`.

---

### Task 1: Simplify the static subtitle of the homepage

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/ui/SettingsScreen.kt:477-580,714-727`
- Test: `app/src/androidTest/java/com/wangzan101/ultronpro/settings/ui/SettingsScreenTest.kt`

**Interfaces:**
- Consumes: Existing `SettingsContent`, `StatusSummary`, `ListRow`, `StateCard` interfaces.
- Produces: No new interfaces are added or changed; only optional subtitles passed in from the home page are reduced.

- [ ] **Step 1: Write failure test**

Add `homeOmitsStaticEntrySubtitles`, with all available backswings,`onPersonalStart`、`autoArchiveDays = 7` Rendering the front page. The following language is asserted to be non-existent: details of the successful status, model catalogue, call mode, micro-letter description, active capability statement, task running directory, capsule description, personality statement, notice note, personal assistant ' s restatement, memory directory, backup statement, archive description, common mission statement, application access statement, text message default, advanced directory. `DeepSeek`、`Available`、`Normal`、`7 Oh, my God.` and version value still exists.

- [ ] **Step 2: Run the test and confirm failure**

Run:

```bash
ANDROID_SERIAL=A94VUT2C28001694 ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.wangzan101.ultronpro.settings.ui.SettingsScreenTest
```

The new Expected: test failed because the static subheadings were still shown on the first page.

- [ ] **Step 3: Streamline the homepage**

Ignored models, `SettingsContent` telephone calls, micro-mails, active capability, task running, suspension capsules, personality, notification, opening personal help, memory and skills on startup, backup and data, automated archiving dialogue, common tasks, application access, SMS login, static subheadings at advanced entrances. Keep `first`, back-up, switch and trailing parameters. `StatusSummary` 's successful branch calls `StateCard`, no more `settings_all_ready_detail`, no more unusual branch.

- [ ] **Step 4: Run the target test and confirm it passes**

Run:

```bash
ANDROID_SERIAL=A94VUT2C28001694 ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.wangzan101.ultronpro.settings.ui.SettingsScreenTest
```

Expected: `SettingsScreenTest` has been fully passed, including new streamlined tests, original navigation tests and abnormalities tests.

- [ ] **Step 5: Check the scope of changes**

Run: `git diff --check` and `git diff --stat`, confirm that there is no error in space, that the product code is only `SettingsScreen.kt`, that the test is only `SettingsScreenTest.kt`, and that there is no second- and third-level page change.
