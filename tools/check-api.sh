#!/bin/sh
# Compare the actual public Java declarations in the release AAR and the
# portable C declarations against the reviewed 1.0 release surface.
set -eu
cd "$(dirname "$0")/.."
aar=${1:-dist/superink.aar}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
unzip -p "$aar" classes.jar > "$tmp/classes.jar"
python3 - "$tmp/classes.jar" > "$tmp/api.txt" <<'PY'
from pathlib import Path
from zipfile import ZipFile
import re, subprocess, sys

jar = sys.argv[1]
with ZipFile(jar) as archive:
    classes = sorted(name[:-6].replace("/", ".") for name in archive.namelist()
                     if name.startswith("dev/superink/") and name.endswith(".class"))
if not classes:
    sys.exit("Missing library classes")
api = subprocess.check_output(["javap", "-classpath", jar, "-public", "-constants", *classes],
                              text=True)
print("Android public API\n")
exposed = False
for line in api.splitlines():
    if line.startswith("public "):
        exposed = True
    if exposed:
        print(line.rstrip())
    if line == "}" and exposed:
        print()
        exposed = False

print("Portable C API\n")
header = Path("include/superink.h").read_text()
header = re.sub(r"/\*.*?\*/", "", header, flags=re.S)
for line in header.splitlines():
    line = line.rstrip()
    if line and not line.startswith(("#", 'extern "C"')) and line != "}":
        print(line)
PY
if [ "${2:-}" = --print ]; then
    cat "$tmp/api.txt"
else
    diff -u docs/api-1.0.txt "$tmp/api.txt"
    echo "SuperInk 1.0.0 public API matches"
fi
