// SDL3 audio stream output with live volume, mute, and latency control from br::config.
#include "audio/audio.h"

#include <SDL3/SDL.h>

#include <algorithm>
#include <cmath>
#include <vector>

#include "core/config.h"
#include "core/log.h"

namespace audio {

namespace {
SDL_AudioStream* g_stream = nullptr;
std::function<void(float*, uint32_t)> g_render;
std::vector<float> g_scratch;

void SDLCALL AudioCallback(void* /*userdata*/, SDL_AudioStream* stream, int additional_amount, int /*total_amount*/) {
    if (additional_amount <= 0 || !g_render) return;
    uint32_t frames = static_cast<uint32_t>(additional_amount) / (2 * sizeof(float));
    if (!frames) return;
    if (g_scratch.size() < frames * 2) g_scratch.resize(frames * 2);

    g_render(g_scratch.data(), frames);

    const auto& cfg = br::config::Current();
    float gain = cfg.muted ? 0.0f : (std::clamp(cfg.master_volume, 0u, 100u) / 100.0f);
    if (gain == 0.0f) {
        std::fill_n(g_scratch.begin(), frames * 2, 0.0f);
    } else if (gain < 0.999f) {
        for (size_t i = 0; i < frames * 2; ++i) g_scratch[i] *= gain;
    }

    SDL_PutAudioStreamData(stream, g_scratch.data(), static_cast<int>(frames * 2 * sizeof(float)));
}
}  // namespace

void StartOutput(std::function<void(float* out, uint32_t frames)> render) {
    g_render = std::move(render);
    if (g_stream) return;

    SDL_AudioSpec spec{};
    spec.format = SDL_AUDIO_F32;
    spec.channels = 2;
    spec.freq = static_cast<int>(kRate);

    g_stream = SDL_OpenAudioDeviceStream(SDL_AUDIO_DEVICE_DEFAULT_PLAYBACK, &spec, AudioCallback, nullptr);
    if (!g_stream) {
        LOGE("audio: SDL_OpenAudioDeviceStream failed: %s", SDL_GetError());
        return;
    }
    SDL_ResumeAudioStreamDevice(g_stream);
    LOGI("audio: SDL3 playback started (%u Hz stereo float)", kRate);
}

}  // namespace audio
