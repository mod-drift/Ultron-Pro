# Third-party notices

## Call function (calls/) implementation

- Source: https://github.com/DzsGatsby/FlashPhone（ULTRON-PRO)
- License: Apache-2.0
- Usage: Call functions (dial, answer, hang up, AI answer, manual takeover, PCM audio bridge, real-time voice client) according to upstream
  Apache-2.0 licence for incorporation, involving:
  - `app/src/main/java/com/wangzan101/ultronpro/calls/`
  - `app/src/main/java/com/wangzan101/ultronpro/cap/phone/shell/ShellCallAudio.kt`
  - `core/src/main/kotlin/com/wangzan101/ultronpro/core/calls/`
  - `app/src/test/java/com/wangzan101/ultronpro/calls/`
  - `app/src/test/java/com/wangzan101/ultronpro/cap/phone/shell/ShellCallAudioTest.kt`
  - `core/src/test/kotlin/com/wangzan101/ultronpro/core/mcp/McpCallToolsTest.kt`
- Modifications:'s default greeting, etc., has been adjusted to ULTRON-PRO's "ULTRON-PRO AI Telephone Assistant", and the test determinations are synchronized.
- Additional port: FlashPhone v1.1.6–v1.1.12 (through `8bcd8d89a20141f47d4d24c61debc42dabaa2676`):
  foreground voice briefing (`calls/briefing/`, `calls/ui/CallVoiceBriefingHost.kt`), call-bound DTMF
  (`CallDtmfExecutor`, `calls/ui/CallDtmfKeypad.kt`), protocol/ASR fixes and their unit/UI tests.
  Adapted to ULTRON-PRO voice profiles, provider interface, existing task form, theme and translations;
  FlashPhone standalone navigation, recording and remote-device services are not included.
- Follow-up port: FlashPhone v1.1.13 (`554e69207de151329f71821f915cde997f8e69fc`),
  per-carrier-call task binding and compact latest-transcript context; adapted to ULTRON-PRO's
  existing call card and transcript role labels, with ownership/lifetime regressions.
- Follow-up port: FlashPhone v1.1.14 (`4f61f27fc3fc7c5b71262e775090ee9724d8bb6b`) and v1.1.15
  (`9b7b8fb75d0323e33a2bdd6a38ebb417b058eb78`, including `b19eed6a73505adbfa766ec6f1e117ae1ed0df78`), background standby
  recovery: a periodic, persisted JobScheduler check (`calls/CallStandbyRecoveryJob.kt`) that re-requests
  only the incoming standby the owner already granted, one start rule shared with the visible-resume
  path (`calls/CallStandbyPolicy.kt`), translated helper guidance, and the blocked-standby notification
  opening the existing standby checklist (`calls/CallStandbyService.kt`, `calls/ui/CallSettingsScreen.kt`,
  `ui/MainActivity.kt`, with `app/src/androidTest/java/com/wangzan101/ultronpro/calls/ui/CallStandbyNotificationRouteTest.kt`).
  Adapted to ULTRON-PRO's split call runtime, full-exit semantics and existing translations, with policy unit tests.
- Follow-up port: FlashPhone v1.1.16 (`2a46887f26a6f09f7fc664702d4e193c0b81e5b4`), dialer and
  call-history interactions: a collapsible dial pad whose keys and backspace edit at the
  cursor/selection (`calls/ui/CallDialNumberEdit.kt`, `calls/ui/CallTaskScreen.kt`), clearing
  the one-off task draft with an in-memory undo, and clearing the history search / resetting
  filters (`calls/ui/CallHistorySection.kt`), with their unit/UI tests. Adapted to ULTRON-PRO's existing
  task form, theme and translations; SIM choice, outgoing review and locked dialling are unchanged.
  FlashPhone's standalone dialer layout, recording storage/playback and persisted drafts are not included.
- Service: Real-time voice walkers selected by the server in the voice directory (volcanic engine, OpenAIK2KT, or standard engine for "Identify + Dialogue Model + Read") with the certificate filled out by the user.

## scrcpy

