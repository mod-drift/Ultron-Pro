# Set up second-level/third-level page subtitle simplification - implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (inline) to implement task-by-task, TDD per task.

**Goal:** by recognized high-level security demo (`.superpowers/sdd/settings-secondary-demo.html`), delete the subtitle "Repeal the / directory / static defaults" from the settings page 6 2nd level / level 3 pages, move "/ current / volume" to the end of the line, and retain "Risk consequence / trigger / option"

**Architecture:** All changes are in place. Compose "Slow one in the component." subtitle Parameters or "Play" subtitle Parameters to trailing RowValue, do not change any interfaces, do not add strings.

**Tech Stack:** Jetpack Compose, Kotlin, stringResource/tr multi-language resources (`values*/strings_*.xml`).

**Spec:** `docs/design/specs/2026-11-22-settings-home-clarity-design.md` (home page design); see the demo file for secondary page visual decisions.

## Global Constraints

- Do not change categories, icons, functions, and levels; only change subtitles and end-of-line values.
- ** does not add any string ** to this scheme (see Ruling at the end of the "short subheading" and "recovering page" for new text, as treated separately).
- Not to submit (follow warehouse rules: only when specifically requested).
- The test runs on the physical machine `A94VUT2C28001694` (`ANDROID_SERIAL=A94VUT2C28001694`), not the simulator.

## Judgment caliber (demo confirmed)

- **Delete**: repeat title, list details page directory, static default value.
- **Shift right**: current value, quantity, switch/connection status.
- **Reserved**: risk consequences, trigger conditions, option differences, system paths.

## Task splitting

### Task 1: Mobile phone operation (`SettingsSubPages.kt` `PhoneOpsScreen`)
- Removed `settings_a11y_sub` (Accessibility Services subtitle).
- Removed `phone_repair_sub` (repair connection subtitle).
- Shizuku diagnostic `phone_shizuku_detail` is only shown when not ready.
- System version: Normal Time Line End Value changed from " Satisfactory " to " Version Number " (`settings_android`), with subheading empty; `tooOld`/`focusWarning` branch is not moving.
- **RESERVED**: Built-in helpers `statusLine` (dynamic diagnostics), `phone_unpair_sub` (dangerous consequences).

### Task 2: Task running (`SettingsSubPages.kt` `DuringWorkScreen`)
- Delete `settings_keep_on_sub`, `settings_mute_sub`, `settings_show_task_cost_sub`, `settings_pip_operate_sub`.
- Upper limit of number of steps / Maximum running time of scheduled tasks / Upper limit of sandbox time / Token budget 4 current values: from subtitle bit → end of line `RowValue` + `RowChevron`.
- **Reserved**: autonomous mode (payment risk), pocket anti-accidental touch (trigger condition), three-level difference in operating rhythm, application setting instructions, reasons for parallel tasks.

### Task 3: Suspended capsule (`SettingsSubPages.kt` `CapsuleScreen`)
- Delete `capsule_idle_opacity_detail`, `capsule_card_size_detail`.
- **Reserved**: three-mode difference description and two footer risk descriptions.

### Task 4: Notification (`SettingsSubPages.kt` `NotificationsScreen`)
- Delete the main switch subtitle (`NOTIF_APP_SUBTITLE_ON/OFF`).
- Delete `settings_scheduled_quiet_detail`.
- **RESERVED**: Trigger timing of three channels, NOTIF_FOOTER system path.

### Task 5: Recovery and Repair (`RecoverySection.kt` `RecoverySection`)
- Delete `rec_default_on` ( "Default Opens"); `WORKING` (results during busy hours) remains.

### Task 6: Advanced (`SettingsScreen.kt` `AdvancedSettingsContent`)
- Remove `web_search_row_sub`.
- **RESERVED**: Network proxy `proxyNote` (dynamic range description), Root `rootEntryLine` (combined state, see Ruling), `quit_row_sub` (consequences).

## Ruling (decision record, written to ledger during execution)

- **R1** Built-in helper `statusLine` reserved: it is a dynamic diagnostic (connected/failed reason), not a static recapitulation.
- **R2** Root `rootEntryLine` Reservations: It's "Autostart Assistant" + root "The command state" summary, which is over-scaled.
- **R3** Network proxy `proxyNote` Reserved: Dynamically indicates which connections it manages and whether the browser supports it.
- **R4** 4 The post is entitled "Shrink Subheadings".`pocket_completion_lock_summary`、`settings_self_config_sub`、`settings_self_operate_sub`、`settings_external_schedule_sub`) Suspended: new writing required ×12 Language, do something else.
- **R5** Restore Page "Play" 4 "Screeching into details to expand": New text required ×12 Languages + Collapse state, do something else.

## Review Focus

- System version line: `tooOld` (under Andre 12) still shows "not supported" and the "not supported" signal cannot be lost by deleting the subtitle.
- Shizuku line: The diagnostic still appears when it is not ready, and is hidden when it is ready - it cannot be hidden across the board, resulting in silent exceptions.
- Restore page `busy` status: The feedback "in the process of" when pulling the switch cannot be lost by deleting "by default open"
- The task runs with 4 values: after the value is moved to the right from the subtitle, it must still be able to be changed by clicking on the dialog box (retaining `onClick`).
- Notification General Switch: `o.appAllowed` still needs to be able to "go open" links when false is available.
