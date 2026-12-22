#!/usr/bin/env python3
"""Make each plug-in under plugins/ into an installable zip (manifest.json is in the zip root, and skills/scripts/docs is brought in as it is). """
import json
import os
import re
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, "dist")

# Does not include the installation package: byte cache of Python, and the records of Finder in the directory.
SKIP_DIRS = ("__pycache__",)
SKIP_FILES = (".DS_Store",)


def entry_name(rel: str) -> str:
    """Relative paths are converted into zip entry names, always `/`.

    Windows returns the back slash, while the App installer awards entries with back slash (or colon)
    Unsafe path, whole package rejected (PluginInstaller.checkName), so change before writing zip.
    """
    return rel.replace("\\", "/")


def plugin_entries(src: str):
    """Give (zip entry name, disk path) one by one; __pycache__, .pyc and .DS_Store are not entered."""
    for dirpath, dirnames, filenames in os.walk(src):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for fn in sorted(filenames):
            if fn.endswith(".pyc") or fn in SKIP_FILES:
                continue
            full = os.path.join(dirpath, fn)
            yield entry_name(os.path.relpath(full, src)), full


# The two fields in the list that determine the product file name. If it is missing, the package cannot be printed, so when it is missing, you must tell which one is missing.
REQUIRED_KEYS = ("id", "version")

# These two fields are directly spelled into the product file name, so the shape must be stuck before packaging: App side PluginManifest.ID
# The note states that id "also used as files/plugins/<id>/ directory name, and that the version must be used to ensure that the path cannot be spelled out"
#SemVer. When the handwritten list is written as "com.example/x" or "1.0", the App is rejected (invalid_id /
# invalid_version), and the packaging side will use it to spell the path - the spelling will either run out of the stack outside the error, or the path will be spelled out.
# The product is written in dist, both of which are harder to check than a human sentence. The regular ones are PluginManifest.ID and SemVer.RE.
ID_PATTERN = re.compile(r"^[a-z0-9]+(\.[a-z0-9_-]+)+$")
VERSION_PATTERN = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-((?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*)(?:\.(?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*))*))?"
    r"(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"
)


def read_manifest(p: str, src: str) -> dict:
    """Read the list of plugins; stop and say which plugins, why, do not throw the Python stack.

    manifest.json is a handwritten JSON, followed by commas, less field, and the writing of objects into arrays are all expected inputs;
    PluginManifest on the side of App is also a fail-closed refusal to accept the same list. So here's the news
    Do not throw json.decoder /2KT in the bagman.
    """
    path = os.path.join(src, "manifest.json")
    try:
        with open(path, encoding="utf-8") as f:
            m = json.load(f)
    except (OSError, ValueError) as e:  # json.JSONDecodeError is a subcategory of ValueError
        raise SystemExit(f"{p}: manifest.json cannot be read: {e}")
    if not isinstance(m, dict):
        raise SystemExit(f"{p}: manifest.json must be a JSON object, got {type(m).__name__}")
    missing = [k for k in REQUIRED_KEYS if not m.get(k)]
    if missing:
        raise SystemExit(f"{p}: manifest.json is missing {', '.join(missing)}")
    for key, pattern in (("id", ID_PATTERN), ("version", VERSION_PATTERN)):
        value = m[key]
        if not isinstance(value, str):
            raise SystemExit(
                f"{p}: manifest.json {key} must be a string, got {type(value).__name__}")
        if not pattern.match(value):
            raise SystemExit(f"{p}: manifest.json {key} {value!r} is not a valid {key}")
    return m


def build() -> int:
    os.makedirs(DIST, exist_ok=True)
    plugins = [d for d in os.listdir(ROOT)
               if os.path.isdir(os.path.join(ROOT, d)) and not d.startswith(".") and d not in ("dist", "examples")]
    # ID is globally unique: App installs each plug-in to files/plugins/<id>/, and the second one with the same ID will be overwritten.
    # The first one. So the two directories declaring the same ID is a problem with the manifest - and the product file names are different when the version numbers are different.
    # On the packaging side, two packages were typed out silently, and no one could tell that this was a conflict. Recognize it first and report it clearly.
    seen = {}
    for p in sorted(plugins):
        manifest_path = os.path.join(ROOT, p, "manifest.json")
        if not os.path.isfile(manifest_path):
            print(f"skip {p}: no manifest.json", file=sys.stderr)
            continue
        m = read_manifest(p, os.path.join(ROOT, p))
        if m["id"] in seen:
            raise SystemExit(
                f"{p}: manifest.json id {m['id']} is already used by {seen[m['id']]}; "
                f"one id installs over the other in the app, so the two plugins must not share it")
        seen[m["id"]] = p
        out = os.path.join(DIST, f"{m['id']}-{m['version']}.zip")
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
            for arcname, full in plugin_entries(os.path.join(ROOT, p)):
                zf.write(full, arcname)
        print(f"built {os.path.relpath(out, ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(build())
