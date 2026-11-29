# Bloody Roar: Extreme (USA) — Native Android ARM64 Port

An unofficial native Android (arm64-v8a, Vulkan 1.1+) port of the original Xbox game ***Bloody Roar: Extreme*** (USA, Title ID `0x48550001`, XDK `5233`), built via static recompilation of `default.xbe` using [XboxXBE-Recomp](https://github.com/TGP482/XboxXBE-Recomp).

> No game assets or recompiled code are included in this repository. Place your own legally dumped `Bloody Roar - Extreme (USA).iso` (SHA-1 of `default.xbe`: `e58541178170e32ba71babce2c9ccf905bdb4db4`) inside `/storage/emulated/0/BloodyRoar/` (old `/Project/` folders are migrated automatically on first launch).

---

## Modular Architecture

Built from scratch with a clean separation between the C++ host engine and the native Android Liquid Glass frontend:

```
BloodyRoarExtreme-Port/
├── config/
│   └── bloodyroar.toml           # Verified XDK 5233 symbol table & data globals
├── sdk/
│   └── xdk/5233/layout.toml      # Disassembly-verified CDevice/DSound/XPP struct offsets
├── engine/                       # Native C++20 host (libbrextreme.so)
│   ├── compat/                   # Android API 29 bionic + ARM64 shims
│   ├── core/                     # config, dual-sink logger, ISO storage, SDL3 host, JNI bridge
│   ├── video/                    # Vulkan 1.1 backend, glslang SPIR-V cache, ARM64 GPU queue, XDK 5233 D3D8 ext
│   ├── audio/                    # SDL3 stereo float audio output with live volume/mute
│   ├── input/                    # Unified physical SDL3 gamepad + touch/3D stick hub + game hooks
│   └── entry/                    # SDL3 entry point & guest boot thread
└── android/                      # Native Android Liquid Glass frontend (com.brextreme.port)
    └── src/main/java/com/brextreme/port/
        ├── GameActivity.java         # Direct-boot SDL3 Vulkan activity + HUD + overlays
        ├── LiquidGlassTheme.java     # Liquid Glass button shaders + Realistic 3D Thumbstick renderer
        ├── LiquidGlassPadView.java   # Full virtual pad (Liquid Glass buttons + 3D stick) & Drag/Resize Editor
        ├── ConsoleOverlayMenu.java   # Center Arcade/Console overlay navigable by Touch & Physical Gamepad
        ├── ProjectStorage.java       # Unified /storage/emulated/0/BloodyRoar/ ISO, log, config & save manager
        ├── SettingsStore.java        # Persistent settings synced live with native engine
        └── NativeEngine.java         # JNI bridge
```

---

## Features

- **Liquid Glass UI + Realistic 3D Console Thumbstick**:
  - Every button (`A`, `B`, `X`, `Y`, `BLK`, `WHT`, 8-way `D-Pad`, `LT`, `RT`, `START`, `BACK`, `MENU`, and fighting macros `BEAST+` / `THROW`) is rendered as layered **Liquid Glass** (including Obsidian Dark Liquid Glass for dark/black controls).
  - The **Analog Stick** is rendered as a **realistic 3D physical console thumbstick** (recessed matte socket, foreshortened 3D shaft, concave rubber dome cap with tactile grip rings & 4 cardinal Xbox nubs, and dynamic shadow/lighting shift).
  - Built-in **Interactive Layout Editor** (drag to move, adjust size, reset, saved to `/storage/emulated/0/BloodyRoar/config/layout.json`).
- **Console / Arcade Center Overlay Menu**:
  - Centered Liquid Glass modal with 5 tabs: **VIDEO**, **CONTROLS**, **AUDIO**, **SYSTEM**, **LOGS**.
  - Navigable via **Touch** OR **Physical Gamepad** (`D-Pad` move/adjust, `A` confirm, `LB/RB` switch tabs, `B`/`Start` resume).
- **Button Macros**:
  - `CONTROLS` tab has `Macro A / B / X / Y` entries: `OFF (1x)` or `2x`–`5x` quick presses per single tap.
  - Works for both the on-screen buttons and physical gamepad face buttons (auto-disabled while the settings overlay is open).
- **Direct Boot + Unified Internal Storage (`/storage/emulated/0/BloodyRoar/`)**:
  - The app opens straight into gameplay (no launcher screen); settings stay available in the in-game overlay.
  - Auto-mounts `Bloody Roar - Extreme (USA).iso` directly without copying.
  - Writes live logs directly alongside the ISO:
    - `/storage/emulated/0/BloodyRoar/bloodyroar.log` (live-flushed latest run)
    - `/storage/emulated/0/BloodyRoar/logs/bloodyroar_NNN.log` (rotated archives)
  - Stores Xbox HDD saves in `/storage/emulated/0/BloodyRoar/hdd/` and configs in `/storage/emulated/0/BloodyRoar/config/`.

---

## Building

### Local Build (Linux / Windows)
1. Extract `default.xbe` from your ISO:
   ```bash
   python3 tools/xiso_extract.py "/storage/emulated/0/BloodyRoar/Bloody Roar - Extreme (USA).iso" default.xbe assets/default.xbe
   ```
2. Run `./build.sh` (Linux) or `build.bat` (Windows) with Android SDK 34, NDK `28.2.13676358`, CMake `3.31.6`, and JDK 17.
3. Output APK: `android/build/outputs/apk/release/android-release.apk`.

### GitHub Actions CI
Encrypt `assets/default.xbe` to `ci/default.xbe.enc` with `XBE_KEY` secret and trigger `.github/workflows/build.yml`.
