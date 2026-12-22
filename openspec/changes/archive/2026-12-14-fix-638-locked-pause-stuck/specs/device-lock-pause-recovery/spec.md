# device-lock-pause-recovery capability specifications (new)

## ADDED Requirements

### Requirement: The recovery of lock screen pause does not rely on broadcast must be reached
The mission was suspended after the "Wait for your unlocking your cell phone" screen was shut down and the decision was returned to be driven by the active read-back system status:
As long as there is a task to wait for this state and the last read is still "locked" (both out or locked), read again on a continuous basis according to the established round of interviews;
Radio (SCREEN_ON / USER_PRESENT) is only intended to serve as an acceleration signal for immediate readouts and is not allowed to be the only way to recover.

#### Scenario: Even if all broadcasts are lost, they can still continue automatically.
- **WHEN** The task is suspended and waiting for unlocking. The system will not deliver any SCREEN_ON / USER_PRESENT broadcasts from now on. The user will turn on the screen and unlock the phone.
- **THEN**T during the next round of questions read "Lightscreen unlocked", suspend automatic release, continue the task without any user point button

#### Scenario: Polling does not stop when the screen is off
- **WHEN** The last read was off screen (interactive=false)
- **THEN** Polling is still ongoing (otherwise there will be no events to trigger rereading after the screen is turned on)

#### Scenario: Do not read the system when no one is waiting
- **WHEN** No subscribers are waiting for this lock screen status
- **THEN** Do not initiate periodic system reads

### Requirement: Calibrate old state when subscription starts
When the new subscriber starts waiting for the lock-up state, the system should be read again immediately, so that the old stop value is calibrated at the start of the waiting period
The first round of consultations is not waiting for the first round.

#### Scenario: Subscribe and heal yourself
- The expired "lock" in the **WHEN** state is actually unlocked and the subscriber is waiting
- **THEN** Read again as soon as the subscription starts, the status becomes unlocked, and the waiter is released immediately

### Requirement: Recovery judgment is still based on the system’s true value.
(a) Restore the real value (light screen and device unlocked) read only and not be released because the broadcast arrives, the unlocking process claims to have been successful;
The real screen period (e.g., unlocking a broadcast earlier than the window that is dropped from the lock interface) cannot be released earlier.

#### Scenario: Unlock broadcast comes first, device is still locked
- **WHEN** Reread to bright screen but `isDeviceLocked` is still true
- **THEN** remains paused until reading that the device is actually unlocked
