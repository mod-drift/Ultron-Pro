# do_each adoption rate: same-shaped loop reminder + few-shot + guard dead code cleanup

Date: 2026-11-21
Status: Pending approval

## Intention and Why

Cost structure:The money's on the "round." × History length + Watch the screen.",The wheel is the maximum leverage.do_each(Run the same step for each entry in the list,N Wheels in. 1 Wheel)It's the only available catcher of this lever.,But the real chance of adoption. 0/3- The scenery model or the article by article? observe→tap→back。

Ghen analysis (2026-11-21 session, evidence in code):

1. **The halfway call is a dead code.**:`OperationGuards.arrived()` / `cycle()` Since the first public submission(093965fcd)Start zero call,`trail` / `visits` Never write. The only thing that works on a model by article is to suggest that do_each The Script(`guard.same_state`,feedback/tools.md)So it never comes out. Three test combinations.(Like `returningToTheSameScreenWithoutAnythingNewNudgesAtThree`)Alleged trigger,The assertion is that `isEmpty()`。
2. ** decision dynamics are not conducive to the spontaneous adoption of **: the first of the next steps of decision-making is local best; do_each requires a single-time surrender of the identification rule + multistep body + trust used engine; manual use of 1 ~2 in the context of the observe→tap →back.
3. **'s main model decision window narrow **: `ModelRouter` assigns the simple steps of step>1 to the lightweight model, which is less able to construct a valid composite call.

## Target

- When working item by item (open details → action → return) is repeated ≥3 times, the model receives a clear do_each suggestion - mechanism-level delivery, without relying on the model to think of it spontaneously.
- The do_each tool description comes with a realistic calling example to lower the first-time construction threshold.
- same_state / state_cycle dead code is resurrected (rather than deleted), and the test name is restored to be consistent with the assertion.

## non-target

- Do_each engine body (EachRunner / EachCursor / ScrollCursor) will not be changed.
- Do not change the lightweight model routing table (DoEach remains non-main-only - lightweight do_each calls are not blocked).
- No automatic triggering: The suggestion power lies with the model, and the engine does not change the item-by-item operation to do_each for it.
- Not pursuing 100% adoption rate; reminder is nudge, model has the right to continue item by item.

## Anti-target

- Spam reminders: normal dual-screen back and forth (compare two pages) and information flow browsing (observe→scroll) must not be triggered; each task can be reminded once at most.
- Prompt word expansion: Just finished the prompt word slimming, the few-shot increment must be small (target <200 tokens).
- Any App special case: recognition only looks at the verb sequence shape and interface state hash.
- Let’s leave behind tests that “do not live up to their name”.

## Constraints

- Prefix cache: Reminders are only appended as new messages between rounds and do not change any sent messages (same as all notices).
- Universality: oriented to AOSP general behaviors, tested based on capabilities, and no brand special cases are made.
- Modify the category without modifying the case: threeStateLoopIsCaught and other three tests to restore the real semantics together, instead of just changing the assertion to be too green.

## Solution

### A. Same shape loop recognition → do_each suggestion (main fix)

New `EachLoopDetector` (core/agent), Pure status machine, one example per task:

- **Input**: AgentLoop feeds `(verb, ok)` at the end of each round (hangs near the existing `track.after(...)`).
- **Counting Rounds**: One on-screen verb in a round. When do_steps batch, do_each, phone_run, compound tools, off-screen verbs (sandbox/memory/question, etc.) appear: the sequence is reset and the current round is not counted - they are inherently alternatives or interruptions.
- **Identification**: Maintain recent verb sequences and detect repeated motifs of length 2–5:
  - Complete repetition ≥3 times (the last 3×L verbs are in L period, L∈[2,5])
  - motif contains at least one `Back` signature - "Show details, Zoom, Zoom Back"
  - Rounds with `ok=false` interrupt continuous counting
  - This task model has already used do_each, so it will not be triggered.
- **False positive protection**: Repeats without `Back` (observe→scroll to refresh information flow) will never be triggered; dual-screen comparison (A B A B) motifs without Back will also not be triggered.
- **After Trigger**: Once per mission. To generate reminders, AgentLoop appends `ctx.notice(source, text)` to the history at the end of the round (the same delivery mechanism as `TurnPolicy.unconfirmed`, which only adds but does not change).
- ** file **: New feedback key `loop.repeating_items` (prompts/feedback/loop.md): Describe the detected pattern ( "Recently N step is re-opening the tatter"), and suggest that the remaining entries be placed in do_each at one time, with a minimum text hint for item/body (indicating tool description, not repeating full text).
- ** is attached to **: When the injection is proposed, `track.markRecovery()` - Next, force the main model to make this batch decision (responding to the root cause, 3, re-enacting the existing "restoration" term, zero new mechanisms).

