# Log in with account

The addition of a service provider directory above the list of "entry with an account" opens a small panel and opens a column. ChatGPT、xAI / Grok、OpenRouter Three. The first one pops up the description panel (what happens, what needs to be noted) and then starts login; the last one opens the details of the family after the login: account number, state, available model (renewable), set up as the main model, exit login (only the machine).

Keep ChatGPT login as it is (`core/model/chatgpt/`, authorized code + PKCE, this is the account login of several other families, and the reason why it is not done. The return to this machine (`core/model/oauth/LoopbackCallback.kt`) and PKCE (`core/model/oauth/Pkce.kt`) are shared by ChatGPT and OpenRouter.

Login, encrypted saving, refreshing, and calling home-owned interfaces, separated in four steps. Access tokens, refreshing tokens, not login, not diagnosing information, not entering text other than user code on interfaces. Sessions JSON and APIKK2KT are placed at the same location (`provider-keys.json`) and encrypted in the same set.

## xAI/Grok (device code)

- Read `https://auth.x.ai/.well-known/openid-configuration`. The issuer must be `https://auth.x.ai`, the device code and token address must be https and the host is `auth.x.ai`. Stop if you do not match and request that no other host be sent.
- The scope of the device code (RFC 8628) is `openid profile email offline_access grok-cli:access api:access`. The user opens the verification page in the browser, checks the short code, and the App polls for token exchange. If the host of the verification page is not in the allowed list (`auth.x.ai`, `accounts.x.ai`), the fixed official page will be opened instead.
- The client is the public access point for the xAI official command line tool (public). This is not an application for xAI registration with ULTRON-PRO, which can be restricted, and accounts are at risk of being restricted. The interface indicates before login that no point "continues to login" will not happen.
- Call away xAI own Responses: `https://api.x.ai/v1/responses` (`ResponsesModel`), without converting to a different protocol.
- The new token is replaced with a new one at the same time. The new one is rejected and cannot be used more.
- Login successful but callback HTTP 403: Notes that this subscription slot is not available on this interface (`ModelError.AccountPlanNotAllowed`) do not try again; references to change are included in the detailed pages and in the end of the task xAI It's... API Key。
- Exiting only clears the token on this phone. The authorization in the xAI account must be disconnected by yourself in the xAI account settings (there is no public logout available).

## OpenRouter (Official OAuth PKCE)

OpenRouter Official access to third parties (document:https://openrouter.ai/docs/use-cases/oauth-pkceI've got a normal one. OpenRouter API Key。

- RUN:`LoopbackCallback` Yes. `127.0.0.1` Open the empty port to be picked up and reset to the address written `http://localhost:<Port>/auth/callback`（OpenRouter The blog also shows that the Internet is available at any port.
- Opens the `https://openrouter.ai/auth?callback_url=…&code_challenge=…&code_challenge_method=S256&key_label=ULTRON-PRO&state=…` with the system browser. Verifys the string for each new generation, only on this machine.
- The callback returns `code` and `state`: if the state does not match, it will return 400, and then wait; if there is no code or state (the user refuses on the authorization page), it will be treated as no consent.
- `POST https://openrouter.ai/api/v1/auth/keys`, JSONK2KT, returns to `key`. 403 is a code or a check string that is not valid or that code expired (10 minutes). 400 is not valid. Errors are left with the status code, without the text. Only the result page is returned to the browser.
- Storage method: by OpenRouter Preset to a family OpenAI Compatible service provider (%)`https://openrouter.ai/api/v1`Key And something else. API Key Same thing. `KeyCipher` Encryption Exists `provider-keys.json`;servicers record `signIn = "openrouter"``providers.json` It's... `services[].signIn`) The details show the account login. Authorized and user fill in Key It's... OpenRouter Each one of them.OpenRouter(account login) Key, the only one that can be accessed is the one that has been updated. Key The same.
- Exit login only on the machine Key, the server, the model and the use; interface prompts to the Keys page (`https://openrouter.ai/settings/keys`) to delete the one named ULTRON-PRO.

## Don’t do it

### Claude Subscribe

Anthropic - Write. OAuth Only for its own applications; third-party products Console It's... API Key Or cloud business documents, not allowed to be used by third parties. App Provision Claude.ai Login does not allow subscriptions to be received at their own request.ULTRON-PRO Keep it on. Anthropic Preset Filling API Key。

### MiniMax Account

MiniMax Official documents are not given to third parties App It's... OAuth: No third party was allowed to register its own entry to the client, nor was it publicly available to third parties client_id. The account login that you can find is to borrow a client registered with another client.ULTRON-PRO Don't do it.MiniMax The proper way to give a third party tool in a document is Token Plan（Coding PlanIt's a "Sweet" API KeyYes. ULTRON-PRO Inline MiniMax Preset Filling Key - Yeah.

### Google Account (Gemini)

Google No third-party software allowed to borrow its own tools. OAuth Client goes to the backend. Third party uses AI Studio or Vertex AI It's... API Key。ULTRON-PRO Keep it on. Gemini Preset Filling API Key。
