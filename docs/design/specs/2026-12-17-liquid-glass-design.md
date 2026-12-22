# Liquid Glass Design

## Goals and reasons

Align the glass in the interface into a "liquid" language: / panel / control / is a sandglass reductive glass reductive of the same engine, hero face (status card, dialogue box, updated capsule) is dispersed with real refraction + colour. Users have confirmed " liquid " orientation in high-pair demo (three candidates: solid / sand / liquid, selected liquid).

The three glass sets are now fragmented and not the same:

1. `Surfaces.kt` It's... `GlassBar` / `GlassSurface` —— Self-drawn `GraphicsLayer` Background + `BlurEffect(30px)`；
2. `Modifier.glass()` for `chat/ui/DrawerGlass.kt` - Haze library, blur 22dp+ mirror highlight + press the spring (the best look);
3. `about/ui/UpdateGlassSurface.kt` - `RuntimeShader` really reflects (only two capsules on the updated page).

## Scope

- Build a unified set of glass engine and material tokens, and converge the above three sets into the same API.
- Glasses shared components (cards, grouping, status cards, buttons, segments, capsules, input bars, floats) to make the whole app consistent with "liquid".
- Use refraction for the hero surface (status card, dialog box); use blur for the rest.

## non-target

- Do not change the font size, spacing, line height, or rounded corners of the existing token.
- No new default wallpapers; only the "existing background diagram / scrolls behind the glass" is used for glass, and the background colour of the page remains as it stands (following up and re-examining).
- Do not change the 29 functional modules page by page; take effect once through shared components.
- Non-breaking solid color downgrade for devices below Android 12.

## Implementation method

### Engine: Haze as main + RuntimeShader as refraction as auxiliary

- ** main fuzzy engine uses Haze** (which already relies on `dev.chrisbanes.haze:haze:1.2.2`): `HazeState` + `hazeSource` (spect background) + `hazeEffect` (glases). ULTRON-PRO ' s `LocalGlassHaze` allows any component to be near the same glass state, and ** does not need to pass cards by backdrop** — this is the key to the glassing of app without changing the 300+ call point.
- **Refraction (hero) uses `RuntimeShader`**: Use the AGSL refraction + dispersion + saturation of `UpdateGlassSurface`, and feed it a background captured by the local `GraphicsLayer`; it takes effect in Android 13+, otherwise it returns to Haze blur.

### Unified material token

Add `GlassMaterial`（blur / tint / refraction / dispersion / saturation / rim / specularand preset:

- `Bar` (input field/bottom bar/floating button): blur 22, tint dark 0.55 / light white 0.78;
- `Surface` (small glass block): one level more transparent;
- `Panel` (card/group): blur 24, tint 0.62, ensuring the text is readable;
- `Hero` (status card/dialog): blur 12 + refraction 1.35 + dispersion 0.18 + saturation 1.45.

The mirror is tall and the light is a rule: light. = High above white light + Darkness down; Darkness = A white hair wave. Press pressure to flat spring.dampingRatio 0.5 / stiffness 600）。

### Downgrade chain

- Android < 12: solid color card base (current situation);
- Android 12+: Haze;
- Android 13+ and material with refraction: refraction + blur.

## Verify

- After migration, `:app:assembleDebug` passes, and the existing Compose test does not return (the solid-color downgrade path of glass takes the solid color in the test environment).
- The real-time screenshot: Set pages, front pages, chat pages, in the light of the deep /, are all consistent with the "liquid" perception in demo.
