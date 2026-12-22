#Default digital assistant

Users can select ULTRON-PRO as the "default digital assistant" in the Anjo system settings. Then, long-duration power key / (or hand gestures like slides in the corner of the house) calls ULTRON-PRO, and the system also turns the current screen over without suspension capsules. This is the ** additional entry for **: capsule, "question this screen" in the capsule sector, hold on to the speech, and voice recognition on the cell phone belt, regardless of whether ULTRON-PRO is the default digital assistant.

## Components

- **Entrance**(`app/assist/`, the full name registered in the list cannot be changed):
  - `UltronProVoiceInteractionService`: The assistant service recognized by the system does nothing but declares (`res/xml/voice_interaction.xml`: session service, identification service, `supportsAssist`; not called on the lock screen).
  - `UltronProVoiceSessionService`: Create a new `AssistantSession` every time it is called.
  - `UltronProRecognitionService`: Placed recognition service. Andre requires the assistant to carry an identification service. The system replaces the default voice recognition with it when he selects him. It does not recognize, and goes straight back to the client.
- **Function**(`app/assistant/`):
  - `AssistantSession`: The session itself is drawn in the session window provided by the system (no floating window permission is required); the interface is in `assistant/ui/AssistantPanel.kt`.
  - `AssistScreen`: Turn the screen handed over by the system into `CapturedScreen`, which is the same as the capsule.
  - `AssistantRole` / `ui/AssistantRoleRow.kt`: The row in the settings.

## After calling out

1. `onPrepareShow`, this time the system does not give screen structure (`SHOW_WITH_ASSIST`) and screenshot (`SHOW_WITH_SCREENSHOT`), both of which (or at most 2.5 seconds) start to organize the screen. Users turn off "/ with text on screen" in the system settings, and neither of them is given.
2. Collapse (`AssistScreen.build`):
   - App: If there is no `activityComponent` in the front window, use the package name given by the system; ULTRON-PRO itself does not have a screen.
   - Screenshot: The system is not given, or almost completely black (protected page), and is treated as if it was not visible, as if the capsule could not be intercepted. The image is stored as JPEG.
   - Text: First, take text and description from the `AssistStructure` layer and calculate it as an absolute position on the screen (window offset + node position - parent node scroll), replace it with a center point with 0 - 999, password box (type of input or automatic filling hint is password) only "cipher" not word. Pure logic is `core/screen/user/AssistScreenText.kt`, shared with capsule `UserScreenText.lines`.
   - When the text cannot be retrieved (many apps do not fill in the structure), if the accessibility service is turned on, it will read the interface tree in the capsule way (`MainScreenCapture.build`), and if it is not turned on, it will perform native text recognition on the screenshot (up to 4 seconds).
   - When this App is not open to ULTRON-PRO (application access rules), the panel directly asks whether it is allowed or not, which is the same set of options as the capsule.
3. Panel: A thumbnail says "X will be on this screen" and can be "not with". The following is an input box, a microphone and a sending. The microphone is a listening box, and the 300 is pressed and the milliseconds are released; the sounding and capsule are the same `CapsuleTalk`, and the hint of the privileges, the recognition service is not responding is the capsule.
4. Send(`CapsuleController.handIn`,Yes. `capsule/CapsuleHandIn.kt`):Send to `expand()` The conversation in the card that will be started.(This is the one that opens the capsule in the shape of the state entrance.),Same thing with the screen on the screen in this card.(Interrupting while running.ULTRON-PRO Ask you as an answer, and when you're free, follow up on the latest conversation or start a new one.). This is not the same as the "Question this Screen" in the fan:The one who started a new conversation before the end of the mission.,No, not that. The assistant's on the way to the card.(Taking over, confirmation in progress)The dialogue you use when you are free to send. You can use the screen. `chat/UserScreenSend.kt` Deposit, review, open, spell-out.,This capsule is also adjusted. When you learn a skill, stop it with the instructions of the capsule.,A little hint to the point.

## Relationship with speech recognition

After selecting an assistant, the system 's default voice recognition 'is a space service for ULTRON-PRO. To avoid ULTRON-PRO's own hearing:

- `SystemSpeech.services` and `SpeechServiceMic` do not count ULTRON-PRO service.
- When the default recognition is ULTRON-PRO itself (`SystemSpeech.defaultIsSelf`, read `voice_recognition_service` of `Settings.Secure`), `SystemSpeech.attempts` does not try the default entry, but directly tries other services registered on the phone (only one is tried), so the recognition that comes with the phone is still available.
- Known limits: ** Other App** will fail directly when the system default recognition is used until the user has replaced the assistant or selected the default recognition in the system.

## Settings

Set a "Default Number Assistant" at the bottom of the suspended capsule:Show ULTRON-PRO Right now, isn't it?(`RoleManager.isRoleHeld(ROLE_ASSISTANT)`,Look up when returning to page),I ordered the "Auxiliary and Voice Input" that opened the system.,"Affordable" if not,No more settings are open for the front page. App You can't apply for this role yourself.;Internal Assistant(shell)Linked, and then line "Put one key on the embedded assistant",Implementation `cmd role add-role-holder android.app.role.ASSISTANT <Package Name>`,The same effect as the user selects in the system.

## Nothing done

- Don’t use the content (web addresses, structured data) actively handed over to the assistant by the app.
- No shouting on the lock screen; no hot words to wake up.
- The list does not contain a single switch attribute for "Whether Screen Structure / Interception" that is not determined by how or how the name is called.

## Verify

```sh
adb shell cmd role add-role-holder android.app.role.ASSISTANT com.wangzan101.ultronpro
adb shell cmd role get-role-holders android.app.role.ASSISTANT
adb shell cmd voiceinteraction show      # Or long-press power key. / Main Screen Keys
adb shell cmd role remove-role-holder android.app.role.ASSISTANT com.wangzan101.ultronpro
```

Default voice recognition of the cancelled system does not automatically change back to the original system and is re-selected in the system settings when necessary.
