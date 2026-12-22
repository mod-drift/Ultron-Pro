## Context

`app/src/main/res/xml/network_security_config.xml` Current `base-config``cleartextTrafficPermitted="true"`(for LAN) http Model services are specified; see notes and `LocalHosts` The blogger adds:trust-anchors Declarations only `system`Android Rule: User after visible declaration anchor CA I don't believe it, so I pretended to be a company. CA Not even sign the peer (in the end).#361- Out. HTTPS Multiple corridors (models) API, search, download, browser,MCPOTLPOkHttp Client in 12 Builds separately (although `NetProxy.shared.client()` Pack it up, but not everyone goes through it.”

## Goals / Non-Goals

**Goals:**
- The CA installed by the user is trusted by all outbound HTTPS channels, and self-signed endpoints on the corporate intranet are available without root.
- Minimal changes (one declarative line + comments), no Kotlin networking code is touched.

**Non-Goals:**
- No setting switch / pinned trust by endpoint (issue solution 2/3): The client build is scattered and the hot switching range is out of control during runtime; the maintainer can tighten it on this basis when necessary.
- Leave existing permissions for plaintext http untouched and core modules untouched.

## Decisions

**Add `<certificates src="user"/>` to `base-config` instead of customizing TrustManager at runtime. **
- One statement covering all corridors (including future new clients) is exhaustive; the TrustManager program is being changed to the 12 side by client, and one is a "something that can be linked to no" problem.
- Consistent with existing precedents: http has been configured to provide for "user-building services" in a global context; trusting users CA are the same attitude and smaller liberalization (the installation of CA requires a user to set a positive action confirmation in the system, with a clear zero threshold).
- debug/release share the configuration of main, and debugging activities also benefit from it.

**The guard test is placed in `app/src/test` (Robolectric/JUnit reads resources and parses XML), and does not perform behavioral-level real machine automation. **
- The certificate trust act was resolved by the system network stack to resolve the XML, which could not be created by single measurements; the real machine manual (with a KK1KT → network sign-off endpoint) performed the act validation and the test was only designed to prevent the "future error in deleting this line" from retreating.

## Risks / Trade-offs

- The attack is based on the condition that the assailant is able to install the certificate in the victim ' s equipment system; the explicit authorization, under the same condition, already allows for a direct connection without encryption, and the attack face does not expand. The PR description sets out this balance to the maintainer.
- [Maintainers may prefer to set the switch (default off)] → This change does not conflict with it: when the switch scheme is implemented, the anchor point can be changed back to system and the user can be hung by the switch; explained in the PR.
- [Robolectric parsing resources read to xml/] → xml/ resources can be read in single-scale measurements via `XmlResourceParser` or direct file stream; first verify the path of reading, not be reduced to a determination of reading the document from the relative path of the warehouse (still safeguarding the same fact).

## Migration Plan

Commensurate upon integration, no data migration; roll back = delete the line.
