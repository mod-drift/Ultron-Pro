## Why

The call page step card loses the step. Upward 8bd0d661 modified `VoiceCallFeed.onTask(busy, lines)`
Only the last ** of `lines` was added to Kari, while the producer delivered through StateFlow, the collector could lose the median if it failed to keep up
The cumulative multiline new state of the two rotations is only the last line of up-calculation (the first round of this change has been repaired by the baseline differential).

2026-11-24 Upstream bbf2872d/17a30645/19c8ff89 Reconstruct this whole piece: `VoiceCallFeed` to read
`onTasks(views: List<DeskTaskView>)`, card step after `(view.recent + view.line).distinct()`
Carnet has taken steps to re-combin. The re-constructing of the ** multiple-line snapshots has enabled all **s to be loaded, leaving a residual gap:
`recent` is a rolling window for 3 only if the task output between `desk.active` collections
Over 3 different progress lines, the middle step of the rollout window will still be lost; each `DeskTaskView` will be taken with a quick-scrutinized ** full-time
`steps` History ** (up to `DESK_STEPS_MAX`=60 step, `FrontDesk.updateView` cumulatively) was not used
`VoiceCallFeed` is used.

## What Changes

The source of the `VoiceCallFeed` card step is changed from "`recent + line`" to "Scope-Scope `steps`"
+ `recent + line`: The complete history of any snapshot makes the steps on the card immune to the merge of the collector - no matter how many are lost in the middle
The next snapshot, the next one, is still on the map. This is accompanied by a single check-up of old API to `onTasks`, new API, with additional coverage:
The mid-step of the window roll-out is still complete from the entire history, the first time the task is loaded with progress, and repeats the snapshot does not produce steps.

## Capabilities

### New Capabilities

- `voicecall-task-steps`: The status line collection contract of the voice call page service step card - each new one that appears in the snapshot
  Status lines must be a step (one snapshot, multiple receipt, recent window roll-out from full steps, no new line)
  No steps are generated.

### Modified Capabilities

(N-`openspec/specs/` currently does not have a voicecall specification and the repairs are contracted for according to new capabilities
