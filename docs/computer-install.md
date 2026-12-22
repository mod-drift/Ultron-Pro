# Computer CLI / Skill: installation, upgrade and uninstallation

[English](computer-install.en.md) [Connect to Task Command](cli.md) [MCP Configuration](mcp.md)

Use from computer ULTRON-PRO The main entrance is...[Use from computer ULTRON-PRO](computer.md): Pick it up there CLI + Skill Or is it? MCPI'm sorry. USB Or is it? Wi-Fi / VPN Connect. This page only says CLI and Skill How to load, how to upgrade and unload; MCP Clients don't read this. Press [MCP Guide](mcp.md)Configure.

Agent wants to take the fixed minimum path: see [Agent fast path](agent-quickstart.md).

## Before you begin

- Let the computer agent that can execute commands and support Skill use ULTRON-PRO: install [Skill](#skill installation). It comes with a CLI script, so there is no need to install a separate CLI.
- Send tasks in terminal or script: install [CLI] (#cli installation), use `ultronpro` command.

The premise of a mobile phone: APK ([Releases](https://github.com/mod-drift/Ultron-Pro/releases/latest)), has been installed once, has been used to create a model. ** allows only ULTRON-PRO to talk, access and process files without barrier-free access, and does not activate mobile phone assistants, Andre 10, 11, and **; to operate a mobile phone, App, it is necessary to complete a mobile phone operation (Anjo 12+) with a KK1KL.

The next `<tag>` refers to the version label of LD0KL (`v0.1.x` in the page title). The computerend and the APK on the phone use the same version as possible.

## CLI: Installation

Python 3.10+, Git and pipx; ADB connection also needs Android platform-tools. Install:

```bash
pipx install 'git+https://github.com/mod-drift/Ultron-Pro.git@<tag>#subdirectory=companions/ultronpro'
ultronpro --version
```

The package name in pipx is `ultronpro-phone-cli`, and the command is `ultronpro`. CLI has its own version number, which is different from APK. If a warehouse is checked out, it can also be found in the repository root directory `pipx install ./companions/ultronpro`, or it is not installed or run directly by `python3 companions/ultronpro/scripts/ultronpro_cli.py` (Windows with `py -3`).

## CLI: upgrade, rollback and uninstall

Upgrade to new `<tag>`, back to original `<tag>`, overwrite installation with `--force`:

```bash
pipx install --force 'git+https://github.com/mod-drift/Ultron-Pro.git@<tag>#subdirectory=companions/ultronpro'
```

`pipx upgrade` does not switch to another tag, using the command above when changing the version. Unmount:

```bash
pipx uninstall ultronpro-phone-cli
```

## Skill: Installation

Skill is the `companions/ultronpro` folder in the repository: `SKILL.md` tells Agent how to use it, `scripts/ultronpro_cli.py` is a self-carried CLI, which relies only on Python 3.10+ (ADB connection also requires platform-tools).

1. Yes. [Latest release](https://github.com/mod-drift/Ultron-Pro/releases/latest) Download **Source code (zip)** And depress.
2. Put one of them**The whole thing.** `companions/ultronpro` Folder Copy to You Agent The skills inventory of the United Nations Agent Your own description. The result should be `<Directory of skills>/ultronpro/SKILL.md`No more nesting. `ultronpro`。
3. Check for auto-scripts running:

   ```bash
   python3 <Directory of skills>/ultronpro/scripts/ultronpro_cli.py --version   # Windows Use py -3 Replace python3
   ```

4. Reopen the Agent session to confirm that it can see the Skill called `ultronpro`.

When a `ultronpro` command is on the computer, it is given priority by Skill; updating Skill does not update the global CLI, and each maintains it.

## Skill: upgrade, rollback and uninstall

- **Upgrade or rollback**: Move the old `ultronpro` folder outside the skills directory for backup, and then copy the entire `companions/ultronpro` folder of the target version. Do not merge and copy on the old folder.
- **Uninstall**: Only delete the `ultronpro` folder in the skills directory.

You have to reopen the Agent session after the change.

## After installation: connection check

Just pretended. Skill The one below. `ultronpro` Replace `python3 <Directory of skills>/ultronpro/scripts/ultronpro_cli.py`（Windows Use `py -3`）。

Wireless ADB by USB or connected:

```bash
ultronpro devices --json
ultronpro connect --device SERIAL --json
ultronpro doctor --device SERIAL --json
```

Directly via Wi-Fi/Personal Network (first on the mobile phone settings ›  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T › › › › › › › › › › › › › › › › › › › › › › › › › › › › › › ›  T › › › › ›  T  T  T  T  T  T  T  T  T  T  T › ›  T  T › › › › › ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ): ):

```bash
ultronpro --url http://PHONE:8765 --token-file /path/to/private-token-file doctor --json
```

**`connect` and `doctor` Success is not the same as a mission.** They only indicate that the interface is connected and can read the equipment;`doctor` Write the model configuration as unverifiedIt doesn't mean anything. Agent Loaded Skill. To verify the real task, use `ultronpro task run` Send a simple task. Use it again. `ultronpro task wait` Yeah. `done` And check the results. See[Task Command](cli.md#Task Command)。

| phenomena | Processing |
| --- | --- |
| `incompatible_api` | The phone is too old. Errors indicate the ability of the cell phone version and missing: update APK or drop the corresponding parameter by error (e.g. `--request-id`, regularly submitted after removal, only lost breaklines recovered). |
| `stale_connection` | Cell phone restarted, rerun `connect`. |
| `device_selection` | More than one phone online, using `ultronpro devices` to find the serial number and then `--device SERIAL`. |
| `connection_info` | I can't read it. ULTRON-PRO The connection information. ULTRON-PRO Wait: Unlock the phone, open it once. ULTRON-PRO Run after `connect`。 |
| `adb` / `adb_unavailable` | Confirms that adb is in PATH, that the mobile phone is in `adb devices`, that `device` is shown on the phone once and then then the ULTRON-PRO is run again. |
| Agent can't see Skill | Checks whether there is a layer of folders embedded in each folder, and whether `scripts/` is copied together and then re-opens. |

Unmounting computer-end tools does not remove mobile data or close the computer connection on the phone. To stop access, the › settings on the cell phone allow AI to switch through ULTRON-PRO: via USB, via Wi-Fi switch in "Other Connections" ; remote connection at the "Leave Tailscale" page point, and close the "Pilot Access" page on the "Self-Construction Gateway" when building the gateway.
