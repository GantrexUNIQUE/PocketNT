#!/usr/bin/env bash
# The graphical speed test, seen with ARM64, x64 and x86: tests/guest/src/speedgui.cpp.
# The app puts them on C: in ProgramData/PocketNT/Tests and Start can run them.
set -euo pipefail
cd "$(dirname "$0")/.."
command -v zig >/dev/null || { echo "zig is not installed" >&2; exit 1; }
mkdir -p build/guest
for spec in "aarch64 ARM64 arm64" "x86_64 x64 x64" "x86 x86 x86"; do
    set -- $spec
    zig c++ -target "$1-windows-gnu" -O2 -s -w -fno-exceptions -fno-rtti -Wl,--subsystem,windows \
        -DBENCH_ARCH="\"$2\"" -o "build/guest/bench-$3.exe" tests/guest/src/speedgui.cpp -luser32 -lgdi32
done
echo "[speedgui] build/guest/bench-arm64.exe, bench-x64.exe, bench-x86.exe"
