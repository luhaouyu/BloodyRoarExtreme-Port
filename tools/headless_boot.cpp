// ARM64 Linux headless boot verifier for Bloody Roar: Extreme (USA) (XDK 5233)
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include "app/app.h"
#include "core/config.h"
#include "core/log.h"
#include "core/logger.h"
#include "image_symbols.h"
#include "input/pad_hub.h"
#include "kernel/disc.h"
#include "kernel/kernel.h"

namespace br::pad {
bool IsOverlayActive() { return false; }
}

int main(int argc, char** argv) {
    std::string iso_path = argc > 1 ? argv[1] : "/storage/emulated/0/BloodyRoar/Bloody Roar - Extreme (USA).iso";
    int run_secs = argc > 2 ? std::atoi(argv[2]) : 6;
    std::filesystem::path proj_dir = std::filesystem::path(iso_path).parent_path();

    br::logger::Initialize(proj_dir);
    br::logger::SetVerbose(true);
    br::config::SetConfigDir(proj_dir / "config");
    br::config::Load();

    LOGI("headless: mounting ISO %s", iso_path.c_str());
    auto disc = std::make_unique<kernel::Disc>();
    std::string err;
    if (!disc->Open(iso_path, err)) {
        LOGE("headless: failed to open ISO: %s", err.c_str());
        return 1;
    }
    std::vector<uint8_t> xbe;
    if (!disc->Load(IMAGE_XBE, xbe)) {
        LOGE("headless: failed to read %s from ISO", IMAGE_XBE);
        return 1;
    }
    LOGI("headless: loaded %s (%zu bytes) from ISO", IMAGE_XBE, xbe.size());
    kernel::MountDisc(std::move(disc));

    if (app::kGame.init) app::kGame.init();
    std::filesystem::path hdd = proj_dir / "hdd";
    std::error_code ec;
    std::filesystem::create_directories(hdd, ec);

    if (!kernel::Boot(std::move(xbe), IMAGE_XBE, proj_dir.string(), hdd.string())) {
        LOGE("headless: kernel::Boot failed");
        return 1;
    }

    for (int i = 0; i < run_secs; ++i) {
        std::this_thread::sleep_for(std::chrono::seconds(1));
        logx::Flush();
    }
    LOGI("headless: survived %d seconds cleanly!", run_secs);
    logx::Flush();
    std::_Exit(0);
}
