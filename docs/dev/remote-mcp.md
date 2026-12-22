# Self-hosted remote CLI/MCP

First edition scope: single user, single device, single gateway process. HTTPS CLI / MCP Forward, mobile phone active. WSS;cellular Internet portal or additional VPN. The deployment code and English description are available [companions/relay/README.md](../../companions/relay/README.md)。

## Deployment and pairing

Prepares to point to the server's domain name, Docker Compose, TCP 80/443 entry. Do not post the gateway to HTTP 8787 directly to the public network.

```sh
cd companions/relay
cp .env.example .env
# Edit .env, set ULTRONPRO_DOMAIN, fill in only your own domain name, without protocol or path
docker compose build
docker build --target caddy-check .
docker compose run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose up -d
docker compose cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

Viewing the owner-key file privately on this machine. It is a management key, not an KK1KT token, and does not fill in client configuration. Initialization does not overwrite old keys. Caddy requests certificate and represents WebSocket; only Caddy issues host port. Domain name and port must be accessible and data and certificate rolls kept.

Browser Open Gateway HTTPS Address, enter management key, point Create pairing code. The pair is valid for five minutes, only once. Cell phone "set" → Jean. AI Use ULTRON-PRO → Other connections → "Use your own server" point ("Put your own gateway") (remote active) Tailscale You must cancel the old pair before you change your mobile phone.

### The server already has Nginx

When 80/443 is already used by existing Nginx, switch to a separate KK0KL, not merge with the default KK2KT file. Configure the same .env to execute with a fixed project name:

```sh
docker compose -p ultronpro-relay -f compose.nginx.yaml build
docker compose -p ultronpro-relay -f compose.nginx.yaml run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose -p ultronpro-relay -f compose.nginx.yaml up -d
docker compose -p ultronpro-relay -f compose.nginx.yaml cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

Gateways are only posted to servers 127.0.0.1:18787；Nginx Must be on the same host. [nginx.conf.example](../../companions/relay/nginx.conf.example) Replace the domain name and certificate path with the actual value and add the existing as an independent virtual host configuration http Configure. The certificate must cover the domain name and have a smooth loading arrangement after and after renewal. Check the domain name,map Name and 18787 Ports are clear. Again. nginx -t, smooth through reload;only withdraws the new configuration if it fails. Example retained WebSocket Upgrade, close the buffer, proxy retry and forward request visit log.

Follow-up Compose Command to follow the same project name and -f Parameters. Disable the new virtual host on rollback, verify and smooth load NginxAgain. docker compose -p ultronpro-relay -f compose.nginx.yaml down;saving data volumes. Do not change to a public web binding backend or start default in this deployment Compose It's a file. Caddy。

## Client and unified token

The existing `McpSettings` access token is used both for local area networks, remote CLI and MCP. The gateway does not generate, verify, summarize or synchronize the token, only transfers `Authorization` transparently, and each request is verified by a mobile phone `RemoteAccess`. When the local area network switch is closed, the visible remote connection can still be used. USB temporary token continues to be used only for loop access and cannot be accessed remotely.

- MCP: On the phone, "Let's AI Use ULTRON-PRO › Other connections › Copy the Self-Constructed Gateway page point MCP Address or Copy MCP Configure, hand to support customisation Authorization Client to the header of the request, with the `https://Your domain name./mcp`。
- CLI: The connection note for "Letting AI copying the tokens (each copy of a new token) to the computer private file with a connection (when a remote connection is in place, a new AI text is also available with a gateway address).

```sh
chmod 600 /path/to/token
ultronpro connect --url https://ultronpro.example.com --token-file /path/to/token
ultronpro --url https://ultronpro.example.com --token-file /path/to/token doctor
ultronpro --url https://ultronpro.example.com --token-file /path/to/token task list --limit 5
```

Each remote call must be entered into `--url` and `--token-file`; `ultronpro connect` only validates connections and does not save remote configurations. The gateway HTTP interface and LAN access are the same task service and are consistent; MCP has only `ultronpro_send`, `ultronpro_read`, `ultronpro_file` three tools, like LAN, and messages are sent to the dialogue front desk.

### Wake up and unlock via gateway

Remote awakening and locking of the key to the bearers entering the screen on the phone PIN/Password. Passes the gateway, passes the pass. Tailscale Requests and local area networks,USB The same can lighten the screen and unlock (softly).MCP Top ULTRON-PRO The blogger says that the "telephones are unlocked" and that the people are not allowed to use the phone.HTTP Yes. `/api/v1/device`Can you really turn on the screen and unlock the phone? Settings › Cellular Operations The "lightscreen" and "lock" (by default, open) and "show me the way."ULTRON-PRO This switch is used to share your tasks, time jobs, chat software and computer jobs. The screen is in the same line. Remote pages no longer use a chain to unset the lock switch; call back when the light screens are off `disabled`

