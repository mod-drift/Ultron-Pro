# MCP Service Catalog and Guided Access Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Allow users to select a service from the complete built-in MCP catalog and only authorize or fill in the necessary fields to connect, while retaining full custom access.

**Architecture:** Description of connections and dynamic forms by version, unclassified preset data;Parsing, Template Parsing and Validation in Purity Kotlin core,Keep certificate and connection setup App It's... `McpServerStore`. Preset and custom configurations eventually share existing ones MCP client、Agent Tool assembly and mission resource life cycle;stdio Increase in visible environment and confirmed package installation.

**Tech Stack:** Kotlin, kotlinx.serialization, OkHttp, Compose, existing Linux sandbox, JUnit/MockWebServer, native HTML prototyping.

**Spec:** `docs/design/specs/2026-11-22-mcp-service-catalog-design.md`

## Global Constraints

- The first version directly provides a complete catalog, with a target of 200-300 available presets; there is no online limit on service batches, and no dedicated Kotlin branch is written for a single service.
- The remote default only uses the official endpoint of the service provider; stdio only accepts official or source-verifiable and reviewed packages; the community hosting agent only accepts user customization.
- All secrets are kept encrypted; secrets are not allowed into directories, normal configurations, URLs, argvs, or logs.
- The package name, source and version of the stdio package are displayed before downloading. After the user explicitly confirms, it is installed and cached uniformly; it is not downloaded silently.
- Supports multiple secrets and multiple common required fields, and the UI only displays the items currently declared by default.
- Tool catalog and schema are only discovered from real MCP connections, not written to presets.
- Preset and custom services reuse existing task connection budgets, failure isolation and `ResourceScope` cleanup.
- The new UI must first complete the local HTML prototype and obtain user confirmation, and then modify the App UI.
- All new user-visible strings cover all existing UI languages of the project; service distinguished names do not need to be translated.
- Do not modify inbound `McpRpc`, `McpTaskTools` or computer connection permission policies; do not change the version number unless released.

## Review Focus

- Malicious or corrupted defaults attempting to write secrets to URL/argv, overwrite reserved headers, or send to unofficial addresses: parsers and parsers MUST reject, see `rejectsSecretExfiltrationAndUnsupportedTargets` in Task 2.
- Multiple secret configurations must not be aliased or left behind after editing, backup, restoration and deletion: see `fieldSecretsRoundTripMigrateBackupAndDelete` in Task 3.
- Packages must not be executed when the user cancels the installation, the sandbox is disconnected, the package version changes, or the installation is interrupted: see `installRequiresMatchingConsentAndNeverRunsAfterCancellation` in Task 6.
- App upgraded presets must not silently change the secret destination of existing services: see `existingPresetConfigKeepsConnectionSnapshotAfterCatalogUpdate` in Task 4.
- A single bad directory entry, a single service timeout, or a handshake failure must not affect other entries and tasks: see Isolation/Regression Testing for Task 2, Task 4, and Task 10.

---

### Task 1: Local UI prototype and confirmation gate

**Files:**
- Create: `docs/design/prototypes/2026-11-22-mcp-service-catalog.html`

**Interfaces:**
- Produces: User-confirmed MCP homepage, directory, details/connection, success, failure, management and custom page layout; Task 8–9 only implements confirmed prototypes.

- [ ] **Step 1: Make a single-file, clickable native HTML prototype**

Overwrites the cell phone narrow screen and desktop wide screen; uses the existing App dark-color / syntax, which includes: empty / non-empty home page, searchable and classified directory, OAuth, many secret and common fields, no authentication, no / connection, no successful tools, no recovery, stdio package confirmation, management and advanced self-definition. All data use a clear fictional example and do not request a network.

- [ ] **Step 2: Check the prototype locally**

Run: opens the above-mentioned HTML in the browser, clicking on all processes and checking the narrow screens for non-horizontal scrolling, keyboard focus, dark light colour and long-text case.
Expected: is available at all states, preset process does not appear URL/transport, custom access always exists.

