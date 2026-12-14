#pragma once
#include <atomic>
#include <cstdint>
#include <filesystem>
#include <string>

namespace br::config {

enum class AspectMode : uint32_t {
    Original4x3 = 0,
    Widescreen16x9 = 1,
    FillScreen = 2,
};

enum class AudioLatency : uint32_t {
    Low = 0,
    Balanced = 1,
    Safe = 2,
};

struct RuntimeConfig {
    // Video
    uint32_t render_scale = 100;   // 50..250% of guest 480p (100% = native 640x480)
    uint32_t aspect_mode = 1;      // 0=4:3, 1=16:9, 2=Fill
    uint32_t fps_limit = 60;       // 0=Unlimited, 30=30fps Full Speed, 60=60fps
    bool vsync = false;            // Off by default to avoid FIFO 60->30fps cliff on low-end GPUs
    bool frame_skip = true;        // Auto render frameskip to prevent slow-motion on low-end devices
    uint32_t anisotropy = 2;       // 0, 2, 4, 8, 16
    uint32_t post_filter = 0;      // 0=None, 1=Sharpen, 2=Vivid, 3=CRT
    bool fxaa = false;

    // Audio
    uint32_t master_volume = 100;  // 0..100
    bool muted = false;
    uint32_t audio_latency = 1;    // 0=Low, 1=Balanced, 2=Safe

    // Controls / System
    bool haptic_touch = true;
    bool gamepad_rumble = true;
    uint32_t console_language = 1; // 1=EN, 2=JA, 3=DE, 4=FR, 5=ES, 6=IT
    bool show_fps_hud = true;
    bool verbose_log = false;
    bool unlimited_health = false;
    bool unlimited_mana = false;
};

RuntimeConfig& Current();
void SetConfigDir(const std::filesystem::path& dir);
void Load();
void Save();
void SyncToAppSettings();

// Live telemetry read by Android FPS HUD & Console Overlay
struct PerfTelemetry {
    std::atomic<float> fps{0.0f};            // Displayed (rendered) FPS
    std::atomic<float> frame_ms{0.0f};       // Last frame interval (ms)
    std::atomic<float> sim_fps{0.0f};        // Game simulation ticks/sec (60.0 = 100% full speed)
    std::atomic<uint64_t> frames_presented{0};
};

PerfTelemetry& Telemetry();

}  // namespace br::config
