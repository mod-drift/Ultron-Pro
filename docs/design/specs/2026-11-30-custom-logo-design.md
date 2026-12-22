# Customize logo (step one: App and floating window)

## Intention

Now logo is written dead. Switching users to their favorite maps, from simple to complex: this step is only to make inside and suspended capsules in App; desktop icons, App names are to be taken later.

## Goals / What not to do

- Target: The user selects a picture from the photo album in the settings, and the places where the ULTRON-PRO logo and the floating capsule are used in the App are replaced with this picture on the spot; the default can be restored.
- Do not do this: Desktop icons (Anzour does not allow to be replaced by arbitrary maps, and is selected later in " preset few" and "fixed shortcuts" routes), small icons in the notice bar (system requires single-chrome cutting), App names. You already have a name, in "Personality Call", the interface text follows the name.
- Do not do it: drag and crop interface manually.

## Practice

The way to carry `ui/theme/SkinImage.kt` is not appropriate:

- ** entrance **: Sets the ›Speak and Appearance, with a `Logo' set below the background picture. No old line "Select a Picture" has been changed; then "Set another" "Recover the Default" with a little preview.
- **Image selection and storage**: Select an image from the system album (`PickVisualMedia.ImageOnly`), cut it into a square in the center, reduce it to 512px, re-encode and save it as `files/logo/logo.webp` (without EXIF). If the picture cannot be read, it will prompt failure, and the original one will not move.
- **Version and Refresh**: `FeatureFlags` saves a logo version number (0 = default) and provides a change stream; if the import is successful, the new version will be restored to the default setting of 0 and the file will be deleted. The interface re-reads the picture according to the version number, and the suspended capsule is refreshed on the spot in the same process.
- **Follow the changes**: logo components in `ui/components/Logo.kt` (capsules, capsule cards, sidebars, and personal assistant pages all use it), chat Nebula center (`chat/ui/AppNebula.kt`), and welcome page (`setup/ui/WelcomeScreen.kt`). Use it if you have a custom image, but not the original image `app/src/main/res/drawable-nodpi/ultronpro_launcher_art.png`.
- **Keep original logo**: About page (`about/ui/AboutScreen.kt`), always use the original logo according to user requirements.

## Test

Only a few entries that prove to be available: read the new chart after import, restore the default and return to the original image. Do you have a real chance to see the suspended capsule changed?

## Left to implementation

Preview of specific styles, string wording (in languages), cache decoder charts (one cache within the `SkinImage` process).