- [ ] **Step 3: Ask the user to confirm the prototype**

Displays the prototype and is clearly awaiting confirmation. Task 8-9 changes from App UI cannot be executed until confirmed; follow-up pure logical code can be reviewed first, but stop here when this plan sequence is executed.

- [ ] **Step 4: Commit**

```bash
git add docs/design/specs/2026-11-22-mcp-service-catalog-design.md docs/design/plans/2026-11-22-mcp-service-catalog.md docs/design/prototypes/2026-11-22-mcp-service-catalog.html
git commit -m "docs: design and prototype guided MCP service connections"
```

### Task 2: Versioned default model, directory parsing and security template parsing

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/mcp/McpPreset.kt`
- Create: `core/src/test/kotlin/com/wangzan101/ultronpro/core/cap/mcp/McpPresetTest.kt`

**Interfaces:**
- Produces:
  - `data class McpCatalog(val formatVersion: Int, val presets: List<McpPreset>)`; `McpCatalog.Empty`。
  - `data class McpPreset(val id: String, val name: String, val summary: McpCopy, val category: String, val transport: String, val auth: String, val endpoint: String, val command: List<String>, val fields: List<McpPresetField>, val packageSpec: McpPackageSpec?, val officialSource: String)`。
  - `data class McpPresetField(val id: String, val label: McpCopy, val secret: Boolean, val required: Boolean, val help: McpCopy?)`。
  - `data class McpCopy(val values: Map<String, String>) { fun resolve(languageTag: String): String }`。
  - `data class McpPackageSpec(val ecosystem: String, val name: String, val version: String, val source: String)`。
  - `data class ResolvedMcpPreset(val url: String, val argv: List<String>, val headers: Map<String, String>, val environment: Map<String, String>, val auth: String)`。
  - `object McpCatalogParser { fun parse(text: String): McpCatalog }`。
  - `class McpPresetResolver { fun resolve(preset: McpPreset, values: Map<String, String>): ResolvedMcpPreset }`。

- [ ] **Step 1: Write failing parser/resolver tests**

Test `parsesLocalizedCatalogAndResolvesOnlyDeclaredFields`: Two presets, multilingual scripts, several secret / fields, fixed argv and templates are worth confirming the output.
Test `rejectsSecretExfiltrationAndUnsupportedTargets`: Repeating ID/ fields, ID, secret entry to URL or argv, unknown transport/auth/target, empty official source, unlocked package version failed.
Test `rejectsMalformedCatalogWithoutPartialSuccess`: The directory level format error failed as a whole; the single-barlock loaded by the subsequent asset was covered by Task 7.
Test `copyResolvesExactLanguageThenBaseThenDefault`: Language-only retreat; Task 7 requires an unreserved translation of official assets.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :core:test --tests 'com.wangzan101.ultronpro.core.cap.mcp.McpPresetTest'`
Expected: FAIL, type does not exist.

- [ ] **Step 3: Implement the catalog model, parser and resolver**

Using `kotlinx.serialization`; Preset JSON to save only a declaration template. Resolver to target the / code for normal fields, only Bearer, secret header and env are allowed for secrets; secret access to URL/argv is prohibited. OAuth and no authentication requires secret fields.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :core:test --tests 'com.wangzan101.ultronpro.core.cap.mcp.McpPresetTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/mcp/McpPreset.kt core/src/test/kotlin/com/wangzan101/ultronpro/core/cap/mcp/McpPresetTest.kt
git commit -m "feat(mcp): add validated service preset templates"
```

### Task 3: Multi-field configuration, encryption secrets are compatible with old configurations

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/settings/McpFieldSecrets.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt`
- Modify: `app/src/test/java/com/wangzan101/ultronpro/settings/McpServerStoreTest.kt`
- Modify: `app/src/test/java/com/wangzan101/ultronpro/backup/BackupEngineTest.kt`

