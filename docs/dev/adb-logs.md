# Read the complete running log on the USB-connected mobile phone

`./gradlew :app:assembleLogs` Generate Local Checker Package `app-logs.apk`, displaying name as
**ULTRON-PRO Logs**, the package name is `com.wangzan101.ultronpro.logs`. It uses native debug signatures,
Installs the official ULTRON-PRO side by side without overwhelming the dialogue, key and settings of the original application.

This build opens Android `debuggable`, so the computer that has been debugged by USB can be accessed
`adb run-as` reads the private directory for this application; it does not change access rights for other applications.
Detailed Trace default opens, or can be closed in the settings of ULTRON-PRO. After running, the existing debugging package is available
Logic also transfers `run.json`, `events.jsonl` and amplification mirrors to an external file directory, `runs/`.

Once the model is installed and configured, the mobile phone assistant is assigned a mission to retrieve the records:

```sh
adb -s SERIAL install -r app/build/outputs/apk/logs/app-logs.apk
adb -s SERIAL shell run-as com.wangzan101.ultronpro.logs ls files/runs
python3 tools/pull-logs.py --device SERIAL --output ultronpro-logs.tar
```

Non-PATH adb can be specified by `--adb /absolute/path/to/adb`.
Archive only `files/runs` (summary, tool parameters and results, screenshot) and
`no_backup/harness-traces` (details recorded Trace) does not export model keys or entire application data.
To get a consistent record, export after the mission has been completed
No hidden reflections of the model will be included; unrecorded requests and responses before running cannot be recovered after.

The official version is different from the local package signature and cannot directly cover the installation.
Other build type debug marks, Trace defaults and package names are maintained in the configuration.
