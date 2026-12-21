#include "core/config.h"

#include <algorithm>
#include <cstdio>
#include <fstream>
#include <mutex>
#include <sstream>

#include "app/app.h"
#include "core/log.h"

namespace br::config {

namespace {
RuntimeConfig g_cfg;
PerfTelemetry g_telemetry;
std::filesystem::path g_config_dir;
std::mutex g_cfg_mutex;

void ParseLine(const std::string& line) {
    auto eq = line.find('=');
    if (eq == std::string::npos) return;
    auto trim = [](std::string s) {
        size_t a = s.find_first_not_of(" \t\r\n");
        size_t b = s.find_last_not_of(" \t\r\n");
        return a == std::string::npos ? std::string() : s.substr(a, b - a + 1);
    };
    std::string k = trim(line.substr(0, eq));
    std::string v = trim(line.substr(eq + 1));
    if (k.empty() || k[0] == '#' || k[0] == '[') return;
    auto as_u32 = [&](uint32_t def) -> uint32_t {
        try { return static_cast<uint32_t>(std::stoul(v)); } catch (...) { return def; }
    };
    auto as_bool = [&](bool def) -> bool {
        if (v == "true" || v == "1") return true;
        if (v == "false" || v == "0") return false;
        return def;
    };
    if (k == "render_scale") g_cfg.render_scale = std::clamp(as_u32(100), 50u, 250u);
    else if (k == "aspect_mode") g_cfg.aspect_mode = std::min(as_u32(1), 2u);
    else if (k == "fps_limit") g_cfg.fps_limit = as_u32(60);
    else if (k == "vsync") g_cfg.vsync = as_bool(false);
    else if (k == "frame_skip") g_cfg.frame_skip = as_bool(true);
    else if (k == "anisotropy") g_cfg.anisotropy = std::min(as_u32(2), 16u);
    else if (k == "post_filter") g_cfg.post_filter = std::min(as_u32(0), 3u);
    else if (k == "fxaa") g_cfg.fxaa = as_bool(false);
    else if (k == "master_volume") g_cfg.master_volume = std::min(as_u32(100), 100u);
    else if (k == "muted") g_cfg.muted = as_bool(false);
    else if (k == "audio_latency") g_cfg.audio_latency = std::min(as_u32(1), 2u);
    else if (k == "haptic_touch") g_cfg.haptic_touch = as_bool(true);
    else if (k == "gamepad_rumble") g_cfg.gamepad_rumble = as_bool(true);
    else if (k == "console_language") g_cfg.console_language = std::clamp(as_u32(1), 1u, 6u);
    else if (k == "show_fps_hud") g_cfg.show_fps_hud = as_bool(true);
    else if (k == "verbose_log") g_cfg.verbose_log = as_bool(false);
    else if (k == "unlimited_health") g_cfg.unlimited_health = as_bool(false);
    else if (k == "unlimited_mana") g_cfg.unlimited_mana = as_bool(false);
}
}  // namespace

RuntimeConfig& Current() { return g_cfg; }
PerfTelemetry& Telemetry() { return g_telemetry; }

void SetConfigDir(const std::filesystem::path& dir) {
    std::lock_guard<std::mutex> lk(g_cfg_mutex);
    g_config_dir = dir;
}

void Load() {
    std::lock_guard<std::mutex> lk(g_cfg_mutex);
    if (g_config_dir.empty()) return;
    std::ifstream in(g_config_dir / "settings.toml");
    if (in) {
        std::string line;
        while (std::getline(in, line)) ParseLine(line);
    }
    SyncToAppSettings();
}

void Save() {
    std::lock_guard<std::mutex> lk(g_cfg_mutex);
    SyncToAppSettings();
    if (g_config_dir.empty()) return;
    std::error_code ec;
    std::filesystem::create_directories(g_config_dir, ec);
    std::ofstream out(g_config_dir / "settings.toml", std::ios::trunc);
    if (!out) return;
    out << "# Bloody Roar: Extreme Android Port Settings\n";
    out << "[video]\n";
    out << "render_scale = " << g_cfg.render_scale << "\n";
    out << "aspect_mode = " << g_cfg.aspect_mode << "\n";
    out << "fps_limit = " << g_cfg.fps_limit << "\n";
    out << "vsync = " << (g_cfg.vsync ? "true" : "false") << "\n";
    out << "frame_skip = " << (g_cfg.frame_skip ? "true" : "false") << "\n";
    out << "anisotropy = " << g_cfg.anisotropy << "\n";
    out << "post_filter = " << g_cfg.post_filter << "\n";
    out << "fxaa = " << (g_cfg.fxaa ? "true" : "false") << "\n\n";
    out << "[audio]\n";
    out << "master_volume = " << g_cfg.master_volume << "\n";
    out << "muted = " << (g_cfg.muted ? "true" : "false") << "\n";
    out << "audio_latency = " << g_cfg.audio_latency << "\n\n";
    out << "[system]\n";
    out << "haptic_touch = " << (g_cfg.haptic_touch ? "true" : "false") << "\n";
    out << "gamepad_rumble = " << (g_cfg.gamepad_rumble ? "true" : "false") << "\n";
    out << "console_language = " << g_cfg.console_language << "\n";
    out << "show_fps_hud = " << (g_cfg.show_fps_hud ? "true" : "false") << "\n";
    out << "verbose_log = " << (g_cfg.verbose_log ? "true" : "false") << "\n\n";
    out << "[cheats]\n";
    out << "unlimited_health = " << (g_cfg.unlimited_health ? "true" : "false") << "\n";
    out << "unlimited_mana = " << (g_cfg.unlimited_mana ? "true" : "false") << "\n";
    SyncToAppSettings();
}

void SyncToAppSettings() {
    auto& s = app::Get();
    s.render_percent = g_cfg.render_scale;
    s.fps_cap = g_cfg.fps_limit;
    s.vsync = g_cfg.vsync;
    s.aniso = g_cfg.anisotropy;
}

}  // namespace br::config
