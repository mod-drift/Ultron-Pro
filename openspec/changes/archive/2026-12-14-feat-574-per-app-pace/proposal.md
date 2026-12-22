# Operation rhythm supports setting individually by application (#574)

## Why

The "operational rhythm" is only one set of global (Fast / standard /-like people), while another version of `pace: careful` (8 built in App) knowledge that can not be seen by users and cannot be changed by users. App is fast under global "Fast" and users cannot slow down or slow down a App alone. issue #574 requires that this hidden decision be turned into a visible, editable, revocable application list, not listed in App.

## What Changes

- Adding an application-based operational rhythm overlay: Each App can create a "Fast / standard / like a person" stand alone, with an uncovered App following the global level; effective slot = overwrite?: Global (scrapshot at start of the task, consistent with existing "Pilot effective from next job".
- The KK1KT of the KK1KT that is built into `pace: careful` presets the list to "like people" when it is first initialised, and then runs without checking the KK4KT knowledge (deleting the preset and following the entire world without any exceptions that cannot be covered by the user); the KK5KT of the site knowledge (webpage) determines it to be unchanged.
- Sets the working hours The entry "Appliable Settings" is added at the operational rhythm: The list shows the current slots of App, which can be added (selected from the installed App, with search), re-sendable, removable.
- The core rhythm engine supports the application of three states: fast = the App without stopping, typing, writing without screen; standard / = the current normal /careful stop and type. The screen ceiling (page_limit gate) is only followed by "covering the image" - the global image is no longer hidden from all App (maining the status quo: the ceiling is only for restricted viewers, App).
- Maintain determinism when the evaluation hook sets the operating rhythm: ignore pressing application overrides and execute everything according to the hook gear.

## Capabilities

### New Capabilities

- `per-app-pace`: Analyze operation rhythm according to application - covering storage and initialization, effective gear/upper limit determination, synthesis rules with global gear and evaluation hooks.

### Modified Capabilities

(No existing catalogue of specifications, not applicable

## Impact

- core: The pace input parameter of `AppPacing`/`AppDwell` is changed from `PlacePace` to separated by application three-state + upper limit judgment (`PlacePace` itself does not move, the web page side is not affected); `PhoneCapability`/`TaskTools` adds corresponding transparent transmission parameters; `GuideCatalog` adds careful App list query; `OperatingPace` adds typing rhythm assistance by gear.
- app: Added overlay storage (SharedPreferences), `TaskRun`, three connections changed to parsing by application, new entry in the settings page and sub-page by application, new string ×11 language.
- Behavioural change: App that covers "like people" under "Fast" will slow down (just what issue wants); App knowledge added careful App will not automatically enter the list of existing users (issue explicitly accepts).
