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

// Telemetry sliding window & 60Hz full-speed simulation clock
auto g_last_fps_ts = std::chrono::steady_clock::now();
auto g_last_frame_ts = std::chrono::steady_clock::now();
uint32_t g_render_counter = 0;
uint32_t g_sim_counter = 0;
auto g_next_pace = std::chrono::steady_clock::now();
bool g_pace_init = false;
std::atomic<bool> g_skip_render{false};
uint32_t g_consec_skips = 0;
uint64_t g_tick_index = 0;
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

void RecordPresentedFrame(bool rendered) {
    auto now = std::chrono::steady_clock::now();
    float dt_ms = std::chrono::duration<float, std::milli>(now - g_last_frame_ts).count();
    g_last_frame_ts = now;

    auto& tel = br::config::Telemetry();
    tel.frame_ms.store(dt_ms, std::memory_order_relaxed);
    if (rendered) {
        tel.frames_presented.fetch_add(1, std::memory_order_relaxed);
        g_render_counter++;
    }
    g_sim_counter++;

    double span = std::chrono::duration<double>(now - g_last_fps_ts).count();
    if (span >= 0.5) {
        tel.fps.store(static_cast<float>(g_render_counter / span), std::memory_order_relaxed);
        tel.sim_fps.store(static_cast<float>(g_sim_counter / span), std::memory_order_relaxed);
        g_render_counter = 0;
        g_sim_counter = 0;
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
    // Scale directly relative to guest 480p so 100% = native 640x480 (1.0x), 150% = 720p (1.5x), 200% = 960p (2.0x).
    // Previously this scaled relative to phone screen height, silently forcing 1.5x–2.25x (2.25x–5x pixels) on 720p/1080p phones.
    uint32_t pct = std::clamp(br::config::Current().render_scale, 50u, 250u);
    return std::clamp(static_cast<float>(pct) / 100.0f, 0.5f, 2.5f);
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

bool SkipRenderFrame() {
    return br::host::g_skip_render.load(std::memory_order_relaxed);
}

void Pace() {
    using clock = std::chrono::steady_clock;
    // Bloody Roar: Extreme is a 60Hz fixed-timestep fighting game (1 logic tick per Swap).
    // Always pace simulation to 60 ticks/sec so character speed is 100% real-time (never slow-mo),
    // and use render frameskip when running at 30fps cap OR when a low-end GPU falls behind 60Hz.
    static auto s_win_start = clock::now();
    static auto s_prev = clock::now();
    static uint32_t s_ticks = 0, s_rendered = 0, s_over = 0;
    static double s_sum_ms = 0, s_max_ms = 0, s_slept_ms = 0;

    const bool was_skipped = br::host::g_skip_render.load(std::memory_order_relaxed);
    br::host::RecordPresentedFrame(!was_skipped);

    const auto& cfg = br::config::Current();
    const uint32_t cap = cfg.fps_limit;
    const bool auto_skip = cfg.frame_skip;
    br::host::g_tick_index++;

    double sleep_ms = 0;
    bool overran = false;
    bool skip_next = false;

    if (cap != 0) {
        // Always target 60Hz game logic ticks (16,667 us/tick) even in 30 FPS mode!
        constexpr auto kSimPeriod = std::chrono::microseconds(16667);
        auto now = clock::now();
        if (!br::host::g_pace_init) {
            br::host::g_next_pace = now;
            br::host::g_pace_init = true;
        }
        br::host::g_next_pace += kSimPeriod;

        if (br::host::g_next_pace > now) {
            // Finished early or caught up via frameskip -> sleep until exact 60Hz boundary
            std::this_thread::sleep_until(br::host::g_next_pace);
            sleep_ms = std::chrono::duration<double, std::milli>(clock::now() - now).count();
            br::host::g_consec_skips = 0;
        } else {
            // Overran this tick -> NEVER sleep (fixes the old double-sleep bug!)
            overran = true;
            auto lag_us = std::chrono::duration_cast<std::chrono::microseconds>(now - br::host::g_next_pace).count();
            if (lag_us > 80000) {
                // Big stall (loading screen / background pause): resync clock without burst catch-up
                br::host::g_next_pace = now;
                br::host::g_consec_skips = 0;
            } else if (auto_skip && lag_us >= 3500 && br::host::g_consec_skips < 2) {
                // Behind real-time on a low-end GPU: skip rendering next frame so CPU logic catches right up to 60Hz
                skip_next = true;
                br::host::g_consec_skips++;
            } else {
                br::host::g_consec_skips = 0;
            }
        }

        // In 30 FPS Full-Speed mode: deliberately render every 2nd tick (30fps display, 100% 60Hz fighting speed)
        if (cap <= 30) {
            if ((br::host::g_tick_index & 1u) != 0) {
                skip_next = true;
            }
        }
    } else {
        // Unlimited FPS: never sleep, never force skip
        br::host::g_pace_init = false;
        br::host::g_consec_skips = 0;
        skip_next = false;
    }

    br::host::g_skip_render.store(skip_next, std::memory_order_relaxed);

    auto done = clock::now();
    double frame_ms = std::chrono::duration<double, std::milli>(done - s_prev).count();
    s_prev = done;
    s_ticks++;
    if (!was_skipped) s_rendered++;
    s_sum_ms += frame_ms;
    s_max_ms = std::max(s_max_ms, frame_ms);
    s_slept_ms += sleep_ms;
    if (overran) s_over++;
    double span = std::chrono::duration<double>(done - s_win_start).count();
    if (span >= 1.0) {
        LOGI("perf: %.1f fps (%.1f ticks/s %.0f%%) cap=%u skip=%d | avg %.1f ms max %.1f ms | sleep %.1f ms | over %u/%u",
             s_rendered / span, s_ticks / span, (s_ticks / span) * (100.0 / 60.0), cap, int(auto_skip),
             s_sum_ms / s_ticks, s_max_ms, s_slept_ms / s_ticks, s_over, s_ticks);
        s_win_start = done;
        s_ticks = s_rendered = s_over = 0;
        s_sum_ms = s_max_ms = s_slept_ms = 0;
    }
}

}  // namespace app
