## 1. Configuration and guard testing

- [ ] 1.1 from the latest main pull branch `fix/361-user-ca-trust` (no unsubmitted changes to the user workspace with worktree)
- [ ] 1KT 2KT: trust-anchors plus `<certificates src="user"/>`, update the explanatory notes for reasons (same as the specified http precedent)
- [ ] 1.3 `app/src/test` plus daemon test: parsing the XML, asserting that trust-anchors also contains `system` and `user`, `cleartextTrafficPermitted` still is true

## 2. Verification

- [ ] 2.1 `./gradlew :app:testDebugUnitTest` All green
- [ ] 2.2 Realism: Sign from the machine. HTTPS Peer → Not installed CA Time App The insider failed. → Load User CA(tracked cell phone)/UI dump Evidence storage `openspec/changes/fix-361-user-ca-trust/evidence/`
- [ ] 2.3 Public Endpoint Return: normal service provider connection is not affected (one-time model or built-in browser on https page)

## 3. Closing

- [ ] 3.1 Submits, writes PR descriptions in Chinese (association #361, first screen with real evidence, security trade-offs and Non-Goals), and then push fork to build PR until user confirmation
