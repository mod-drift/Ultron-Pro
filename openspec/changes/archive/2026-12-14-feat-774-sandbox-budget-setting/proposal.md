# The upper limit of the sandbox time for each task is made an adjustable level in the settings (#774)

## Why

issue #774: When a user runs a time-consuming sandbox mission (dependency, compilation, data processing), a task-shark command has only a hard-coded 30 minute (`SandboxGuard.SANDBOX_BUDGET_MS`), and refuses to continue, without any relaxation. There are similar " user-restrictible" precedents (task-step caps, time-fixing times, token budget) in the settings, and the time limit for a sandbox is open to slots in the same mode.

issue's three claims were only for one "budget time": the ** sandbox space ** is actually a physical memory of mobile phones (500 MB minimum remaining threshold), without which to switch; the relay/RemoteTaskFiles connection (200 MB) of relay/RemoteTaskFiles, which is the relay/RemoteTaskFiles upper volume of **, is another chain that is not suitable for mixing in the same change.

## What Changes

- Settings › Add "Sandbox maximum time per task" to work: slot 30(Default, consistent with current status)/ 60 / 120 / 240 Minutes, single-choice windows, effective from the next mission (symmetrically equivalent to the maximum number of steps).
- `FeatureFlags` adds storage keys and reading and writing (only the value in the gear is recognized, and the default value of 30 is used to save other values).
- Wiring: `TaskRun` The `toolDispatcher` of the main task and the subtask are passed in this value → `SandboxCapability(budgetMs)` → `SandboxGuard(budgetMs)` (the construction parameter already exists, but has never been assigned externally).
- The Hint is no longer hard-coded "30 minutes" and output minutes based on actual budget dynamics.
- New strings and all language translations; core/app single test.

## Capabilities

### New Capabilities

- `sandbox-time-budget`: The cumulative maximum of time per task sandbox command - default value, user-replaceable slot, time of effectiveness and exhaustion.

### Modified Capabilities

(No existing catalogue of specifications, not applicable

## Impact

- core: `SandboxGuard` (dynamic messages), `SandboxCapability`/`TaskTools.toolDispatcher` (transparent transmission parameters, default values unchanged).
- app: `FeatureFlags` (new key), `TaskRun` (two connections), `SettingsScreen`/`SettingsSubPages` (one line of settings + gear pop-up window), `strings_settings.xml` × all languages.
- Behavior unchanged: The default is still 30 minutes; the 10-minute upper limit for a single command (`timeoutSec` 1..600) remains unchanged; the loop (sandbox_loop) will be unchanged if the same command fails repeatedly; the terminal opened by the user is not subject to budget constraints.
