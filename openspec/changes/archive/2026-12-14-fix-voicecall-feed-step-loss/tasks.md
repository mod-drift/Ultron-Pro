## 1. Fix the step source of VoiceCallFeed (first round: baseline difference; after 2026-11-24 upstream reconstruction: switch to full steps)

- [x] 1.1 (first round, along with db9877ff) `VoiceCallFeed.onTask` to be completed with "maximum overlap after drop"
  All new lines - upstream 2026-11-24 re-engineered (onTasks/DeskTaskView model) after the API no longer exists.
- [x] 1.2 (port) `VoiceCallFeed.steps(view)` changed to
  `(view.steps.map { it.text } + view.recent + listOfNotNull(view.line)).distinct()`，
  Card steps are based on a history of a snapshot, combined with the collector; `withTask` to merge with `ignored`
  baseline semantics remain unchanged; the `newSince` differential supplement for the old model is deleted.
- [x] 1.3 Updated `VoiceCallFeed` related documentation comments to be consistent with implementation.

## 2. Unit test (VoiceCallFeedTest, migrated to onTasks API with upstream refactoring)

- [x] 2.1 The output exceeds the recent window (3 items) of progress between two collections: the intermediate step of rolling out of the window is still from
  Fast-track steps completion (lost before repair).
- [x] 2.2 When the task is first uploaded, the snapshot has taken progress: the card is directly opened with the full steps (only recent+line before the repair).
- [x] 2.3 Regression: Repeated snapshots do not generate steps; multiple rows in a single snapshot are all collected, and the final rows are also included in the card (upstream has existing use cases
  Continue with the adoption).

## 3. Verification

- [x] 3.1 (first round) `./gradlew :app:testDebugUnitTest --tests '*VoiceCallFeedTest*'` All green.
- [x] 3.2 (first round) local full version `:core:test :core:cliTest :app:testDebugUnitTest` passed.
- [x] 3.3 (Porting round) Rebase to the latest main and then rerun the above test; rebase events and results are appended
  `evidence/evidence.md`。