**Interfaces:**
- Consumes: Task 2 It's... `McpPreset` / `McpPresetField`。
- Produces:
  - `McpServerConfig` added `presetId: String? = null`, `presetSnapshot: McpPreset? = null`, `fieldValues: Map<String, String> = emptyMap()`; the snapshot does not contain secrets, the latter only contains non-secret values.
  - `class McpFieldSecrets { fun get(configId: String, fieldId: String): String?; fun set(configId: String, fieldId: String, value: String?); fun all(configId: String): Map<String, String>; fun clear(configId: String) }`, reuse `mcp-server-secrets.bin`.
  - Store retains the existing `token(id)` / `setToken` / OAuth API, and adds `secret(configId, fieldId)`, `setSecret(...)`, `secrets(configId)`.

- [ ] **Step 1: Write failing storage and migration tests**

Test `fieldSecretsRoundTripMigrateBackupAndDelete`: Two secret, two unserial, two service numbers for the same service; old Bearer and OAuth keys readable; delete target-only service; and common JSON is available after backup has been restored and no secret.
Test `legacyCustomConfigLoadsWithoutPresetFields`: The behaviour of the old JSON is completely unchanged.
Test `presetConfigRejectsSecretInPlainFieldValues`: Write to `fieldValues` is refused when the preset field is declared secret.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.settings.McpServerStoreTest' --tests 'com.wangzan101.ultronpro.backup.BackupEngineTest'`
Expected: FAIL, new field / method does not exist.

- [ ] **Step 3: Implement scoped field secrets and compatible config**

Use the key with namespace in the current encryption JSON, without moving or destroying the old token/OAuth key; all writing operations are replaced with atoms. Preset fields exist only by catalog, which is specified in secret by `McpFieldSecrets`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.settings.McpServerStoreTest' --tests 'com.wangzan101.ultronpro.backup.BackupEngineTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/settings/McpFieldSecrets.kt app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt app/src/test/java/com/wangzan101/ultronpro/settings/McpServerStoreTest.kt app/src/test/java/com/wangzan101/ultronpro/backup/BackupEngineTest.kt
git commit -m "feat(mcp): store multiple preset credentials securely"
```

### Task 4: Default to unified orchestration of HTTP/OAuth connections

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt`
- Modify: `app/src/test/java/com/wangzan101/ultronpro/settings/McpServerStoreTest.kt`
- Create: `app/src/test/java/com/wangzan101/ultronpro/settings/McpPresetConnectionTest.kt`

**Interfaces:**
- Consumes: Task 2 It's... catalog/resolver;Task 3 ♪ And the configuration and the secrets ♪ API。
- Produces:
  - `McpServerStore.catalog: McpCatalog` construction parameter, default `McpCatalog.Empty`.
  - `fun presetConfig(presetId: String, values: Map<String, String>): Result<McpServerConfig>`。
  - `suspend fun connectPreset(presetId: String, values: Map<String, String>, secrets: Map<String, String>): Result<McpTestResult>`; Save the configuration/secret and then run the existing `test`. If it fails, the deactivated configuration will be retained.
  - Existing `connectionsFor`, `open`, `authorize` produce the same endpoint for default and custom endpoints.

- [ ] **Step 1: Write failing HTTP/OAuth tests**

Test `presetHttpUsesResolvedUrlHeadersAndBearer`: MockWebServer validates URL, several secrets header, regular header and existing initialize/tools/list.
Test `presetOAuthReusesDiscoveryPkceRefreshAndEncryptedStorage`: Test the existing OAuth for a replacement and no new service dedicated branch.
Test `failedPresetTestLeavesDisabledEditableConfig`: Connection failure does not enter a healthy success state, does not create a task connection.
Test `existingPresetConfigKeepsConnectionSnapshotAfterCatalogUpdate`: Saved for URL, auth destination and argv snapshots; new configuration is used for new templates.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.settings.McpPresetConnectionTest'`
Expected: FAIL, presets an unconnected access line.

- [ ] **Step 3: Implement preset resolution in the existing store**

