## ADDED Requirements

### Requirement: Cover operation rhythm by application

The user can assign an operating rhythm slot to a single App in the settings (Fast / standard / like a person). When a job is run, the current App slot for each App is "the span value of App, which is the global slot when it is not covered" and is deciphered once at the start of the task (in the same language as the global slot "effective for the next job".

#### Scenario: Override takes precedence over global

- **WHEN** global temp is standard, and users overwrite a App to "like person"
- **THEN** tasks that App executes by "like" stop and type rhythms, others not covered App still perform according to "standards"

#### Scenario: Delete the overlay and return to following the global

- **WHEN** User Deletes an item App , the global digit %1 is "fast"
- **THEN** The App We'll do it fast on the follow-up mission. There's no more single rhythm.

### Requirement: built-in careful list as the initial content of the list

When initializing an application list, SHALL presets the inside of App knowledge that marks `pace: careful` to "like people". After initializing, the rhythm of mobile phone operations determines that SHALL only looks at pace that asks for App knowledge when running away from the application list and global level; the pace that is not affected by site (webpage) knowledge.

#### Scenario: First time using the preset built-in list

- **WHEN** By-app list has never been initialized (stored empty)
- **THEN** Initialized and Inlined careful App(Wee-in, Little Red, Dancing) 8 All appear in the list and slot is "like human" and behaves in the same way as before preset

#### Scenario: After deleting a preset, it will no longer be pulled back by knowledge.

- **WHEN** User deleted one of the presets careful App , the "standard"
- **THEN** This App executes by global "standards" even though App knowledge still marks it careful

### Requirement: Per-application semantics of fast gears

When a App entry slot is "Fast", the AppK2KT does not stop, type and write once, and does not set a screen ceiling; when the SHALL is "like", it stops (more long, read and type slower) and sets a screen cap; and the Standard stops normally. The "Fast" does not slow down App, which covers "like."

#### Scenario: Apps that look like people are still slowing down under global fast coverage

- **WHEN** Global tempo is fast, some App Overwrite as "like man"
- **THEN** This app presses careful to stay and execute at the typing rhythm, other apps do not stay

#### Scenario: The upper limit on the number of screens only depends on the coverage.

- **WHEN** with "like Man" in the whole world and without any coverage
- **THEN** All App Press careful Stay and type, but only those that cover "like people" App Only screen count and ceiling (consistent with status quo: ceiling only for limited viewing App）

### Requirement: Set interface by application

Sets the working time during the working time The SHALL provides the "Application Settings" entry: The list shows each current slot that has already covered App, supports the addition, modification, removal of the slots from installed App (with search); the non-listed App indicates its global follow-up.

#### Scenario: Modify the gear and write it immediately

- **WHEN** Users pressing application list to put App "Be like a man" to "be quick" and confirm
- **THEN**list shows updates as "Quick" and next task starts with App to execute by "Quick"

### Requirement: Evaluation hooks remain deterministic

When evaluating the / hook setting the operational rhythm, SHALL ignores the application-based coverage, and all Apps are executed by the hook slot.

#### Scenario: Review coverage by app list

- **WHEN** evaluates the hook setting operational rhythms as "fast" and the user has "like" overwrites by using the application list
- **THEN** All App in this evaluation operation is executed by "Quick"
