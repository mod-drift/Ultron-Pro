# Design: Operational cadence is overridden by application (#574)

## Context

The current state of the art (explore) link:

```
Settings›On the job.›Operating rhythm (single-check) Come on./Standard/♪ Like a man ♪ FeatureFlags.operatingPace()（prefs "operating_pace"）
  └ - TaskRun.kt:699 pace 3KT evalHooks.operatingPace ?: settings
       ├─ pace.appPacing() → AppPacing Examples (in thousands of cases)FAST→Off；STANDARD→Two normal sets. limits；HUMAN→All CAREFUL limits）
       │    └─ PhoneCapability → AppDwell(pacing, pace=lambda)
       │         pace lambda = PlacePace.of(catalog.appPace(pkg))  ← App Knowledge APP.md `pace: careful`
       │ CAREFUL → careful limits (stop longer, read word, screen upper 24, type slower)
       └─ pace.typing(placePace) → TypingPacing
```

Painful: careful list (8 built-in App) is unremovable for users; `AppPacing.Off` invalidates careful determinations when global "quick"; single App cannot slow / release independently.

Precedents: `AppAccessStore` (JSON file + StateFlow) is the precedent for storage set by application; `AppAccessScreen` is the precedent for using the applied list page (`launchableApps` column App+ Search + ListRow/UltronProDialog); `SettingsScreen` with `SettingsPage` count router sub-pages.

## Goals / Non-Goals

**Goals：**
- Each App can be independently set to Fast/Standard/Standard; no coverage follows the global; the built-in careful list becomes the initial content of the list (visible and can be modified or deleted).
- The cell phone stop, type, screen ceiling is analyzed by the "valid slot" and the hook is assessed as priority and determined.
- The changes focus on the core rhythm engine to participate in app settings/wiring, and the web page (sitePace) remains unchanged.

**Non-Goals：**
- No more detailed dimensions based on task type/time period/network environment (the issue clearly states that this can be post-processed).
- Do not change the page PagePacing/site careful judgment.
- Does not change the rhythm of the gesture itself (the three GesturePacing levels are all human-like and orthogonal to this setting).

## Decisions

### D1: Effective slot resolution - "override value?: global" and snapshot timing consistent with global

The mission began with a typology:`effective(pkg) = overrides[pkg] ?: global`. Consistent with the global slot "Performance for the next job", the task change is not affected. When the hook is slotted, the task is evaluated overrides Consider it empty (certainty).

### D2: All three levels of semantics are analyzed per-app, and AppPacing instances are no longer deformed according to global gears.

Examples are uniform `AppPacing.human(random)` (normal limits + careful limits sets), with only `effective()` slots:
- effective=FAST → The App does not stay (the engine is off), typing is Instant, and there is no upper limit regardless of screen count;
- effective=STANDARD → PlacePace.NORMAL (normal limits);
- effective=HUMAN → PlacePace.CAREFUL (careful limits + reading time + typing slower).

Keep the `AppPacing.Off` fast path as it is today when FAST is fully deployed.
Alternative (show deformation of `OperatingPace.appPacing()`) is not: global HUMAN+ list App overwrite STANDARD cannot be expressed in a set of examples limits.

### D3: The screen ceiling is debugged with the slow-cut -- the ceiling is only with the "covered-up-like"

Status: All App with CAREFUL limits, but only knowledge-careful App is capped. If effective=HUMAN is all map PlacePace.CAREFUL, HUMAN will suddenly leave all App under 24 screen ceiling (reactional return). Thus, core sided the "Slow" and "Whether or not the "Strengthen" are two chords:
- Rhythm: `AppTempo` (new three-state FAST/NORMAL/CAREFUL, only phone domain; `PlacePace` remains unchanged in two states, and continues to be used on the web page side);
- Screen limiting: `capped: (String) -> Boolean`, given by the app layer to `overrides[pkg] == HUMAN`.

seed is only generated from the user overwhelming, and the embedded 8 App preset HUMAN behaviour is consistent with that of STANDARD today; no limit is attached to the preset when deleted (conforming "Deleting = Following the Global Environments".

### D4: SharedPreferences for storage (JSON string), lazy seed

`FeatureFlags` Same prefs Add File `app_pace_overrides`（`{"pkg":"HUMAN",...}` JSON. When first read (value empty) `GuideCatalog.carefulApps()`(New query) Write and return, and then run without checking on knowledge. Lists are expected <20 (a) The right to work;prefs Enough; no. AppAccessStore File storage. classifications Structure, not here. Write operation `commit()`(with FeatureFlags The current wording is consistent.

### D5: core wiring remains compatible with default behavior

`TaskTools`/`PhoneCapability` It's... per-app pace Parameter Default still from App Knowledge analysis (KD)`AppTempo.of(skills?.appPace(pkg))`、capped The blogger says:core Single measure/CLI The default path remains unchanged;`TaskRun` Visible input results are derived by application.`AppDwell.pace` Parameter Type `(String) -> PlacePace` For `(String?) -> AppTempo`（FAST It's in the engine. No longer need to be independent. off lambda）。

### D6: UI——Set subpage + add dialog box

`SettingsPage` plus `AppPace`, enters a new entry from the `DuringWorkScreen` operating rhythm group. The subpage returns the form of AppAccessScreen: Overwrite item ListRow (label+ slot, click on a fast / standard / like / delete a four selection), "Add" to UltronProDialog (launchableApps+ search, excluding already overwhelmed items. New string completes all 11 language directories.

## Risks / Trade-offs

- [App Knowledge Adding carefulK2KT to the Future without auto-entry of an existing user list] → issue Author expressly accepts ( "no more exceptions that the user cannot overwrite"); the new user will still be on the seed latest list.
- [prefs JSON handwritten / damage resolution failed] → The resolution failed to be processed emptyly (the next reading will be retick seed), without crashing.
- → Synchronize AppPacingTest/AppDwellTest with the generic (tempo/capped), core Full Volume Test Level.
- [M3 RadioRow adb cannot be clicked on some ROMs (a known pitfall of AGENTS)] → Real machine verification is based on direct writing prefs + task behavior evidence, supplemented by UI screenshots.

## Migration Plan

No stock data migration: prefs is the first seed without keys. Rolling back = Unsubmitting, the more keys in prefs are unread and no side effects.

## Open Questions

No - issue has given acceptable simplification scope and this design covers its full claims (three tranches, removable, built-in preset).