`McpServerStore` The caller's injection. catalog;Test direct into the temporary directory,App Assets loaded in Task 7 Connect. Custom configuration continues to follow the original field;Presets the configuration to use unsecular snapshots and current secrets that are kept. HTTP Safe check, no re-direction,OAuth Endpoint checks and re-use mission life cycle existing realizations.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.settings.McpPresetConnectionTest' --tests 'com.wangzan101.ultronpro.settings.McpServerStoreTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt app/src/test/java/com/wangzan101/ultronpro/settings/McpServerStoreTest.kt app/src/test/java/com/wangzan101/ultronpro/settings/McpPresetConnectionTest.kt
git commit -m "feat(mcp): connect presets through existing client paths"
```

### Task 5: Explicit secret environment for stdio

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/mcp/StdioMcpClient.kt`
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/sandbox/SandboxPort.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/cap/sandbox/AndroidSandbox.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/cap/sandbox/ProcRunner.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/UltronProApp.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt`
- Modify: `core/src/test/kotlin/com/wangzan101/ultronpro/core/cap/mcp/StdioMcpClientTest.kt`
- Modify: `app/src/test/java/com/wangzan101/ultronpro/cap/sandbox/SandboxUsageConcurrencyTest.kt`

**Interfaces:**
- Produces: `McpStdioLauncher.launch(workspace: String, argv: List<String>, environment: Map<String, String>)`; `SandboxPort.openProcess(..., environment: Map<String, String> = emptyMap())`. Old callers use the default empty environment.

- [ ] **Step 1: Write failing environment tests**

Test `stdioPassesOnlyResolvedEnvironment`: Two secrets and a regular env arrived at launcher, argv without secrets.
Test `sandboxProcessEnvironmentUsesExplicitAllowlist`: Only add the parsing environment, not inherit the model service provider, App or host environment; retain base items such as PATH/HOME/TZ.
Test `legacyStdioConfigStillLaunchesWithNoExtraEnvironment`: Old custom configuration behaviour remains unchanged.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :core:test --tests 'com.wangzan101.ultronpro.core.cap.mcp.StdioMcpClientTest'`
Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.cap.sandbox.SandboxUsageConcurrencyTest'`
Expected: FAIL, no environmental parameter exists.

- [ ] **Step 3: Thread explicit environment through launcher and sandbox**

Keep argv without shell, process tree lease and closure semantics; environment key allows only `[A-Za-z_][A-Za-z0-9_]*`, which is not log.

- [ ] **Step 4: Run tests to verify they pass**

Run: with StepkK2KT.
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/mcp/StdioMcpClient.kt core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/sandbox/SandboxPort.kt app/src/main/java/com/wangzan101/ultronpro/cap/sandbox/AndroidSandbox.kt app/src/main/java/com/wangzan101/ultronpro/cap/sandbox/ProcRunner.kt app/src/main/java/com/wangzan101/ultronpro/UltronProApp.kt app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt core/src/test/kotlin/com/wangzan101/ultronpro/core/cap/mcp/StdioMcpClientTest.kt app/src/test/java/com/wangzan101/ultronpro/cap/sandbox/SandboxUsageConcurrencyTest.kt
git commit -m "feat(mcp): pass explicit secrets to sandbox stdio"
```

### Task 6: Confirmed stdio package installation and workspace cache

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/McpPackageManager.kt`
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/McpPackageConsent.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/UltronProApp.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt`
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/sandbox/SandboxPackages.kt`
- Modify: `tools/sandbox/build-runtime.py`
- Modify: `app/src/main/assets/runtime/rootfs.tar.xz` and `app/src/main/assets/runtime/packages.json` (generated from the existing build script, no manual modification of the binary)
- Create: `app/src/test/java/com/wangzan101/ultronpro/mcp/McpPackageManagerTest.kt`

