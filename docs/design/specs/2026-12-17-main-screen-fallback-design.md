# When there is no virtual screen, downgrade to the main screen for direct control. Design specifications

Date: 2026-12-17
Status: pending (directed B, not implemented yet)

## Intention and Why

Mobile phone operations are now heavily dependent on "ULTRON-PRO's own hidden virtual screen": App opens on the virtual screen, reads the virtual screen window accessible, and enters into the virtual screen. The virtual screen is only available on Android 12 (API 31) and above, and when shell is able to build the screen as a non-root (needs a credible screen capability such as `ADD_TRUSTED_DISPLAY`, `OWN_DISPLAY_GROUP`, etc.)

- The App itself supports at least Android 10 (`minSdk 29`), but **Android 10 / 11 cannot do mobile phone tasks at all** - `connectPhone` directly throws `TOO_OLD`.
- Even if the UserService is uid 0 in Android 12+, **Shizuku root mode**, the virtual screen cannot be built.

This feature removes the premise that mobile phones must be operated with a virtual screen: the virtual screen is downgraded to "work on, dry off without the main screen" so that the devices can also run mobile phones.

## Target

- F1 (programme B): Any "fault of building a virtual screen" of ** automatically downs to the main screen to manipulate **, rather than to typify. The trigger scenario includes but is not limited to: 1 SDK < 31; 2 `ShellService.createDisplay` twice (trusted / not trusted) returns -1; 3 root-Shizuku does not have a screen.
- Under main screen mode, the target App is opened on the ** main screen (default screen `Display.DEFAULT_DISPLAY`) **, which reads the main screen without barrier, enters it into the main screen and runs the task like the traditional "automated dot screen " .
- The behavior of devices with virtual screens remains unchanged (continue to hide the virtual screens) and will not return.

## non-target

- The two switches are not "kkökt flashscreen unlocked" when removing the screen from this version (that is another thing, see the session analysis).
- The "hidden, uninterrupted, unbridled" experience of not changing the virtual screen model -- that's the main push path.
- The main screen mode is also "single-screen": the main screen is being put out and the system is being thrown out of the system when it closes the / lock. The boundary of this road is the bright screen + unlock.
- The "same device is a good and bad time screen" dynamical transition is not performed; the downgrade is determined at the moment of the / screen.

## Anti-target

- The interface that users are using is not taken over silently in the main screen mode: the downgrade path either clearly informs the user or follows the existing syntax "Remove / to take over"
- Do not apply the virtual screen related features (PIP preview, frame echo, mute/lockback guard that hides the virtual screen) to the main screen as they are - these semantics do not hold on the main screen and must be defined separately.
- Don’t let the home screen mode scare users’ visibility: Before you start running, be aware that this is a mode that “takes up your screen”.

## Constraints

- General AOSP, no brand exceptions; maintain the existing style of hidden API detection based on capabilities and failure degradation.
- The barrier-free reading screen and input injection are already "Pressed" displayId Parameters.(See?),Try to reuse it instead of creating another set.
- The new strings need to cover the existing 11 languages (or at least zh + en, and the rest will be handed over to the translation pipeline).

## Design

### Key Touchpoints of Current Situation

- `Prerequisites.kt:73` `MIN_SDK = 31`; `Prerequisites.kt:95` below this reports `SystemTooOld`.
- `RunPhoneStage.kt:131` `if (SDK_INT < MIN_SDK) throw PhoneUnavailable(TOO_OLD)` - This is the version gate.
- `RunPhoneStage.kt:158-169` `LazyAgentDisplay` lazily builds the virtual screen; if the creation fails, try again or wait for `otherRunHasDisplay` to display the screen.
- `ShellService.kt:97-114` `createDisplay`: First set `trusted = true`, if failed, remove the trusted flag and try again `trusted = false`, return -1 if failed.
- `ShellDisplayOps.kt:16` `createVirtualDisplay`; `ShellDisplayOps.kt:47` Note "Only to a virtual screen built by itself, and without disturbing the user by mislabelling the screen (e.g. the main screen)" - The main screen launch is currently deliberately blocked by **.
- `BuiltinShellManager.kt:234` root-Shizuku (uid 0) cannot build a virtual screen; `:416` `MIN_SDK = S`.
- `AndroidScreen.kt:64-72` reads the "Agent virtual screen" accessibility window, and operates on this screen.
- `ShellInputOps.kt` `injectTo(event, displayId, targetUid)` - The input is parameterized by screen number.
- `ScreenInspect.kt:126` "Android 11 has a `getWindowsOnAllDisplays`, and earlier only the default screen" -- Read the main screen window in plain `getWindows()` version available.

