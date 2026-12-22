# Take over the App on the user screen

The user says, "Help me on this page..." "This App..." when the model calls `phone_take_user_app`. It moves the whole of the App task from the top of the user screen (main screen, display 0) to the virtual screen of ULTRON-PRO, stops on the page that the user is looking at and does not reopen. The model is then read, clicks, enters, and the user's screen is released to continue.

## Process

1. **`phone_take_user_app`**Check the top jobs and their package names with the built-in assistant, skip the desktop, the system interface and the ULTRON-PRO Self. Call it. `moveTask(task, ULTRON-PRO Screen)`When it reaches the top, we'll set it up as the target of this mission. App（`_target`）。
2. ** lid **: The system returns to today's practice when the system is not moving or the task is just gone, and opens the same App (`openApp`) screen on the ULTRON-PRO screen, with the result that "may not be the page just taken by the user". When nothing App is on the main screen, return to `no_user_app`, and model to ask the user which App is.
3. ** finishes the **: The prompting model requires a `ask_user` to ask the user "Play back your screen? " . The user says "Putting `phone_present_to_user`" on. This step is to drop the target (so that the "target is removed" guard pulls it back) and move the task to the top of the main screen; restore the target and report the error as it is.
4. ** does not return to **: When the user does not return, App is treated at the end of the assignment by applying the `phone_app_after_task` leave rule, and is left behind by default.

## code

- core: `cap/phone/UserScreenTools.kt` (TakeUserApp, PresentToUser), `ScreenPort.takeUserApp` / `presentToUser` are unsupported by default. AppAccessScreenPort and LazyPhoneScreen are passed as is.
- app: `cap/phone/a11y/UserAppHandoff.kt`, held by AndroidScreen.
- The original path remains unchanged: `hand_to_user` (temporarily handed over to the user and then brought back), ScreenSpill to pull back the app that pops ULTRON-PRO to the home screen, and finishDisplay at the end of the task.

## Not done yet

Operate in situ on the main screen (no tasks, no direct user screen). Now all actions are directed to the TV0KT virtual screen; this time, the AgentDisplay and the screen-reading whole chain is used only to "open on the ULTRON-PRO screen as usual" on the screen.
