# fix-314 Forensics

## 2026-11-18 End-to-end actual test (simulating old mobile phone HTTP service)

Simulate `GET /api/v1` returns `server_version=0.1.33`, `capabilities=["tasks","task_steer"]`:

```
$ ultronpro … --json task run --goal test --request-id 00000000-0000-4000-8000-000000000001
{"error":{"code":"incompatible_api","message":"The ULTRON-PRO app on the phone (version 0.1.33) does not advertise 'task_recovery'. Rerun without --request-id to submit anyway, or update ULTRON-PRO on the phone to keep requests recoverable.","capability":"task_recovery","server_version":"0.1.33"}}
exit=2

$ ultronpro … --json task export t1
{"error":{"code":"incompatible_api","message":"The ULTRON-PRO app on the phone (version 0.1.33) does not advertise 'run_export'. Update ULTRON-PRO on the phone to export runs.","capability":"run_export","server_version":"0.1.33"}}
exit=2
```

Compare the old text (one sentence only):
- Old:`"Update the phone app to submit a recoverable request."`
- Old:`"This ULTRON-PRO APK does not support run export."`

## Single test

`python3 -m unittest discover -s companions/ultronpro/tests`: All 89 over (including new 2 examples and 3 claims).
