# Screen map: A clickable page structure diagram for each App, given to the model with APP.md

## Why

ULTRON-PRO now has the ability to write down what has been done as a "route" and to gradually replay it without a model at the beginning of the mission. But the route is a linear path of **: each step of the "back and back anchor" is now thrown out without a cross-mission survival "screen" concept:

- Change a route that has not been completely traveled, even if most of the screens in the middle have been walked, plan the entire route from scratch.
- The wrong screen is only "N" and it says "what screen is left now, how can we get from it?"
- The screen identity is only a rough print of a "package + 3-stable text" and does not have the confidence of "this screen is really what I think it is."

More fundamentally: Many App ** pages are fixed and change only content text **. This fixed structure (which pages, where dots go) is something that the model has to touch from scratch every time -- it should be deposited into a map, and it should be sent to the model along with `APP.md`.

One sentence: ** is getting smarter (knows where he is, can go from there to there, can see the App structure map) and working more and more steadily (known path is not turned over, wrong screen is able to identify and retest)

## What Changes

- Added **One clickable screen image per App**: node = structure page (name + anchor point + level + transfer edge), edge = click navigation (click X on screen A → to screen B). The graph is grown from **Replay Run Record** self-learning and can be reconstructed deterministically and as a whole.
- Screen recognition (identity): replace the current rough match of "Stabilize text in the 3 section before removal" with the "Bones anchor + over + rareness" sort; lower than confidence says "not known" and does not guess. ** only recognizes the skeleton and does not recognize the text ** (the content is unchanged every change).
- Screenshots are injected with `APP.md`: `APP.md` is a text description, screen is a page structure; models go in App to get the "Note + Map" and recognize where they are now to get the "How to get from this screen."
- Playback: Every step of the screen recognition, drop-back screens, and fail to return to "the path that sets on the screen X+ from which it goes" instead of just saying "N step failure".
- Relative navigation: current screen → target screen Find the path in the picture, cut the common prefix, and segment the target that has not been completely traversed.

## Capabilities

### New Capabilities

- `screen-map`: screen map - screen entity storage, deterministic reconstruction from running records, screen recognition (skeleton anchor + rarity + confidence), transfer accounting, relative navigation, merge gate self-test.

### Modified Capabilities

- `replay`: Playback from "Standing the Fixed Route" to "Follow the Chart" - Every step, drop the wrong screen and fail to return the "Current Screen + Available Path".
- Knowledge injection (the step of injecting `APP.md` when entering the App): Inject the screen image (page structure) together, which is complementary to `APP.md` (description).
- The existing before/after anchor points of run record `RunEvent.ActionTarget` continue to be used as raw materials for mapping (see design D4 for whether to expand the capture of more screen fingerprints).

## Impact

- core: New `screenmap` module (screen entity, graphics, recognition, re-engineering, navigation); `Replayer`/`RouteReplay` access recognition and check-off; `RunLearning` finish-out replaying running log long diagrams; `RouteAnchors` Stable Script text extraction for recognition screens; knowledge injection path addition screen sections.
- app: Screen image download (writable knowledge area `files/knowledge/apps/<x>/`, complementary to `APP.md` at the same level), atomic writing + revision verification.
- Behavioural change: more than one step of learning from the backstage after the mission; entry App The text of the article is available in the following pages: N Step failure becomes "Flind down." X"It's a good idea to go here."

Non-Goals and counter-target see design.
