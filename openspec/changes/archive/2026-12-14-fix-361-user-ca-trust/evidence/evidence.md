# fix-361-user-ca-trust real machine verification record

Date: 2026-11-11 . Device: WOW as Mate X2 (TET-AN50, API 31, unlocked) Branch: `fix/361-user-ca-trust` (based on origin/main c8178d21)

## Method

Simulates the intra-business web scene of issue #361, which is on the real machine:

1. Computers. openssl "Inner company." CA」（`CN=ULTRON-PRO Test Internal CA`I'll see you at the prints. ca-fingerprint.txt）+ Server certificate issued by it (%)SAN: IP 127.0.0.1），mock-endpoint.py One up. OpenAI Compatibility HTTPS PeerGET /v1/models、POST /v1/chat/completions(a) Interception 127.0.0.1:8443。
2. `adb reverse tcp:8443 tcp:8443`, ULTRON-PRO on the phone adds a custom service provider to `https://127.0.0.1:8443/v1`, and the link does not depend on WiFi.
3. There is only one variable to contrast: the user CA is not installed (system settings › security › more security settings › encryption and proof › installation from storage devices).

## Timeline

| Time | Steps | Result |
|---|---|---|
| 15:14 | Build a debug packaging machine with repair, adding service providers pointing to a self-signed end (** not loaded with CA**) | ** "Connect failed: cannot connect to this address, check the network and interface address" |
| 15:18 | Install testing CA in system settings, showing `cn=ultronpro test internal ca` in the certificate list (user certificate) | — |
| 15:20 | Retest and save the same App, same address | ** "Connected . 1 Models" **, service provider successfully saved; service received `GET /v1/models` and `POST /v1/chat/completions` (TLS trust chain). The tip "internal-test-model has not been tested: it will not call the tool" was when mock was not returning to tool_calls, which is model capability validation, not related to the certificate; the final date of upgrading mock is still connected |
| 15:26 | Build (additional contrast) delete the same source for `<certificates src="user"/>`, replay the add process | Compose forms are automated and tap has failed to "test and save" many times, without a stable UI conclusion; this contrast is not included in the chain of evidence. Loading the package to end-state validation "connected". Note: "Focus declaration of system anchor, or rejection of CA" is a Android platform documentation and issue author has determined that this is not a valid and credible comparison |

## Conclusion

- The only variable on the fixer package before and after CA is the multiple tests of CA in the user confidence zone, which is changed from "connect failure" to "connected" and the service end log synced certificate - `base-config` adds a port free of CA from the endpoint issued by CA within the enterprise after `<certificates src="user"/>`.
- Public End Return: The service provider of the "Intelligence Spectrot CodingK2KT" for users before and after the CA was "connected to a 12 model" and was not affected.

## Site cleanup (completed)

Test service provider deleted (list of service providers only has the original user entry); test CA removed from user certificate; `/sdcard/Download/ultronpro-test-ca.crt` deleted; `adb reverse` removed; mock endpoint stopped. CA private key only stored on the current machine /tmp, not in library.
