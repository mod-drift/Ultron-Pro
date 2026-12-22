## Context

Upstream 2026-11-24 links after re-constructing (bbf2872d/17a30645/19c8ff89):

- `FrontDesk.updateView` (`core/.../frontdesk/FrontDesk.kt`) is maintained one by one according to the task status flow
  `views: StateFlow<List<DeskTaskView>>`: `recent` for each task is the most recent 3 development line
  `steps` is every step of the way
  (`DeskStep(text, atMs)`, maximum `DESK_STEPS_MAX`=60, end of end added).
- `VoiceCallController` in `callScope` `desk.active.collect { feed.onTasks(it) }`——
  StateFlow collector can't keep up with the current combination and drop the middle snapshot.
- `VoiceCallFeed.onTasks`/`withTask` (`VoiceCallFeed.kt`): Card step retrieval
  `steps(view) = (view.recent + listOfNotNull(view.line)).distinct()`, and the Cagney has already taken steps to press
  `!in` to merge. One snapshot multiples is fully collected; however, only 3 entries are available for the `recent` window, with task output between collections
  When more than 3 different lines of progress, the line out of the window is no longer in any of the collected snapshots, permanently missing on the card -
  Although every flashshot of a `steps` field has been with history.

## Goals / Non-Goals

**Goals:**
- Card step immunisation of the collector combination with snapshots: based on the full `steps` of the snapshot, no matter how many times it was lost
  Mid-scenes, the steps on the card are consistent with the front desk books.
- When a task is added to the card for the first time (it is already being done when the call starts, or the first snapshot is collected after the order is dispatched), the card will directly bring the existing
  All progress.
- Retain the existing behavior: multiple lines in a single snapshot of `recent + line` are still stuck; repeated snapshots do not generate steps;
  The `ignored` baseline semantics that have finished the old task and did not reach the card remain unchanged.

**Non-Goals:**
- Do not change the `recent`/`steps` maintenance of `FrontDesk` (the window behavior is the display contract of the front desk, and the card side uses the entire history
  The first is the immunization of the population.
- Do not change the collection wiring of `VoiceCallController`, do not increase the upper limit on the number of step cards, and do not change the rendering style.

## Decisions

1. The ** step source should read "steps First in full, recent + line Bottom"
   `steps(view) = (view.steps.map { it.text } + view.recent + listOfNotNull(view.line)).distinct()`。
   `distinct()` ensures the first appearance order, `steps` itself added in the order in which it occurred, and the order is natural; `recent + line`
   Saves as a background covering `steps` unrecorded form (e. g. `line` in non-moving phase). Downstream `withTask`
   `card.steps + seen.filter { it !in card.steps }` to recombinate logic.
2. ** does not make a difference on the side of the card. The baseline difference of the old ** scheme is designed for "Scratch Window" and after the full history of the snapshot, it is not a good idea to be able to use the window
   The differentials are degraded to a redundant state (and to address baseline failures) and the whole volume is recombined more simply and more strongly.
3. **`DeskTaskView.steps` step caps are accepted. The longest job to lose ** beyond 60 step is the front desk
   The account book itself is a trade-off, and the card is consistent with the account book.

## Risks / Trade-offs

- Full steps will be provided when the card is opened for the first time: extremely long tasks will have full steps at the moment of card opening (the old implementation only provides ≤4 lines). This is
  The direct inference of "No Step" and UI is only two steps up to date, full of no visual burden.
- If the future is reworded upstream (if recapitulated), the `recent + line` is still in the background and behavior is degraded to
  The status quo is not worse.