- Project: https://github.com/Genymobile/scrcpy
- License: Apache-2.0
- Usage: The method of obtaining the system context (ActivityThread/Context disguised as package name) as shell is similar to scrcpy.
  Source file header saver:
  - `app/src/main/java/com/wangzan101/ultronpro/cap/phone/shell/ShellContext.kt`

## Apache Commons Compress

- Project: https://commons.apache.org/
- Artifact: `org.apache.commons:commons-compress:1.28.0`
- License: Apache-2.0
- Usage: Dependent in the form of a library, used for streaming unpacking tar.gz of the sandbox root file system
  (`core/src/main/kotlin/com/wangzan101/ultronpro/core/cap/sandbox/RootfsExtractor.kt`)。
- NOTICE:

```
Apache Commons Compress
Copyright 2002-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## SnakeYAML Engine

- Project: https://bitbucket.org/snakeyaml/snakeyaml-engine
- Artifact: `org.snakeyaml:snakeyaml-engine:2.10`
- License: Apache-2.0
- Usage: Dependent in the form of a library, parsing the YAML in the SKILL.md header when importing other skills
  (`core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/skills/SkillYaml.kt`)。

## Apache Commons Codec

- Project: https://commons.apache.org/
- Artifact: `commons-codec:commons-codec:1.19.0`
- License: Apache-2.0
- Usage: Transitive dependency of Apache Commons Compress.
- NOTICE:

```
Apache Commons Codec
Copyright 2002-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## Apache Commons IO

- Project: https://commons.apache.org/
- Artifact: `commons-io:commons-io:2.20.0`
- License: Apache-2.0
- Usage: Transitive dependency of Apache Commons Compress.
- NOTICE:

```
Apache Commons IO
Copyright 2002-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## Apache Commons Lang

- Project: https://commons.apache.org/
- Artifact: `org.apache.commons:commons-lang3:3.18.0`
- License: Apache-2.0
- Usage: Transitive dependency of Apache Commons Compress.
- NOTICE:

```
Apache Commons Lang
Copyright 2001-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## Kotlin standard library

- Project: https://kotlinlang.org/
- Artifacts: `org.jetbrains.kotlin:kotlin-stdlib:2.1.20`、`kotlin-stdlib-common:2.1.20`、`kotlin-stdlib-jdk7:1.9.10`、
  `kotlin-stdlib-jdk8:1.9.10`;`org.jetbrains:annotations:23.0.0`
- License: Apache-2.0 (according to respective POM)
- Usage: Depend in the form of a library and enter APK.

## kotlinx.coroutines

- Project: https://github.com/Kotlin/kotlinx.coroutines
- Artifacts: `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0`、`kotlinx-coroutines-core-jvm:1.9.0`、`kotlinx-coroutines-android:1.9.0`
- License: Apache-2.0 (according to respective POM)
- Usage: Depend in the form of a library and enter APK.

## kotlinx.serialization

- Project: https://github.com/Kotlin/kotlinx.serialization
- Artifacts: `org.jetbrains.kotlinx:kotlinx-serialization-core:1.7.3`, `kotlinx-serialization-json:1.7.3` (and their `-jvm` variants)
- License: Apache-2.0 (according to respective POM)
- Usage: Depend in the form of a library and enter APK.

## OpenTelemetry

- Project: https://github.com/open-telemetry/opentelemetry-proto-java
- Artifacts: OTLP trace, common, resource and collector schemas from `io.opentelemetry.proto:opentelemetry-proto:1.11.1-alpha` (build-time only).
- License: Apache-2.0
- Usage: Generate lite OTLP trace messages.

## Protocol Buffers

- Project: https://github.com/protocolbuffers/protobuf
- Artifact: `com.google.protobuf:protobuf-javalite:4.36.2`
- License: BSD-3-Clause (see `app/src/main/assets/licenses/Protocol-Buffers.txt`).
- Usage: Official OTLP messages.

## OkHttp

- Project: https://square.github.io/okhttp/
- Artifact: `com.squareup.okhttp3:okhttp:4.12.0`
- License: Apache-2.0 (according to POM)
- Usage: dependency in the form of a library, used to access the model interface.

## Okio

- Project: https://github.com/square/okio/
- Artifacts: `com.squareup.okio:okio:3.6.0`、`okio-jvm:3.6.0`
- License: Apache-2.0 (according to respective POM)
- Usage: OkHttp dependency.

