## 1. CLI Error resolution

- [x] 1.1 `ultronpro_cli.py` Add `incompatible(info, capability, remedy)`: Construct a Capability Name + Version (if known)+Current Text, `CliError("incompatible_api", …, capability=…, server_version=…)`
- [x] 1.2 Disable switch function: `run_with_files` visible `--request-id` (remediation = removal of parameters as usual), steer branch for `execute`, export branch, `require_files`
- [x] 1.3 `discover()` 404 / api_version does not match the path, confirming no return

## 2. Test

- [x] 2.1 `test_explicit_request_id_never_downgrades_on_an_old_phone` Additional assertion: Text contains `task_recovery`, `"test"` (DISCOVERY version), `without --request-id`; `error.capability`/`error.server_version`
- [x] 2.2 `test_steer_requires_capability_and_never_falls_back_to_run` Compulsory: `task_steer`, `error.capability` is correct
- [x] 2.3 adds a export doorbar assertion (stapped in existing `test_export_requires_capability_and_unknown_id_is_explicit` paragraph 1): textual `run_export`
- [x] 2.4 New / Extension without `server_version` scene: fields and version phrases do not appear, guidance is still in place
- [x] 2.5 Run `companions/ultronpro` Full CLI Test (with existing `RemoteCliContractTest` covered by cliTest)

## 3. Document and authentication

- [x] 3.1 `companions/ultronpro/SKILL.md`: Error table `incompatible_api` line change to pairing guide; `--request-id` adds the sentence "Cell phone report incompatible_api can be deleted as usual"
- [x] 3.2 Local Run CI Group 4 Corresponds: `python3 -m unittest discover -s companions/ultronpro`, `:core:test`, `:core:cliTest` (cliTest over real CLIX Real Service Contract)
- [ ] 3.3 opening branch `fix/314-cli-version-mismatch-errors`, submitted in Chinese, PR association #314, text with factual error output Example
