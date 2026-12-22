## ADDED Requirements

### Requirement: Authentication failed key permanent mark exhausted

HTTP 401/403 (ineffective, blocked) inner-pool key is marked as depleted (Exhausted) and no longer automatically resuscitates and repeats the inquiry after the cooling period has expired in a fashion that limits cooling.

#### Scenario: Expired key will no longer revive poison polling
- **WHEN** There are keyA (invalid, request returns 401) and keyB (valid) in the pool, and the task continues to run beyond the current limit cooling time (60 seconds)
- **THEN** keyA will be marked exhausted after the first 401, and then only keyB will be selected in polling; there will no longer be a cycle of "keyA resurrected after cooling down → selected → 401 → cooled again"

#### Scenario: 401 callback with status code for wiring branch distribution
- **WHEN** model request returns either status 401/403/429
- **THEN** The model callback sends the HTTP status code together with key and Retry-After to the key pool connection, which selects "current limit cooling (429)" or "mark exhaustion (401/403)" according to the status.

### Requirement: Current-limited cooling behavior remains unchanged

HTTP 429 is still temporarily avoided by Retry-After (or by default cooling time) and the cooling period automatically returns to the inquiry.

#### Scenario: 429 Still just cooldown
- **WHEN** A request for a key in the pool returns 429 (with or without Retry-After)
- **THEN** This key is marked with current limit and has a cooling time. After the cooling period expires, it will be automatically unfrozen and participate in polling; unexpired keys will not be selected.

#### Scenario: Single key pool encounters 401 and still fails as expected
- **WHEN** The unique key request in the pool returns 401
- **THEN** The key is marked exhausted, and this request will throw an authentication error according to the original path (no errors or infinite loops will be swallowed because there is no key to replace)
