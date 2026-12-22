# #638 Lock screen pause stuck - verification and evidence collection

## Unit testing (proof of fix)

`./gradlew :core:test :core:cliTest :app:testDebugUnitTest` Full Green (2026-11-16).
`LockStateTest` 5 has been used for all examples of which:

- `screenOnAndUnlockSeenWithoutAnyBroadcast` (new, #638 minimal recurrence): start with screen off and locked,
  SCREEN_ON 1KT USER_PRESENT failed to come, and during the blackout, the question was read in turn (`reads > dark`),
  System state brightened screen + unlocked two ticks. The old code failed at the first step of this example
  (Drop the screenshot interactive=false block the round, reads does not grow).
- `staleLockedHealsOnSubscribe` (new): Reread immediately after the subscription starts, and the missed unlock does not need to wait for the first 500ms.
- `unlockSeenWithoutAnotherBroadcast` (reform): Remove the "no read on shutdown" assertion that USER_PRESENT first arrived
  But the device was locked and the inquiry continued until deviceLocked = false was released.
- `unlockSeenWhenKeyguardClearsBeforeDevice`, `noReadsWithoutSubscribers` (existing, not returned).

##Return of real machine (no proof of return)

Hua Xuan Mate X2（TET-AN50，HarmonyOS 4.2 / API 31This branch debug Pack, real model. glm-5.3-flash，
Job injected by "computer connection" API (run 20261116-090428-bdn5xo):

1. Cellular out of screen when job is created (power button out, not locked in PIN delayed) → About KK1KT after second job KK2KT state `paused`
   – The stop button is not normal (`!interactive` ruling, change untouched).
2. Power button flash screen task API returned to `running` without any intervention;
   `dumpsys window` Focus Window is KK1KT - Do continue to operate the cell phone after the mission resumes
   (events.jsonl has several steps to open settings). ** pauses → Lightscreen automatically continues, links are complete. **
3. The task was then tried repeatedly on the "back to the desktop" step (navigation column failed to find, shell refused), and was a model capability problem
   Not related to this change, the validation was cancelled after the purpose had been achieved (`run-090428-events.jsonl` was left in full).

Limit: The end-to-end link to "lock-to-lock to PIN" cannot be completed on this machine with the PIN lock and the adb cannot be unsolved
(Ben ROM short-term offscreen without trigger PIN key lock, with the actual test of the off-screen / bright screen variant); by
`screenOnAndUnlockSeenWithoutAnyBroadcast` is covered with virtual clock certainty (broadcasting is restored).

Screenshot `01-task-running-after-resume.png`: Restores the running chat interface (status interpretation is based on API/ event stream).

## Process record

- During the verification, a pitfall of the local test environment was discovered and fixed: when changing providers.json to the App for experiments, the application will be running
  rewrite provider-keys.json and discard service key -- ** for providers must be combined with
  provider-keys.json is back-up with / to restore **, otherwise the real model channel is "API Key is invalid".
  (The pit is not related to this PR and is entered in the local AGENTS.md process