**Interfaces:**
- Consumes: `McpPackageSpec`; stdio environment for Task 5.
- Produces:
  - `interface McpPackageProvisioner { suspend fun prepare(workspace: String, spec: McpPackageSpec, confirmed: Boolean): List<String> }`, returns the post-installation argv prefix, and does not execute the MCP service itself.
  - `class McpPackageConsent { fun accepted(spec: McpPackageSpec): Boolean; fun accept(spec: McpPackageSpec); fun clear() }`, Agree to bind package name + precise version + source.
  - Store requires explicit confirmation when the default package is included and not cached; no new version can be downloaded without new confirmation in the task.

- [ ] **Step 1: Write failing provisioning tests**

Test `installRequiresMatchingConsentAndNeverRunsAfterCancellation`: / is not installed without confirmation, cancellation, source or version change; it is installed after confirmation of the exact version.
Test `installIsPerWorkspaceCachedAndFailureIsRetryable`: Only once is the same service installed in the same workspace; no successful mark is left; another workspace uses an agreed but independent cache.
Test `networkOffAndUnsupportedPackageFailWithGuidance`: Unconnected or package requires original build of a / installation script to return a specific error and not to be silently bypassed.
Test `nodeAndPythonPackagesResolvePinnedArgvWithoutSecrets`: The exact version of the package name @ is generated to determine that argv is a secret only via Task 5 environment.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.mcp.McpPackageManagerTest'`
Expected: FAIL, provisioner does not exist.

- [ ] **Step 3: Implement pinned package provisioning**

Reuse `SandboxPort.run` and tree locks; Node uses exact versions, `--ignore-scripts --no-audit --no-fund`, Python uses precise versions, `--only-binary=:all:`. Installed to workspace controlled caches, successfully marked atoms; no support is given to implementing packages that must install scripts or original build. Complete the existing runtime build list for the Node package manager and recreate assets with the existing project process to record the output.

- [ ] **Step 4: Run tests and runtime asset checks**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.mcp.McpPackageManagerTest' --tests 'com.wangzan101.ultronpro.cap.sandbox.BundledRuntimeTest'`
Expected: PASS; The version of the generated asset and the list of packages are consistent.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/mcp/McpPackageManager.kt app/src/main/java/com/wangzan101/ultronpro/mcp/McpPackageConsent.kt app/src/main/java/com/wangzan101/ultronpro/UltronProApp.kt app/src/main/java/com/wangzan101/ultronpro/settings/McpServerStore.kt core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/sandbox/SandboxPackages.kt tools/sandbox/build-runtime.py app/src/main/assets/runtime/rootfs.tar.xz app/src/main/assets/runtime/packages.json app/src/test/java/com/wangzan101/ultronpro/mcp/McpPackageManagerTest.kt
git commit -m "feat(mcp): provision confirmed stdio packages in sandbox"
```

### Task 7: Complete built-in catalog, all languages and batch verification tools

**Files:**
- Create: `app/src/main/assets/mcp/catalog.json`
- Create: `app/src/main/java/com/wangzan101/ultronpro/settings/McpCatalogAssets.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/UltronProApp.kt`
- Create: `app/src/test/java/com/wangzan101/ultronpro/settings/McpCatalogAssetsTest.kt`
- Create: `tools/mcp/check_catalog.py`
- Create: `tools/mcp/tests/test_check_catalog.py`

**Interfaces:**
- Consumes: parser/model for Task 2; `McpServerStore.catalog` for Task 4.
- Produces: `McpCatalogAssets.load(context: Context): McpCatalog`; A single damaged item is recorded and skipped, and other items are not blocked. Directory verification tools output structured JSON reports without writing back to the directory or falsifying verification status.

- [ ] **Step 1: Write failing catalog tests**

Test `bundledCatalogHasAtLeast200UniqueUsablePresets`: Official assets are at least 200, and no damage items are counted.
Test `everyPresetHasAllLocaleCopyAndValidOfficialSource`: All the description / field labels cover the existing UI language; remote entries have evidence of official sources; and stdio packages have source and exact version.
Test `catalogLoaderSkipsOnlyMalformedEntries`: Bad entries do not affect good entries.
Test `checkerSeparatesVerifiedUnreachableAndUnsupported`: The results of no secret initialize/tools/list are authentic and network failure is never written as verified.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.settings.McpCatalogAssetsTest' && python3 -I -m unittest discover -s tools/mcp/tests -p 'test_check_catalog.py' -v`
Expected: FAIL, official directory and tool does not exist.

