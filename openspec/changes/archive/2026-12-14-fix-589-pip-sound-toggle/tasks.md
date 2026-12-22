## 1. Mute account (AppMuter)

- [x] 1.1 `AppMuter` added `muteAgain(packageName, user): Boolean` (directly `audio.mute`, move the key from `unmuted` back to `muted`, clear `early`; fail to `unmuted` and retry), and change the `unmuted` collection to `StateFlow<Set<String>>` exposed (updated when `unmute`/`muteAgain` is used)
- [x] 1.2 `AppMuterTest` Supplement: return to automanagement after recovery, return to `restoreAll` accounts after quieting, retry for siphoning failed, `userUnmuted` flow updates with operation

## 2. Task and takeover routing (TaskRun/Takeover)

- [x] 2.1 `TakeoverPort` adds `muteAgain(packageName)` (the anonymous implementation of TaskRun directly calls `p.audio.muteAgain`), `Takeover` adds symmetric `muteBack(): Boolean`
- [x] 1KT `TaskRun.unmute()` to `togglePipSound()`: Target key ∈ `unmuted` → go "Silent" (take over through `Takeover.muteBack()`, otherwise `p.audio.muteAgain`), otherwise maintain the existing recovery path
- [x] 2.3 `TaskRun` exposes `pipSoundOn: StateFlow<Boolean>` (`combine` target App flow and `userUnmuted` flow; when taking over, the taken over package shall prevail), TaskService is provided externally according to the displayed task

## 3. Small window UI and copywriting

- [x] 3.1 `AgentPip` Sound button status:`soundOn: Boolean` argument, icon when restored/The case is silent.`pip_mute`) Click on the tone `onToggleSound`；ChatViewModel/ChatScreen/MainActivity Press `frames`/`pipInput` Same section connect
- [x] 3.2 Added `pip_mute` copywriting and synchronized 8 language directories (values, zh, b+zh+Hant, ko, fa, in, ar, pt)

## 4. Verification

- [x] 4.1 `./gradlew :app:testDebugUnitTest` (AppMuter new use case and existing full green) + `:app:assembleDebug` build
- [x] 4.2 Real machine verification: The task automatically mutes → the small window restores the sound → press mute again (appops/dumpsys evidence collection) → final restoration; screenshots and timeline are saved `openspec/changes/fix-589-pip-sound-toggle/evidence/`
