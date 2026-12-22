# Backup & Data (Settings › Backup & Data)

Export all data to a normal ZIP file, or restore it from one of these files. ZIP intentionally does not encrypt: it is a normal file that is handed over to the newly installed.

## Why backup is needed

Key-type data (API Key, account numbers, proxy passwords, unlocked documents, etc.) are encrypted with AndroidKeyStore keys, unmounting them will render them invalid, so the original file cannot be read on the new installation in which the signature is different. The export can only be done while the old installation is still in place: only the KeyStore key in its hand can unseparate them.

## Android system backup and device migration

This is not a secret data (dialogue, memory and user portrait, task summary, active topic, contact and summary, call logs, caller settings, templates and rules, skills, settings, etc.) that is explicitly available and is being taken to a new mobile phone (`AndroidManifest.xml`, `allowBackup`, `res/xml/data_extraction_rules.xml`, Andre 11 and below). These data were also encrypted by KeyStore, which was changed to a clear and deleted key when it was first upgraded.

The system backup is not: the key data (refilled after re-entry), the original notice (encrypted, two days maximum), the call recording, the Linux sandbox, the offline voice pack, the file library attachment, the WebView data; the cloud backup is not accompanied by running records (with an upper limit) and equipment is moved. The key is taken together and exported with the following.

## What did

`BackupEngine`'s files directory and SharedPreferences, untrace each encrypted file with their respective KeyStore keys, and send the message and a `manifest.json` (back-up format version 1) into one ZIP. Import first to verify the whole ZIP (list, version, entry list, path) and re-encode each key with the newly installed KeyStore key.

## What’s in the backup

All files directories and SharedPreferencess except for the following directories, including:

- Service provider and model keys, chat, personality, skills, memory, task running records (excluding screenshots), active service data, and scheduled plans.
- Mini applications and their data (write the database of each mini application back to disk before exporting).
-Bound channel accounts: WeChat, Telegram, Discord, Slack.
- Credentials for connection: token for connecting the computer to the ULTRON-PRO MCP service, relay pairing, MCP server credentials, network proxy and container proxy settings.
- Device unlock credentials (the PIN or password that ULTRON-PRO uses to unlock the phone, if set) and project environment variables.
- Settings, including keys for Internet search/web reading, voice accounts, call history and call settings, device directory settings, and app language.

The above is all well stated in ZIP.

## There is nothing in the backup

- Directories that are large or meaningful only to this phone and are intentionally not backed up (`BackupEngine.excludedDirs`; these directories on the new installation are also retained as they are when importing):
  - `sandbox`: sandbox workspace;
  - `library-attachments`: file library attachments;
  - `voice-models`: offline voice package (re-download after recovery);
  - `call-recordings`: call recording;
  - `runs/*/screens`: Screenshots saved each time the task is run (the running record itself will be backed up).
- Wireless debugging pairing (not in the files directory; pair again after importing) and accessibility service switch (go to Android settings and turn it back on).
- Cache and WebView data (cookies, website storage): they are not in the files directory.

The unsolved service key or encryption preference is overwritten (in the list) `skippedProviderKeys` / `skippedPrefs`) The export is done as usual, and the page says that several jumps have been made. Other encrypted files fail to unopen.

## Limitations

- **128 MB limit. ** An error will occur if the exported data exceeds 128 MB; the import will also reject ZIPs whose content exceeds 128 MB (the entire backup must be read into memory for verification before writing anything).
- **Reject backups of newer versions. ** The exported backup of ULTRON-PRO that is newer than the current installation will not be imported, and the page prompts to upgrade ULTRON-PRO first. Backups whose format version is not recognized are also rejected.
- ** is replaced. When a chat or service is already installed on this table, import to confirm "Replacement"; files that are not available in the backup are deleted (except for directories not backed up on them).
- ** covers files with the same name. ** does not have chats and service providers, but when there are files in the backup that cover documents with different content (value-based, and the rest of the files are specified), import to confirm "import and overwhelm " ; only to change the files in the backup, which is uniquely reserved. The preferences of this machine are different, and can be confirmed and restored with backup. App also writes some status (time zone, updated check records, etc.) so it is restored on used mobile phones, including newly loaded new ones, usually once.

All key contents in ZIP are clear. The page reminds users to keep them safe, not share them, and then delete them after import. They are not uploaded anywhere.

## After importing

Service providers, chats and memories are read once on startup and are slowly in memory, so the restored data is only valid after restarting. The import dialogue box provides a button to close App; users reopen App, rebug the wireless debugging, and re-open the accessibility service.

## code

- `app/src/main/java/com/wangzan101/ultronpro/backup/BackupEngine.kt`: ZIP engine, directories not backed up, encrypted file registration, size limit and manifest. Pure JVM, no Android API is used, single test is run with fake `KeyCipher`.
- `app/src/main/java/com/wangzan101/ultronpro/backup/BackupPrefs.kt`: A unique registration table of SharedPreferences values stored in base64 ciphertext (the entire value is ciphertext, or each value in the JSON object is ciphertext), as well as XML conversion for decryption when exporting and re-encryption when importing.
- `app/src/main/java/com/wangzan101/ultronpro/backup/ui/BackupScreen.kt`: Set the page (exported by the System File Selector; confirmed " All Replace " or " Import and Overwrite " when importing as required by the engine).
- `app/src/test/java/com/wangzan101/ultronpro/backup/BackupEngineTest.kt`: Round trip of two different keys, corrupted ZIP, future format version, overwriting existing data import.
