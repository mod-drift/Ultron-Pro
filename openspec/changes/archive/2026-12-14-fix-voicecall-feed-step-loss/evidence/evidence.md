# fix-voicecall-feed-step-loss Forensic Timeline

Date: 2026-11-23. Equipment not connected (USB not plugged in), this round is certified as JVM single-scale, no real machine to move.

## Positioning (code review)

- The following is a list of the following:
- `VoiceCallFeed.onTask` (changed to lines 44–70): only add `lines.lastOrNull()` when `lines != taskBaseline`
  Adds one step. When multiple rows of new status accumulate between the two turns, all but the last line is lost.
- Trigger mechanism: `VoiceCallRoute.lines` is StateFlow; `VoiceCallController:312` is used
  `combine(route.busy, route.lines)` collects in `Dispatchers.Default`. `callScope`. StateFlow
  The collection of the unmatched collectors is competing with the pool for the collection of the audio / protocol / during the conversation
  `combine` collects a scheduler that missed a `_lines` update in the re-routing window, and `onTask` carries multiple lines back at a time.
- The contract is based on the `VoiceCallFeed` type document "Doing Business: ... every new line of status after it has taken place."

## Red and green comparison (JVM single test, :app:testDebugUnitTest --tests VoiceCallFeedTest)

The new test starts with the ** running on the ** (`git stash` drop VoiceCallFeed.kt repair):

```
VoiceCallFeedTest > front eviction in the rolling window keeps the diff on new lines FAILED
VoiceCallFeedTest > steps are not lost when several status lines land in one update FAILED
8 tests completed, 2 failed
```

Full run after restoration:

```
BUILD SUCCESSFUL in 6m 15s
```

test-results XML confirms that all 8 examples (including new 3):
partial user speech…/ a repeated update with no new lines adds no step / the feed keeps only
the latest items / blank text is ignored / a task card collects new status lines… / front
eviction in the rolling window… / steps are not lost when several status lines land in one
update / assistant draft grows in one bubble…

## Full verification

- `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` → BUILD SUCCESSFUL（6m 5s）。
- `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL (1m 30s, product 153,099,186 bytes).
- relayTest (Go) and i18n/python checks are not run locally and are handed over to PR CI; this change does not touch the string and protocol layers.
  It is not expected to be relevant.

## Not done

- Real phone call walkthrough (without equipment). Step card rendering `steps.forEachIndexed` has no dependence on step-by-step animation and UI behavior
  The change is "a simultaneous change when a multiple turn-back takes place" and there is no interaction.

## 2026-11-25 rebase transplant (after upstream reconstruction)

### Event

- PR #822 based on a40f6a98; upstream 2026-11-24 bbf2872d/17a30645/19c8ff89 Refactor VoiceCallFeed to
  `onTasks(List<DeskTaskView>)` model, PR to dirty (same question for kkkaqi #833 is also dirty).
- Rebase to origin/main (6d364993), VoiceCallFeed.kt conflict: old API `onTask(busy, lines)` no longer exists.

### Residual defect characterization (code review)

- New model `steps(view) = (view.recent + listOfNotNull(view.line)).distinct()`: multiple rows in a single snapshot are now available
  All received; however, the `recent` window only has 3 (`DESK_RECENT_LINES`), task output between `desk.active` collections
  When the 3 is different, the line that rolls out of the window does not appear in any of the collected snapshots and is permanently lost on the card.
- `DeskTaskView.steps` full history (≤60 steps) is maintained item by item by `FrontDesk.updateView` and carried with each snapshot.
  But VoiceCallFeed is not used.

### Fix

- `steps(view)` changed to `(view.steps.map { it.text } + view.recent + listOfNotNull(view.line)).distinct()`;
  Delete the old model `newSince` differential; openspec planr (proposal/design/tasks/spec) is synchronized with the new scheme.

### Verify

- `./gradlew :app:testDebugUnitTest --tests '*VoiceCallFeedTest*'` → BUILD SUCCESSFUL (9 use cases are all green,
  Add new 3 items with transplants: `a step that scrolled out of the recent window is still kept from the full history`,
  `a task first seen mid-run seeds its card with the steps it already has`、
  `a repeated update with no new lines adds no step`）。
- Full `:core:test :core:cliTest :app:testDebugUnitTest`: 3 failed - `StringResourcesTest.otherLanguagesMatchEnglish`
  (values-ja missing key), `VolcRealtimeAgentToolsTest.aNoticeEndsSpokenOnlyWhenItsResponseFinishes`,
  `DocsConsistencyTest.docsMentionOnlyThingsThatExist` (architecture.md refers to the non-existent NeedStatusCard).
  The three failed in the clean origin/main (6d364993) workspace, and the upper main itself check-runs is
  app/cli/core 3 failure - both main are red and not related to this branch (subsection diff only VoiceCallFeed,
  It is tested with a openspec document.
- `:core:cliTest` Rerun alone → BUILD SUCCESSFUL.

### Real machine

- Not yet done (this round is a conflict resolution transplant, and the semantics of the changes are the same as those in the first round: there are extra completed step lines on the card, and the rendering path remains unchanged).
