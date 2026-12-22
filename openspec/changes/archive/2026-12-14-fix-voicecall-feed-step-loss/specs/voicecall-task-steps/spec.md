## ADDED Requirements

### Requirement: The service step card does not lose the intermediate status line

`VoiceCallFeed` MUST, every time ** is in the `DeskTaskView`,
All the lines of the current ** state are queued into the corresponding card: all of these lines are steps (orders) when a single snapshot carries a new multiline state
Keeps); snapshotd recent scrollout lines MUST from a snapshot-showed full `steps` history completion - i.e. whatever
How many times did the collector merge lose an intermediate snapshot, and the next step of the card is the same as the front desk account book. When the snapshot does not bring a new line, MUST NOT
Generates a new step; the progress that MUST carries when the task first goes on the card becomes a direct step on the card.

#### Scenario: The collector merges and loses the intermediate snapshot and the window rolls out of the intermediate step.
- **WHEN** The task continuously produces multiple pieces of progress, and the recent window capacity (3 pieces) is exceeded between two `desk.active` collections.
  Middle step rolled out of the recent window
- **THEN** The next snapshot collected is based on the entire process `steps`. All the steps for rolling out of the window are added to the card without missing any step.

#### Scenario: Progress has been made when the mission is first uploaded
- **WHEN** The call starts with a mission already. `steps` It's a long walk. It's the first time the mission has been marked.
- **THEN** The card is opened with a snapshot of the entire process, instead of just the latest few lines.

#### Scenario: New status of multiple rows in a single snapshot
- **WHEN** `recent`/`line` of a snapshot carries multiple lines of new state (StateFlow merged snapshot)
- **THEN** These lines all become steps, the order is preserved

#### Scenario: Snapshot without new rows does not generate steps
- **WHEN** The status line carried by a snapshot does not have new lines compared to the existing steps on the card (duplicate notification)
- **THEN** The content of the step card remains unchanged.
