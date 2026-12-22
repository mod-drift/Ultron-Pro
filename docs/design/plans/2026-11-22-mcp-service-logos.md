#MCP service brand logo Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace universal category icons for MCP catalog/list/admin pages with real brand outlines + official brand colors.

**Architecture:** A Python generation script that grabs each preset `path d` + brand color from the pinned version of the CC0 brand icon set, producing `assets/mcp/mcp-logos.json` (`presetId → {d, color}`, separate from catalog.json). The App layer `McpLogos` parses the JSON and uses Compose `PathParser` to lazily load the path into `ImageVector` (cache). If the three pages are hit with `logo(id)`, the brand logo (light tile + self-coloring) will be used, otherwise the existing icon will be returned.

**Tech Stack:** Python 3 (generation script), kotlinx.serialization (parsing), Compose `PathParser`/`ImageVector` (rendering).

**Spec:** `docs/design/specs/2026-11-22-mcp-service-logos-design.md`

## Global Constraints

- Brands belong to their respective brands; icon set sources and license signatures are only written into `licenses/THIRD_PARTY_NOTICES.md`, not code/comments/submission information.
- The logo is packaged into assets and will never be pulled from the Internet during operation (it can be used when disconnected from the Internet, and browsing records will not be leaked).
- The image loading library is not introduced; the icon slot remains `ImageVector`.
- No new user-visible copy (no 12-language translation burden); no connection logic, secrets, and `McpPreset` model fields are touched.
- The official brand color is used as it is; the logo is placed in a fixed light-colored tile (light color in both modes), and the dark brand is still readable in dark mode.
- Bottom line: Return the existing category icon / `UltronProIcons.Link` when `logo(id)` is null (stdio package without slug, custom server).

## Review Focus

1. **The almost white brand is light. tile Up to the top.** → The generator's got the light through the high. hex Press to a lower limit to ensure contrast (test) pin）。
2. **presetId No Match slug** → `logo(id)` Back null, page returns the classification icon, without crash (test) pin `logo(unknown) == null`）。
3. **mcp-logos.json damage / missing field / is illegal hex** → loosely resolves the bad entries, returns the available subsets, and does not fall (test pin).
4. ** custom server (presetId = null) or saved server presetId has no logo** → list / management page returned to `UltronProIcons.Link` (test pin selection logic).
5. ** dark color mode readability ** → tile is always light colour, and icons are coloured (design decision, run-time branch not required).

---

### Task 1: logo generation script and `mcp-logos.json`

**Files:**
- Create: `tools/mcp/build_logos.py`
- Create: `tools/mcp/tests/test_build_logos.py`
- Create (generated, committed): `app/src/main/assets/mcp/mcp-logos.json`

**Interfaces:**
- Consumes: `app/src/main/assets/mcp/catalog.json` (read `presets[].id` and `presets[].name`).
- Produces: `mcp-logos.json`shape `{"formatVersion":1,"logos":{"<presetId>":{"d":"<svg path d>","color":"<6bithex>"}}}`。

- [ ] **Step 1: Write failed test** — `tools/mcp/tests/test_build_logos.py` (`python3 -I -m unittest discover -s tools/mcp/tests -p 'test_build_logos.py'`)

The fixed fixture asserts:
- `slug_for("openai") == "openai"`, `slug_for("google-gemini") == "googlegemini"` (dehyphen lowercase by default), `slug_for("brave-search") == "brave"` (override table coverage).
- `parse_svg('<svg><path d="M0 0"/></svg>') == "M0 0"`; For multiple `<path>`, take the first `d`.
- `clamp_color("FFFFFF")` returns a darker value (the brightness is pushed to the lower limit), `clamp_color("181717")` returns it unchanged.
- End-to-end: Given a fake catalog with only `github`/`filesystem`, `generate(...)` produces `{"github": {...}}` without `filesystem` (no slug skipped).

- [ ] **Step 2: Run confirmation failed**

Run: `python3 -I -m unittest discover -s tools/mcp/tests -p 'test_build_logos.py' -v`
Expected: FAIL (`build_logos` is not defined / ImportError).

- [ ] **Step 3: Implement `tools/mcp/build_logos.py`**

