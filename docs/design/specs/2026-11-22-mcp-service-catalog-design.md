# MCP service directory and guided access

Date: 2026-11-22
Status: Approved (2026-11-22)

## Intention and Why

ULTRON-PRO has been able to connect to a third-party server as a MCP client, but is now required to understand and fill out the name, URL, transfer mode, authentication method, command and advanced parameters. The target is not to redo a MCP client, but to provide a full preset directory over existing capabilities: only API Key can be connected when the user selects the service; it can be customised if no preset exists.

The catalogue does not limit the line range by the first and second batch. The universal access mechanism is only done once, with the services being accessed in bulk, and the first version covers the usual service to the extent possible, with a target size of 200-300 available.

## Target

1. After the user selects the preset service, no URL, transport or understand authentication protocols are required.
2. Three user actions are supported: click authorization, fill in API Key, and uncertified direct connection.
3. Automatically read and default on the real tool directory after a connection has been successfully made; give reasons and implementable next steps when a failure occurs.
4. Customizes the MCP server portal to maintain complete capability, overriding unrecorded directories or services that require self-adjustment.
5. Presets are only a uniform configuration template, and no dedicated connections, tools or hint logic is developed for individual services.
6. Services have been added to test, suspend, reauthorize or change Key, view tools, adjust and delete.

## non-target

- ULTRON-PRO is not changed as a "computer connection" for the MCP server.
- Do not rewrite existing Streamable HTTP, legacy SSE, stdio, OAuth and task tool assembly.
- No online marketplaces, ratings, reviews, third-party uploads or remote directory forced updates.
- There is no guarantee that third-party services will remain online, and the preset quantity is not regarded as a verified quantity.
- No tool lists or tool parameters hard-coded into presets; tools are still discovered by MCP in real time.
- Trusting the instructions, outcome or tool risk note without being built in for the service.

## Anti-target

- One Kotlin branch, dedicated authentication code, or dedicated UI per service.
- Put API Key into URL, command, common configuration or log.
- The user fills in the key but does not verify it as a success.
- Tile URL, transport, tool whitelist, trust annotation and other advanced fields on the first screen.
- Silently change the configured address or key delivery destination after directory update.
- Blocking directories, other services, or tasks from starting due to the failure of a single preset.

## Constraints

- Targeting universal Android; stdio can still only be launched in the Linux sandbox, and unsupported environments must display reasons and setup/usage guidelines.
- Reuse `McpServerStore`, `McpEndpoint`, `McpConnection` and existing task `ResourceScope` life cycle.
- All secrets go into encrypted storage; normal presets and user configurations may not save secrets.
- The remote default only allows the official endpoint of the service provider; the community hosting agent is not used as a secret delivery destination, and users can still choose by themselves through custom paths. stdio can accept official or verifiable and censored packages from sources.
- When the stdio package needs to be downloaded for the first time, the package name, source and version will be displayed first and explicitly confirmed by the user, and then downloaded and cached; do not download silently and try to lock the version.
- The catalog is released with the App and can be browsed offline; the catalog data and descriptions are organized by themselves, and external project text is not copied.
- All newly added user-visible strings cover all existing UI languages of the project; the service proper name does not need to be translated, and the description text must be translated.
- The new UI first provides a local HTML prototype, and then implements it into the App after user confirmation.
- Develop in the worktree branch without touching main; do not change the version number unless it is released.

## Considered options

### Only beautify the existing configuration pop-up window

The changes are minor, but users still need to understand the MCP address, transmission and authentication rules, which do not solve the main problems and do not apply.

### Built-in complete directory + guided authentication + customizable cover (selected)

A generic preset format contains a large number of services; a preset is used to provide connection parameters and authentication rules, and users only complete authorization or fill in keys. Custom path retention capability. The first version of the directory is published with App and does not depend on remote services.

### The first version directly creates the online MCP market

Dynamic updates can be addressed, but the introduction of audits, caches, signatures, supply chains and online availability is beyond current targets and is not.

## Product Design

### 1. MCP Home Page

- Added services are still displayed on the homepage, including connection status, number of real tools, and start and stop switches.
- The main operation is "Add MCP services".
- The empty status provides a browsing service directory and a custom server, and no longer only one empty card is displayed.
- The expiry of a single service does not affect other services; the "all test" is retained.

### 2. Service Catalog

- The first version directly presents the complete catalog, supports search and a small number of common category filters; no rankings or market operations are performed.
- Only the name, brief competency description, category and certification method are displayed for each item.
- Do not display URL, transport, command or tool schemas.
- Directory items have a unified status: available, local environment required, and temporarily unavailable. The reasons for unavailable items can still be viewed and cannot disappear silently.
- The "Customs-based MCP server" is continuously available at the bottom of the page.

