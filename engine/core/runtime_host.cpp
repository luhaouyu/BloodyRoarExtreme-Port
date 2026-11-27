#include "core/runtime_host.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <mutex>
#include <thread>

#include "app/app.h"
#include "core/config.h"
#include "core/log.h"
#include "core/storage.h"

namespace br::host {

namespace {
SDL_Window* g_window = nullptr;
std::atomic<bool> g_foreground{true};
std::atomic<uint32_t> g_surface_epoch{1};
std::recursive_mutex g_ui_lock;
app::Settings g_app_settings;

// Telemetry sliding window
auto g_last_fps_ts = std::chrono::steady_clock::now();
auto g_last_frame_ts = std::chrono::steady_clock::now();
uint32_t g_fps_counter = 0;
auto g_next_pace = std::chrono::steady_clock::now();
}  // namespace

void SetWindow(SDL_Window* win) { g_window = win; }
SDL_Window* Window() { return g_window; }

void WindowPixels(int& w, int& h) {
    w = 1280;
    h = 720;
    if (g_window) SDL_GetWindowSizeInPixels(g_window, &w, &h);
    if (w <= 0) w = 1280;
    if (h <= 0) h = 720;
}

void SetForeground(bool fg) { g_foreground.store(fg, std::memory_order_release); }
bool Foreground() { return g_foreground.load(std::memory_order_acquire); }
void BumpSurfaceEpoch() { g_surface_epoch.fetch_add(1, std::memory_order_acq_rel); }
uint32_t SurfaceEpoch() { return g_surface_epoch.load(std::memory_order_acquire); }

float DisplayAspect(float surface_aspect) {
    uint32_t mode = br::config::Current().aspect_mode;
    if (mode == static_cast<uint32_t>(br::config::AspectMode::Original4x3)) return 4.0f / 3.0f;
    if (mode == static_cast<uint32_t>(br::config::AspectMode::Widescreen16x9)) return 16.0f / 9.0f;
    return std::max(surface_aspect, 1.0f);  // FillScreen
}

void RecordPresentedFrame() {
    auto now = std::chrono::steady_clock::now();
    float dt_ms = std::chrono::duration<float, std::milli>(now - g_last_frame_ts).count();
    g_last_frame_ts = now;

    auto& tel = br::config::Telemetry();
    tel.frame_ms.store(dt_ms, std::memory_order_relaxed);
    tel.frames_presented.fetch_add(1, std::memory_order_relaxed);

    g_fps_counter++;
    double span = std::chrono::duration<double>(now - g_last_fps_ts).count();
    if (span >= 0.5) {
        tel.fps.store(static_cast<float>(g_fps_counter / span), std::memory_order_relaxed);
        g_fps_counter = 0;
        g_last_fps_ts = now;
    }
}

}  // namespace br::host

// SDK app:: runtime implementation wired cleanly into our modular br::host & br::config
namespace app {

Settings& Get() { return br::host::g_app_settings; }
void Load() { br::config::Load(); }
void Save() { br::config::Save(); }

void LogSettings() {
    const auto& c = br::config::Current();
    LOGI("cfg: scale=%u%% aspect=%u fps=%u vsync=%d aniso=%u filter=%u fxaa=%d vol=%u%%",
         c.render_scale, c.aspect_mode, c.fps_limit, int(c.vsync), c.anisotropy,
         c.post_filter, int(c.fxaa), c.master_volume);
}

void LogSystem() {
    int w = 0, h = 0;
    br::host::WindowPixels(w, h);
    LOGI("sys: Android arm64 Vulkan 1.1+ | surface %dx%d | project=%s",
         w, h, br::storage::Paths().project_dir.string().c_str());
    LogSettings();
}

void ApplyDisplay() {}

Mode Desktop() {
    int w = 0, h = 0;
    br::host::WindowPixels(w, h);
    return {uint32_t(w), uint32_t(h)};
}

Mode Output() { return Desktop(); }

float RenderScale(uint32_t guest_height) {
    if (!guest_height) return 1.0f;
    Mode out = Output();
    uint32_t pct = std::clamp(br::config::Current().render_scale, 50u, 200u);
    float target_h = static_cast<float>(out.height) * (static_cast<float>(pct) / 100.0f);
    return std::clamp(target_h / static_cast<float>(guest_height), 0.5f, 3.0f);
}

bool Widescreen() {
    return br::config::Current().aspect_mode != static_cast<uint32_t>(br::config::AspectMode::Original4x3);
}

std::filesystem::path ExeDir() { return br::storage::Paths().project_dir; }

bool FindGame(GameFiles& game) {
    std::string err;
    if (!br::storage::MountAndLoadXbe(game.xbe, err)) return false;
    game.dir = br::storage::Paths().project_dir;
    return true;
}

int Instance() { return 0; }
void* Window() { return br::host::Window(); }
bool OpenSplash() { return false; }
void SplashFirstFrame() {}
void CloseSplash() {}
void OpenGameWindow(bool) {}
bool StartHandover() { return false; }
bool HandingOver() { return false; }
void FinishHandover() {}
std::recursive_mutex& UiLock() { return br::host::g_ui_lock; }

void Pace() {
    using clock = std::chrono::steady_clock;
    // Per-second perf line: swaps/s, frame time (avg/max), how much of the frame was spent sleeping in the
    // limiter (headroom) and how many frames overran the limiter period (the game then runs slower than real time).
    static auto s_win_start = clock::now();
    static auto s_prev = clock::now();
    static uint32_t s_frames = 0, s_over = 0;
    static double s_sum_ms = 0, s_max_ms = 0, s_slept_ms = 0;

    auto entered = clock::now();
    br::host::RecordPresentedFrame();
    uint32_t cap = br::config::Current().fps_limit;
    double sleep_ms = 0;
    bool overran = false;
    if (cap != 0) {
        auto period = std::chrono::microseconds(1000000 / std::max(cap, 15u));
        auto now = clock::now();
        if (br::host::g_next_pace < now - period * 2) br::host::g_next_pace = now;
        br::host::g_next_pace += period;
        if (br::host::g_next_pace > now) {
            std::this_thread::sleep_until(br::host::g_next_pace);
            sleep_ms = std::chrono::duration<double, std::milli>(clock::now() - now).count();
        } else {
            overran = true;
        }
    }

    auto done = clock::now();
    double frame_ms = std::chrono::duration<double, std::milli>(done - s_prev).count();
    s_prev = done;
    (void)entered;
    s_frames++;
    s_sum_ms += frame_ms;
    s_max_ms = std::max(s_max_ms, frame_ms);
    s_slept_ms += sleep_ms;
    if (overran) s_over++;
    double span = std::chrono::duration<double>(done - s_win_start).count();
    if (span >= 1.0) {
        LOGI("perf: %.1f swaps/s cap=%u | frame avg %.1f ms max %.1f ms | limiter sleep %.1f ms/frame | overran %u/%u",
             s_frames / span, cap, s_sum_ms / s_frames, s_max_ms, s_slept_ms / s_frames, s_over, s_frames);
        s_win_start = done;
        s_frames = s_over = 0;
        s_sum_ms = s_max_ms = s_slept_ms = 0;
    }
}

}  // namespace app
