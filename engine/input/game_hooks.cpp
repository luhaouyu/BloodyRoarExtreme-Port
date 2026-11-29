// Bloody Roar: Extreme (USA) game descriptor and runtime hooks.
#include "app/app.h"
#include "core/config.h"
#include "core/input.h"
#include "core/log.h"
#include "input/pad_hub.h"

namespace app {

uint32_t ConsoleLanguage() {
    return br::config::Current().console_language;
}

const GameInfo kGame = {
    L"Bloody Roar: Extreme",
    L"Bloody Roar Extreme",
    L"BloodyRoarExtreme",
    "bloodyroar",
    "settings.toml",
    L"",
    L"Place Bloody Roar - Extreme (USA).iso in /storage/emulated/0/BloodyRoar/",
    {{"default.xbe", "BloodyRoarExtreme"}},
    {},
    nullptr,  // load
    nullptr,  // save
    []() {
        br::config::Load();
        LOGI("game: Bloody Roar: Extreme (USA) initialized [lang=%u, scale=%u%%, fps=%u]",
             br::config::Current().console_language,
             br::config::Current().render_scale,
             br::config::Current().fps_limit);
    },
    nullptr,  // loaded
    nullptr,  // window
    nullptr,  // message
    nullptr,  // ui (handled natively in Android Liquid Glass UI)
    [](int /*port*/, input::Pad& pad) {
        if (br::pad::IsOverlayActive()) {
            // Mute game input while console overlay menu is open
            pad.buttons = 0;
            for (auto& a : pad.analog) a = 0;
            pad.lx = pad.ly = pad.rx = pad.ry = 0;
        }
    },
    [](int /*port*/, uint16_t& left, uint16_t& right) {
        if (!br::config::Current().gamepad_rumble) {
            left = right = 0;
        }
    },
};

}  // namespace app
