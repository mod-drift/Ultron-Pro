# Custom logo (in-App and floating window) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The user takes a picture of the album in the "Language and Appearance" section, which is a part of the photo album.App Inside and in suspended capsules. ULTRON-PRO Replace the sign with it on the spot so that the default can be restored; the page is kept as it is. logo。

**Architecture:** Copy the background image (`ui/theme/SkinImage.kt`): the image is stored in `files/logo/logo.webp`, `FeatureFlags` stores the version number and provides a change stream; a `rememberUltronProLogoPainter()` reads the image according to the version number, if not, use `R.drawable.ultronpro_launcher_art`, and use it in all places that need to be changed.

**Tech Stack:** Kotlin, Jetpack Compose, `ImageDecoder`, SharedPreferences (`FeatureFlags`), JUnit (`FeatureFlagsCapsuleTest.MemoryPrefs` for app unit testing).

**Spec:** `docs/design/specs/2026-11-30-custom-logo-design.md`

## Global Constraints

- Storage path `files/logo/logo.webp`, square, side length no more than 512px, re-encoded (without EXIF), retain transparency.
- Version number 0 represents the default logo; the preferred key name is `logo_version`.
- The about page (`about/ui/AboutScreen.kt`) will not be changed and will always have the original logo.
- Do not move desktop icons, notification icons, or App names.
- The new string must be entered into all 13 `strings_settings.xml` (`StringResourcesTest` requires the language keys to be consistent, and Chinese characters cannot be left for non-Chinese and Japanese languages).

## Review Focus

1. Large photographs (tens of millions of pixels) should not be overloaded: decoded by the target size (Task 1, real processal step with a large original camera).
2. Vertical or graph → Clocks in squares, with no change (Task1K`squareCrop` test).
3. Version number is still in place but the file is missing (e.g. cleanup, restore backup) returns to the default logo, without showing the blanks (Task 2 Real Steps: Re-introducing after deleting the file).
4. The suspension capsule is showing a change of time or restoring the default → capsule on-site refresh (Task 3 real-time step).
5. Unreadable file tiding hint failed, the original logo did not move (Task2KTK`import` failed to return to false, Task6KToast).

---

### Task 1: Storage - version number and import

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/FeatureFlags.kt` (Add next to the skin section; add the key next to the companion section)
- Create: `app/src/main/java/com/wangzan101/ultronpro/ui/theme/LogoImage.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/settings/FeatureFlagsLogoTest.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/ui/theme/LogoImageTest.kt`

**Interfaces:**
- Produces (`FeatureFlags`): `fun logoVersion(): Long`, `fun logoVersionChanges(): Flow<Long>` (`callbackFlow` + `distinctUntilChanged`, the same as `skinChanges`), `fun setLogoVersion(version: Long)` (`commit()`).
- Produces (`object LogoImage`): `suspend fun import(context: Context, uri: Uri): Boolean`, `fun clear(context: Context)`, `fun load(context: Context, version: Long): ImageBitmap?` (version is 0 or the file cannot be read and returns null; only one copy is cached in the process, according to the version number), `fun squareCrop(width: Int, height: Int): LogoCrop`, `data class LogoCrop(val left: Int, val top: Int, val side: Int)`, `const val SIDE = 512`.

- [ ] **Step 1: Write failed tests**

```kotlin
// FeatureFlagsLogoTest
@Test fun logoVersionDefaultsToZeroAndRoundTrips() {
    val flags = FeatureFlags(MemoryPrefs())
    assertEquals(0L, flags.logoVersion())
    flags.setLogoVersion(42L)
    assertEquals(42L, flags.logoVersion())
}
@Test fun logoVersionChangesEmitsNewVersion() = runBlocking {
    val flags = FeatureFlags(MemoryPrefs())
    val seen = async { flags.logoVersionChanges().take(2).toList() }
    yield(); flags.setLogoVersion(7L)
    assertEquals(listOf(0L, 7L), seen.await())
}