- [ ] **Step 3: Populate and validate the complete catalog**

Batch organization of 200-300 common service; remote endpoints only receive official, stdio package verification of the source and exact version of /; files are all prepared and cover all UI languages. Use generic categories and common icons, not copy external descriptions. `McpCatalogAssets` loads assets, `UltronProApp` puts directories into `McpServerStore`. The verification tool only sends no secret protocol requests and results are exported separately; unverified entries are not actually verified and are not false.

- [ ] **Step 4: Run tests and the offline/online checks**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.settings.McpCatalogAssetsTest' && python3 -I -m unittest discover -s tools/mcp/tests -p 'test_check_catalog.py' -v`
Expected: PASS。
Run: `python3 -I tools/mcp/check_catalog.py app/src/main/assets/mcp/catalog.json --output <Interim reporting path>`。
The Expected: report distinguishes verified/unreachable/unsupported; the failure item has a real reason and does not block the other item.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/assets/mcp/catalog.json app/src/main/java/com/wangzan101/ultronpro/settings/McpCatalogAssets.kt app/src/main/java/com/wangzan101/ultronpro/UltronProApp.kt app/src/test/java/com/wangzan101/ultronpro/settings/McpCatalogAssetsTest.kt tools/mcp/check_catalog.py tools/mcp/tests/test_check_catalog.py
git commit -m "feat(mcp): bundle the complete guided service catalog"
```

### Task 8: Directory browsing and guided connection UI

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpCatalogScreen.kt`
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpConnectScreen.kt`
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpConnectorState.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpServersScreen.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/ui/SettingsScreen.kt`
- Modify: `app/src/main/res/values*/strings_settings.xml` and necessary `strings_mcp.xml`
- Create: `app/src/test/java/com/wangzan101/ultronpro/mcp/ui/McpConnectorStateTest.kt`
- Modify: `app/src/androidTest/java/com/wangzan101/ultronpro/settings/ui/SettingsScreenTest.kt`

**Interfaces:**
- Consumes: Task 1 confirmed prototype; Task 4/6 connection and confirmation API; Task 7 directory.
- Produces: `McpConnectorState` state flow and actions: `openPreset(id)`, `updateField(id,value)`, `authorize(openBrowser)`, `confirmPackage()`, `connect()`, `cancel()`, `retry()`. The UI does not assemble URL/header/argv itself.

- [ ] **Step 1: Write failing state and UI tests**

State tests Overwrite: Select presets only to load declaration fields, multiple secret input, automatic testing after OAuth has been re-tuned, connection enabled, failed to keep input, undown, stdio package confirmation not matching needs to be reconfirmed.
UI tests overwhelms: empty status entry directory, search for / classification, preset page without URL/transport, custom access visible, number of successful tools, failed retry, return unscreet non-screen input without missing.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.mcp.ui.McpConnectorStateTest' :app:compileDebugAndroidTestKotlin`
Expected: FAIL, Status machine and page do not exist.

- [ ] **Step 3: Implement the approved prototype with existing Compose components**

