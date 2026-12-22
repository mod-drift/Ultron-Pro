## Why

#314: Users put ULTRON-PRO Load simulators, use bridge procedures and pass through the official system. CLI The two versions that hit the remote control were not matched and the error was not sufficiently positioned: the new version CLI Right `task_recovery` Old capacity App Just say "Update the phone app to submit a recoverable request– Not naming which capability is lacking, but not reporting the current version of the mobile phone.`discover()` It's been a while since `GET /api/v1` Got it. `server_version`"and not to say, "Get rid of it." `--request-id` The first step is to make sure that the government is able to provide the necessary information and information to the public.steer / export / task_files And there's only one general word for the three-door ban.update the phone appThe group of defenders (the group of people who are working for the government)TRIAGE-2026-11-18 §2.3) Ranged: Only two different matches**Quite clear on the wrong.**- Don't touch the simulator scene itself.

## What Changes

- CLI's power door is disabled (`--request-id`→`task_recovery`, `steer`→`task_steer`, `export`→`run_export`, Annex / downloading `task_files`) when `incompatible_api` triggers the error file is unified as `ULTRON-PRO Version (when known) + Missing Capable Name + Executable Remediation'; `--request-id`'s remedy must be written to remove the parameter from the original submission.
- Error JSON (`--json` output and stderr exit code 2) with new structured fields `capability`, `server_version` (when known), whereby the bridge is automatically downgraded (#314 reporter is bypassed by an error code branch).
- `companions/ultronpro/SKILL.md` error table
- Old CLI does not recognize the direction of `--request-id` (argparse rejects): the old CLI that has been released cannot be traced, but is only stated in the SKILL.md matching statement and does not change the code.

## Capabilities

### New Capabilities
- `cli-capability-errors`: CLI is a contract for reporting errors when a cell phone has insufficient capacity - it must be diagnostic (with cell phone version and capability name), actionable (remediation) and provide structured fields for machine calls.

### Modified Capabilities

(N-`openspec/specs/` does not have a master specification, and this change sets the specifications for this capability for the first time

## Impact

- `companions/ultronpro/scripts/ultronpro_cli.py`: Add `incompatible(info, capability, remedy)` supporting functions;replacement 4 It's forbidden. `CliError` Construct`run_with_files`、`execute` It's... steer/export Branches,`require_files`）。`discover()` 404 / api_version Keep the original text in the original language, which does not correspond to the two paths (at this time none) server_version The report is available.
- `companions/ultronpro/tests/test_ultronpro_cli.py`: 3 claims supplement and structured field check; new export door interdiction claims.
- `companions/ultronpro/SKILL.md`: Error table 1 row + `--request-id` paragraph 1 sentence.
- App side (Kotlin): API has correctly broadcast capabilities, the old APK cannot be modified; `RemoteCliContractTest` goes happy7KT is not affected.