// LogoImageTest
@Test fun squareCropCentersLandscape() = assertEquals(LogoCrop(200, 0, 600), LogoImage.squareCrop(1000, 600))
@Test fun squareCropCentersPortrait() = assertEquals(LogoCrop(0, 200, 600), LogoImage.squareCrop(600, 1000))
@Test fun squareCropKeepsSquare() = assertEquals(LogoCrop(0, 0, 512), LogoImage.squareCrop(512, 512))
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests '*FeatureFlagsLogoTest' --tests '*LogoImageTest'`
Expected: compilation failed (`logoVersion`, `LogoImage` not defined)

- [ ] **Step 3: Implement the three methods of `FeatureFlags` and `LogoImage`**

`import`: `ImageDecoder` to narrow the edge to no more than `SIDE` (software distributor) when decoded, then cut the square by `squareCrop`, `WEBP_LOSSY` (Anjo 11, otherwise `WEBP`) mass 90 writes temporary files renamed; then `setLogoVersion(System.currentTimeMillis())`. Unusual returns to false, the original file remains intact. `clear`: Versions set 0, delete files, and clear caches.

- [ ] **Step 4: Run the test to confirm it passed**

Run: with Step 2
Expected: PASS

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/settings/FeatureFlags.kt app/src/main/java/com/wangzan101/ultronpro/ui/theme/LogoImage.kt app/src/test/java/com/wangzan101/ultronpro/settings/FeatureFlagsLogoTest.kt app/src/test/java/com/wangzan101/ultronpro/ui/theme/LogoImageTest.kt
git commit -m "Custom logo: Deposit and Version Numbers"
```

### Task 2: Display - use variable logos everywhere

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/ui/components/Logo.kt`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/AppNebula.kt:93`
- Modify: `app/src/main/java/com/wangzan101/ultronpro/setup/ui/WelcomeScreen.kt:54`
- Do not change: `app/src/main/java/com/wangzan101/ultronpro/about/ui/AboutScreen.kt`

**Interfaces:**
- Consumes: `FeatureFlags.logoVersionChanges()`, `LogoImage.load(...)` of Task 1.
- Produces: `@Composable fun rememberUltronProLogoPainter(): Painter` (in `Logo.kt`). `UltronProLogo` signature remains unchanged.

- [ ] **Step 1: Add `rememberUltronProLogoPainter()` to `Logo.kt` and use it for `UltronProLogo` instead**

`produceState` at IO thread, get it on `BitmapPainter`, otherwise `painterResource(R.drawable.ultronpro_launcher_art)`.

- [ ] **Step 2: Replace `painterResource(R.drawable.ultronpro_launcher_art)` in `AppNebula.kt` and `WelcomeScreen.kt` with `rememberUltronProLogoPainter()`**

- [ ] **Step 3: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Submit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/ui/components/Logo.kt app/src/main/java/com/wangzan101/ultronpro/chat/ui/AppNebula.kt app/src/main/java/com/wangzan101/ultronpro/setup/ui/WelcomeScreen.kt
git commit -m "Custom logo：App The inside and the suspended capsules are replaced."
```

### Task 3: Set up entrance and real machine verification

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/ui/LanguageScreen.kt` (after the background image group)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/ui/SettingsFocusKey.kt` (add `LOGO`)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/settings/ui/SettingsSearchIndex.kt` (add one according to `BACKGROUND_SKIN`)
- Modify: 13 `app/src/main/res/values*/strings_settings.xml`

**Interfaces:**
- Consumes: Task 1’s `LogoImage.import/clear`, `FeatureFlags.logoVersionChanges()`; Task 2’s `UltronProLogo`.

- [ ] **Step 1: Add string (original Chinese text; literal translation in English and other languages, traditional corresponds to simplified)**

| Keys | # # I'm sorry |
|---|---|
| `logo_group` | Logo |
| `logo_pick` | Select one from the album |
| `logo_change` | Change it |
| `logo_reset` | Restore Default logo |
| `logo_failed` | This picture can't be read |
| `logo_about` | The suspension capsule and logo in App will be replaced with this map, with the desktop icon unchanged. |

- [ ] **Step 2: Yes. `LanguageScreen` - What?Logo* Group**

Line: Never changed `logo_pick`Yes, I did. `logo_change`End of line `UltronProLogo(28.dp)` preview;overdue and one line `logo_reset` Tranquility `LogoImage.clear`;under groups `FooterNote(logo_about)`. Selected `PickVisualMedia.ImageOnly`，`import` Back false Time Toast `logo_failed`. Grouping `focusHighlightTarget(SettingsFocusKey.LOGO)`。

- [ ] **Step 3: Run string and setting related tests**

Run: `./gradlew :app:testDebugUnitTest --tests '*StringResourcesTest' --tests '*Settings*'`
Expected: PASS

- [ ] **Step 4: Real device verification**

Load to tester: Select a large original camera (vertical) plaque setting preview, sidebar, air dialogue nebula, suspension capsules to be replaced by a new map of the square in center; the capsules to be restored by default on the spot; the page always being logo; the `adb shell run-as` to be re-enacted after the `files/logo/logo.webp` has been deleted

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/settings/ui app/src/main/res
git commit -m "Custom logo: Language and appearance available, default restored"
```
