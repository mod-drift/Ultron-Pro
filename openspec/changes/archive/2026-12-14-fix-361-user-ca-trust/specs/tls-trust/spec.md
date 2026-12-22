## ADDED Requirements

### Requirement: Outbound HTTPS trusts user-installed CA

All of App 's exit stations HTTPS connections (model API, web search, download, built-in browser, MCP etc.) are also MUST trusted users ' CA certificates installed in the system settings, allowing the enterprise's intranet to sign the endpoint (internal CA-issued OpenAI compatible services) without root to be connected. The http permit remains unchanged.

#### Scenario: Connect to an endpoint signed by an internal CA
- **WHEN** Users have installed inside the system settings. CA, and configure the self-signing HTTPS It's... OpenAI Compatibility endpoints as service providers
- **THEN** Model connection and conversation transceiver work normally, without certificate verification failure.

#### Scenario: Device without user CA installed
- **WHEN** There are no user-installed CAs on the device
- **THEN** All outbound HTTPS behavior is exactly the same as before the change (only public endpoints that trust the system certificate can still be connected, self-signed endpoints still fail)

#### Scenario: Public endpoints are not affected
- **WHEN** Connect to normal endpoints issued by public CAs such as Let's Encrypt
- **THEN** Certificate verification passed as usual, no additional prompts or downgrades
