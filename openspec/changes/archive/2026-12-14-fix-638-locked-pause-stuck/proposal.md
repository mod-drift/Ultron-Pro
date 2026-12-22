# Proposal: Lock screen pause is no longer stuck - polling self-healing when broadcast is lost (#638)

## Why

#638: The mission stopped after "when you unlock your cell phone", the user lights up, unlocks, uses the cell phone regularly, suspends the banner 1 for hours, and then the cell phone is closed
The promise "continues automatically after unlocking" is not valid, nor does the interface "continue" and can only stop re-issuing
The `DeviceStateWatcher.LockState` 's Quest Guard used the last snapshot to read it again
The screen is closed and the snapshot stops at interactive=false, and the code note expressly says "Don't read when the screen is out, wait for SCREEN_ON"
Reverting to be fully charged on two radios, SCREEN_ON 1KT 2KT; ROM (HyperOS 5KT 6KT 7KT, etc.) missing either article, and the other two articles were not released
`locked` is permanently stuck in true, and no event is triggered to reread. The instant misreported by ROM
The same thing will get stuck in the present situation because there is no correction.

## What Changes

- `LockState`, the Quest Guard, has changed from "light screen and lock to read" to "lock to read" (which is also one of the locks):
  If last read locked, reread the system state continuously at 500 ms, read the unlock immediately;
- When someone starts subscribing to this status, immediately reread it (not waiting for the first 500ms), and the old status will heal itself immediately;
- The agreement to update the `LockStateTest`: "Do not read when off, wait for SCREEN_ON" is cancelled
  The new return example "The broadcast is lost (no SCREEN_ON /2KT), and the flash screen + unlocking continues automatically".

No change: suspended declarative semantic (still `! interactive || deviceLocked ' , suspension of the file, unmanned unlocking path,
Other pauses (smoking away / assistant to disconnect / users on page).

## Capabilities

### New Capabilities
- `device-lock-pause-recovery`: After the task is paused due to screen shutdown/lock screen, how to detect recovery and automatically continue (without relying on broadcasting).

### Modified Capabilities

(N-This change does not alter any other requirements for the specifications already in place

## Impact

- Code: `app/src/main/java/com/wangzan101/ultronpro/task/DeviceStateWatcher.kt` (only `LockState` polling with comments).
- Test: `app/src/test/java/com/wangzan101/ultronpro/task/LockStateTest.kt` (changed 1 use case, added 2 new ones).
- Cost: two more system queries every 500ms when the screen is off and someone is waiting (isInteractive local cache, isDeviceLocked one binder call),
  The only time that this is possible is when the "mission is suspended and the lock is unlocked" and it is acceptable.
- Risk: Pause a maximum of one round of inquiry (T0.5s) without functional effect under the real lock screen; if ROM `isDeviceLocked`
  Returning to true on unlocked (rather than instantaneous) is not resolved and requires separate arbitration by the maintainer — as is explained in PR.