## AndroidX (including Jetpack Compose)

- Project: https://developer.android.com/jetpack/androidx
- License: Apache-2.0 (according to respective POM; `androidx.compose:compose-bom:2024.12.01` is just a version list, without code)
- Artifacts (release all AndroidX components in the runtime classpath):
  - Compose 1.7.6:`compose.runtime:runtime`、`runtime-saveable`;`compose.ui:ui`、`ui-geometry`、`ui-graphics`、`ui-text`、
    `ui-unit`、`ui-util`;`compose.foundation:foundation`、`foundation-layout`;`compose.animation:animation`、`animation-core`;
    `compose.material:material-icons-core`, `material-ripple` (all above containing `-android` variants)
  - `compose.material3:material3:1.3.1`
  - `activity:activity`、`activity-ktx`、`activity-compose`:1.9.3
  - `window:window`, `window-core`:1.3.0 (folding posture and hinge information)
  - `lifecycle:*`(common、common-java8、livedata-core、process、runtime、runtime-compose、runtime-ktx、viewmodel、
    viewmodel-ktx、viewmodel-savedstate):2.8.3
  - `core:core`、`core-ktx`:1.13.1;`annotation:annotation`:1.8.1;`annotation-experimental`:1.4.1;
    `arch.core:core-common`、`core-runtime`:2.2.0;`collection:collection`、`collection-ktx`:1.4.4;
    `savedstate:savedstate`、`savedstate-ktx`:1.2.1;`emoji2:emoji2`:1.3.0;`profileinstaller`:1.3.1;
    `startup:startup-runtime`:1.1.1;`concurrent:concurrent-futures`:1.1.0;`autofill`:1.0.0;
    `customview:customview-poolingcontainer`:1.0.0;`graphics:graphics-path`:1.0.1;`interpolator`:1.0.0;
    `tracing`: 1.0.0; `versionedparcelable`: 1.1.1; `webkit:webkit`: 1.12.1 (internal browser)
- Usage: Interface and system component library, loaded into APK.

## PRoot

- Project: PRoot
- Copyright: Copyright (C) 2015 STMicroelectronics (for the list of authors, see `AUTHORS` in the source code package)
- License: GPL-2.0-or-later, see `licenses/GPL-2.0.txt` for the full text
- Source: https://github.com/proot-me/proot/archive/refs/tags/v5.4.0.tar.gz
- Version: 5.4.0
- SHA-256 (source archive): 29248aac2a7ce10c3bd5ee5602742ec33b2532310ff9cf73b79f3c133e5a5f68
- Usage: Standalone executable program. Compiled from the above source code by `tools/sandbox/build-native.sh` to
  `app/src/main/jniLibs/arm64-v8a/libproot.so` with its loader `libproot_loader.so`, published with APK;
  ULTRON-PRO runs it only in a subprocess, without linking it. Source address, version and validation values are recorded at `tools/sandbox/sources.lock`.
  `libproot.so` does not embed loaders (space only) and runs using `libproot_loader.so` through `PROOT_LOADER`.