Content (based on `build_catalog.py` style):
- `ICON_SET_VERSION` constant (to nail a recent version, use `unpkg.com/simple-icons@<ver>/` to confirm its existence and write it into the script).
- `SLUG_OVERRIDES: dict[str, str]`（`presetId → Icon Set slug`) + ; Default Rules `presetId.replace("-", "").lowercase()`。
- Download `_data/simple-icons.json` (nailed version) and build `slug → hex` (the slug is obtained by removing non-alphanumeric and lowercase characters from the title, including the `old` of aliases); parse the slug preset by preset, and download `icons/<slug>.svg` if hit, and get `d`.
- `clamp_color(hex)`: If the brightness (such as `0.2126 R + 0.7152 G + 0.0722 B`) exceeds the threshold, it will be darkened proportionally.
- `generate()` writes `app/src/main/assets/mcp/mcp-logos.json`; `--check` is compared with the submitted file and is inconsistent exit 1.

- [ ] **Step 4: Run confirmation + generate product**

Run: `python3 -I -m unittest discover -s tools/mcp/tests -p 'test_build_logos.py' -v` → PASS; `python3 -I tools/mcp/build_logos.py` generation `mcp-logos.json`; `python3 -I tools/mcp/build_logos.py --check` → `ok`. Checking `color` in `mcp-logos.json` is `181717` and `d` starts with `M`.

- [ ] **Step 5: Commit**

```bash
git add tools/mcp/build_logos.py tools/mcp/tests/test_build_logos.py app/src/main/assets/mcp/mcp-logos.json
git commit -m "feat(mcp): Generating service brands logo Assets(mcp-logos.json)"
```

---

### Task 2: `McpLogos` model + parsing + ImageVector construction

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpLogos.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/mcp/ui/McpLogosTest.kt`

**Interfaces:**
- Consumes: Asset `mcp/mcp-logos.json` (Task 1 shape).
- Produces:
  - `data class McpLogoData(val d: String, val color: String)`
  - `class McpLogos(val formatVersion: Int, val logos: Map<String, McpLogoData>)`, accompanied by `parse(text: String): McpLogos` (relaxed, skip bad entries), `load(context: Context): McpLogos`.
  - `fun McpLogos.logo(id: String): ImageVector?`（`PathParser` Construction 24×24 `ImageVector`，`fill = SolidColor(After parsing color)`Internal `mutableMapOf` cache;unknown id / Illegal color Back null）。

- [ ] **Step 1: Write a failing test** — `McpLogosTest.kt`

- Parsing loopback: `McpLogos.parse("""{"formatVersion":1,"logos":{"github":{"d":"M0 0","color":"181717"}}}""").logos["github"] == McpLogoData("M0 0","181717")`.
- Loose parsing: contains an input of `{"d":"","color":"181717"}` and an input of `{"d":"M0 0","color":"zzz"}`. After parsing, these two items are skipped and the rest are retained.
- `logo("github")` is not null and `width == 24.dp && height == 24.dp && viewportWidth == 24f`; `logo("filesystem") == null` (unknown id).
- Color parsing: `color("181717") == Color(0xFF181717)`, `color("zzzzzz")` throws an error or is treated as null (making `logo` return null).

- [ ] **Step 2: Run confirmation failed**

Run: `./gradlew :app:testDebugUnitTest --tests com.wangzan101.ultronpro.mcp.ui.McpLogosTest`
Expected: FAIL (`McpLogos` / `McpLogoData` is not defined).

- [ ] **Step 3: Implement `McpLogos.kt`**

`logo(id)`. The `load(context)` reads `context.assets.open("mcp/mcp-logos.json")`, and the anomaly (file missing / damaged) returns empty `McpLogos`.

- [ ] **Step 4: Run confirmation passed**

Run: `./gradlew :app:testDebugUnitTest --tests com.wangzan101.ultronpro.mcp.ui.McpLogosTest`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpLogos.kt app/src/test/java/com/wangzan101/ultronpro/mcp/ui/McpLogosTest.kt
git commit -m "feat(mcp): McpLogos I'm not gonna do it. logo Yes ImageVector"
```

---

