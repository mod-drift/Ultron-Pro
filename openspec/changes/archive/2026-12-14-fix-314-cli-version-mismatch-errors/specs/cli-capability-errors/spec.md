## ADDED Requirements

### Requirement: failure reporting must be diagnostic and actionable
CLI On the phone. ULTRON-PRO App It's a radio. capabilities Throw out without the capacity required for current operations `incompatible_api` , Error message MUST Also includes: Missing Capabilities Name (Leave)`task_recovery` / `task_steer` / `run_export` / `task_files`The phone's on the radio. `server_version`"and only `GET /api/v1` The field has been returned, and an enforceable remedy (updated on the mobile phone) ULTRON-PRO, or remove the corresponding parameters and implement them as they should be.

#### Scenario: Visibility -- request-id crashes old task_recovery without App
- **WHEN** `ultronpro task run --request-id UUID` and `GET /api/v1` Returned capabilities Does Not Contain `task_recovery`(Incl. `server_version`）
- **THEN** exits with `incompatible_api` (do not start POST), error information contains the capability name `task_recovery`, the `server_version`, and indicates that `--request-id` can be deleted and retryed for regular submission

#### Scenario: steer crashes old task_steer without App
- **WHEN**K`ultronpro task steer` and capabilities does not contain `task_steer`
- **THEN** `incompatible_api` Error message contains a capability name `task_steer` And remedial guidance

#### Scenario: export / attachment download crashing counterpoint
- **WHEN** `ultronpro task export` None `run_export`, or with attachments/`download` None `task_files`
- **THEN** `incompatible_api` Error message contains `run_export` / `task_files` And remedial guidance

### Requirement: error output carries structured capability fields
`incompatible_api`'s wrong JSON output (stdout for `--json` and non-zero exit stderr documents) MUST with `capability` field (lost capability name); MUST with `server_version` field when a mobile phone is broadcasted, for the bridge application to automatically downgrade by field.

#### Scenario: Bridger downgraded by structured field
- **WHEN** has failed capability to trigger `incompatible_api` and `--json` output
- **THEN** output `error` object with `capability` (and `server_version` when available) does not need to parse free text

### Requirement: Keep clear when no version is available
`GET /api/v1` 404 (old APK has no task API) or `api_version` does not match, the error message MUST maintains the "Buy with CLI Supported" guide, and MUST NOT omits or discards an error because `server_version` is missing.

#### Scenario: Old APK 404
- **WHEN**K`GET /api/v1` returns 404
- **THEN** Report `incompatible_api` and guide the installation of a build supported by CLI without a version field or crash