### 3. Default details and connections

Details show what the service can do, how it can be certified, the required third-party account / cost tips, and the description of the data that will be sent to the service.

- The main OAuth: button is "Authorized Login " . Opens the system browser and auto-validates and reads the tool when you return to ULTRON-PRO.
- API Key: only shows the key and other required entries for the pre-declaration, access help and "connect and save " ; multiple keys are supported, as well as normal fields such as tenants, areas, and self-build addresses.
- No: Main button is "Conconnection".
- stdio: Do not display commands; only display required fields and local environment status. When a package needs to be downloaded, the package name, source and version are displayed first, and then the user confirms the installation and continues.

Connections can be cancelled. Only handshakes, authentications and tool catalogues can be read successfully into the success page. Success pages show the number of real tools, providing " finish" and "view tool " .

Keep non-confidential drafts and saved configurations in case of failure, with a clear distinction: denial of authorization, invalid keys, network failure, timeout, incompatibility of protocols, non-support of OAuth processes, non-availability of sandbox environments. Provide a retest, re-authorization, modification of keys or access to technical details.

### 4. Custom server

Custom path retains three existing transport and complete authentication capabilities, but is re-tiered:

- Basic area: address or command, authentication information.
- Advanced areas: transport, tool whitelist, local HTTP, trust annotations, timeouts, result preview and cost budget.
- Customized services and default services enter the same `McpServerStore`, and there is no source difference on the task side.

### 5. Service management has been added

Click service to access the management page instead of popup the complete technical form:

- Status, last verification time, tool list.
- Retest, reauthorize/rekey, start and stop.
- Advanced settings and custom parameters.
- Note before deletion that only the configuration in ULTRON-PRO will be removed and the third-party account authorization will not be revoked; if revocation is supported, a clear entrance will be provided but the results will not be forged.

## General technical design

### 1. Versioned default directory

The directory contains a version of the data file, which does not contain secrets

- Stable `id`, display name, description, category and local icon/generic icon.
- transport, and URL or stdio command templates.
- Authentication type: none, OAuth, fields.
- `fields` is an ordered dynamic form: each item has a stable field ID, user label, whether it is secret, whether it is required, checksum help; secret items declare Bearer, specify request headers or environment variables and other delivery targets, and ordinary items can declare template locations such as URL, header, argv or environment variables.
- The default security policy and whether it depends on the stdio environment; the stdio package needs to record the source, package name and version as fixed as possible.
- Optional custom request header templates and OAuth discovery configuration.

The tool catalogue, description and input schema are not preset, but are still found in real-time tools after connection. The preset text is written in your own words.

User Configuration Saves Stable Presets for ID and User Overwrite Items. Subsequent default updates affect only new additions; addresses, transport, authentication destination and command changes are not silent. Non-secret statements can be updated with the version.

### 2. Unified authentication and secret delivery

Complete the generic multi-field and secret targets on the existing Bearer and OAuth:

- A service can declare multiple secret fields and multiple common required fields; the UI only displays the items actually declared by the preset.
- Secrets can be delivered to `Authorization: Bearer …`, a named secret request header, or the stdio process environment variable.
- Normal fields can be filled with pre-declared URLs, request headers, argvs or environment variable templates; secrets must not go into URLs or argvs.

Secret values are stored in encrypted storage by " Service Configuration ID+ field ID " . Normal `headers` continues to have only non-secret values; secret requests cannot fall into this field. stdio launcher gets a visible, minimised set of environmental variables, without inheriting the ULTRON-PRO process or model service provider environment.

OAuth continues to re-use existing discoveries, dynamic registration, PKCE, and back-up and refresh. When a third party does not support the required process, it clearly reports and provides other authentications for the preset declaration; no implicit downgrading to the unsafe end.

### 3. Configuration and connection transactions

Presets the selection to generate normal `McpServerConfig`, followed by a custom-defined authentication and connection path:

```text
Unconfigured → To be authorized / key → Connecting → Connected and Enabled
                              └→ Connection failed ( to modify / retry )
```

- Save configuration, save secret and connection failures must not leave false success status.
- Failed configurations are deactivated and retained by default for easy repair; users can delete them.
- Tasks still only read services that are enabled and actually connectable; the existing 15-second total connection budget and failure isolation remain unchanged.
- Task end, cancellation and failure still close the HTTP session or stdio process by the existing scope.

### 4. Compatibility, backup and update

