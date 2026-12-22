# Folding screen adaptation

The main interface and the separate file view page are layouted by window space and the break marks reported by Jetpack WindowManager. When windows are not broken and separate and use a column, the system bar and keyboard are still processed from the original page.

| Window | Layout |
| --- | --- |
| The width available is less than 640 dp or less than 480 dp | Use old column pages and chat drawers |
| Available width Zirconium 640 dp, height Zirconium 480 dp | Left is the list of sessions, right is the timer, browser selected for chat or sidebar. Middle lines can be dragged, at least 280 dp on the left, and at least 320 dp on the right |
| A vertically separated chain with at least 280 dp and 360 dp, height ≥ 480 dp | Fixed boundary with a chain, including zero width creases |
| Half-wind horizontal, multiple chains or narrower side of the chain | Layout within the full area with the largest area |

** operating video. The ** double-bar chat places the running image on the left side. The menu cuts back to the list of the sessions, and the "see the image" list returns the preview. The virtual screen of a mobile phone adjusts by the available space to change size, density and receiving image Surface on the same displayId. The long side is up to 2048px, the preview rotates with the application direction, and the same scale is up to 720px. The new regular backscreen follows the main screen size and previews up to 360px on the short side. The web page uses the browser 's own view policy.

** controls. The top state of the ** point or the image in the first-time auto-operation request to take over. After the current action, clicks, slides, returns and input in the image will send the target for this operation. Turn back the top state, and ULTRON-PRO re-observes. Rejects the old coordinates when changing the dimensions. Use the suspended window after the narrow screen, and the taken over task can also be returned from the chat "continues."

**Regression verification. ** JVM use cases cover size breakpoints, hinges, coordinate transformations and control mutexes. Expand `SidebarDestinationsDeviceTest` on the real device to cover sidebar page switching and narrow-width window switching. `InlineScreenControlDeviceTest` verifies dragging columns, maintaining displayId, click input and return on the real virtual screen. The latter use case requires a connected mobile assistant and accessibility services, and input validation uses the native page that comes with the test package.

**Physical posture acceptance. ** `PhysicalFoldDeviceTest` is skipped by default and will only be executed if `physicalFold=true` is explicitly passed in. Applies to devices with `dumpsys device_state` naming physical poses `OPENED`, `CLOSED`, `HALF_OPENED`. First expand the screen horizontally, and then follow the prompts in the log of `adb logcat -s PhysicalFoldCheck` to close the screen and unlock the external screen, keep it at about 90° half-fold, and expand it horizontally again; wait up to three minutes for each posture. The use case retains an unsent draft, checks the single column on the external screen, the title and input box do not cross the hinge when half-folded, and restores the double column after expansion. It reads the physical state and rejects the state override, without calling the simulated fold command. The screenshot is written to `fold-verification/` in the file directory external to the application.

```sh
adb shell am instrument -w -r --no-window-animation \
  -e physicalFold true \
  -e class com.wangzan101.ultronpro.ui.PhysicalFoldDeviceTest \
  com.wangzan101.ultronpro.test/androidx.test.runner.AndroidJUnitRunner
```
