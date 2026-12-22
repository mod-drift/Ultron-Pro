# Raw sandbox programme: source, licence and source issuance

The ULTRON-PRO sandbox is accompanied by three executable files, which are installed at `app/src/main/jniLibs/arm64-v8a/` with APK.
ULTRON-PRO only runs them in a sub-process, without linking them.

| Documentation | What is it? | Source | Version | Licence |
|---|---|---|---|---|
| `libproot.so` | PRoot Body, Static Link | `proot` source package in PRoot:`sources.lock`, plus `patches/proot-*.patch`; `talloc` source package in talloc:`sources.lock`, compiled only `talloc.c`, unmodified | PRoot 5.4.0、talloc 2.4.3 | GPL-2.0-or-later(PRoot)、LGPL-3.0-or-later(talloc) |
| `libproot_loader.so` | PRoot loader (static, `-nostdlib`) | Same PRoot source package | 5.4.0 | GPL-2.0-or-later |
| `libultronrun.so` | Sandbox starter for ULTRON-PRO (timeout, grid break, clearing, false terminal) | `app/src/main/cpp/ultronrun/ultronrun.c` | With ULTRON-PRO | MIT |

The full licence and copyright statement (`licenses/THIRD_PARTY_NOTICES.md`) are in the warehouse root directory of `licenses/`.

## Home-borne operating environment

Run environment (Alpine 3.22 filesystem + Python, Node etc.) with APK release
`app/src/main/assets/runtime/rootfs.tar.xz`. The cell phone was unconnected to `files/sandbox/rootfs` at the backstage when it first started.

- `runtime/sources.lock`: The address of the smallest root file system is with SHA-256, as well as the warehouse, version, APKINDEX verification value for each package, SHA-256 for `.apk`.
- `runtime/pip-requires.lock`: wheel (name, version, file name, download address, SHA-256, permission) to bake in `site-packages`. Check SHA-256 when constructing
  , and do not run pip, so neither offline nor re-coding depends on PyPI; re-requesting wheel's own tag after switching to a small Python version. This file and `sources.lock`
  Same is a necessary input for construction, which fails. Lock to list all of these wheel running dependencies: build Python for running environment and platform for each wheel
  `Requires-Dist` from `METADATA` (only without extra), without one, with a different version, or with two dist-infos in the same name, failed
  Because it's a relief. wheel Not like that. pip That's how you pretend to depend.wheel I'll do it. APK Sending the code.,So... `license` is a necessary building field(Remember, wheel
  Your own `METADATA` declaration license: wheel, `runtime-sources.py`, licensed for GPL/LGPL/MPL, will take the same version of sdist into the source package.
- `build-runtime.py`: Download, verify and spell `rootfs.tar.xz` by `sources.lock`. apk: unplugged the package by the layout of apk
  `/lib/apk/db/installed` is also written with a packaged metadata, so apk sees the same database in the operating environment.
  Each `.apk` check: the SHA-256 in the locked file, its own RSA signature (the public key is taken from the nailed minimum root file system), the control sector verification values are the same as APKINDEX;
  Data band and signed `.PKGINFO` - Yes. `datahash` Same. Installed scripts and triggers that are executed on the cell phone must be listed individually. `SCRIPTS_NOT_RUN`
  Otherwise the construction failed.
  Generate both `app/src/main/java/com/wangzan101/ultronpro/cap/sandbox/BundledRuntime.kt` (version, SHA-256, size) and
  `app/src/main/assets/runtime/packages.json` (all packages, versions, licences; open source license page generated from it).
- The product is reproduced by bytes:

```bash
python3 tools/sandbox/build-runtime.py --resolve   # Switch Alpine Redependent after small versions or packages,Rewrite runtime/sources.lock
python3 1KT 5KT Generation rootfs.tar.xz, BundledRuntime.kt, packages.json
python3 1KT --checkK# was regenerated and compared to , or missing products in the warehouse exited 1
```

`build-runtime.py` - Yes. `WANT` I must. core It's... `SANDBOX_PACKAGES` Unanimously(`BundledRuntimeTest` Check)。

`--resolve` uses branch index to rely on closed packages. When the smallest root file system is older than the index, the package is still a version of the root file system in the operating environment
(A `apk` lock in file cannot replace a package with a root file system) So a package that requires an exact version of it failed when `--resolve` directly fails
Also indicate which minirootfs version to switch to.

The operating environment contains `tzdata`. `ProcRunner.env` writes the current IANA time zone of the mobile phone into `TZ` every time it starts
Allows the command line, Python and Node to match the local time with the cell phone and to maintain the summertime and historical deviation rules; the next command is updated when the cell phone switches the time zone.

## Documentation