- The old `mcp-servers.json` will be read according to the custom configuration when there is no preset field, and the original behavior remains unchanged.
- New fields use default values and explicit serialization strategies; old versions must not expose secrets to ordinary fields when reading new configurations.
- Existing encrypted secret backups are extended to new secret types; restoration still needs to be verified through a real connection and is not directly declared available.
- Formatted version of directory snapshot, damaged or unknown entries are skipped and recorded, without affecting other entries.

### 5. Security Boundary

- Default and custom services use the same URL, redirects, private HTTP and OAuth endpoint checks.
- Built-in does not mean trusted: the default is still `Restricted`, and results and instructions are still marked as untrusted.
- High-risk services do not automatically receive payment, confirmation, or other additional authorizations because they are built-in.
- Remote defaults only allow official endpoints; verifiable stdio packages must be sourced, and community hosting proxies are not used as default secret destinations.
- The directory does not contain a custom executable installation script; stdio only starts the declared argv, secrets do not go into the argv.
- When the stdio package needs to be downloaded, the user must first confirm the package name, source and version, and then execute it through the unified package installation/cache path; it is not allowed to include a download command in each preset or download it silently for the first time.
- Directory verification or real service acceptance may not use user private accounts, keys or task content.

## Implement range boundaries

It is expected to touch:

- App’s default directory data, parsing and verification.
- `McpServerStore` / Configuration model for default association, universal secret delivery and OAuth bootstrap reuse.
- The visible environment variable transfer for stdio launcher, the adaptation of sandboxes, and the user-recognized flat package installation and cache path.
- MCP Home, Directory, Details/Connection, Success and Management pages.
- All existing language resources, backup and restore.
- JVM, UI, directory integrity and real service contract testing.

Do not modify the inbound `McpRpc`, the then MCP task tool (later replaced with `McpDeskTools`) or the computer connection permission policy.

## Verification and Acceptance

### Automation

- Directory format, ID uniqueness, URL/command templates, authentication targets, icons and full language integrity.
- Secret storage, request/environment injection, backup and recovery, and log leak prevention for each authentication target; dynamic form and template verification of multiple secrets and common required fields.
- Old configuration migration, damaged directory single item isolation, unknown versions and scheduled updates do not change existing secret destinations.
- OAuth, API Key, no authentication, customization, connection failure/cancel/retry state machine.
- stdio argv does not go through shell, environment whitelist, process and lease cleanup; the package must be confirmed before downloading, cancellation will not be executed, cache reuse is consistent with the version prompt.
- Directories and custom services eventually generate the same `McpConnection`, and the existing Agent tool assembly returns unchanged.
- `:core:test`, `:app:testDebugUnitTest` and related UI/androidTest; run according to existing project conventions.

### Real service acceptance

- The directory is checked for batch, unsecret endpoints and protocols, distinguishing between " certified " and " unverified " and not using the existence of the directory as proof of connection.
- Use a dedicated test account to cover representative services of OAuth, API Key, no authentication and stdio; do not write logic that only one company can use.
- Covers incorrect keys, deauthorization, token refresh, service offline, tool paging and large results.
- Real machine verification of the complete adding process, real calls during tasks, cleanup at the end of tasks, and basic layout of all UI languages.

### User Acceptance Criteria

1. The first version of the preset directory is browsable and searchable, without locking in the service by batch.
2. Preset users do not need to fill in or choose URL.
3. The main operation of the OAuth user is an authorisation; the APIK2KT user defaults to fill only Key.
4. The number of real tools to be shown after success is clear for reasons and the next step.
5. Custom entry retains complete capability.
6. Any individual preset is ineffective without prejudice to other services or tasks.
7. Secret does not appear in directories, general configurations, argv, URL or logs.

## Decision confirmed

1. Use "full built-in directory + custom access" to not only make forms beautiful, but also make first editions of online markets.
2. The first edition did not limit the size of the catalogues in the first / series; the common mechanism was implemented once, and the services were batched and validated.
3. The user simply needs to understand that "the power to fill Key is given with preset, and it is defined without preset."
4. Presets that MCP will not be created to be implemented and will eventually share existing connections and task paths with custom services.
5. Confirms the local HTML prototype before App UI is realized.
6. Remote presets only the official endpoint of the service provider; stdio can receive a certified and reviewed package from an official or source; and community hosting agents are only user-defined and not intended as a predefined secret destination.
7. When stdio packages need to be downloaded, display the name, source and version of the package, and install and cache when the user has clearly confirmed, downloading without any further delay.
8. The default schema and dynamic forms support many secret and common mandatory fields such as tenants, areas, self-built addresses; only the items required for the service are visible to the user.
