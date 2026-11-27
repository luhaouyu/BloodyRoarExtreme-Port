@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0"

if not exist assets\default.xbe (
    echo ERROR: assets\default.xbe missing. Extract default.xbe with:
    echo   python tools\xiso_extract.py "Bloody Roar - Extreme (USA).iso" default.xbe assets\default.xbe
    exit /b 1
)

if not exist out\build\win-tools\xbe_recomp.exe (
    cmake -S tools -B out\build\win-tools -G Ninja -DCMAKE_C_COMPILER=clang-cl -DCMAKE_CXX_COMPILER=clang-cl -DCMAKE_BUILD_TYPE=Release || exit /b 1
    cmake --build out\build\win-tools --target xbe_recomp || exit /b 1
)

if not exist generated\game\x86_func_mapping.cpp (
    out\build\win-tools\xbe_recomp.exe config\bloodyroar.toml --xdk sdk\xdk || exit /b 1
)

if not exist third_party\SDL\CMakeLists.txt (
    if not exist third_party mkdir third_party
    git clone --depth 1 --branch release-3.4.16 https://github.com/libsdl-org/SDL.git third_party\SDL || exit /b 1
)

call gradlew.bat :android:assembleRelease %GRADLE_ARGS% || exit /b 1
echo APK ready: android\build\outputs\apk\release\android-release.apk