### B. few-shot (in tool description)

`prompts/tools/do_each.md`: Replace the existing example of a row with a 4 step real body (to load details like → back) with a "list-by-line" common writing. Add only to this part of the tool description, without capabilities/batch.md, or repeat in two places. The incremental control is within 200 token.

### C. same_state / state_cycle resurrection

Choose to be resurrected instead of deleted:Division of labour between the two corridors -A Look at the verb shape.,Accurately responsible list by scene(Whether the details pages are all also covered by the same structure);C Look at the interface state, Hashi.,I'm in charge of "unlawful repeat visits."(A→B→C→A→D→A "Live")With cyclical circles.

- **`frame()` connection**: new layer hash when the upper layer is different (and frameId is changed):
  - `trail` appends the hash (append only if adjacent ones are different, capped at TRAIL_KEEP=64)
  - hash already in `seenStates`(return to old state)→ `out += arrived(hash)`
  - followed by `out += cycle()`
- **The gate stays the same.(builder check award)**:I've thought about letting go. `arrived()` It's... cycle The gate lets the list go. same_state,Rejection -`cycle()` Right to each other.(rounds=1)It's not empty.,List scenes are suppressed every time they return to the list screen;If you let the gate go,rounds "Only until the alert.",3-The cycle is re-issued. 3 Article same_state It's only time. state_cycle,Keeps "whose head is going round while the other side is going through the other side of the wall." cycle Say it.":same_state Overwrite irregular return visits,state_cycle Overwrite Cycle,A channel overwrite list.
- **cycleLadder first level 2→3**: A B A B (2 circles) is a legal dual-screen comparison operation, first level 2 is too sensitive; mentioning 3 (reminds after three rounds of A B A B A B), 4 and stop level remain unchanged. sameStateLadder [3,6,stop] unchanged.
- **Testing to restore true semantics**:
  - `returningToTheSameScreenWithoutAnythingNewNudgesAtThree`: Use irregular return sequence (return to the same screen through different new pages each time), assert the same_state Warn when the third time is reached and remind with do_each suggestion.
  - `threeStateLoopIsCaught`:1→2→3 After three full turns, state_cycle Warn is asserted (and there is no same_state in the whole process - the periodic loop is said by the cycle channel alone).
  - `cycleStopFollowsTheStepBudget`: budget 30 → stop level max(6, 30/5)=6 cycles, assert that stop occurs at the corresponding frame number.
  - `backAndForthBetweenTwoStatesDoesNotStopProgress`: 3 frames 2 circles < 3, after the first level is raised, the assertion empty still holds, and is retained as it is, worthy of its name.

### An option not to do (record for future reference)

- "Lose cycle gate for arrived() allows the list scene to go same_state": every backscreen in the list is suppressed by rounds=1 half a cycle, and then 3-cycle re-issue 3, same_state, contrary to indiscriminate anti-target; the list scene is run by A channel, abandoned.
- "In the old syllable (reset visits when you see a new state)": it will make same_state almost never trigger, and the resurrection will be meaningless and abandoned.

## Verify

- JVM:`:core:test` all green - guard test rewrite + EachLoopDetector single test:
  - Typical list mode ([Observe,Tap,Back]×3, [Tap,Back]×3) triggers once
  - observe→scroll does not trigger when browsing information flow; dual-screen comparison does not trigger
  - Failed rounds are interrupted; it will not be repeated after being triggered once; it will not be triggered after the model has used do_each
  - Do_steps/compound tools will not be accidentally touched when they appear.
- Full regression: `./gradlew :app:testDebugUnitTest` (note: bare `:app:test` will OOM).
- Real machine (requires user presence): LiveRun 3 list task retest - `loop.repeating_items` reminder appears in the record; adoption rate target ≥1/3 (the model initiates a do_each call after the reminder). The real machine results backfill this document.

## Risks and Mitigations

| Risk | Mitigation |
|---|---|
| Reminder time is late(I'm sorry. 3 Reminder only after repetition) | Accepted:Front 2~3 The article is the necessary stage of the model to understand the list;Early warning interrupts normal exploration. |
| Lightweight model still not constructed valid do_each | markRecovery, Next to Force Master Model |
| few-shot Add token | Only tools to move description at one, 200KK2KT cap |
| Rebirth cycle and subsequent misreporting of normal double screen operation | First 2→3; warn level is just a reminder not to stop |
| Reminds us that the post-history model is still ignored | This is how nudge is positioned; real time gives real data before deciding whether to upgrade |
