# Cross-screen loop primitive `do_each`: think about repeated tasks once and execute them multiple times

## Why

The real running record, the "same action repeats multiple entries" task, is done by agent, by "watch and do it" and reissues the entire history on each round + a new screenshot, at O (N2) cumulative costs. Example:

- The real record of the benefits of advertising is as follows:`20261114-223716-79pbvk`）：35 The wheel model was called, "Look. 3 The blog is a blog that has been published by the Ministry of Education.`wait`+`observe` Round 14 - I'm not gonna do it. `tap` 12 Sub-paragraph`do_steps`/`phone_run` 0 times;inputs token From 15K Raise 148K。
- The delivery of the greeting mission "Playing up and returning XN" is the same: there is no tool to express it on the phone, and the message is not available.

Two layers of root cause (for details see design):

1. ** capability level **: The mobile phone is not "cycled" in original language - `do_steps`, only single screen linear, `phone_run` cross screen but linear, only web page `web_script` can be circled (but write the whole JS program). The shape of "cross screen loop" has no tools to fill in.
2. ** decision-making level **: There is no mechanism to make the model "Repeat, commit a loop"; `batch.md` only fill out forms, `effect`/`guard` words read "repeated" as "calcated" and "valid" as "good."

## What Changes

- Add a new cross-screen cycle original **`do_each`**, a tool that also serves both mobile phones and web pages: the expression "to execute the same step for several entries, one step at a time" is used to read and read, and to think, and to do it repeatedly.
- Cycle structure (checking for next / over the / execution cycle / terminated / results) is shared; the only thing assigned by screen is "a item how" (phone a11y vs web page DOM) and the Action Executor (already abstracted by ActionExecutor).
- ** in decision-making level has been written down and is running without moving. **: `batch.md` adds "repeated do_each" teaching and real examples; `guard.same_state` exemption has been upgraded from "carry on" to "N remains for the same entries, completed with do_each"; new `do_each.md`.
- The identification/planning phase is repeated during runtime as the follow-up direction. This design only leaves the report form (compact summary) in the engine and does not implement the identification logic.

## Capabilities

### New Capabilities

- `do-each`: cross-screen loop primitives - item positioning (assigned by screen), loop body steps (reusing do_steps step semantics), skip/termination conditions, round-by-round guard, compact result summary.

### Modified Capabilities

- `batch` (`batch.md` wording), `feedback` (`guard.same_state` wording) - literals only.

## Impact

- core: New loop executor (same family as `BatchRunner`) - item locator interface + loop control + result summary; `Verb.DoEach`, `AgentTool` registered `do_each`, `ToolSpec` generated.
- Screen wiring: The mobile phone item positioning goes through the a11y tree (role/text/resourceId), the web page goes through the DOM (cssSelector/role); the action goes through the existing execution and recording path (controlled actions such as send/post/pay pass through the gate as usual).
- prompts: Add `tools/do_each.md`; change `capabilities/batch.md`, `feedback/loop.md` (`guard.same_state`).