### Two roads

1. **Virtual Screen Path(Status)**:`AgentDisplay` / `LazyAgentDisplay` Screen → `AndroidScreen` Objective = Virtual Screen `displayId` → Start App - Yeah. `ActivityOptions.setLaunchDisplayId(Virtual Screen)` → Read Screen/The injections point to the virtual screen.
2. ** main screen path (new) **: No virtual screen → `AndroidScreen` target = `Display.DEFAULT_DISPLAY` → Start App without `setLaunchDisplayId` (down to the main screen) Read screen with `getWindows()`, injecting a finger to the default screen.

### Renovation sketch (to be refined during implementation)

- ** decision point **: The `SDK < MIN_SDK` gate in `connectPhone` and the `LazyAgentDisplay` screen failure (return -1) are integrated into a "screen target" decision: take a virtual screen or the main screen. root-Shizuku goes the same decision (the screen is a failure).
- **Screen target abstraction**: Introduce a `screenTarget: Int` (virtual screen id or `Display.DEFAULT_DISPLAY`) to `AndroidScreen` / startup / injection, replacing the place where the virtual screen id is now hard-bound. `LazyAgentDisplay` is only built in virtual screen mode.
- ** side of the start-up **: `ShellDisplayOps` now rejects the start of the main screen, which is to be released (allowing `startActivityAsUser` to leave `setLaunchDisplayId`, or to use a visible `setLaunchDisplayId(0)`) while keeping the check "User is using this App on the main screen without interruption".
- **Screen reading side**: The main screen mode uses the default screen window; when `getWindowsOnAllDisplays` is unavailable, return to `getWindows()`.
- **-specific hyphenation **: The existing / "to be moved to the main screen to take over / PIP / frame preview / silent and lock guard" assumes that the tasks are on the virtual screen. These are either closed under the main screen mode or redefined on the "tasks are originally on the main screen" — for example, "show" is decided not to be set (the target is on the main screen), and "silence" is intended to avoid silence of the voices that the users are hearing.
- ** light screen / unlocked the premise of **: Before the main screen mode goes into every moveable screen, make sure that the main screen is lit and unlocked (or otherwise injected into the lock). This allows the `TaskGate` lock door to be re-used + the object understands the chain path, i.e. the main screen mode naturally returns to the old path of "light screen and unlock".

## Verify

- JVM:`:core:test :app:testDebugUnitTest` is all green; new judgment/screen target related unit tests (SDK judgment, screen creation failure downgrade, root downgrade, startup/screen reading target selection).
- Real machine (requires user presence): ① Android 11 or 10 device runs a mobile task end-to-end (open App → Operation → Finish), with the screen turned on throughout the process; ② Android 12+ root-Shizuku device is downgraded to the home screen; ③ A device with a virtual screen is returned to verify that the virtual screen is used, and the behavior remains unchanged. The real machine results backfill this document.

## Risks and Mitigations

| Risk | Mitigation |
|---|---|
| Main screen mode takes over the user screen and causes shock | Before the downgrade mode starts running, you will be prompted to "take over your screen" and take over without saying anything |
| Mainscreen mode conflicts with the semantic word "singlescreen work" | Clear borders: main screen mode must be bright + unlocked without pressing for a servo screen; virtual screen path supports a sift screen |
| Large, retrofitable virtual screen path | Use the "screen target" abstract closing, virtual screen id and `Display.DEFAULT_DISPLAY`, and choose one; take the logic when virtual screen is available and start without touching the main screen |
| The semantics like "to be moved to the main screen, / takes over the /2KT / frame" are not set on the main screen | Define or close separately; not hidden / echoes that are specific to the main screen mode to recoup virtual screens |
| Old Android (10/11) read screen / injection capacity difference | Read screen back to `getWindows()`, injected into the following ShizukuK2KT (Android 5+ simply); detectable by capacity on a case-by-case basis |
