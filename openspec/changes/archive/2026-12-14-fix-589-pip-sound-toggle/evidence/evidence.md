# #589 Real device verification timeline (Huawei Mate X2, HarmonyOS 4.2, API 31)

## Environment

- Build branch `fix/589-pip-sound-toggle` @ 143e6576 (22 files +171/−25, including all fixes), and install the debug package on the real machine.
- Tasks are submitted via USB connection channel `POST /api/v1/tasks`: **Open Huawei Music to play daily recommended songs, keep playing without stopping** (run `28846183-…`).
- The sound switch is triggered by debug-only temporary broadcast `TaskRun.togglePipSound()` (the same entrance as the pip button; the temporary code has been removed after verification and will not enter the PR).

**Why broadcast instead of clicking buttons**: During the task of operating the app on the virtual screen, the system input focus is held by the virtual screen display (`mFocusedWindow=com.huawei.music`, display 94), `adb shell input tap` is all routed into the virtual screen, and the overlay of the main screen ULTRON-PRO window cannot receive injection; `input` has no `--display` parameter (API 31), `sendevent` is ROM Permission denied. This is an environmental limitation of the device and has nothing to do with the fix itself; the button click link (`AgentPip` → `ChatViewModel.togglePipSound` → `togglePipSoundIn` → `TaskRun.togglePipSound`) is overridden by `ChatViewModelTest`.

## appops timeline (PLAY_AUDIO of com.huawei.music)

| Time | Actions | appops | Conclusions |
| --- | --- | --- | --- |
| T0 | Task Open Wigand for Music (Auto Mute) | `ignore` | Prefix established |
| T1 | Trigger sound switch (1, next, should be restored) | `Default mode: allow` | Restore |
| T2 | Trigger sound switch (2, silent) | `ignore` | ** Inverted Mute |
| T3 | Trigger sound switch (3, re-activated) | `Default mode: allow` | Repeatedly |
| T4 | Cancel the task, close the `restoreAll` | `Default mode: allow` | End of story |

logcat has no `could not restore/mute again` failed log.

Another set of independent missions (`c2d97c75-…` opens the China-Sitting Home page) also validates T0 auto-sutting (`ignore`) and T4 ending (`allow`).

## Single test

- `AppMuterTest` adds 4 new examples: after recovery, it returns to automatic management and is still restored at the end; the home screen is visible but also quiet (explicit intent takes precedence); if it fails to remain in the recovery state, it can be retried; `userUnmuted` stream is updated with the operation.
- `./gradlew :app:testDebugUnitTest :app:assembleDebug` is all green; `:core:test` is all green (core is not touched).

## Screenshot (saved locally, not released with PR)

- `ultronpro-pip2.png`: Small open window in the operation, upper left corner "Recover sound" button (pre-change behaviour: one-time recovery, then invalid).
- `ultronpro-tk2.png`: an automatic preview (the layout has no control button and is used for positioning during validation) while waiting for the takeover.
- `evidence-running.png`: Home screen state during verification.