The old local area network and remote tokens are immediately disabled after the phone changes the access tokens, without having to synchronize the gateway; the client must update the configuration. The assignment belongs to the token (`RemoteOwnership.NETWORK`) instead of the token value, and the new token pattern after the token is used to query, download and export the original assignment; the same is done for USB every time it opens the command (`RemoteOwnership.USB`). Disables the matching only of the device and does not change the access sign; re-matching is still accessible to the client holding the command.

Can't fill out the page version of the request. AIclaude.aiChatGPT Wait! OAuth, authorized service on the mobile phone (`RemoteOAuth`: Gateway forwards only `/.well-known/oauth-protected-resource[/mcp]``/.well-known/oauth-authorization-server` and `/oauth/*`♪ No, no, no, no, no, no, no, no, no, no, no, no, no, no, no, no, no, no, no. OAuth Status. Authorization code + PKCE S256 + Dynamic registration; access to mobile phones is required AI Use ULTRON-PRO › Take a new one. AIThe one in "To fill out the web site, lose the authorized page" 6 We're gonna change the number. We're gonna lose the whole thing. 5 Lock it for one minute. Access the token for one hour, refresh it. 90 The day and duration are changed, only summary is kept, and the same as the access token (see tablets)`RemoteOwnership.NETWORK`;resolved pairing, exit Tailscale ; address of authorized service (issuerWhichever type of extraction is currently used Tailscale Address or gateway address. These paths are to be routed. `ultronpro-relay.v3`: Gateway accepts simultaneously v3v2 Cell phone, just for... v3 Forward authorized path and `Accept-Language`v2 You're not gonna get a phone. MCP/CLI, the authorized page is hinting for upgrade. The gateway will only relax the authorized page CSP(Inline styles, forms, jump back to the client.`/mcp``/api/v1` Uplink Browser Origin The request was still denied by the mobile phone; it is available MCP Use no state JSONNo increase SSE

## Schema and Credential Responsibilities

| Evidence | Use | Keep Location |
| --- | --- | --- |
| Phone Access Cards | Unified CLI / MCP Requesting Rights | User-configated client for secure storage of mobile phones |
| Equipment access documentation | WSS, decoupling | Cell phone encrypted storage, gateway summary |
| Manage Keys | Create pairs, manage decomposition pairs | Gateway private documents, process summaries |

`RemoteAccess.handle` Uniform rights and protocols error, re-entry `RemoteEndpoints`; local listening and remote access to shared task services.LAN Check to keep a private address. Remote request is from a non-return ring source, not obtained USB Permissions. Failed to cool to separate by the caller: the gateway sees the caller address (in the case of a user)IPv4 Address or IPv6 It's... /64 Bring it to the phone, if requested. + Caller counts, separate from the local bug address. A caller misjudges only to cool itself, does not even release the correct token during cooling, does not reveal "right guess" to it. The gateway is all connected to the agent when it is behind the agent. `-trust-proxy`, get the gateway to add the last one from the agent X-Forwarded-For Caller (read only when the direct to the end is a loop or a private address); two Compose The document has been added.Nginx Example `$remote_addr` Overwrites the header. The gateways also count their own management keys, matching and forwarding limit streams according to the same caller.`McpRuntime` Provides a single mobile phone token for remote access, which is denied when remote access is closed; matching itself does not enable remote access.

`RelayGateway` verifys the KK1KT address and matching responses without following a re-direction. The `RelayClient` white list releases `/mcp`, `/api/v1` and `/api/v1/…`. The query and Authorization, Origin, X-ULTRON-PRO-Client and protocol headers are kept independently. End methods, parameters and task privileges are continuously checked by mobile phones. The gateway is not proxy for any URL or TCP.

`RelaySettings` uses an independent Keystore key encryption, atom saving device configuration, and the state stream contains only non-secret fields. `RelayNetwork` sensor network switching, `McpService` follows the front desk service and its permanent notification (no action closed on the notification). App guides the use of existing components, medium and complex resources, switches the guidance to do not change privileges, and reads the tokens when copying.

Gateway Web UI Use Go Templates and Embedded Local CSS/JS, no frame,Node Build or CDN. Colours, fonts, spacing, grouping cards and button size maps App Semantic Values, light colour/Dark and narrow screens. The dictionary covers interfaces, errors, table checking, confirmation boxes. The default following browser is available for selection.cookie Only saves language. Management keys are not filled back, matching management is not stored with browser proof, none JS This may also be submitted and confirmed.

## Disconnect and cancel

Close the channel remotely and immediately and keep matching; close the pairs first, then request the gateway to remove the device identity and keep the offline status when the net is off for retry. Web UI 's "defunct phone pairing" must be confirmed and executed.

Connections are not re-established; each request has a separate number and repeats the number of the connection is not executed. At the same time, the eight requests, the main limit is 1 MiB, query and the head ceilings, the 8 KiB are timed out and the 65 is not re-opened. The cell phone is overloaded and the condition of the cell phone is not waiting for 50 to be oversized.

`device_offline` means no channel available, `delivery_unknown` means that it may have been executed but the results lost; task status should be checked, and no automatically re-issuing, interpolating or unlocking. CLI has a conservative HTTP 5xx report for writing the request. `outcome_unknown` cancels pending the cancellation of the action. Offline does not backlog commands.

## Verification and operation and maintenance

```sh
cd companions/relay
go test -race ./...
go vet ./...
cd ../..
./gradlew :core:test :app:testDebugUnitTest :core:cliTest :core:relayTest
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PdevInstall
```

Cross-language testing starts the real Go gateway, which is used to produce the real Kotlin tunnel and mobile phone recognition call for Python3KT and MCP to verify the sharing of tasks, the uniform token rotation, the USB token rejection and the unmatching. The regular JVM test does not require Go. The interface tests are `RelaySectionTest` and `ConnectAiScreenTest`; the development package is separated from the official version via `devInstall`.

`/healthz` only proves that the gateway process is available and does not represent a mobile phone online. The agent must keep the Host, WebSocket and protocol header, overwhelming X-Forwarded-For with a caller address, exceeding the time of 65 seconds, and disables the request for automatic retry. The default does not record the body or the document, and the reverse agent must do so. Backup contains the device identity, and restoration of the old backup may restore the device that was revoked; management key rotation is to be restarted after replacing a private file, without changing the mobile phone command.

HTTPS terminates at gateway / agent, which technically reads the header and mission content, using a credible gateway; the program is a transparent transfer of cell phone rights, not a end-to-end encryption of the client's end-to-end to the mobile phone. PIN/ passwords are still only processed on the phone. Android backstage restrictions, forced stop, grid break and restart affect usability, and require separate authentication certificates, stand-by, network switching and first unlocking restrictions.

## Use Tailscale (without server)

The default method for the "Lear Connection" page (the other is the above-up self-built gateway), code in [companions/tailscale](../../companions/tailscale/README.md). When building, `:app:tailscaleBinary` uses Go to compile it as arm64 APK, ULTRON-PRO (`TailscaleNode`) to run it as a subprocess from nativeLibraryDir:

- Subprocesses tsnet Add Users' own tailnet，`ListenFunnel(":443")` Get the Internet. https(Certificate on phone) Let's Encrypt (Appliced) ULTRON-PRO Only listening. 127.0.0.1 Random port entry, with the keys and keys to the confidentiality given at startup Funnel The real caller address; entry is not recognized as a key. 403。
- The request is delivered to the same gate as the gateway:`RemoteOAuth` → `RemoteAccess`(LAN access tokens or OAuth The token. I don't recognize it. USB A token)→ `RemoteEndpoints`, history and screen capability are the same as the local area network, and the flash screen and unlock are only on the "light screen and unlock" switch. The address of the other side is recorded as 0.0.0.0Source `relay|Caller`, cooling and task record separated by caller.
- Events go through the JSON line of stdout (login / funnel / ready / error / loggedOut), network and logout go through stdin; stdin will exit when the child process is closed, and will not live longer than ULTRON-PRO. The Android 11 starter process cannot read the network card and DNS. `TailscaleNetwork` hands it over from the LinkProperties of the default network. When changing the network, it hands it over again and the child process rebinds it.
- The subprocess is accidentally exited by a single minute between the start of the 2 seconds; login status is `noBackupFilesDir/tailscale`, without backup. The `exit Tailscale' allows the subprocess to cancel the device and then delete the directory.
- Set on `settings/remote-tailscale.json`: using Tailscale or building a switch, switch (opened only after a "login to Tailscale" has been clicked and closed when exiting; entering a remote page does not automatically open).
- The original text of the third-party license is generated from `companions/tailscale/notices.py` to `assets/licenses/Tailscale.txt` according to the compiled program, change `go.mod` and rerun.
