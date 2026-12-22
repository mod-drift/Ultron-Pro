# Task: Operation rhythm is covered by application (#574)

## 1. core: The rhythm engine supports three-state and screen-limited separation by application.

- [x] 1.1 Added `AppTempo` (FAST/NORMAL/CAREFUL, `of("careful")` parsing), put `core/cap/phone`; the pace input parameter of `AppPacing.noteAction`/`capReached` was replaced with tempo + capped judgment (FAST does not record stays; only capped screen counting/limiting), keep Off fast path
- [x] 1.2 `AppDwell`’s `pace: (String) -> PlacePace` is replaced by `tempo: (String?) -> AppTempo` + `capped: (String) -> Boolean`; `before` does not wait directly for FAST
- [x] 1.3 `PhoneCapability`/`TaskTools` transparently transmits new parameters, and the default value is still parsed from App knowledge (`AppTempo.of(skills?.appPace(pkg))`, capped same origin)
- [x] 1.4 `OperatingPace` adds tempo typing rhythm assistance (FAST→Instant, CAREFUL→CAREFUL typing); `GuideCatalog` adds `carefulApps()` (built-in list of app package names with pace=careful)
- [x] 1.5 core single measure: FAST range for AppPacing/AppDwell, CAREFUL+capped counter screen, NORMAL unscreened; GuideCatalog.carefulApps returns 8 inner package name; rewriting existing examples affected by signature

## 2. app: covering storage and task wiring

- [x] 2.1 `FeatureFlags` added `appPaceOverrides()` (prefs JSON, when empty, seed `GuideCatalog.carefulApps()`→HUMAN and drop it), `setAppPace(pkg, OperatingPace?)`; if parsing fails, press empty to re-seed
- [x] 2.2 Added pure function analysis `effective(pkg)=overrides[pkg]?:global`, `capped(pkg)=overrides[pkg]==HUMAN`, and full FAST judgment (for single testing and TaskRun sharing)
- [x] 2.3 `TaskRun` three connections: `appPacing` (all members FAST→Off otherwise human(random)), `appPace` (tempo/capped according to parsing), `typing` (press effective); when the evaluation hook is set to a gear, overrides is regarded as empty
- [x] 2.4 app single test: analysis function coverage/global/upper limit/all branches, seed first placement and damage rollback

## 3. UI: Setting entrance and application subpages

- [x] 3.1 `SettingsPage` Add `AppPace` Routes;`DuringWorkScreen` Add "Application Settings" entry line to the operational rhythm group
- [x] 3.2 `AppPaceScreen`: Coverage item list (label+gear), four-selection dialog box (fast/standard/like person/delete), add dialog box (launchableApps+search, exclude covered)
- [x] 3.3 New string completion values and all 11 language directories

## 4. Verification and closing

- [x] 4.1 Local full test: `./gradlew :core:test :core:cliTest :app:testDebugUnitTest`
- [x] 4.2 Real machine verification: Global fast + When an App covers a human, the step interval of the App is obvious/others are fast; tasks under the file change are not accidentally affected by the screen upper limit; evidence/
- [x] 4.3 Submit (Chinese submission information), push fork, create PR association #574, wait for CI to pass
