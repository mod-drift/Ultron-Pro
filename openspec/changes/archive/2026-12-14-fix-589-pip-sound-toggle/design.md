## Context

Existing link to small window sound: task auto-silent sound (`AppMuter`appops Press "pack"+User "Silent, original mode into a sustainable account"→ The user-pointed window "Reactivate Sound" (see below).`ChatViewModel.unmutePip` → `ChatActions.unmuteIn` → `TaskRun.unmute()` → `restorePipSound()` Routes)→ Take over and go. `Takeover.unmute()` → `TakeoverPort.unmute` → `AppMuter.unmute()`;or virtual screen targets are taken App → `AppMuter.unmute()`. The latter puts the key in `unmuted` Gathering (it is no longer automatically static for this mission) and the entire link is not reversed.`AudioMute.mute()` It is a secure re-entry: the key is not recorded in the desk account, closing the current (restated) pattern. `restoreAll` It's gonna work out.

## Goals / Non-Goals

**Goals:**
- The small window sound button can be turned on or off: pressing it again after restoring the sound can silence the target app again, and the icon/text switches with the real state.
- The virtual screen path behaves the same as the takeover path.
- Reverse mute follows the existing ledger mechanism, and the sound is still restored at the end of the task (the recovery logic of being killed mid-process is also covered).

**Non-Goals:**
- The video shows the video of the video, which is being used by the media, and the video is being used to create a video that shows the video and the video.
- No fine control by media stream/volume, still mute by package (same mechanism as the current situation).
- No changes to core `TaskState`/main loop semantics.

## Decisions

1. ** states source `AppMuter` `unmuted` collections that expose ** with `StateFlow<Set<String>>` - it's a real account of "User explicitly restored sound" and the button status is turned to continue the principle of "no false switch not related to real audio". Option "Check the actual appops mode when rendering" is not: different shell calls, cannot respond to refreshing, and target App is frequently switched.

2. **`AppMuter.muteAgain()` Directly. `audio.mute(key)`I'm not leaving. `wanted()`/Main Screen Visibility Determination**— with `unmute()` Direct `audio.restore(key)` Symmetric: all user-specific intent, with priority over inspiration. `unmuted` Move back `muted`(Returns to automanagement) `unmuted`(buttons keep silent) Try again, finish `restoreAll` ♪ Under the troupe ♪ `unmute()` The failure symmetrical.

3. **`TaskRun.unmute()` to switch switch `togglePipSound()`**: The current target key ∈ `unmuted` →`unmuted` ∈ 。 。`unmuted` 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。 。

4. **Status line continued. `frames`/`pipInput` ♪ By the way ♪ StateFlow Mode**：`TaskRun` Internal `combine(Objective App Stream, userUnmuted Stream)` Got it. `pipSoundOn: StateFlow<Boolean>`♪ And by the way ♪ TaskService The public (following the tasks in the display)ChatScreen By Parameters,`AgentPip` Here. `soundOn: Boolean` - No, no, no, no. `PipUi`/`TaskState`- That'll do. appops The silent concept leaks into the core publishing state.

5. ** does not record the **: Auto-quiet closed, target never passed silent, key ∉ `unmuted`, button shows the same status quo; press `unmuted` (status quo), and then reverse. Do not separate "never quiet" forms and avoid introducing a second switch.

## Risks / Trade-offs

- [To mute again, press the package to mute, and the part of the package that is visible on the home screen will be muted] → The same mechanism as the existing automatic mute; it only occurs when the user explicitly presses it, and the end/resume is completely restored, and the risk window is only during the task.
- [`unmuted` only in the `AppMuter` memory, lost after the process is restarted, the button returns to "Recover the sound"] → The restarting task also re-establishs the silence in the process, consistent with the current status; does not last (as is now `unmuted`)
- [Target App fast switch short delay] → `combine` two response streams, toggle and recalculate; no additional tremor resistance.
- [Silent again during the takeover will affect the main screen App sound in the user's hands] → This is what the user would have to press the button; the text is made clear by the words "quiet."

## Migration Plan

Pure incremental behavior change, no data migration. Roll back and return code; static records in the desk account are restored to normal cleanup without leaving a dirty state.
