#MCP service brand logo

Date: 2026-11-22

## Intention

The MCP service directory / list / management page now uses the generic classification icon (10 Grand Category) and the unified Link icon to distinguish which service is the exact one. Change to the real brand profile of each service + the official brand colour, recognizing it at first sight.

## target / non-target

- Target: Branded remote services display brand outline + official brand colors; unbranded stdio packages and custom servers use existing icons for cover.
- Non-target: do not follow the official press-kit; do not draw graphs online at runtime; do not touch connection logic and secrets; do not add user-visible copy (no 12 language translation burden).

## Constraints

- CLAUDE.md: The brand mark belongs to the respective brand, and the signature is entered in `licenses/THIRD_PARTY_NOTICES.md`; the source of the icon set is not included in the code/documentation/submission information (only in notices).
- The data is on the local machine: the logo is packaged into assets and is not pulled during runtime (it can be used when the network is disconnected, and browsing records will not be leaked).
- The existing UI icon slot is `ImageVector`; the project does not have an image loading library and will not be introduced.

## Scheme (selected: A + official brand color)

- Source: CC0 Brand Icon Set, Crucified Version. `tools/mcp/build_logos.py` is captured in one go and generated `app/src/main/assets/mcp/mcp-logos.json` (`id → {d, color}`), which is separated from `catalog.json` (the catalog is only connected, and the logo is the display layer).
- Rendering: `McpLogos` uses Compose `PathParser` to convert path to `ImageVector` and cache it; the icon slot of the list line is still `ImageVector`, and the changes are converged at the calling site.
- Colour / Dark Mode: The official brand is used. Dark brands (GitHub Black, Slack Purple, Notion Black, etc.) are invisible in dark mode, so logo is placed on ** fixed light tile** (both light colours), brand colouring prospects - the common approach of each App "connected account" page.
- Covert rules: Custom server (without `presetId`) → Link; unbranded stdio package → category icon.

## Leave it to implementers

- 212's plank map (mostly a direct view, few for hand matching, about 22, stdio without slug).
- PathParser → ImageVector construction details, caching, light tile tokens.
- Test: `mcp-logos.json` parsing, slug coverage, fallback path.
