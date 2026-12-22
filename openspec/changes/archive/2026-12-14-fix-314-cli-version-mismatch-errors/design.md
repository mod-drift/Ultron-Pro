## Context

CLI（`companions/ultronpro/scripts/ultronpro_cli.py`Pure. Python -Standard Library) -Appliced. `GET /api/v1` Cellular capability detected:`server_version` + `capabilities`（`tasks` / `task_recovery` / `task_steer` / `run_export` / `task_files`...and then the door is closed to throw when the power is not available. `CliError("incompatible_api", …)`But there's only one word for the case.update the phone app"and without structured fields...#314 The bridge users can only guess the downgrade path by using the wrong code.

Constraints: ** does not touch the simulator scene itself, ** (maintainer breakdown); does not move the App side (old APK cannot be traced and the new App has been correctly broadcast); CLI is connected to the agent / bridge, and the existing agreement that JSON is the only JSON that has been erroneously maintained.

## Goals / Non-Goals

- Goals: Disable from reporting errors and diagnoses (version) + Capability name, actionable (remediation sentence);`--json` Error Object Belt `capability` / `server_version` Structured fields;SKILL.md Error table sync.
- Non-Goals: Do not change the exit code (maintaining doorbar failed = 2); do not do CLI/App version number cross-reference to the code (capability broadcast is a contract, version number is read only); do not change the argparse behaviour (old CLI rejects `--request-id`, cannot pursue it, only SKILL.md).

## Decisions

1. The single ** support function `incompatible(info, capability, remedy)`** unites with four errors, instead of interlocking in each location - ensuring that the three elements of "version (when known) + capability name + remediation" are not missing. `server_version` only writes text and fields when it is a non-empty string.
2. The ** remediation clause distinguishes between **: the `--request-id` scenario "can remove the parameter and submit it as it should" (tasks run, just drop the line back); the steer/export/files has no parameters to go, referring only to "update ULTRON-PRO on mobile phones". This comes from two ways that #314 reporters actually need.
3. ** structured field follows `CliError(details)`** (established mechanisms: `**exc.details` is integrated with error objects) and bridge-side zero text resolution. Field names are directly used as `capability`6K`server_version`, which is the same name as the API broadcast field.
4. **`discover()` It's... 404 and api_version We're not moving on either path.**: Can't get one more server_version, the existing file (")install a build with CLI supportThe ‘news’ is a good idea, and the ‘show’ is empty.
5. The ** test asserted that fake2KT** (`api(respond)` + `DISCOVERY`, of which `server_version` is `"test"`): The claim contains a capability name, `"test"`, a key remedy; and that `error.capability` / 11KT field value. Not the whole sentence (avoiding the crystal case test).

## Risks / Trade-offs

- [Text is unheard of] → To keep the same style as the existing English version of misreporting (punishment, short sentences), the PR text is accompanied by a true output sample for the maintainer.
- [`--json` output added fields may be shocked by the strict schema caller] → Only new keys do not change the existing keys; the wrong object has a precedent for an extension by details (`http_status`, `task_id`).
- [SKILL.md is a skill-distributed document] → Changes only the wrong table for the 1 line with the `--request-id` segment 1 sentence, without rearranging the structure.

## Migration Plan

Pure CLI single file changes, no status, no protocol changes; App and old CLI do not need action. Rollback = revert Single commit.

## Open Questions

None.