- Modifications: Four patches were applied, also released under GPL-2.0-or-later:
  `tools/sandbox/patches/proot-0001-exitkill.patch` (Track options plus `PTRACE_O_EXITKILL`:PRoot kill all tracked processes when exit);
  `tools/sandbox/patches/proot-0002-seccomp-trap-enosys.patch` (repeated from seccomp filter to return with system called by SIGSYS
  `-ENOSYS` and cancel the signal; faccessat2 with only `AT_EACCESS` logo changed to faccessat;
  `tools/sandbox/patches/proot-0003-arm64-new-path-syscalls.patch` (arm64 system call number table added to the new lange call after statx:
  faccessat2、fchmodat2 Make path conversion,execveat、openat2、io_uring_setup, New Mount interfaces and *xattrat/file_*attr Back `-ENOSYS`;
  and amend the cross-border judgement of the call number check;
  When `tools/sandbox/patches/proot-0004-link2symlink-fstat-nonfile.patch` (link2symlink extensions non-file describeors such as fstat conduits, patches, etc
  Do not read uninitialized stat structures, change successful calls to failures.
- Comes with the component uthash (BSD license, Copyright (c) Troy D. Hanson): the PRoot source tree references it as a submodule,
  Only `care` extensions are available; the directory is empty in the source archive, and the ULTRON-PRO is compiled without `care`, so there is no uthash code in `libproot.so`.

## talloc

- Project: talloc (Samba)
- Copyright: Copyright (C) Andrew Tridgell 2004;Copyright (C) Stefan Metzmacher 2006
- License: LGPL-3.0-or-later, see `licenses/LGPL-3.0.txt` for the full text; LGPL-3.0 is an additional clause above GPL-3.0,
  GPL-3.0 full text available at `licenses/GPL-3.0.txt`
- Source: https://www.samba.org/ftp/talloc/talloc-2.4.3.tar.gz
- Version: 2.4.3
- SHA-256 (source archive): dc46c40b9f46bb34dd97fe41f548b0e8b247b77a918576733c528e83abd854dd
- Usage: Only compile `talloc.c` (unmodified) and statically link it into the independent executable program `libproot.so`; ULTRON-PRO itself does not link it.
  All source codes and compiled scripts required for relinking are available at `tools/sandbox/`.

## Alpine Linux

- Project: https://alpinelinux.org/
- Version: 3.22.7 (aarch64 minimal root file system), plus Python 3.12, Node 22, Pillow, pypdf and their dependencies
- License: Each software package has its own license (GPL, LGPL, MIT, BSD, MPL, etc.); see the name, version and license of each software package.
  The "open source permission" page for `app/src/main/assets/runtime/packages.json`, App is also listed individually
- Usage: **Distributed with APK**, file `app/src/main/assets/runtime/rootfs.tar.xz`, by `tools/sandbox/build-runtime.py`
  Generates when `tools/sandbox/runtime/sources.lock` takes and checks signatures from an official source of Alpine; ULTRON-PRO only runs its programs in a sub-process and does not link them.
  GPL/LGPL/MPL Correlation source for packages(Alpine ..and the construction formula and upstream source code)Insert with Every Version `ultronpro-<Version>-gpl-sources.tar.gz`,
  See `tools/sandbox/README.md` for practice.

## Guava ListenableFuture (introduced by AndroidX library)

- Project: https://github.com/google/guava
- Artifact: `com.google.guava:listenablefuture:1.0` — Apache-2.0 (based on Maven POM)
- Usage: Used as a library dependency, its code has not been modified.

## XZ for Java

- Project: https://tukaani.org/xz/java.html
- Version: 1.10(org.tukaani:xz)
- License: 0BSD(BSD Zero Clause License);Copyright (C) The XZ for Java authors and contributors
- Usage: Unzip the built-in operating environment when starting for the first time.

## ZXing

- Project: https://github.com/zxing/zxing
- Artifact: `com.google.zxing:core:3.5.3`
- License: Apache-2.0 (according to Maven POM)
- Usage: Dependent in the form of a library, its code has not been modified; only used to generate WeChat binding QR codes on Android.

## commonmark-java

- Project: https://github.com/commonmark/commonmark-java
- Artifacts: `org.commonmark:commonmark:0.30.1`、`commonmark-ext-gfm-tables:0.30.1`、`commonmark-ext-gfm-strikethrough:0.30.1`
- License: BSD-2-Clause
- Usage: relies on it in library form without changing its code; interpret the Markdown answered in the dialogue into a syntax tree and display it by ULTRON-PRO's own interface code
  (`app/src/main/java/com/wangzan101/ultronpro/ui/MarkdownModel.kt`)。
- License text:

```
Copyright (c) 2015, Atlassian Pty Ltd
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

* Redistributions of source code must retain the above copyright notice, this
  list of conditions and the following disclaimer.

* Redistributions in binary form must reproduce the above copyright notice,
  this list of conditions and the following disclaimer in the documentation
  and/or other materials provided with the distribution.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## xterm.js

- Project: https://github.com/xtermjs/xterm.js
- Version: `@xterm/xterm` 5.5.0, `@xterm/addon-fit` 0.10.0
- License: MIT
- Usage: Terminal emulator for the user terminal page, packaged with the APK in `app/src/main/assets/terminal/`.

```
Copyright (c) 2017-2019, The xterm.js authors (https://github.com/xtermjs/xterm.js)
Copyright (c) 2014-2016, SourceLair Private Company (https://www.sourcelair.com)
Copyright (c) 2012-2013, Christopher Jeffrey (https://github.com/chjj/)

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

## Shizuku API

- Project: https://github.com/RikkaApps/Shizuku-API
- Artifacts: `dev.rikka.shizuku:api:13.1.5`, `dev.rikka.shizuku:provider:13.1.5`
- License: Apache-2.0
- Usage: Library dependency used to optionally bind a local privileged user service when Shizuku is already installed, running, and authorized by the user.
## MCP service brand logo (mcp/mcp-logos.json)

- Source: https://www.npmjs.com/package/simple-icons（Simple Icons, Nailed version 16.38.1 + 14.11.0 + 11.15.0）
- License: 1KT 1.0 (indicated font) and brands (GitHub, Slack, OpenAI, Google, Notion, etc.) are still owned by their respective brands, only for the "connectable services" logo.
- Usage: The brand outline path and official brand color in `app/src/main/assets/mcp/mcp-logos.json` are generated by `tools/mcp/build_logos.py` for `McpLogos` to render as a self-coloring vector icon in the service directory/list/management page.

## MCP service brand logo supplementary set (mcp/mcp-logos.json)

- Source: https://www.npmjs.com/package/@lobehub/icons-static-svg（Lobe Icons, Nailed version 1.106.0）,Only fills an icon set not available AI/Search service (Cohere、Groq、xAI、Tencent Cloud Wait.
- License: MIT; brands remain owned by their respective brands, only for the "connectable services" logo.
- Usage: Same as above, take the single color path from `tools/mcp/build_logos.py` and write it into `app/src/main/assets/mcp/mcp-logos.json`.

```text
MIT License

Copyright (c) 2023 LobeHub

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## sherpa-onnx

- Project: https://github.com/k2-fsa/sherpa-onnx
- Artifact: `sherpa-onnx-static-link-onnxruntime-2.0.3.aar` (GitHub Release v2.0.3, unmodified; placed in `app/libs/sherpa-onnx-2.0.3-static.aar`, SHA-256 see `app/libs/README.md`)
- License: Apache-2.0;Copyright (c) Xiaomi Corporation and the k2-fsa/sherpa-onnx contributors
- Usage: Depends in the form of a library, its code has not been modified; native offline speech recognition (`OfflineRecognizer`). Only the native libraries of arm64-v8a are packaged.

## ONNX Runtime

- Project: https://github.com/microsoft/onnxruntime
- Version: Officially built by sherpa-onnx 2.0.3 and statically linked into `libsherpa-onnx-jni.so`
- License: MIT;Copyright (c) Microsoft Corporation
- Usage: The inference engine of sherpa-onnx, released with sherpa-onnx without modification.

```
MIT License

Copyright (c) Microsoft Corporation

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## SenseVoice Small (offline recognition voice package)

- Project: https://github.com/FunAudioLLM/SenseVoice(FunAudioLLM,Artemisian Laboratory of the Ali Baba Group);ONNX Convert:k2-fsa/sherpa-onnx
- License: FunASR Model License 1.1 (FunASR Model Open Source Agreement 1.1); Copyright (C) 2023-2028 Alibaba Group
- Usage: Not released with APK; after the user chooses to download the `sensevoice-small-int8` voice package in the settings, the model file and this license are saved on the mobile phone for local offline recognition. Model names and provenance are reserved per protocol 2.2.

```
FunASR Model Open Source License Agreement

Version: 1.1

Copyright (C) [2023-2028] [Alibaba Group]. All rights reserved.

Thank you for choosing the FunASR open-source model. The FunASR open-source model includes a range of free and open industrial models for you to use, modify, share, and learn from.

To ensure better community collaboration, we have established the following agreement, and we hope you will read and comply with its terms.
Definitions

In this agreement, [FunASR Software] refers to FunASR open-source model weights and their derivatives, including finetuned models; [You] refers to individuals or organizations using, modifying, sharing, and learning from [FunASR Software].

2 License and Restrictions

2.1 License

You are free to use, copy, modify, and share [FunASR Software] under the terms of this agreement.

2.2 Restrictions

When using, copying, modifying, and sharing [FunASR Software], you must attribute the source and author information and retain relevant model names in [FunASR Software].

3 Responsibility and Risk

[FunASR Software] is provided for reference and learning purposes only, and Alibaba Group assumes no responsibility for any direct or indirect losses resulting from your use or modification of [FunASR Software]. You should assume all risks associated with using and modifying [FunASR Software].

4 Community Conduct Guidelines

4.1 Encouraged Behavior

The community welcomes developers and users to engage in discussions about [FunASR Software]. Participants are encouraged to interact in a friendly, polite, and respectful manner to foster constructive discussion and collaboration.

4.2 Prohibited Behavior

Individual or organizational users shall not engage in unjustified denigration, malicious smearing, or baseless insults against [FunASR Software]. Such behavior is considered a violation of the spirit of community cooperation. If a user is found to be engaging in the prohibited behavior mentioned above, it will be considered an automatic forfeiture of all licenses under this agreement.

5 Termination

If you violate any terms of this agreement, your license will automatically terminate, and you must cease using, copying, modifying, and sharing [FunASR Software].

6 Revisions

This agreement may be updated and revised occasionally. The revised agreement will be published in the official repository of [FunASR Software] and will take effect automatically. Continuing to use, copy, modify, and share [FunASR Software] indicates your acceptance of the revised agreement.

7 Miscellaneous

This agreement is governed by the laws of [Country/Region]. If any provision is deemed illegal, invalid, or unenforceable, that provision shall be considered severed from this agreement, and the remaining provisions shall continue to be valid and binding.

If you have any questions or comments regarding this agreement, please contact us.

Copyright © [2023-2028] [Alibaba Group]. All rights reserved.


Open Source protocol for FunASR models

Version number: 1.1

All rights reserved (C) [2023-2028] [Ali Baba Group]Retention of title.

Thank you for choosing the FunASR open source model. The FunASR open source model contains a series of free and open source industry models that allow you to use, modify, share and learn from the model.

In order to ensure better community cooperation, we have drawn up the following agreement, which we hope you will read carefully and abide by.

1 definition

For the purposes of this agreement, [FunASR software ] means the weight of the FunASR open source model and its derivatives, including those following Finetune; [ you ] means the person or organization that uses, modifys, shares and learns from [FunASR software ].

2 licences and restrictions

2.1 License

You can freely use, copy, modify and share [FunASR software ], subject to this agreement.

2.2 Limit

You must indicate the source and author information when using, copying, modifying and sharing the [FunASR software ], and keep the name of the relevant model in [FunASR software ].

3 Liability and risk taking

[FunASRKT is used only as reference and learning, and does not assume any responsibility for any direct or indirect loss caused by the use or modification of [FunASRKT software ]. You should be personally at risk for the use and modification of [FunASR software ].

4 Community Code of Conduct

4.1. Welcome to the exchange

The community is open to interactive discussions between developers and users on [FunASR software.

4.2 Prohibited Acts

Such actions are considered to be contrary to the spirit of community cooperation.

5 terminated

If you violate any of the terms of this agreement, your permission will automatically terminate and you must stop using, copying, modifying and sharing [FunASR software ].

6 Revision

This agreement may be updated and revised from time to time. The revised protocol will be published at the [FunASR software official repository and will be automatically effective. If you continue to use, copy, modify and share [FunASR, ], you agree to the revised protocol.

7 Other provisions

This Agreement is governed by the law of /, / State. If any clause is found to be unlawful, invalid or unenforceable, it shall be deemed to have been deleted from this Agreement and the rest shall remain valid and binding.

If you have any questions or comments on this agreement, please contact us.

Copyright [2023-2028] [ Aribar Group ]. Retention interest.
```

## Dolphin Base (offline recognition voice package)

- Project: https://github.com/DataoceanAI/Dolphin(DataoceanAI);CTC branch and ONNX conversion:k2-fsa/sherpa-onnx
- License: Apache-2.0;Copyright 2025 DataoceanAI
- Usage: Not released with APK; after the user downloads the `dolphin-base-ctc-int8` voice package, the model file and the full text of the license are saved on the mobile phone for local offline recognition.

## Dolphin Small (offline recognition voice package)

- Project: https://github.com/DataoceanAI/Dolphin(DataoceanAI);CTC branch and ONNX conversion:k2-fsa/sherpa-onnx
- License: Apache-2.0;Copyright 2025 DataoceanAI
- Usage: Not released with APK; after the user downloads the `dolphin-small-ctc-int8` voice package, the model file and the full text of the license are saved on the mobile phone for local offline recognition.

## Whisper (offline recognition voice package)

- Project: https://github.com/openai/whisper;ONNX conversion:k2-fsa/sherpa-onnx
- License: MIT;Copyright (c) 2022 OpenAI
- Usage: Not released with APK; after the user downloads the `whisper-base-int8` or `whisper-small-int8` voice package, the model file and this license are saved on the mobile phone for local offline recognition.

```
MIT License

Copyright (c) 2022 OpenAI

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Tailscale(tsnet) and its Go dependencies

- Project: https://github.com/tailscale/tailscale
- Version: tailscale.com v1.106.4 (see `companions/tailscale/go.sum` for dependent versions)
- Copyright: Copyright (c) 2020 Tailscale Inc & contributors.
- License: BSD-3-Clause; the original license texts of the Go standard library and each dependent module (BSD-3-Clause, MIT, Apache-2.0, etc.) are all included in
  `app/src/main/assets/licenses/Tailscale.txt` (generated by a program compiled by `companions/tailscale/notices.py`).
- Usage: `companions/tailscale` compiled and published with APK by `libultronts.so`, and operated with ULTRON-PRO in subprocesses on a remote page "Use Tailscale"
  Don't link it.

## models.dev

- Project: https://models.dev
- License: MIT
- The model information (text, diagram, tool call, think) embedded in Usage: is generated by models.dev data, which is used only to fill fields not given in the list of service providers ' models:
  - `core/src/main/resources/models/catalog.json` (generated by `tools/models/refresh-catalog.py`)

```
MIT License

Copyright (c) 2025 models.dev

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## jsoup

- Project: https://jsoup.org/
- Artifact: `org.jsoup:jsoup:1.18.3`
- License: MIT
- Usage: Dependent in the form of a library, its code has not been modified; web_fetch parses HTML into readable text when fetching the page directly
  (`core/src/main/kotlin/com/wangzan101/ultronpro/core/search/HtmlReader.kt`)。
- License text:

```
The MIT License

Copyright (c) 2009-2025 Jonathan Hedley <https://jsoup.org/>

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions
of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
IN THE SOFTWARE.
```

## Haze

- Project: https://github.com/chrisbanes/haze
- Artifact: `dev.chrisbanes.haze:haze:1.2.2`
- License: Apache-2.0
- Usage: Dependent in the form of a library, its code has not been modified; the search box at the bottom of the sidebar and the glass effect of the new dialogue (blurring the dialogue list scrolled behind)
  (`app/src/main/java/com/wangzan101/ultronpro/chat/ui/DrawerGlass.kt`)。

## Tesseract4Android

- Project: https://github.com/adaptech-cz/Tesseract4Android
- Artifact: `tesseract4android-4.9.0.aar` (JitPack, unmodified; placed in `app/libs/`, SHA-256 see `app/libs/README.md`)
- License: Apache-2.0; includes Tesseract OCR (Apache-2.0), Leptonica (BSD-2-Clause), libpng (libpng license), libjpeg (IJG license)

## tessdata_fast (uig)

- Project: https://github.com/tesseract-ocr/tessdata_fast
- Artifact: `uig.traineddata` (unmodified; placed in `app/src/main/assets/tessdata/`)
- License: Apache-2.0

## ULTRON-PRO brand asset script

- Source: derivative of the inherited ULTRON-PRO brand script (`tools/brand/build_icons.py`).
- License: Apache-2.0
- Usage: generates the original ULTRON-PRO launcher mark, notification icon, README logo and companion
  logo from Python standard library code. The upstream copyright and license attribution remain in the
  file header (`tools/brand/build_icons.py`).
- Modifications: redrew the mark, palette and product name for ULTRON-PRO; no third-party film artwork.
