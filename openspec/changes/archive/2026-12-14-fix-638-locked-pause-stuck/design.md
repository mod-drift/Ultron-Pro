# Design: LockState polling self-healing (#638)

## Context

`DeviceStateWatcher` provides a `StateFlow<Boolean>` for the main screen "not working" (screw or lock):
The radio broadcast (SCREEN_OFF 1KT 2KT 3KT USER_PRESENT) was rereaded once;
Read again every 500 ms round of queries when subscriptions are made and snapshots are "lightscreened and locked" (for #590/#627: unlocked)
USER_PRESENT is back before the lock-up interface, and then there is no radio, and only a round of questions can be answered. `TaskGate` before changing the tool on the screen
Check it, and then lock it and stop it and "when you unlock your cell phone", and hang it on `locked.first { !it }` and so on.

#638 Exposed gap: snapshot is `interactive=false` after turning off the screen, polling guard `last.interactive && last.locked`
Constant false- The call stopped. The recovery was all we could do. SCREEN_ON / USER_PRESENT。HyperOS / Android 17 On the radio.
`locked` Permanent Card true at the time of the leak; the instant misreporting on ROM has likewise not been corrected.

## Goals / Non-Goals

**Goals:**
- When all broadcasts are lost (less than one SCREEN_ON / USER_PRESENT), the task can still automatically continue within about one polling cycle after turning on the screen + unlocking;
- Transient `isDeviceLocked` false positive no longer causes a permanent pause (recovered the next time the unlock is read);
- The pause judgment semantics and pause/resume copywriting will not be changed, and other gate reasons will not be touched.

**Non-Goals:**
- ROM lies (required for another level of arbitration, left to maintainer) that do not resolve the "`isDeviceLocked` continued to return to true when it has been unlocked;
- Do not suspend the LOCKED button to manual "continue" (requires unnecessary after a rotation of self-sustained; and relates to the gate syntax);
- No adjustment of polling cycle, no screen off and frequency reduction (500ms × one binder read, only occurs during pause, not worth complicating).

## Decisions

1. The ** guard changed to **:`if (last.locked) refresh()`. The offscreen is also locked, but the only way to get to the point is to get to the point where the `!interactive` is locked
   So the Query Run during the Turnout -- that's what self-healing is: after missing SCREEN_ON, the first person to read `interactive=true`,
   The question is, "You can read the photo again." It's not a bad thing to read under the real screen; it's a constant pattern of immediate recovery.
2. ** subscriptions begin to read **:`collectLatest { watched -> if (watched) refresh(); while … }` immediately.
   The maximum waiting period on gate is 500 ms before it is too wasteful to be self-healing; subscriptions are read immediately, the old state is calibrated on the spot.
   (Unsubscribed, not read at all, `noReadsWithoutSubscribers` maintained
3. ** notes rewritten **: delete the old agreement "on shut-out, and wait for SCREEN_ON" and replace it with "on lock and read, broadcast is only a speed signal."
   Write #638 in the comment, which is consistent with the existing annotated style of #590/#627.
4. ** tests write ** for behavior, and do not know how to do it:
   - The ‘`unlockSeenWithoutAnotherBroadcast`’ is also read during the blackout (delete the “no-read when off” claim) and the ‘`unlockSeenWithoutAnotherBroadcast`’ is used to read the ‘Turn off’
     The radio is being sold in full by a round-the-clock interview to see the bright screen + unlocked;
   - Added `screenOnAndUnlockSeenWithoutAnyBroadcast`: starting from the screen off lock, only changing the system status,
     One `refresh()` unmodified, two ticks, and the minimum recurrence of gate —#638;
   - Added `staleStateHealsOnSubscribe`: reread when the subscription starts, and the stuck old value will be corrected immediately.

## Risks / Trade-offs

- **Duration during descretion binder Read it.**: per 500ms Once. `isDeviceLocked`Just "someone's waiting for this."
  (= task pauses occur while waiting to unlock); the cost of a one-hour loss of a matching card is negligible.
- **When the screen is truly locked, the pause remains unchanged and resumes earlier**: The behavior only changes for the better to the outside world; if the system still reports that it is locked for a short time after turning on the screen
  USER_PRESENT (windows that were locked down)
  (`unlockSeenWhenKeyguardClearsBeforeDevice` continues to be covered by example).
- ** snapshot with **: `last` is `@Volatile`, and the reading and rewriting of the subscriber circuit to / is still "finally written win" and is still a "last-written win" for the TVKT
  Consistent with the current status; all writing paths read system values and no source of dead values.