### Task 3: `IconTile` / `ListRow` Brand self-coloring support

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/ui/components/Rows.kt`（`IconTile`、`ListRow`）

**Interfaces:**
- Produces:
  - `IconTile(icon: ImageVector, tone: TileTone = TileTone.Neutral, brand: Boolean = false)`: When `brand=true`, `bg = BrandTileBg` (fixed light color `Color(0xFFF4F4F5)`), `fg = Color.Unspecified` (the rendering vector has its own color); otherwise, `tone.colors(...)` is maintained.
  - `ListRow(icon: ImageVector?, ..., brand: Boolean = false, ...)`: Transparently pass `brand` to `IconTile`.

- [ ] **Step 1: Modify `IconTile`** and add `brand` parameter and `BrandTileBg` constant (semantics above).

- [ ] **Step 2: Modify `ListRow`** and add `brand: Boolean = false` parameter and pass it through (`if (icon != null) IconTile(icon, tone, brand)`).

- [ ] **Step 3: Compilation Verification**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILDK2KT (this task does not have an independent JVM test, behaviour is verified on the Task 4/5 page and machine).

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/ui/components/Rows.kt
git commit -m "feat(ui): IconTile/ListRow Supporting brands is light and light. tile"
```

---

### Task 4: Access the logo on three pages

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpCatalogScreen.kt` (preset line near line 170)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpServersScreen.kt` (line 111 server line)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpServerManageScreen.kt` (line 94 status line)

**Interfaces:**
- Consumes: `McpLogos.load(context)`、`McpLogos.logo(id)`、`ListRow(..., brand = ...)`。
- Rules (three places are consistent): `val logo = presetIdOrNull?.let { logos.logo(it) }`; `ListRow(icon = logo ?: fallbackIcon, brand = logo != null, ...)`.
  - Catalog: `fallbackIcon = McpCategory.icon(McpCategory.of(p))`, key is `p.id`.
  - List: `presetIdOrNull = server.presetId`, `fallbackIcon = UltronProIcons.Link`.
  - Management page: `presetIdOrNull = config.presetId`, `fallbackIcon = UltronProIcons.Link`.
- Per screen `val logos = remember(context) { McpLogos.load(context) }` (`context = LocalContext.current`).

- [ ] **Step 1: Access the catalog page** (`McpCatalogScreen`).

- [ ] **Step 2: Access the list page** (`McpServerList`).

- [ ] **Step 3: Access the management page** (`McpServerManageScreen`).

- [ ] **Step 4: Compile + existing tests**

Run: `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --tests com.wangzan101.ultronpro.settings.McpCatalogAssetsTest`
Expected: BUILDK2KT (an existing catalog test does not return).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpCatalogScreen.kt app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpServersScreen.kt app/src/main/java/com/wangzan101/ultronpro/mcp/ui/McpServerManageScreen.kt
git commit -m "feat(mcp): Contents/List/The management page shows service brands logo"
```

---

### Task 5: Signature notices + real machine verification

**Files:**
- Modify: `licenses/THIRD_PARTY_NOTICES.md`

- [ ] **Step 1: Add signature entry** (Source / License: CC0 / Usage: brand outline glyph in `mcp-logos.json`; indicate that the brand trademark belongs to the respective brand).

- [ ] **Step 2: Build APK**

Run: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 3: Real device verification**

Install to test machine Sets the › MCP server › service directory, confirming that 1 GitHub/Slack/Notion, etc., displays brand profile + brand colour (light tile); 2 A stdio preset (e.g. Filesystem) does not have logo and returns the Terminal/ classification icon; 3 Toddoched colour mode, dark brand (GitHub) is still readable on light tile; 4 already connected to GitHub (if any) in the server list shows logo, custom server display Link.

- [ ] **Step 4: Commit**

```bash
git add licenses/THIRD_PARTY_NOTICES.md
git commit -m "docs: Brand logo Signature of third parties"
```

---

## Self-Review

- **Spec coverage**: Brand outline + brand color (Task 1/2), light tile self-coloring (Task 3), three-page access (Task 4), signature (Task 5), cover-up rules (Task 4 three places + Task 2 `logo==null` test), no Internet access/no reference to image libraries/no touching of model fields (Global Constraints).
- **Type consistency**: `McpLogoData(d, color)`, `McpLogos.parse/load/logo(id): ImageVector?` are defined in Task 2, and are consumed by Task 4 as `logo(it)`, with consistent naming.
- **Review Focus**: 5 pins each to Task 1 (clamp_color), Task 2 (unknown/corrupted/illegal hex), Task 4 (presetId null return Link), Task 3 design (light color tile).
