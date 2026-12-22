# The upper limit of the sandbox time for each task is made an adjustable level in the settings (#774)

## Context

`SandboxGuard`（core/cap/sandboxFrom the start of the mission, each sandbox command is accumulated. `durationMs`More than `SANDBOX_BUDGET_MS = 30 min` Back `exhausted()` The blogger says:`capTimeout()` The one who ordered the order. `timeoutSec` Press the rest of the time. Construct the function. `budgetMs` Parameters (%2)JVM It's just... app Side never entered, constant default. Three similar precedents already exist in the settings: maximum number of tasks (auto-defined numbers), fixed time (fixed slot) 15/30/60/120，null=Unlimited,token Budget - the slot window pattern takes the term "time-timed task" (see figure).`TriggerRunLimitDialog`：RadioRow .

## Goals / Non-Goals

**Goals:**
- The user can select a maximum of 30/60/120/240 minutes for each task sandbox command, default 30 (consistent with the status quo), and the next task will take effect.
- The number of minutes in the exhaustion prompt matches the actual budget (no longer hard-coded 30).
- The subtask (ChildAgent) gets the same budget as the main task (each independently accumulates, consistent with its independent step budget).

**Non-Goals:**
- No "unlimited" slot: Long-time guards are the bottom of the electric / heat, and there are `sandbox_loop` guards who fail to repeat the order, not to be allowed to circle by the time limit.
- Do not change the `timeoutSec` check of 1..600 seconds for a single command.
- The two other claims, which are not moving, are addressed separately.
- Not entering SelfConfig (`settings_set`): Similar restrictions such as scheduled task duration are not exposed to the model.

## Decisions

- **Gear 30/60/120/240, storage minutes (Int), 0=not set, default 30. ** Same style as `TRIGGER_RUN_MINUTES`: only recognize the value in the gear, and any illegal value stored will be counted as unset. The 240 cap is enough to cover the long life of installing dependencies + compilation, but will not make the guard useless.
- **core passes `Long` milliseconds, converted on the app side. ** `FeatureFlags.sandboxBudgetMinutes(): Int` is used for UI/storage; `* 60_000L` is passed to `toolDispatcher(sandboxBudgetMs = …)` when `TaskRun` is wired (new parameters, default `SANDBOX_BUDGET_MS`, core single test and other callers have zero changes).
- **`SandboxCapability` Add `budgetMs` structuring number **, `guard() = SandboxGuard(budgetMs)`; `SANDBOX_BUDGET_MS` Constant amount reservation reservation calculation basis.
- **Exhaust message dynamization**: `"Sandbox commands in this task have used their ${budgetMs / 60_000} minutes. …"`, given in English to the model, which is only a few minutes different from the existing copy.
- ** sets the entry point for **, which is attached to the " maximum running time of a fixed task " (the long-term limit for the same task), and which is re-used as `UltronProIcons.Clock`, `RadioRow`, `trPlural`.

## Risks / Trade-offs

- 240 front desk task consumes electricity / heat - the user takes his own responsibility, and the uninfinite slot is the smallest compromise; the default slot remains unchanged and the inventory user behaviour changes zero.
- The full budget of each sub-task can theoretically add up to a sandbox time of 240×N - the sub-tasks are arranged by the main task and each has a step budget. This is the status quo (each 30 minutes), and the proportion remains unchanged.
- The new string needs to be synchronized with 11 language directories, check with `tools/i18n`.
