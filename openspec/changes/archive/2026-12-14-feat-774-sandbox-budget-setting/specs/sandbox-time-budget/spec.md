## ADDED Requirements

### Requirement: The upper limit of sandbox time per task can be set by the user

The cumulative running time limit for a task sandbox command is SHALL selected by the user in the settings from the fixed slot (30, 60, 120, 240 minutes), with the default 30 minutes (in line with the existing behaviour). Set to take effect at the start of the task, the tasks in progress are not affected by changes. SHALL is processed by 30 minutes when the value outside the slot appears in the storage.

#### Scenario: The default is consistent with the status quo

- **WHEN** User has never set a sandbox time limit
- **THEN** The sandbox command in the task will be refused to continue after 30 minutes have been accumulated. The behavior is the same as before the setting item was introduced.

#### Scenario: The next mission will take effect after adjusting the gear level.

- **WHEN** Task A is in progress and the user changes the upper limit from 30 minutes to 120 minutes
- **THEN** Task A is still rejected according to 30 minutes; Task B started after that is executed according to 120 minutes

#### Scenario: If an illegal value is saved, fall back to default

- **WHEN** The sandbox time limit in storage is written as a value outside the range (such as 45 or a negative number)
- **THEN** Reading is processed in 30 minutes, and the settings page displays the default gear

### Requirement: exhaustion prompt reflects actual upper limit

The prompt to the model when the sandbox time is exhausted SHALL indicates the number of minutes actually configured, without hard encoding 30 minutes.

#### Scenario: Tips for the 120-minute slot

- **WHEN** The task sandbox command with a maximum limit of 120 minutes has accumulated 120 minutes.
- **THEN** The tool returns `sandbox_budget_exhausted`, and the prompt writes 120 minutes

### Requirement: Subtasks use the same gear

The sandbox maximum of the sub-mission (child agent) is the same slot used to launch its main mission, each of which is cumulatively independent and does not occupy the amount of the other.

#### Scenario: Subtasks accumulate independently

- **WHEN** The main task has used 25 minutes of sandbox time, configured as a 60-minute time slot, and then dispatched subtasks
- **THEN** This subtask accumulates from 0 and is rejected after 60 minutes; the main task continues according to its own 60-minute accumulation.
