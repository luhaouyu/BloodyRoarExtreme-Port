// SDL3 entry point for Bloody Roar: Extreme Android Port (libbrextreme.so)
#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>

#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
#include <vector>

#include "app/app.h"
#include "core/config.h"
#include "core/input.h"
#include "core/log.h"
#include "core/logger.h"
#include "core/runtime_host.h"
#include "core/storage.h"
#include "image_symbols.h"
#include "input/pad_hub.h"
#include "kernel/kernel.h"
#include "video/shader_compiler.h"

namespace {
std::atomic<bool> g_running{true};
}

int SDL_main(int /*argc*/, char** /*argv*/) {
    // Fallback storage init if JNI wasn't called yet
    if (br::storage::Paths().project_dir.empty()) {
        br::storage::Configure("/storage/emulated/0/Project", "/storage/emulated/0/Project", "");
        br::logger::Initialize(br::storage::Paths().project_dir);
        br::config::SetConfigDir(br::storage::Paths().config_dir);
        br::config::Load();
    }

    LOGI("=========================================================");
    LOGI("Bloody Roar: Extreme (USA) Android Port — Engine Booting");
    LOGI("Log file: %s", br::logger::ActiveLogPath().c_str());
    LOGI("=========================================================");

    SDL_SetHint(SDL_HINT_ORIENTATIONS, "LandscapeLeft LandscapeRight");
    SDL_SetHint(SDL_HINT_ANDROID_TRAP_BACK_BUTTON, "1");

    if (!SDL_Init(SDL_INIT_VIDEO | SDL_INIT_AUDIO | SDL_INIT_GAMEPAD | SDL_INIT_HAPTIC)) {
        LOGE("entry: SDL_Init failed: %s", SDL_GetError());
        return 1;
    }

    SDL_Window* win = SDL_CreateWindow("Bloody Roar: Extreme", 1280, 720,
                                       SDL_WINDOW_VULKAN | SDL_WINDOW_FULLSCREEN | SDL_WINDOW_RESIZABLE);
    if (!win) {
        LOGE("entry: SDL_CreateWindow failed: %s", SDL_GetError());
        return 1;
    }
    br::host::SetWindow(win);
    br::shader::Init(br::storage::Paths().shader_cache);
    input::Init();
    app::LogSystem();

    std::vector<uint8_t> xbe;
    std::string err;
    if (!br::storage::MountAndLoadXbe(xbe, err)) {
        LOGE("entry: cannot start game: %s", err.c_str());
        SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_ERROR, "Bloody Roar: Extreme", err.c_str(), win);
        SDL_DestroyWindow(win);
        SDL_Quit();
        return 1;
    }

    if (app::kGame.init) app::kGame.init();

    // Boot Xbox guest kernel on its own thread while main thread pumps SDL3 lifecycle/events
    std::thread guest_thread([xbe = std::move(xbe)]() mutable {
        const auto& paths = br::storage::Paths();
        LOGI("entry: booting XBE (entry=0xDFB81, XDK=5233, hdd=%s)", paths.hdd_dir.string().c_str());
        if (!kernel::Boot(std::move(xbe), IMAGE_XBE, paths.project_dir.string(), paths.hdd_dir.string())) {
            LOGE("entry: kernel::Boot returned false!");
            g_running.store(false);
        }
    });
    guest_thread.detach();

    SDL_Event ev;
    while (g_running.load(std::memory_order_relaxed)) {
        while (SDL_PollEvent(&ev)) {
            switch (ev.type) {
                case SDL_EVENT_QUIT:
                case SDL_EVENT_TERMINATING:
                    g_running.store(false);
                    break;
                case SDL_EVENT_WILL_ENTER_BACKGROUND:
                case SDL_EVENT_DID_ENTER_BACKGROUND:
                    br::host::SetForeground(false);
                    logx::Flush();
                    break;
                case SDL_EVENT_WILL_ENTER_FOREGROUND:
                case SDL_EVENT_DID_ENTER_FOREGROUND:
                    br::host::SetForeground(true);
                    br::host::BumpSurfaceEpoch();
                    break;
                case SDL_EVENT_WINDOW_RESIZED:
                case SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED:
                    br::host::BumpSurfaceEpoch();
                    break;
                default:
                    br::pad::HandleSdlEvent(&ev);
                    break;
            }
        }
        // sleep until the next event (touch/gamepad/lifecycle) instead of waking 250x/s next to the hot threads
        SDL_WaitEventTimeout(nullptr, 50);
    }

    LOGI("entry: shutting down cleanly");
    logx::Flush();
    SDL_DestroyWindow(win);
    SDL_Quit();
    std::_Exit(0);
}
