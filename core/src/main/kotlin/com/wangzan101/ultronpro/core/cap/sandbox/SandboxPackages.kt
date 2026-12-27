package com.wangzan101.ultronpro.core.cap.sandbox

/**
 * Packages installed in the runtime environment generally fall into several categories: Python and Node runtime environments (along with pip, npm, and other packaging tools); Packages for handling documents and pictures
 * (All the skills needed in the script list `apk:` are here, such as py3-pypdf for PDF word retrieval, as well as poppler-utils, py3-pillow, and Chinese fonts);
 * Common command-line tools (curl, zip, git, jq, etc.); And the tzdata required to follow the phone's time zone. The list is the one below, with notes not listed individually.
 * All are installed in the built-in runtime environment during building in Alpine 3.22's main/community
 * (The WANT in tools/sandbox/build-runtime.py matches this, checked by BundledRuntimeTest).
 */
val SANDBOX_PACKAGES: List<String> = listOf(
    "python3", "nodejs", "npm", "py3-pillow", "py3-pypdf", "tzdata",
    "py3-pip", "py3-setuptools", "py3-wheel", "py3-packaging",
    "poppler-utils", "font-wqy-zenhei", "fontconfig",
    "curl", "unzip", "zip", "git", "jq",
)
