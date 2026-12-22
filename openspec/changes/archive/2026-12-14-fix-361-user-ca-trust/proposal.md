## Why

The existing configuration has provided a comprehensive picture of http (local area network model service), and the HTTPS self-signing route should be aligned with the CA-based certificate, which is less risky (the installation itself requires user-based operation confirmation) for CA installed by the user after the `network_security_config` Visible System Certificate.

## What Changes

- `app/src/main/res/xml/network_security_config.xml`: The trust-anchors of `base-config` is added `<certificates src="user"/>`, and the system certificate is still trusted.
- Updates the comment on XML to explain why the user CA is accepted (the same reason as the precedent for clearly http: the user's own device, its own service).
- Single test: Guard test assertion configuration declares `system` and `user` anchor points at the same time (to prevent future accidental deletion and return to #361).

## Capabilities

### New Capabilities
- `tls-trust`: Which certificate anchors (system + user installation) are trusted for outbound HTTPS connections, covering the certificate trust baseline for all outbound channels such as model API, search, download, browser, etc.

### Modified Capabilities

(N-`openspec/specs/` is currently empty, this is the first specification of the warehouse

## Impact

- Code: Only one statement in `app/src/main/res/xml/network_security_config.xml`, no Kotlin behavior changes; all outbound HTTPS (model API, web search, APK update, browser, MCP, OTLP and other OkHttp channels) trust chain takes effect at the same time.
- Security trade-offs: After accepting CA installed by the user, a person who has been placed with a malicious CA may decode the flow of ULTRON-PRO by an intermediary - without easing the face of the attack (not even encrypted) compared to the existing global http licence, and the installation of CA requires the user to confirm it in the system settings.
- Things not to do: No setting switches (OkHttp client is scattered in 12 places, and the switching range is out of control during runtime; issue #361 plan 2/3 is left to the maintainer when needed); no changes to the core module.
