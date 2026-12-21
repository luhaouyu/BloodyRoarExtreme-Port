# Bloody Roar: Extreme (USA) — Native Android ARM64 Port

An unofficial native Android (`arm64-v8a`, Vulkan 1.1+) port of the original Xbox game ***Bloody Roar: Extreme*** (USA, Title ID `0x48550001`, XDK `5233`), built via static recompilation of `default.xbe` using [XboxXBE-Recomp](https://github.com/TGP482/XboxXBE-Recomp).

> No game assets or recompiled code are included in this repository. Place your own legally dumped `Bloody Roar - Extreme (USA).iso` (SHA-1 of `default.xbe`: `e58541178170e32ba71babce2c9ccf905bdb4db4`) inside `/storage/emulated/0/BloodyRoar/` (old `/Project/` folders are migrated automatically on first launch). If the folder or ISO is missing, the app shows a setup popup with a built-in ISO picker.

---

## What's New in `v2.0.0`

- **Built-in In-App Human 3D Model Mod Loader & Auto-Rigger (`.GLB` / `.OBJ`)**:
  - Import custom humanoid `.glb` (with embedded textures) or `.obj` models directly on Android from the in-game **MODS** tab — no PC or Blender rigging required!
  - Automatically decodes textures and encodes crisp **Principal-Axis DXT1** (`2048×2048` HD for single-material models, `1024×1024` for 2–3 materials, zero color-banding blotches) directly into the game's runtime `fpack/chr/<char><slot>.fpk` archive under `/storage/emulated/0/BloodyRoar/mods/fpack/chr/` without modifying your ISO.
  - **Smart Bind-Pose Arm Retargeting & Auto-Rigging**:
    - Supports both **T-pose** and **A-pose** models (including short/petite arms) via a per-side marching arm tracker that conforms the arm mesh onto the fighter's exact shoulder→elbow→wrist→hand joint pivots so elbows bend cleanly and hands never crumple or freeze.
    - **Dress / Ballgown & Tall Hat Safe**: detects floor-length gowns so models stay facing `+Z` forward (no 180° flip) and smoothly rigs lower skirts to pelvis + thighs without tearing during kicks.
    - **Adaptive HD Mesh & Zero Cross-Leg Stretching**: UV-seam-aware 1-pass adaptive HD decimation (up to `20,000` triangles, allocating `~3×` higher detail to the face/head and hands/fingers), shared smooth normals, facial/finger sub-bone collapse, and a cross-leg seam guard (`CrossLegTris = 0`).
    - Includes **Character**, **Costume Slot** (`P1` / `P2` / `Both`), **Rot Y** (`0°/90°/180°/270°`), **Scale %**, and **Reset Character / Reset All Mods** controls.
- **Loose-File Mod Loader (`/storage/emulated/0/BloodyRoar/mods/`)**:
  - Any file placed inside `mods/` overrides the corresponding asset from the mounted Xbox ISO at runtime.
- **Widescreen Full-Screen Transitions**:
  - Fixed black fade/transition overlays so screen transitions fill the full widescreen display cleanly without letterboxing gaps.
- **Mobile Vulkan 1.1+ Optimizations (Mali & Adreno)**:
  - Streamlined render pass / pipeline caching and tight PObj draw-call packing (`~15–20` PObjs per custom model) for smooth **60 FPS** gameplay on mid/low-end mobile GPUs (including Mali-G57).
- **Refreshed Controls & Minimalist UI**:
  - New **Ink-Sketch** action button theme (`BrInkButtonAtlas`) alongside existing button styles.
  - **`<` / `>` Opacity Steppers** in the `CONTROLS` tab so button opacity can be finely decreased or increased.
  - **Touch Controls Toggle** for physical gamepad/handheld players + **`L3 + R3`** quick menu shortcut.
  - Removed broken legacy cheat toggles for a cleaner, more stable `SYSTEM` menu.

---

## Modular Architecture

Clean separation between the C++20 native engine and the Android frontend:

```
BloodyRoarExtreme-Port/
├── config/
│   └── bloodyroar.toml           # Verified XDK 5233 symbol table & data globals
├── sdk/
│   └── xdk/5233/layout.toml      # Disassembly-verified CDevice/DSound/XPP struct offsets
├── engine/                       # Native C++20 host (libbrextreme.so)
│   ├── compat/                   # Android API 29 bionic + ARM64 shims
│   ├── core/                     # config, logger, ISO storage, SDL3 host, JNI bridge
│   ├── mods/                     # In-app Human 3D (.GLB/.OBJ) auto-rigger, DXT1 encoder & FPK repacker
│   ├── video/                    # Vulkan 1.1 backend, glslang SPIR-V cache, ARM64 GPU queue, XDK 5233 D3D8 ext
│   ├── audio/                    # SDL3 stereo float audio output with live volume/mute
│   ├── input/                    # Unified physical SDL3 gamepad + touch/3D stick hub + game hooks
│   └── entry/                    # SDL3 entry point & guest boot thread
└── android/                      # Native Android frontend (com.brextreme.port)
    └── src/main/java/com/brextreme/port/
        ├── GameActivity.java         # Direct-boot SDL3 Vulkan activity + HUD + overlays + ISO/model picker
        ├── ConsoleOverlayMenu.java   # Center overlay (PERFORMANCE / CONTROLS / AUDIO / MODS / SYSTEM / LOGS)
        ├── LiquidGlassPadView.java   # Touch controls + interactive drag/resize layout editor
        ├── BrInkButtonAtlas.java     # Ink-sketch fighting game button icons
        ├── IwakButtonAtlas.java      # Alternative button style atlas
        ├── ProjectStorage.java       # Unified /storage/emulated/0/BloodyRoar/ ISO, mods, logs, config & saves
        ├── SettingsStore.java        # Persistent settings synced live with native engine
        └── NativeEngine.java         # JNI bridge (settings, layout, image decode & 3D model importer)
```

---

## Features

- **In-App 3D Character Mod Loader (`MODS` tab)**:
  - Pick any `.glb` or `.obj` humanoid file directly on Android, auto-rig it onto any Bloody Roar human fighter skeleton, and apply with a single tap (restart match to load).
  - Non-destructive: stored in `/storage/emulated/0/BloodyRoar/mods/fpack/chr/` and removable anytime with **Reset**.
- **Touch Controls & Interactive Layout Editor**:
  - Drag to reposition, resize, adjust opacity with **`<` / `>`** steppers, or toggle touch controls completely off for physical controllers (`layout.json`).
- **Console Overlay Menu**:
  - Centered modal with **PERFORMANCE**, **CONTROLS**, **AUDIO**, **MODS**, **SYSTEM**, and **LOGS** tabs.
  - Fully navigable via **Touch** or **Physical Gamepad** (`D-Pad` move/adjust, `A` confirm, `LB/RB` switch tabs, `L3+R3` open/close, `B`/`Start` resume).
- **Button Macros**:
  - `CONTROLS` tab includes `Macro A / B / X / Y` (`OFF (1x)` or `2x`–`5x` rapid presses per tap) for both touch and physical gamepad buttons.
- **Direct Boot + Unified Storage (`/storage/emulated/0/BloodyRoar/`)**:
  - Boots straight into the game and auto-mounts `Bloody Roar - Extreme (USA).iso` directly without copying.
  - Writes live logs (`/storage/emulated/0/BloodyRoar/bloodyroar.log` + rotated `/logs/`), Xbox HDD saves (`/hdd/`), configs (`/config/`), and mods (`/mods/`).

---

## Performance

| Device / GPU | Settings | Result |
| --- | --- | --- |
| Mali-G57 MP1 (`arm64-v8a`) | Balanced preset (100% scale, 60 FPS cap, Mali/Adreno Vulkan opts) | **Up to 60 FPS** (including 16K-tri custom 3D mods) |

Lower-end GPUs can use the `Low-End (30 FPS)` preset (75% scale, 30 FPS cap, auto frame skip). Results vary with thermal throttling and chosen resolution/FPS cap.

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
The only required secret is `XBE_KEY` (used to decrypt `ci/default.xbe.enc`). The release keystore is bundled at `ci/release.jks` and wired directly by the workflow.

To publish: open **Actions → Build Bloody Roar Extreme APK → Run workflow**, select **`main`**, and set `release_tag` (e.g. `v2.0.0`). Leaving `release_tag` empty builds a dev artifact without creating a release.
