#!/bin/sh
# Build both demos as consumers of the exact standalone AAR we ship.
set -eu
cd "$(dirname "$0")/.."
mkdir -p dist
make test test-jni
./gradlew :superink:assembleRelease
cp android/superink/build/outputs/aar/superink-release.aar dist/superink.aar
tools/check-api.sh dist/superink.aar
./gradlew "-PsuperinkAar=$PWD/dist/superink.aar" :sketchpad:assembleDebug :reply:assembleDebug
cp android/sketchpad/build/outputs/apk/debug/sketchpad-debug.apk dist/superink-sketchpad-debug.apk
cp android/reply/build/outputs/apk/debug/reply-debug.apk dist/superink-reply-debug.apk
cp build/ink-proof.png dist/

# Include only source directories, the wrapper and the public build products.
python3 - <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
paths = [
    "README.md", ".gitignore", "Makefile", "build.gradle", "settings.gradle",
    "gradle/wrapper", "gradlew", "core", "include", "docs", "tests", "tools",
    "android/superink/build.gradle", "android/superink/consumer-rules.pro",
    "android/superink/src", "android/sketchpad/build.gradle", "android/sketchpad/src",
    "android/reply/build.gradle", "android/reply/src", "dist/superink-reply-debug.apk",
    "dist/superink-sketchpad-debug.apk", "dist/superink.aar", "dist/ink-proof.png",
]
with ZipFile("dist/superink.zip", "w", ZIP_DEFLATED) as archive:
    for entry in map(Path, paths):
        for f in sorted(entry.rglob("*")) if entry.is_dir() else [entry]:
            if not f.is_file() or f.is_symlink() or f.name == ".DS_Store":
                continue
            if f.suffix in {".keystore", ".jks", ".key"} or f.name == "local.properties":
                raise RuntimeError(f"Unexpected local file {f}")
            archive.write(f, Path("superink") / f)
PY
