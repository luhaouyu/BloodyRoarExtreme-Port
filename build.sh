#!/usr/bin/env bash
# Linux/macOS full build script for Bloody Roar: Extreme (USA) Android Port
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

ISO_DEFAULT="/storage/emulated/0/BloodyRoar/Bloody Roar - Extreme (USA).iso"
if [ ! -f assets/default.xbe ]; then
    ISO="${1:-$ISO_DEFAULT}"
    if [ ! -f "$ISO" ]; then
        echo "ERROR: Place default.xbe in assets/ or pass path to Bloody Roar - Extreme (USA).iso"
        exit 1
    fi
    python3 tools/xiso_extract.py "$ISO" default.xbe assets/default.xbe
fi

# Build xbe_recomp if not already compiled
TOOLS_BUILD="$ROOT/out/build/linux-tools"
if [ ! -x "$TOOLS_BUILD/xbe_recomp" ]; then
    cmake -S tools -B "$TOOLS_BUILD" -DCMAKE_BUILD_TYPE=Release
    cmake --build "$TOOLS_BUILD" --target xbe_recomp -j"$(nproc)"
fi

if [ ! -f generated/game/x86_func_mapping.cpp ]; then
    "$TOOLS_BUILD/xbe_recomp" config/bloodyroar.toml --xdk sdk/xdk
fi

# Ensure SDL3 sources exist BEFORE Gradle configures sourceSets
if [ ! -f "$ROOT/third_party/SDL/CMakeLists.txt" ]; then
    mkdir -p "$ROOT/third_party"
    git clone --depth 1 --branch release-3.4.16 https://github.com/libsdl-org/SDL.git "$ROOT/third_party/SDL"
fi

./gradlew :android:assembleRelease ${GRADLE_ARGS:-}
echo "APK ready: android/build/outputs/apk/release/android-release.apk"
