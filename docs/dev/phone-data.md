# Direct reading and writing of mobile phone data (phonedata)

The model does not open App, and reads and writes about Andre's own data directly: text message, call log, contact, calendar, health (Health Connect), photo / file, notice board, equipment status, location, time of use, installed App, system settings; it also changes switches, pipe App, text messages.

## Tools

| Tools | Risk | What for? |
|---|---|---|
| `phone_data_read` | Read-only | `kind` select category: sms, sms_code, sms_thread, call_log, contacts, contact, calendar, health, media, clipboard, device_status, location, app_usage, app_storage, apps, system_setting, notifications, system_audio |
| `phone_data_write` | Write | sms_insert / sms_mark_read / sms_delete、call_log_delete、contact_save / contact_delete、calendar_save / calendar_delete、health_write、clipboard、system_setting、toggle（wifi、bluetooth、mobile_data、airplane、location、nfc、dnd、auto_rotate）、app（force_stop、clear_data、disable、enable、uninstall、grant、revoke）、screen |
| `sms_send` | Write | Texting with SmsManager, waiting for system sendback, for 30 seconds at most |

- The approval level for deleting, uninstalling, clearing data, and sending text messages is Irreversible, and the approval level for other write operations is Change. You can only uninstall and clear data by asking the user first; sending text messages and deleting a text message/call history/contact/schedule can be done directly (tasks, MCPs, and subtasks started in group chats are not irreversible).
- The results of the write operation all bring back the read fields: `before` / `after` / `expected`, `changed`, `verified`, and `state_change_unconfirmed`, based on which the model determines whether it has been changed or not.
- Text check code: The model is in place when the login is about to pass the check code. App Read after "Access the authentication code" `kind=sms_code`: Look at the latest 2 I'll take it in a minute, and I'll see it every second. `seconds` sec (default) 60The last text message with the authentication code, the sender and the original text, is returned to the last text message.`query` You can only look at one. App or a text message for the service name; the model fills in the code itself. The code recognition rule is in `VerificationCode`(Certification code, verification code, dynamic code,codeOTP Next to the word. 4–8 Bit Numbers. The authentication code is uncoded, all Androids are universal, no settings; the original set is registered first. AppControls ID The SMS login has been decommissioned.
- `from`, `to`, only date written by the cell phone time zone: `from` from the 0 point of the day, `to` until the end of the day (`parseTimeEnd`). `from`, `to` read the same day, and read the whole day. Value and time stamp with time is the same (the unwritten time zone is still the cell phone time zone).

## Notifications and system sounds

- `kind=notifications` reads existing notifications in the notification bar. When the notification access is connected, it is read from the listening service, regardless of whether the active capability is turned on or not; when not connected, the built-in assistant runs `dumpsys notification --noredact` to read it.
- `kind=system_audio` records the sound being played by the mobile phone, `seconds` is 1–600 seconds. The built-in assistant asks the media_projection service as a shell for a screen projection (no pop-up), and uses AudioPlaybackCapture to record, and the speaker will produce sound as usual; if the screen cannot be obtained, REMOTE_SUBMIX will be returned, and the speaker may be silent during recording. The shell on the real Honor phone with Android 14 does not have MANAGE_MEDIA_PROJECTION, but uses REMOTE_SUBMIX.
  - The recorded WAV exists in the "music /ULTRON-PRO", and the model is copied into the workspace with copy_media_to_workspace and handed over to audio_transcribe for transliteration.
  - For apps that declare that they are not allowed to be recorded (allowAudioPlaybackCapture=false), their sounds cannot be recorded.

## Permissions: Enhancement, no regression

- The required permissions are declared in the manifest (READ_SMS, SEND_SMS, call logs, contacts, location, media, MANAGE_EXTERNAL_STORAGE, PACKAGE_USAGE_STATS, WRITE_SETTINGS, QUERY_ALL_PACKAGES, health.*).
- Before each call, `ShellBroker.ensure` allows the embedded assistant (wireless debugging or Shizuku shell identity) to fill the missing privileges with `pm grant` or `appops set`. After the last call, the assistant is not passed after.
- Once the permission operation (appops) is set once, record it and no longer go through the assistant; when reading and writing encounters a SecurityException, you do not believe the record, refill it and try again (the user or the system may have turned it off again).
- When reading installed applications (`apps`, `app_storage`), only ULTRON-PRO itself is not read in the list: there are at least system components on any Android, and only itself is visible, indicating that the system does not allow reading the application list. At this time, a SecurityException is thrown, and the above supplementary authorization is tried again, but it still fails to report `permission_missing`.
- Some systems add the "reading application list" time-bars (`com.android.permission.GET_INSTALLED_APPS`, Nubiya, Mi etc.): When this permission is defined in the system, `Apps`, `Usage` teams include it, which is supplemented by an assistant `pm grant`; the original Anjo not. Nubian Andre does not have this permission, which does not count. The fact on Nubiandra 16: `getInstalledApplications` returns only to itself when no authorization exists, and `queryIntentActivities` (desktop entrance) is not affected.
- Every time the built-in assistant is connected, `PhoneDataAutoGrant` will complete the permissions of each group at once, without occupying a line in the settings.
- If the standard interface cannot be written, the assistant will do it as a shell instead, such as writing SMS libraries for non-default SMS apps, `settings put`, `svc`, `pm`, `cmd`, and `dumpsys notification`.
- When the grant cannot be granted and the assistant is not available, `permission_missing` / `shell_unavailable` will be returned truthfully. The model still operates the App interface at this time. None of the original tools (phone_add_calendar_event, phone_system_command, notices_read) have been touched.

## code

- core: `core/cap/phonedata/PhoneData.kt`, contains tools, PhoneDataPort and capability descriptions; prompts are in `prompts/{tools,entries,capabilities}/phone*`.
- app: `cap/phonedata/`, where AndroidPhoneData is responsible for distribution, ShellBroker is responsible for authorization, and CommsData, CalendarData, HealthData, DeviceData, and NotificationData each manage one type of data.
- Health data goes through the Health Connect that comes with Android 14, without any dependence. The permission description page uses the activity-alias `.HealthPermissionsRationale`. When the manufacturer leaves the data only in its own app, the result is empty, and the model is changed to open that app.
