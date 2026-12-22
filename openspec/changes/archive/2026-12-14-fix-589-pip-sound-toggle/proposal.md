## Why

The top left corner of the window (AgentPip) is the "one-time recovery": after the task automatically silent, the user clicks the current App voice, but then it does not have any reverse effect — the sound is ringing and can only stop after the task has been closed (issue #589,#588 repeats the message). Since `AppMuter.unmute()` puts the key in the `unmuted` collection, there is no "silent" entry on the whole chain.

## What Changes

- `AppMuter` adds symmetric user operation `muteAgain(packageName, user)`: when the user explicitly presses it, it is muted directly through `AudioMute.mute` (without going through the `wanted`/home screen visibility determination of automatic muting), and the key is moved back from `unmuted` to `muted`; at the same time, the `unmuted` collection is exposed with `StateFlow` for the button to display the true state.
- `TaskRun` expands the float `unmute()` to a switch to be changed by current status: Target App has been taken "silent" when the user has restored the sound, otherwise the existing "restoration sound" is maintained; the takeover path is taken in the direction of the `TakeoverPort` by `setSound(pkg, false)`. Add a new small window voice state to the external `StateFlow` (target App + unmuted record synthesis).
- `AgentPip` sound button to switch icons and files with the actual state (`Restore sound` / `Mute`) click to switch; maintain status when no status information indicates " sound restored".
- Added `pip_mute` copywriting, which will be synchronized to 8 language directories along with the existing `pip_unmute`.
- Single test: `AppMuterTest` complements the semantics of `muteAgain` (directly mute, return to automatic management, end with restoreAll and still restore, and do not lose records in case of failure).

Unchanged: Rules for the determination of automatic silent sound (`wanted`, main screen visible, untamed package); "K1KT silent" switch in settings; end-of-service return of `restoreAll`; and logic of the route to take over two paths of the KK3KT virtual screen.

## Capabilities

### New Capabilities
- `pip-sound-toggle`: The two-way switching behavior of the small window sound button - the button action and display status are based on the real records of the task mute ledger.

### Modified Capabilities

(N-`AppMuter` has no change in automatic silent needs, but only a user-inverse action

## Impact

- `app/src/main/java/com/wangzan101/ultronpro/task/AppMuter.kt`: Added `muteAgain` and `userUnmuted` StateFlow.
- `app/src/main/java/com/wangzan101/ultronpro/task/TaskRun.kt`: `unmute()` is changed to a toggle switch and a new small window sound status stream is added.
- `app/src/main/java/com/wangzan101/ultronpro/takeover/Takeover.kt` / `TakeoverPort`: Takeover path replenishment direction.
- `app/src/main/java/com/wangzan101/ultronpro/ui/`: `ChatViewModel` (action and status), `ChatScreen`/`MainActivity` (wiring), `AgentPip.kt` (button state).
- `app/src/main/res/values*/strings_chat.xml`: added `pip_mute`.
- `app/src/test/java/com/wangzan101/ultronpro/task/AppMuterTest.kt`: Added use case.
- Risk: Reverse mute is still mute by package (another instance of the same package on the home screen will be muted at the same time) - the same mechanism as the existing automatic mute, and the ending is unified and restored; explicit user intention takes precedence, symmetrical with `unmute`.
