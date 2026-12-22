# Task: LockState polling self-healing (#638)

## 1. Implementation

- [x] 1.1 `DeviceStateWatcher.kt`: `LockState` polling guard changed from `last.interactive && last.locked` to `last.locked`;
      Subscriptions to start (watched change true) KK2KT is then re-engineered in the Query Cycle
- [x] 1.2 rewrite an comment from `LockState`T3KT `Reading`: Delete "Do not read on shut down, wait for SCREEN_ON" to be used to read the text of the article, and then write it down
      #638 (in line with #590/#627)

## 2. Test

- [x] 2.1 Improvement of `LockStateTest.unlockSeenWithoutAnotherBroadcast`: also read when the screen is off;
      The claim is "The radio has been out of the air and the radio has been out of the air and the two-step locks have been lifted."
- [x] 2.2 added `LockStateTest.screenOnAndUnlockSeenWithoutAnyBroadcast`:
      Start from lockout, refresh() at once, two ticks in gate go (#638 Minimum recurrence)
- [x] 2.3 Add `LockStateTest.staleLockedHealsOnSubscribe`: Reread at start of subscription, "locked" on-site correction
- [x] 2.4 Review existing use cases without regression: `unlockSeenWhenKeyguardClearsBeforeDevice`, `noReadsWithoutSubscribers`

## 3. Verification and Delivery

- [x] 3.1 Local full unit test: `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` All green
- [x] 3.2 Build debug Packing Real: Back to the check-up lock is still normal (screw screens in the mission and sign "when you unlock your cell phone")
      - I'm gonna take a forensics shot at evidence/
- [x] 3.3 Evidence/ (timeline + screenshot), indicating that the automatic recovery of unlocking is covered by a single test
      (inline PIN lock, adb cannot be unsolved; as written in PR)
- [ ] 3.4 Submission, Push fork, Build PR Link #638, text with root causes, modification, test results and limitation statement
