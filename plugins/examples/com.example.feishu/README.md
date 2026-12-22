# Feishu message (capability package example)

```
manifest.json, with skills, can be installed directly
manifest.full.json plus send tool (webhook); early shape, current verification will be rejected (scripts for .sh, permission for run-scripts, see upper level README)
skills/feishu/SKILL.md
scripts/send.py Tool Script: POST to Flying Book Customised Robotic webhook
build.py Hit zip (Python Standard Library only)
```

## Build

```bash
python plugins/examples/com.example.feishu/build.py
# Only play the skill version:
python plugins/examples/com.example.feishu/build.py --only skill
```

zip entries are used in the same `/`, only manifest, `skills/` and `scripts/` (for tool versions).

## Behavior after installation

### Skills

- The plug-in skill name is `com.example.feishu/feishu`, and `skill_read` can be written as `plugin:com.example.feishu/feishu`.
- After deactivating the plug-in, it will not be found in the next mission; uninstalling it will delete the skill.

### Tools (after changing to current shape)

- manifest - Yes. `send` ♪ Turn into ♪ `plugin_com_example_feishu_send`（`plugin_<id Replace the point with the underlined>_<Toolname>`) , the risk is by `external` Go to the existing clearance.
- Script in App Use in the process `/system/bin/sh <Script> <Parameter File>` Run, parameters JSON Yes. `$ULTRONPRO_ARGS_FILE`(also enters the first parameter) JSON；App Not in the process. python3。
- No plugin settings and plugins secret: webhook/secret is now read from the tool parameters; it is not intended to be entered in the dialogue, as `ultronpro.translate` places on the "Environmental Variables" page, with scripts read from the environment variables.

## Manual verification tool script

```bash
echo '{"webhook":"https://open.feishu.cn/open-apis/bot/v2/hook/xxx","text":"From ULTRON-PRO Test"}' \
  | python plugins/examples/com.example.feishu/scripts/send.py
```

True webhook will send a message; first you confirm the target and content. Scripts do not print webhook/secret, and the last line when you fail is `{"ok": false, "error": ...}`.
