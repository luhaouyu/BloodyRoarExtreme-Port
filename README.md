# Bloody Roar: Extreme (USA) — Native Android ARM64 Port

An unofficial native Android (arm64-v8a, Vulkan 1.1+) port of the original Xbox game ***Bloody Roar: Extreme*** (USA, Title ID `0x48550001`, XDK `5233`), built via static recompilation of `default.xbe` using [XboxXBE-Recomp](https://github.com/TGP482/XboxXBE-Recomp).

> No game assets or recompiled code are included in this repository. Place your own legally dumped `Bloody Roar - Extreme (USA).iso` (SHA-1 of `default.xbe`: `e58541178170e32ba71babce2c9ccf905bdb4db4`) inside `/storage/emulated/0/BloodyRoar/` (old `/Project/` folders are migrated automatically on first launch). If the folder or ISO is missing, the app shows an instruction popup with a built-in ISO picker.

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
│   ├── core/                     # config, cheats, logger, ISO storage, SDL3 host, JNI bridge
│   ├── video/                    # Vulkan 1.1 backend, glslang SPIR-V cache, ARM64 GPU queue, XDK 5233 D3D8 ext
│   ├── audio/                    # SDL3 stereo float audio output with live volume/mute
│   ├── input/                    # Unified physical SDL3 gamepad + touch/3D stick hub + game hooks
│   └── entry/                    # SDL3 entry point & guest boot thread
└── android/                      # Native Android Liquid Glass frontend (com.brextreme.port)
    └── src/main/java/com/brextreme/port/
        ├── GameActivity.java         # Direct-boot SDL3 Vulkan activity + HUD + overlays + ISO picker
        ├── LiquidGlassTheme.java     # Liquid Glass button shaders + Realistic 3D Thumbstick renderer
        ├── LiquidGlassPadView.java   # Full virtual pad (Liquid Glass buttons + 3D stick) & Drag/Resize Editor
        ├── ConsoleOverlayMenu.java   # Center overlay (PERFORMANCE/CONTROLS/AUDIO/SYSTEM/LOGS) + Cheat Mode
        ├── ProjectStorage.java       # Unified /storage/emulated/0/BloodyRoar/ ISO, log, config & save manager
        ├── SettingsStore.java        # Persistent settings synced live with native engine
        └── NativeEngine.java         # JNI bridge
```

---

## Features

- **Liquid Glass UI + Realistic 3D Console Thumbstick**:
  - Buttons (`A`, `B`, `X`, `Y`, `BLK`, `WHT`, 8-way `D-Pad`, `LT`, `RT`, `START`, `BACK`, `MENU`, and fighting macros `BEAST+` / `THROW`) are rendered as layered **Liquid Glass**.
  - The analog stick is a **realistic 3D physical console thumbstick** (recessed socket, foreshortened shaft, concave rubber dome, tactile grip rings, 4 cardinal nubs, dynamic lighting).
  - Built-in **Interactive Layout Editor** (drag to move, adjust size, reset; saved to `/storage/emulated/0/BloodyRoar/config/layout.json`).
- **Console Overlay Menu**:
  - Centered modal with 5 tabs: **PERFORMANCE**, **CONTROLS**, **AUDIO**, **SYSTEM**, **LOGS**.
  - Navigable via **Touch** OR **Physical Gamepad** (`D-Pad` move/adjust, `A` confirm, `LB/RB` switch tabs, `B`/`Start` resume).
- **Button Macros**:
  - `CONTROLS` tab has `Macro A / B / X / Y` entries: `OFF (1x)` or `2x`–`5x` quick presses per single tap.
  - Works for both on-screen buttons and physical gamepad face buttons (auto-disabled while the overlay is open).
- **Competitive Cheat Mode 😂**:
  - `SYSTEM` tab toggle named `Cheat Mode 😂`. When `ON`, the engine forces the game's built-in `CHEATS = ON`, `MAX DIFFICULTY = ON` and `COM STRENGTH = 8` by patching guest memory every frame (turning it off restores the original values).
- **Direct Boot + Unified Internal Storage (`/storage/emulated/0/BloodyRoar/`)**:
  - The app opens straight into gameplay (no launcher screen); settings stay available in the in-game overlay.
  - Auto-mounts `Bloody Roar - Extreme (USA).iso` directly without copying.
  - Writes live logs directly alongside the ISO:
    - `/storage/emulated/0/BloodyRoar/bloodyroar.log` (live-flushed latest run)
    - `/storage/emulated/0/BloodyRoar/logs/bloodyroar_NNN.log` (rotated archives)
  - Stores Xbox HDD saves in `/storage/emulated/0/BloodyRoar/hdd/` and configs in `/storage/emulated/0/BloodyRoar/config/`.

---

## Performance

| Device / GPU | Settings | Result |
| --- | --- | --- |
| Mali-G57 MP1 (arm64-v8a) | Balanced preset (100% render scale, 60 FPS cap, auto frame skip) | **40–60 FPS** |

Lower-end GPUs can use the `Low-End (30 FPS)` preset (75% scale, 30 FPS, frame skip on); the Fast/Skip and Vulkan TBDR paths come from the low-end optimizations in the engine. Results vary with thermal throttling and the chosen resolution/FPS cap.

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
The only required secret is `XBE_KEY` (used to decrypt `ci/default.xbe.enc`). The release keystore is bundled at `ci/release.jks` and wired directly by the workflow, so no keystore secrets are needed.

To publish: open **Actions → Build Bloody Roar Extreme APK → Run workflow**, select the **`main`** branch and fill `release_tag` with e.g. `v1.0.1`. CI builds from `main` and publishes a GitHub Release under that tag. Leaving `release_tag` empty produces a dev artifact without a release. Do not dispatch from the old `v1.0.0` tag ref (it contains the pre-fix workflow).