Keeps the list added on the first page; directory supports search and category; details / connection to / successfully / failed to use the prototype. All the steps can be cancelled, no `rememberSaveable`, amputation state or log is entered in secret; complete new / replacement string syncs all languages.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.mcp.ui.McpConnectorStateTest' :app:assembleDebugAndroidTest -PdevInstall`
Expected: PASS/ was successfully constructed; new string integrity test passed.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/ui app/src/main/java/com/wangzan101/ultronpro/settings/ui/SettingsScreen.kt app/src/main/res app/src/test/java/com/wangzan101/ultronpro/mcp/ui/McpConnectorStateTest.kt app/src/androidTest/java/com/wangzan101/ultronpro/settings/ui/SettingsScreenTest.kt
git commit -m "feat(mcp): add guided service catalog connections"
```

### Task 9: Service management and complete customization page

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpServerManageScreen.kt`
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpCustomServerScreen.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpServersScreen.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpConnectorState.kt`
- Modify: `app/src/main/res/values*/strings_settings.xml`
- Modify: `app/src/test/java/com/wangzan101/ultronpro/mcp/ui/McpConnectorStateTest.kt`
- Modify: `app/src/androidTest/java/com/wangzan101/ultronpro/settings/ui/SettingsScreenTest.kt`

**Interfaces:**
- Produces: Management actions `test`, `setEnabled`, `reauthorize`, `replaceSecrets`, `delete`; customization still outputs the original `McpServerConfig`, and supports all existing advanced fields.

- [ ] **Step 1: Write failing management/custom tests**

Overwrite: View real tools, start-up, retest, re-authorize OAuth, replace only selected secrets, remove all secrets; customize HTTP/SSE/stdio, Bearer/OAuth, confidential request header, stdio secret environment, multi-request head, allowlist, local HTTP, trust note and advanced values can be configured; advanced default folding.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.mcp.ui.McpConnectorStateTest' :app:compileDebugAndroidTestKotlin`
Expected: FAIL, manage / custom page not completed.

- [ ] **Step 3: Implement management and custom flows**

Reuses the confirmed prototype component; customizes and preset store. Deletes the file without falsely stating that the authorization of a third party is withdrawn; the old custom configuration is editable and field-friendly.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.wangzan101.ultronpro.mcp.ui.McpConnectorStateTest' :app:assembleDebugAndroidTest -PdevInstall`
Expected: PASS/ was successfully constructed.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/ui app/src/main/res app/src/test/java/com/wangzan101/ultronpro/mcp/ui/McpConnectorStateTest.kt app/src/androidTest/java/com/wangzan101/ultronpro/settings/ui/SettingsScreenTest.kt
git commit -m "feat(mcp): complete service management and custom setup"
```

### Task 10: Full link regression, real service and real machine acceptance

**Files:**
- Modify only if a reproduced defect requires it; otherwise no new files.

**Interfaces:**
- Consumes: All prerequisite tasks.
- Produces: test evidence, real service compatibility report and real machine acceptance results; do not describe unverified items as passed.

- [ ] **Step 1: Run JVM and catalog regression**

Run: `./gradlew :core:test :app:testDebugUnitTest`
Run: `python3 -I -m unittest discover -s tools/mcp/tests -v`
Expected: PASS; If there is an existing local load sensitive flake, record the original output and judge it as the project has been agreed, without concealment.

- [ ] **Step 2: Run protocol, backup and UI build checks**

Run: `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PdevInstall`
Expected: construction succeeded; old custom MCP, backup recovery and inbound test did not return.

- [ ] **Step 3: Verify representative real services without private user data**

Cover OAuth with a special test account number /, single / secret, extra general fields, uncertified, Node stdio, Python stdio; overwrite wrong keys, unauthorised, refreshed, offline, break pages and large results. Compare the real results with TaskKK8KT reports, failure to fix common root factors only, without special service cases.

- [ ] **Step 4: Run phone smoke tests**

Checking the real machine: Directory Search, OAuth round trip, APIk2KT, multifield, stdio confirm that / cancels the / cache, the real call in the job, the task end process clean-up, backup restoration, vertical / dark and light, RTL and at least one CJK language. Use the core smoke set agreed on the project, without running the full 6 hour package.

- [ ] **Step 5: Final review and commit**

Check that git diff does not contain a secret, interim report or test account number; confirm that all plan items and acceptance results are recorded in good faith

```bash
git add <verified-changed-files>
git commit -m "test(mcp): verify guided catalog connections"
```