- `sources.lock`:Lines `Name Version Download Address SHA-256`. Compile and type the source package only with the source package listed here,Check first after download SHA-256。
- `patches/`:Changes to upstream source code,Filename `<Name>-<Serial number>-<Annotations>.patch`,By File Name `patch -p1` Click. Patches follow the modified component licence.
  - `proot-0001-exitkill.patch`: Add `PTRACE_O_EXITKILL` to the tracking options for PRoot. So when PRoot exits (even if killed by SIGKILL), the kernel will kill all the trailed processes and the sandbox command will not continue in the backstage.
  - `proot-0002-seccomp-trap-enosys.patch`: Anzor's seccomp policy for App calls the new system (io_uring, clone3, faccessat2, epoll_pwait2, rseq etc.) and distributes SIGSYS with priority over any filter later on, and the program in the sandbox is killed as soon as it is tested. PRoot changed the return value to `-ENOSYS` at the stop point of this SIGSYS (`si_code == SYS_SECCOMP`) and cancelled the signal and the program went its own way back; arm64 changed the faccessat2 to faccessat (App process is practically the same as valid identity, both equal prices) and the power judgement was still given by the kernel.
  - `proot-0003-arm64-new-path-syscalls.patch`:PRoot 5.4.0 It's... arm64 Call number table only to statx(291),New Call After PRoot I don't recognize him.,When the platform is released, they go straight to the core with unconverted paths.,Do it by host path(For example, musl It's... `faccessat(…, AT_EACCESS)` Try first. faccessat2,Wrong file to judge.). Add these numbers and add them to the PRoot It's... seccomp Track List:faccessat2、fchmodat2 and faccessat、fchmodat Same path to convert;execveat(It'll go around. execve Processing)、openat2(`RESOLVE_*` Rules for the catalogue tree in the sandbox)、io_uring_setup(Path operation is not systematically called)New Mount Interface(open_tree、move_mount、fspick、mount_setattr、open_tree_attr)and setxattrat Wait. *xattrat、file_getattr/file_setattr Return all `-ENOSYS`,Caller back to old caller,By PRoot Normal conversion. Also corrects the cross-border judgment when checking(`index > length` For `>=`)。
  - `proot-0004-link2symlink-fstat-nonfile.patch`: link2symlink expands to `/proc` links of the description when fstat returns as a path to lstat; the original code continues to read the uninitialized stat structure after the failure of the conduits, patches, etc. (`pipe:[…]`) lstat, changing the successful fstat to -1 (EPERM) with the residual value on the stack. Checking the standard describer on startup (node will be directly abort) thus randomly fails. Change to lstat is not processed; `" (deleted)"` suffix is only checked after the link has been read; the link destination returns -errno when it disappears instead of -1.
- `build-native.sh`: Download source code from `sources.lock`, check SHA-256, patch and cross-compile three programs with NDK4KT (API 30).

## Reproduction

```bash
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
tools/sandbox/build-native.sh # compile and overwhelm app/src/main/jniLibs/arm64-v8a/
tools/sandbox/build-native.sh --check   # Only re-formulate and compare the products in the warehouse. SHA-256,Unconsistent exit 1
```

Compiles with a path prefix map and does not write build-id, so the same NDK bytes. Using `--check` to confirm that the binary system in the warehouse is actually from these source codes.

## Send source packages together when APK is published

Every time you publish APK,I'll take it all. `sources.lock` Source packages,`patches/`and compile scripts and licences to be made available `ultronpro-<Version>-gpl-sources.tar.gz`,and APK On the same posting page. Runs in the repository root directory:

```bash
set -euo pipefail   # Any step that fails will stop.,No output of source missing package
VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
NAME=ultronpro-$VERSION-gpl-sources
OUT=build/gpl-sources/$NAME
rm -rf "$OUT" && mkdir -p "$OUT"
while read -r name version url sum; do
  case "$name" in ''|'#'*) continue ;; esac
  curl -fsSL "$url" -o "$OUT/$name-$version.tar.gz"
  echo "$sum  $OUT/$name-$version.tar.gz" | shasum -a 256 -c -
done < tools/sandbox/sources.lock
cp -R tools/sandbox/patches tools/sandbox/sources.lock tools/sandbox/build-native.sh tools/sandbox/README.md "$OUT/"
cp licenses/GPL-2.0.txt licenses/GPL-3.0.txt licenses/LGPL-3.0.txt "$OUT/"
The # construction formula for each GPL/LGPL/MPL package :Alpine nailed to aports recorded in the package submitted ) to ) and to SHA-512 to check ; by SHA-512 one by one
# Burn it in. site-packages It's... copyleft wheel(Permission to write in runtime/pip-requires.lock)Take the same version sdist,Press PyPI It's... SHA-256 Check
python3 tools/sandbox/runtime-sources.py "$OUT/runtime"
cp tools/sandbox/build-runtime.py tools/sandbox/runtime-sources.py app/src/main/assets/runtime/packages.json "$OUT/runtime/"
cp -R tools/sandbox/runtime "$OUT/runtime/lock"
COPYFILE_DISABLE=1 tar -czf "build/gpl-sources/$NAME.tar.gz" -C build/gpl-sources "$NAME"
```

Run and get `build/gpl-sources/ultronpro-<Version>-gpl-sources.tar.gz`. Use this before uploading `tar -tzf` Take a look.,Confirm that there are two source packs inside.`patches/`,
And a directory of each GPL/LGPL/MPL package under `runtime/`, a directory of each copyleft wheel and a source code such as `runtime/SOURCES.txt` (gcc), with a complete package of about hundreds of MB.
